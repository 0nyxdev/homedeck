//! Echo Show settings, edited in the companion. The Show reports its fields and values
//! every few seconds; edits wait here until the Show collects them, applies and acknowledges.

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

#[derive(Deserialize, Serialize, Clone, PartialEq, Debug)]
pub struct Field {
    pub key: String,
    pub section: String,
    pub label: String,
    /// bool, number, text or choice.
    #[serde(rename = "type")]
    pub kind: String,
    pub value: String,
    #[serde(default)]
    pub unit: String,
    #[serde(default)]
    pub options: Vec<Choice>,
}

#[derive(Deserialize, Serialize, Clone, PartialEq, Debug)]
pub struct Choice {
    pub value: String,
    pub label: String,
}

#[derive(Deserialize)]
pub struct Report {
    pub fields: Vec<Field>,
    #[serde(default)]
    pub applied: u64,
    pub error: Option<String>,
}

#[derive(Serialize, PartialEq, Debug)]
pub struct Edits {
    pub id: u64,
    pub edits: BTreeMap<String, String>,
}

#[derive(Default)]
pub struct ShowSettings {
    pub fields: Vec<Field>,
    pending: Option<Edits>,
    next_id: u64,
    /// Outcome of the last edits: None while none finished, Some("") saved, Some(reason) rejected.
    pub outcome: Option<String>,
    /// Bumped whenever fields or outcome change, so the window knows to redraw.
    pub revision: u64,
}

impl ShowSettings {
    /// Queues edits for the Show, replacing any it has not collected yet.
    pub fn submit(&mut self, edits: BTreeMap<String, String>) {
        // Time-based, so ids never repeat across restarts; the Show skips ids it has already applied.
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64);
        self.next_id = now.max(self.next_id + 1);
        self.pending = Some(Edits { id: self.next_id, edits });
        self.outcome = None;
    }

    pub fn waiting(&self) -> bool {
        self.pending.is_some()
    }

    /// Takes a report from the Show and answers with the edits it should apply.
    pub fn report(&mut self, report: Report) -> Edits {
        if self.pending.as_ref().is_some_and(|p| p.id == report.applied) {
            self.pending = None;
            self.outcome = Some(report.error.unwrap_or_default());
            self.revision += 1;
        }
        if report.fields != self.fields {
            self.fields = report.fields;
            self.revision += 1;
        }
        match &self.pending {
            Some(p) => Edits { id: p.id, edits: p.edits.clone() },
            None => Edits { id: 0, edits: BTreeMap::new() },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn report(applied: u64, error: Option<&str>, value: &str) -> Report {
        let field = Field { key: "clock24h".into(), section: "Display".into(), label: "24-hour".into(), kind: "bool".into(), value: value.into(), unit: String::new(), options: vec![] };
        Report { fields: vec![field], applied, error: error.map(Into::into) }
    }

    #[test]
    fn edits_wait_until_the_show_acknowledges_them() {
        let mut s = ShowSettings::default();
        assert_eq!(s.report(report(0, None, "true")).id, 0);
        assert_eq!(s.revision, 1);

        s.submit(BTreeMap::from([("clock24h".into(), "false".into())]));
        let edits = s.report(report(0, None, "true"));
        assert!(edits.id > 1_700_000_000_000, "ids are wall-clock based");
        assert_eq!(edits.edits["clock24h"], "false");
        // A lost reply means the Show asks again and gets the same edits.
        assert_eq!(s.report(report(0, None, "true")).id, edits.id);
        assert!(s.waiting());

        assert_eq!(s.report(report(edits.id, Some(""), "false")).id, 0);
        assert!(!s.waiting());
        assert_eq!(s.outcome.as_deref(), Some(""));
        assert_eq!(s.fields[0].value, "false");
    }

    #[test]
    fn rejected_edits_report_the_reason_and_stale_acks_are_ignored() {
        let mut s = ShowSettings::default();
        s.submit(BTreeMap::from([("a".into(), "1".into())]));
        let first = s.report(report(0, None, "true")).id;
        s.submit(BTreeMap::from([("a".into(), "2".into())]));
        let second = s.report(report(0, None, "true")).id;
        assert!(second > first);
        // An acknowledgement for the replaced edits does not clear the newer ones.
        assert_eq!(s.report(report(first, Some(""), "true")).id, second);
        assert_eq!(s.outcome, None);
        s.report(report(second, Some("Brightness must be 1-100"), "true"));
        assert_eq!(s.outcome.as_deref(), Some("Brightness must be 1-100"));
    }

    #[test]
    fn parses_the_shows_report() {
        let r: Report = serde_json::from_str(r#"{"fields":[{"key":"units","section":"Glucose","label":"Units","type":"choice","value":"MMOL","options":[{"value":"MMOL","label":"mmol/L"}]}]}"#).unwrap();
        assert_eq!(r.fields[0].options[0].label, "mmol/L");
        assert_eq!(r.applied, 0);
    }
}
