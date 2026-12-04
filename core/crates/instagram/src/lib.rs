//! Instagram direct messages.
//!
//! The protocol work is done by instameow, the implementation of Instagram's Android client
//! written by the mautrix-meta project (AGPL-3.0), built from Go in `core/instagram-go` and
//! linked into the core. It signs in the way the app does (Instagram's account center
//! flow, with its own second factors and checks), loads the inbox and keeps the real-time
//! stream open. This crate is the Rust side: a safe handle on the Go client, the JSON
//! shapes it exchanges, and their conversion to the Messenfeur model.

mod client;
mod mapping;
mod share;
mod types;

pub use client::{GoClient, InstagramError, Platform};
pub use mapping::{conversation_from_thread, message_from_instagram, outgoing_message_id};
pub use share::{ShareKind, ShareLink, SharedMedia, parse_share, shares_in_text};
pub use types::*;
