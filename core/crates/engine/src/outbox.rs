//! Outgoing attempts, from local creation to the item the service confirms.
//!
//! A send has two independent outcomes. The transport answers the command (an acknowledgement
//! carrying the service's item id, or an error), and the conversation later contains the item
//! (its echo). Either can arrive first, the acknowledgement can be lost, and the echo can arrive
//! after the local deadline. An attempt is therefore matched by its client context, which the
//! acknowledgement and the echo both carry.

use std::collections::HashMap;

/// Deadline used by Instagram's own client for a command acknowledgement.
pub const DEFAULT_ACK_TIMEOUT_MS: u64 = 10_000;

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AttemptStatus {
    /// Created locally, not yet handed to the transport.
    Queued,
    /// Handed to the transport at `since_ms` (monotonic), waiting for its acknowledgement.
    Waiting { since_ms: u64 },
    /// The service accepted the command. The echo has not been seen yet.
    Acknowledged { remote_id: Option<String> },
    /// No acknowledgement before the deadline. The service may still have accepted the
    /// command, so the attempt is neither sent nor failed until its echo shows up.
    Uncertain,
    /// The service or the transport refused the command.
    Failed { reason: String },
    /// The item is in the conversation.
    Reconciled { remote_id: String },
}

impl AttemptStatus {
    pub fn is_final(&self) -> bool {
        matches!(self, AttemptStatus::Failed { .. } | AttemptStatus::Reconciled { .. })
    }
}

/// An acknowledgement as the transport decoded it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Acknowledgement {
    pub context: String,
    /// Application status. Only 200 counts as success; a missing code is a failure.
    pub status_code: Option<u16>,
    pub remote_id: Option<String>,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone)]
pub struct Outbox {
    ack_timeout_ms: u64,
    attempts: HashMap<String, AttemptStatus>,
}

impl Default for Outbox {
    fn default() -> Self {
        Outbox::new(DEFAULT_ACK_TIMEOUT_MS)
    }
}

impl Outbox {
    pub fn new(ack_timeout_ms: u64) -> Outbox {
        Outbox { ack_timeout_ms, attempts: HashMap::new() }
    }

    pub fn status(&self, context: &str) -> Option<&AttemptStatus> {
        self.attempts.get(context)
    }

    /// Registers a new attempt. A context already in use keeps its current status.
    pub fn queue(&mut self, context: impl Into<String>) -> &AttemptStatus {
        self.attempts.entry(context.into()).or_insert(AttemptStatus::Queued)
    }

    /// The transport took the command at `now_ms`. Only a queued attempt starts waiting.
    pub fn published(&mut self, context: &str, now_ms: u64) -> Option<&AttemptStatus> {
        let status = self.attempts.get_mut(context)?;
        if *status == AttemptStatus::Queued {
            *status = AttemptStatus::Waiting { since_ms: now_ms };
        }
        Some(status)
    }

    /// Applies an acknowledgement. It only resolves an attempt that is still waiting: once the
    /// deadline has passed, a late acknowledgement does not reopen it.
    pub fn acknowledge(&mut self, ack: &Acknowledgement) -> Option<&AttemptStatus> {
        let status = self.attempts.get_mut(&ack.context)?;
        if let AttemptStatus::Waiting { .. } = status {
            *status = if ack.status_code == Some(200) {
                AttemptStatus::Acknowledged { remote_id: ack.remote_id.clone() }
            } else {
                AttemptStatus::Failed {
                    reason: ack.error_message.clone().unwrap_or_else(|| match ack.status_code {
                        Some(code) => format!("Refused by the service ({code})"),
                        None => "Refused by the service".to_owned(),
                    }),
                }
            };
        }
        Some(status)
    }

    /// Advances the clock and returns the attempts that just became uncertain.
    pub fn tick(&mut self, now_ms: u64) -> Vec<String> {
        let mut expired = Vec::new();
        for (context, status) in &mut self.attempts {
            if let AttemptStatus::Waiting { since_ms } = *status
                && now_ms.saturating_sub(since_ms) >= self.ack_timeout_ms
            {
                *status = AttemptStatus::Uncertain;
                expired.push(context.clone());
            }
        }
        expired.sort();
        expired
    }

