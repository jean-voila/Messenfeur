//! Instagram's sticker tray, sending a sticker, and opening ephemeral media.

use crate::{AttachmentRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessageRecord, MessenfeurCore, instagram};
use messenfeur_instagram::{StickerPack, StickerTray};
use messenfeur_model::{Attachment, ContentKind, MessageBody, MessageId};

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct StickerPackRecord {
    pub id: String,
    pub title: String,
    /// Picture standing for the pack in the tray's tabs.
    pub icon_url: Option<String>,
    pub stickers: Vec<StickerRecord>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct StickerRecord {
    pub id: String,
    /// What the sticker shows, in the service's words.
    pub description: String,
    pub url: String,
    pub width: Option<u32>,
    pub height: Option<u32>,
}

impl From<StickerPack> for StickerPackRecord {
    fn from(pack: StickerPack) -> Self {
        StickerPackRecord {
            id: pack.id,
            title: pack.title,
            icon_url: Some(pack.icon).filter(|url| !url.is_empty()),
            stickers: pack
                .stickers
                .into_iter()
                .map(|sticker| StickerRecord {
                    id: sticker.id,
                    description: sticker.alt_text,
                    url: sticker.url,
                    width: Some(sticker.width).filter(|width| *width > 0),
                    height: Some(sticker.height).filter(|height| *height > 0),
                })
                .collect(),
        }
    }
}

/// The message a sticker becomes in the transcript, before the service echoes it.
pub(crate) fn sticker_body(sticker: &StickerRecord) -> MessageBody {
    MessageBody::Media {
        attachments: vec![Attachment {
            kind: ContentKind::Sticker,
            mime_type: "image/webp".into(),
            file_name: Some(sticker.description.clone()).filter(|text| !text.is_empty()),
            size_bytes: None,
            width: sticker.width,
            height: sticker.height,
            duration_ms: None,
            local_uri: None,
            remote_ref: Some(sticker.url.clone()),
            preview_ref: None,
        }],
        caption: None,
    }
}

#[uniffi::export]
impl MessenfeurCore {
    /// The sticker packs the Instagram account can send, as its own composer shows them.
    pub fn instagram_sticker_tray(&self, account_id: String) -> CoreResult<Vec<StickerPackRecord>> {
        let client = self.instagram_client(&account_id)?;
        let tray: StickerTray = client.call("stickers.tray", &serde_json::json!({})).map_err(instagram::instagram_error)?;
        Ok(tray.packs.into_iter().map(Into::into).collect())
    }

    /// Sends a sticker from the tray, answering `reply_to` (a local message id) when given.
    pub fn send_instagram_sticker(
        &self,
        reference: ConversationRef,
        sticker: StickerRecord,
        reply_to: Option<String>,
    ) -> CoreResult<MessageRecord> {
        if sticker.id.is_empty() || sticker.url.is_empty() {
            return Err(CoreError::InvalidArgument { detail: "unknown sticker".into() });
        }
        let body = sticker_body(&sticker);
        self.send_with(reference, body, reply_to, |core, id| {
            core.instagram.pending_stickers.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), sticker.id.clone());
        })
    }

    /// Opens an ephemeral photo or video: counts one opening on this device and returns its
    /// media, or `None` when it can no longer be opened. The app shows it right away and does
    /// not keep it.
    pub fn open_ephemeral(&self, message_id: String) -> CoreResult<Option<AttachmentRecord>> {
        let id = MessageId(message_id);
        let (media, conversation) = {
            let store = self.store();
            let media = store.open_ephemeral(&id)?;
            let conversation = store.message(&id)?.map(|message| ConversationRef::from(&message.conversation));
            (media, conversation)
        };
        if let Some(reference) = conversation {
            self.notify(&[CoreChange::Conversation { reference }]);
        }
        Ok(media.map(Into::into))
    }
}
