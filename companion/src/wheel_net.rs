//! Carries the game wheel and NerdoChat between the companions of a group, over iroh: encrypted end to end, straight from PC to PC
//! where the routers allow it and through a relay where they don't. A PC is reached by its public key, so nobody has
//! to know an address or open a port. Without a group, none of this runs.
//!
//! Everyone calls everyone else and talks on the call they made, one message per stream. Messages can arrive in any
//! order or twice; [`crate::wheel::Doc::merge`] doesn't mind.

use crate::nerdochat::ChatMessage;
use crate::wheel::{Doc, Wheel};
use iroh::endpoint::{presets, Connection, QuicTransportConfig, VarInt};
use iroh::{Endpoint, EndpointId, SecretKey};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::sync::Arc;
use std::time::Duration;
use tokio::task::JoinHandle;
use tokio::time::{sleep, timeout};

const ALPN: &[u8] = b"homedeck-wheel/1";
const MAX_MESSAGE: usize = 512 * 1024;
/// Someone else hears that the wheel is open here this often, and otherwise only that this PC is on.
const HERE_EVERY: Duration = Duration::from_secs(3);
const ON_EVERY: Duration = Duration::from_secs(20);

#[derive(Serialize, Deserialize)]
struct Message {
    group: String,
    here: bool,
    /// Left out when it hasn't changed since the last one on this call.
    doc: Option<Doc>,
    /// The NerdoChat page is open there. Older companions leave these two out, and skip them.
    #[serde(default)]
    room: bool,
    /// Its name on the wire is from when NerdoChat was called Doodles: friends on an older companion only know that one,
    /// and would never get a message under another.
    #[serde(default, rename = "doodle")]
    message: Option<ChatMessage>,
}

pub fn spawn(wheel: Arc<Wheel>) {
    std::thread::spawn(move || {
        let runtime = tokio::runtime::Builder::new_multi_thread().worker_threads(2).enable_all().build();
        if let Ok(runtime) = runtime {
            runtime.block_on(run(wheel));
        }
    });
}

async fn run(wheel: Arc<Wheel>) {
    let mut changed = wheel.changed.subscribe();
    loop {
        while wheel.group().is_none() {
            let _ = changed.changed().await;
        }
        let transport = QuicTransportConfig::builder()
            .max_idle_timeout(Some(VarInt::from_u32(12_000).into()))
            .keep_alive_interval(Duration::from_secs(4))
            .build();
        let bound = Endpoint::builder(presets::N0)
            .secret_key(SecretKey::from_bytes(&wheel.key()))
            .alpns(vec![ALPN.to_vec()])
            .transport_config(transport)
            .bind().await;
        let Ok(endpoint) = bound else {
            sleep(Duration::from_secs(10)).await;
            continue;
        };
        serve(&endpoint, &wheel, &mut changed).await;
        endpoint.close().await;
    }
}

/// Listens, and keeps a call open to everyone in the group, until this PC leaves it.
async fn serve(endpoint: &Endpoint, wheel: &Arc<Wheel>, changed: &mut tokio::sync::watch::Receiver<u64>) {
    let listening = {
        let (endpoint, wheel) = (endpoint.clone(), wheel.clone());
        tokio::spawn(async move {
            while let Some(incoming) = endpoint.accept().await {
                let wheel = wheel.clone();
                tokio::spawn(async move {
                    if let Ok(call) = incoming.await {
                        listen(call, &wheel).await;
                    }
                });
            }
        })
    };
    let mut calls: HashMap<String, JoinHandle<()>> = HashMap::new();
    while wheel.group().is_some() {
        let others = wheel.others();
        calls.retain(|id, call| {
            let keep = others.contains(id);
            if !keep {
                call.abort();
            }
            keep
        });
        for id in others {
            if let Ok(peer) = id.parse::<EndpointId>() {
                calls.entry(id).or_insert_with(|| tokio::spawn(call(endpoint.clone(), peer, wheel.clone())));
            }
        }
        let _ = changed.changed().await;
    }
    listening.abort();
    for call in calls.into_values() {
        call.abort();
    }
}

async fn call(endpoint: Endpoint, peer: EndpointId, wheel: Arc<Wheel>) {
    loop {
        if let Ok(Ok(call)) = timeout(Duration::from_secs(15), endpoint.connect(peer, ALPN)).await {
            tell(&call, &wheel).await;
        }
        sleep(Duration::from_secs(4)).await;
    }
}

/// Sends every change, until the call drops.
async fn tell(call: &Connection, wheel: &Wheel) {
    let mut changed = wheel.changed.subscribe();
    let mut told: Option<Doc> = None;
    let mut seen = HashSet::new();
    while let Some(group) = wheel.group() {
        changed.mark_unchanged();
        let (doc, here, room) = (wheel.doc(), wheel.here(), wheel.nerdochat.here());
        let doc_news = (told.as_ref() != Some(&doc)).then(|| doc.clone());
        // One on each stream, so a full page of them never makes one too long.
        let messages = wheel.nerdochat.untold(&mut seen).into_iter().map(|d| (None, Some(d)));
        for (doc, message) in std::iter::once((doc_news, None)).chain(messages) {
            let Ok(json) = serde_json::to_vec(&Message { group: group.clone(), here, doc, room, message }) else { return };
            let sent = async {
                let mut stream = call.open_uni().await.ok()?;
                stream.write_all(&json).await.ok()?;
                stream.finish().ok()
            };
            if !matches!(timeout(Duration::from_secs(10), sent).await, Ok(Some(()))) {
                return;
            }
        }
        told = Some(doc);
        tokio::select! {
            _ = changed.changed() => {}
            _ = sleep(if here || room { HERE_EVERY } else { ON_EVERY }) => {}
            _ = call.closed() => return,
        }
    }
}

async fn listen(call: Connection, wheel: &Wheel) {
    let from = call.remote_id().to_string();
    while let Ok(mut stream) = call.accept_uni().await {
        let Ok(Ok(json)) = timeout(Duration::from_secs(10), stream.read_to_end(MAX_MESSAGE)).await else { break };
        let message = serde_json::from_slice::<Message>(&json).ok();
        // The key proves who is calling; the group's secret, that they were invited.
        let Some(m) = message.filter(|m| wheel.group().is_some_and(|g| crate::server::constant_time_eq(g.as_bytes(), m.group.as_bytes()))) else {
            call.close(1u32.into(), b"not in this group");
            return;
        };
        wheel.hear(&from, m.here, m.doc.as_ref());
        wheel.nerdochat.peer(&from, m.room);
        if m.message.is_some_and(|d| wheel.nerdochat.take(d)) {
            wheel.changed.send_modify(|n| *n += 1); // for those the sender can't reach
        }
    }
}