    /// The conversation contains the item for `context`. This settles the attempt whatever
    /// happened to the acknowledgement, including after a timeout or a refusal that was lost
    /// in transit. A second echo is ignored.
    pub fn echo(&mut self, context: &str, remote_id: impl Into<String>) -> Option<&AttemptStatus> {
        let status = self.attempts.get_mut(context)?;
        if !matches!(status, AttemptStatus::Reconciled { .. }) {
            *status = AttemptStatus::Reconciled { remote_id: remote_id.into() };
        }
        Some(status)
    }

    /// The transport could not take the command at all (no connection, rejected request).
    pub fn transport_failed(&mut self, context: &str, reason: impl Into<String>) -> Option<&AttemptStatus> {
        let status = self.attempts.get_mut(context)?;
        if matches!(status, AttemptStatus::Queued | AttemptStatus::Waiting { .. }) {
            *status = AttemptStatus::Failed { reason: reason.into() };
        }
        Some(status)
    }

    /// Forgets settled attempts. The stored message keeps its final state.
    pub fn prune(&mut self) {
        self.attempts.retain(|_, status| !status.is_final());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ack(context: &str, code: Option<u16>, remote_id: Option<&str>) -> Acknowledgement {
        Acknowledgement {
            context: context.into(),
            status_code: code,
            remote_id: remote_id.map(Into::into),
            error_message: None,
        }
    }

    #[test]
    fn success_then_echo() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        outbox.published("c1", 1_000);
        assert_eq!(
            outbox.acknowledge(&ack("c1", Some(200), Some("item-1"))),
            Some(&AttemptStatus::Acknowledged { remote_id: Some("item-1".into()) })
        );
        assert_eq!(outbox.echo("c1", "item-1"), Some(&AttemptStatus::Reconciled { remote_id: "item-1".into() }));
        // A duplicate acknowledgement does not move a settled attempt.
        outbox.acknowledge(&ack("c1", Some(500), None));
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Reconciled { remote_id: "item-1".into() }));
    }

    #[test]
    fn acknowledgement_for_another_context_is_ignored() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        outbox.published("c1", 0);
        assert_eq!(outbox.acknowledge(&ack("other", Some(200), Some("x"))), None);
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Waiting { since_ms: 0 }));
    }

    #[test]
    fn missing_status_code_is_a_failure() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        outbox.published("c1", 0);
        assert!(matches!(outbox.acknowledge(&ack("c1", None, None)), Some(AttemptStatus::Failed { .. })));
    }

    #[test]
    fn deadline_is_inclusive_and_late_ack_does_not_reopen() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        outbox.published("c1", 10_500);
        assert!(outbox.tick(20_499).is_empty());
        assert_eq!(outbox.tick(20_500), vec!["c1".to_owned()]);
        outbox.acknowledge(&ack("c1", Some(200), Some("item-1")));
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Uncertain));
        // The echo still settles it.
        outbox.echo("c1", "item-1");
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Reconciled { remote_id: "item-1".into() }));
    }

    #[test]
    fn echo_can_precede_the_acknowledgement() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        outbox.published("c1", 0);
        outbox.echo("c1", "item-1");
        outbox.acknowledge(&ack("c1", Some(200), Some("item-1")));
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Reconciled { remote_id: "item-1".into() }));
    }

    #[test]
    fn queued_attempt_does_not_expire_and_transport_failure_is_final() {
        let mut outbox = Outbox::default();
        outbox.queue("c1");
        assert!(outbox.tick(1_000_000).is_empty());
        outbox.transport_failed("c1", "Offline");
        assert_eq!(outbox.status("c1"), Some(&AttemptStatus::Failed { reason: "Offline".into() }));
        outbox.prune();
        assert_eq!(outbox.status("c1"), None);
    }
}
