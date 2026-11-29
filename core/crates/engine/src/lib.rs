//! State machines shared by the network integrations.
//!
//! Both are pure: they take the current monotonic time and events as arguments and never do
//! input/output, so every transition is covered by unit tests without a network.

pub mod outbox;
pub mod sequence;
