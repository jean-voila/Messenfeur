//! Stickers to send, on every service that lets Messenfeur send them: Instagram's tray,
//! Telegram's installed and recent sets, and the stickers a WhatsApp account recently sent
//! or received (WhatsApp keeps its own sticker store on the phone).

use crate::instagram_stickers::{StickerPackRecord, StickerRecord};
use crate::telegram::telegram_error;
use crate::{ConversationRef, CoreError, CoreResult, MessageRecord, MessenfeurCore};
use messenfeur_model::{AccountId, Attachment, ContentKind, MessageBody, Service};
use serde_json::{Value, json};

const TELEGRAM_STICKER: &str = "telegram-sticker:";
const RECENT_STICKER: &str = "recent:";

#[uniffi::export]
impl MessenfeurCore {
    /// The stickers the account can send in this conversation, by pack. Blocks on the network.
    pub fn sticker_tray(&self, reference: ConversationRef) -> CoreResult<Vec<StickerPackRecord>> {
        let key = crate::conversation_key(&reference)?;
        match key.service() {
            Service::Instagram => self.instagram_sticker_tray(reference.account_id),
            Service::Telegram => self.telegram_sticker_tray(&reference.account_id),
            Service::WhatsApp => {
                let stickers = self.recent_stickers(&key.account)?;
                Ok(if stickers.is_empty() {
                    Vec::new()
                } else {
                    vec![StickerPackRecord { id: "recent".into(), title: String::new(), icon_url: None, stickers }]
                })
            }
            _ => Ok(Vec::new()),
        }
    }

    /// Sends a sticker from [`Self::sticker_tray`], answering `reply_to` when given.
    pub fn send_sticker(&self, reference: ConversationRef, sticker: StickerRecord, reply_to: Option<String>) -> CoreResult<MessageRecord> {
        let key = crate::conversation_key(&reference)?;
        match key.service() {
            Service::Instagram => self.send_instagram_sticker(reference, sticker, reply_to),
            Service::Telegram => {
                let file = sticker
                    .id
                    .strip_prefix(TELEGRAM_STICKER)
                    .filter(|id| !id.is_empty())
                    .map(str::to_owned)
                    .ok_or_else(|| CoreError::InvalidArgument { detail: "unknown sticker".into() })?;
                let body = crate::instagram_stickers::sticker_body(&sticker);
                self.send_with(reference, body, reply_to, |core, id| {
                    core.telegram.pending_stickers.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), file);
                })
            }
            Service::WhatsApp => {
                let source = sticker
                    .id
                    .strip_prefix(RECENT_STICKER)
                    .ok_or_else(|| CoreError::InvalidArgument { detail: "unknown sticker".into() })?;
                // WhatsApp sends the sticker's file again, as its own clients do.
                let data = self.whatsapp_load_media(source)?;
                let body = MessageBody::Media {
                    attachments: vec![Attachment {
                        kind: ContentKind::Sticker,
                        mime_type: "image/webp".into(),
                        file_name: None,
                        size_bytes: Some(data.len() as u64),
                        width: sticker.width,
                        height: sticker.height,
                        duration_ms: None,
                        local_uri: None,
                        remote_ref: Some(source.to_owned()),
                        preview_ref: None,
                    }],
                    caption: None,
                };
                let data = std::sync::Arc::new(data);
                self.send_with(reference, body, reply_to, |core, id| {
                    core.whatsapp.pending_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), data);
                })
            }
            _ => Err(CoreError::InvalidArgument { detail: "this service has no stickers to send".into() }),
        }
    }
}

impl MessenfeurCore {
    fn recent_stickers(&self, account: &AccountId) -> CoreResult<Vec<StickerRecord>> {
        Ok(self
            .store()
            .recent_attachments(account, ContentKind::Sticker, 60)?
            .into_iter()
            // Animated Lottie stickers cannot be sent again from here.
            .filter(|attachment| attachment.mime_type == "image/webp")
            .filter_map(|attachment| {
                let source = attachment.remote_ref?;
                Some(StickerRecord {
                    id: format!("{RECENT_STICKER}{source}"),
                    description: attachment.file_name.unwrap_or_default(),
                    url: source,
                    width: attachment.width,
                    height: attachment.height,
                })
            })
            .collect())
    }

    fn telegram_sticker_tray(&self, account_id: &str) -> CoreResult<Vec<StickerPackRecord>> {
        let session = self.telegram_session(account_id)?;
        let local = crate::account_id_of(account_id)?.local().to_owned();
        let client = session.tdlib();
        let sticker = |value: &Value| -> Option<StickerRecord> {
            let file = value["sticker"]["id"].as_i64()?;
            // Sent again by the file's id on Telegram's servers.
            let remote = value["sticker"]["remote"]["id"].as_str().filter(|id| !id.is_empty())?;
            let still = value["format"]["@type"].as_str() == Some("stickerFormatWebp");
            // Animated stickers show their still picture in the tray.
            let picture = if still { Some(file) } else { value["thumbnail"]["file"]["id"].as_i64() }?;
            Some(StickerRecord {
                id: format!("{TELEGRAM_STICKER}{remote}"),
                description: value["emoji"].as_str().unwrap_or_default().to_owned(),
                url: messenfeur_telegram::file_reference(&local, picture),
                width: value["width"].as_u64().map(|width| width as u32),
                height: value["height"].as_u64().map(|height| height as u32),
            })
        };
        let mut packs = Vec::new();
        if let Ok(recent) = client.call(json!({ "@type": "getRecentStickers", "is_attached": false })) {
            let stickers: Vec<StickerRecord> = recent["stickers"].as_array().into_iter().flatten().filter_map(sticker).collect();
            if !stickers.is_empty() {
                packs.push(StickerPackRecord { id: "recent".into(), title: String::new(), icon_url: None, stickers });
            }
        }
        let sets = client
            .call(json!({ "@type": "getInstalledStickerSets", "sticker_type": { "@type": "stickerTypeRegular" } }))
            .map_err(telegram_error)?;
        for info in sets["sets"].as_array().into_iter().flatten().take(16) {
            let Some(id) = info["id"].as_str().map(str::to_owned).or_else(|| info["id"].as_i64().map(|id| id.to_string())) else { continue };
            let Ok(set) = client.call(json!({ "@type": "getStickerSet", "set_id": id })) else { continue };
            let stickers: Vec<StickerRecord> = set["stickers"].as_array().into_iter().flatten().filter_map(sticker).collect();
            if stickers.is_empty() {
                continue;
            }
            packs.push(StickerPackRecord {
                id: id.clone(),
                title: info["title"].as_str().unwrap_or_default().to_owned(),
                icon_url: stickers.first().map(|first| first.url.clone()),
                stickers,
            });
        }
        if packs.is_empty() {
            return Err(CoreError::NotFound { detail: "no stickers".into() });
        }
        Ok(packs)
    }
}
