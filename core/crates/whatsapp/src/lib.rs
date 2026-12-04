//! WhatsApp, linked as a companion device of the person's phone.
//!
//! The protocol is whatsmeow's (Go, MPL-2.0), the implementation the mautrix-whatsapp bridge
//! uses. It lives in `core/instagram-go/whatsapp` and is built into the same Go library as
//! Instagram: a process can hold only one Go runtime. Its store (keys, sessions, contacts)
//! is an SQLite database encrypted with Adiantum under a random key the core keeps in the
//! account's secret. This crate is the Rust side: a handle on the Go client, the JSON shapes
//! it exchanges, and their conversion to the Messenfeur model.

mod client;
pub mod mapping;
mod types;

pub use client::{WhatsAppClient, WhatsAppError};
pub use types::*;

/// References to WhatsApp media, downloaded and decrypted by the core on demand.
pub const MEDIA_PREFIX: &str = "whatsapp-media:";
/// The small JPEG WhatsApp sends with a photo, video or sticker, carried in the reference.
pub const THUMBNAIL_PREFIX: &str = "whatsapp-thumb:";
