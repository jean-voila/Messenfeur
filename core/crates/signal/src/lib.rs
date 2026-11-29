//! Signal for Messenfeur, through presage and libsignal-service (AGPL-3.0).
//!
//! Messenfeur can link itself as a new device of an existing account, as Signal Desktop and
//! Molly do, or register a phone number as its primary device. Each account keeps its own
//! presage store: a separate SQLCipher database holding the keys, sessions, contacts and
//! groups. Messages are translated into Messenfeur's model and stored by the core.

mod client;
pub mod ids;
mod mapping;

pub use client::SignalClient;
pub use ids::{MessageKey, group_of_remote_id};
pub use mapping::{Local, Update, attachment_of, updates_from_content};

use std::sync::Arc;

/// Receives the account's events, in order, on its thread.
pub type EventHandler = Arc<dyn Fn(Event) + Send + Sync>;

#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
pub enum SignalError {
    /// The device is no longer linked, or the account needs to be set up again.
    #[error("{0}")]
    Auth(String),
    #[error("{0}")]
    Network(String),
    /// Signal needs a captcha before it sends a code.
    #[error("Signal asks to solve a captcha first")]
    CaptchaRequired,
    #[error("invalid {0}")]
    InvalidArgument(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("cancelled")]
    Cancelled,
    #[error("{0}")]
    Other(String),
}

impl SignalError {
    pub(crate) fn from_presage<S: std::error::Error>(error: presage::Error<S>) -> SignalError {
        use presage::Error;
        use presage::libsignal_service::prelude::ServiceError;
        match error {
            Error::CaptchaRequired => SignalError::CaptchaRequired,
            Error::NotYetRegisteredError | Error::RelinkNecessary => SignalError::Auth(error.to_string()),
            Error::ServiceError(ServiceError::Unauthorized) => SignalError::Auth("Signal no longer accepts this device".into()),
            Error::ServiceError(ref service) if matches!(service, ServiceError::WsError(_) | ServiceError::Timeout { .. }) => {
                SignalError::Network(error.to_string())
            }
            Error::Timeout(_) => SignalError::Network(error.to_string()),
            other => SignalError::Other(other.to_string()),
        }
    }

    /// Whether the person must act before the account works again.
    pub fn needs_attention(&self) -> bool {
        matches!(self, SignalError::Auth(_))
    }
}

/// The account behind a store.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AccountInfo {
    pub aci: String,
    /// E.164 phone number.
    pub phone_number: String,
    pub device_id: u32,
    /// Profile name, when it could be read.
    pub name: Option<String>,
}

/// Someone on Signal.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Person {
    pub aci: String,
    pub name: Option<String>,
    pub phone_number: Option<String>,
    pub avatar_ref: Option<String>,
}

/// A conversation's title and members, as Signal knows them.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConversationInfo {
    pub remote_id: String,
    pub group: bool,
    pub title: Option<String>,
    /// The other members (the account itself is left out).
    pub participants: Vec<Person>,
    pub expire_secs: u32,
}

#[derive(Debug, Clone)]
pub enum Event {
    /// The message stream is open.
    Connected,
    /// The messages waiting on the server have all arrived.
    Synced,
    Disconnected,
    /// Signal refused the device: it was unlinked or the account moved.
    Ended { reason: String },
    Conversations(Vec<ConversationInfo>),
    /// Changes from the stream; `live` once the waiting messages are through.
    Updates { updates: Vec<Update>, live: bool },
    /// Something to write in the diagnostics report. Never contains message contents.
    Diagnostic(String),
}

/// A file to send.
#[derive(Debug, Clone)]
pub struct OutgoingAttachment {
    pub mime_type: String,
    pub file_name: Option<String>,
    pub data: Vec<u8>,
    pub width: Option<u32>,
    pub height: Option<u32>,
    pub voice: bool,
    pub gif: bool,
}

/// The message answered.
#[derive(Debug, Clone)]
pub struct Quote {
    pub target: MessageKey,
    pub text: Option<String>,
}

#[derive(Debug, Clone, Default)]
pub struct Outgoing {
    pub text: Option<String>,
    pub attachments: Vec<OutgoingAttachment>,
    pub quote: Option<Quote>,
    pub view_once: bool,
}
