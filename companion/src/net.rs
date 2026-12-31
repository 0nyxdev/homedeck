//! How the companion reaches the internet: GitHub, Google and Steam.

use std::time::Duration;

pub fn agent() -> ureq::Agent {
    let tls = ureq::tls::TlsConfig::builder().provider(ureq::tls::TlsProvider::NativeTls).build();
    ureq::Agent::config_builder()
        .tls_config(tls)
        .timeout_connect(Some(Duration::from_secs(10)))
        // Per read, not in all: a slow line may take minutes over a download, but never goes silent this long.
        .timeout_per_read(Some(Duration::from_secs(30)))
        .build()
        .into()
}
