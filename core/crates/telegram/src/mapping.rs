//! TDLib's objects in Messenfeur's model. Pure functions on TDLib's JSON, tested offline.

use crate::{file_reference, message_remote_id};
use base64::Engine;
use messenfeur_model::{
    AccountId, Attachment, CallOutcome, ContentKind, ConversationKey, EphemeralView, Message, MessageBody, MessageId,
    MessageState, Participant, Reaction, Sender,
};
use serde_json::Value;

/// The kinds of chats Messenfeur shows. Channels (broadcasts) and secret chats are left out.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ChatKind {
    Private { user_id: i64 },
    Group,
}

/// What a TDLib `chat` says about a conversation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ChatInfo {
    pub id: i64,
    pub kind: ChatKind,
    pub title: String,
    pub photo_file: Option<i64>,
    pub unread_count: u32,
    pub muted: bool,
    pub pinned: bool,
    /// In the archive list; `None` when the chat is in no list yet.
    pub archived: Option<bool>,
    pub last_read_outbox: i64,
    /// Position in the main or archive list; 0 when the chat is in neither.
    pub order: i64,
}

pub fn chat_kind(chat_type: &Value) -> Option<ChatKind> {
    match chat_type["@type"].as_str()? {
        "chatTypePrivate" => Some(ChatKind::Private { user_id: chat_type["user_id"].as_i64()? }),
        "chatTypeBasicGroup" => Some(ChatKind::Group),
        "chatTypeSupergroup" if chat_type["is_channel"].as_bool() != Some(true) => Some(ChatKind::Group),
        _ => None,
    }
}

/// TDLib's 64-bit fields arrive as JSON numbers or, for `int64`, as strings.
pub fn int(value: &Value) -> Option<i64> {
    value.as_i64().or_else(|| value.as_str()?.parse().ok())
}

pub fn chat_info(chat: &Value) -> Option<ChatInfo> {
    let kind = chat_kind(&chat["type"])?;
    let (mut order, mut pinned, mut archived) = (0, false, None);
    for position in chat["positions"].as_array().into_iter().flatten() {
        if let Some(position) = list_position(position) {
            if position.order > 0 {
                (order, pinned, archived) = (position.order, position.pinned, Some(position.archive));
            }
        }
    }
    Some(ChatInfo {
        id: chat["id"].as_i64()?,
        kind,
        title: chat["title"].as_str().unwrap_or_default().to_owned(),
        photo_file: chat["photo"]["small"]["id"].as_i64(),
        unread_count: chat["unread_count"].as_u64().unwrap_or_default() as u32,
        muted: chat["notification_settings"]["mute_for"].as_i64().unwrap_or_default() > 0,
        pinned,
        archived,
        last_read_outbox: chat["last_read_outbox_message_id"].as_i64().unwrap_or_default(),
        order,
    })
}

/// A `chatPosition` in the main or archive list.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ListPosition {
    pub archive: bool,
    pub order: i64,
    pub pinned: bool,
}

pub fn list_position(position: &Value) -> Option<ListPosition> {
    let archive = match position["list"]["@type"].as_str()? {
        "chatListMain" => false,
        "chatListArchive" => true,
        _ => return None,
    };
    Some(ListPosition { archive, order: int(&position["order"]).unwrap_or_default(), pinned: position["is_pinned"].as_bool() == Some(true) })
}

/// A Telegram user as a participant.
pub fn participant(user: &Value, account_local: &str) -> Option<Participant> {
    let id = user["id"].as_i64()?;
    let name = [user["first_name"].as_str(), user["last_name"].as_str()]
        .into_iter()
        .flatten()
        .filter(|part| !part.is_empty())
        .collect::<Vec<_>>()
        .join(" ");
    let username = user["usernames"]["active_usernames"].as_array().and_then(|names| names.first()).and_then(Value::as_str);
    let phone = user["phone_number"].as_str().filter(|phone| !phone.is_empty()).map(|phone| format!("+{}", phone.trim_start_matches('+')));
    Some(Participant {
        remote_id: id.to_string(),
        display_name: (!name.is_empty()).then_some(name),
        handle: username.map(|name| format!("@{name}")).or(phone),
        avatar_ref: user["profile_photo"]["small"]["id"].as_i64().map(|file| file_reference(account_local, file)),
    })
}

/// The account's own messages and the others'.
pub fn sender(message: &Value) -> Sender {
    if message["is_outgoing"].as_bool() == Some(true) {
        return Sender::Me;
    }
    let from = &message["sender_id"];
    let id = from["user_id"].as_i64().or_else(|| from["chat_id"].as_i64()).unwrap_or_default();
    Sender::Participant(id.to_string())
}

/// The local id of a message that arrived from Telegram.
pub fn message_id(account: &AccountId, chat_id: i64, message_id: i64) -> MessageId {
    MessageId(format!("telegram:{}:{}", account.local(), message_remote_id(chat_id, message_id)))
}

/// Whether TDLib is still sending this message from this device: its temporary form is not
/// stored, the core's queued copy stands for it.
pub fn is_pending(message: &Value) -> bool {
    message["sending_state"]["@type"].as_str() == Some("messageSendingStatePending")
}

/// The message in the model. `last_read_outbox` is the chat's last message the others read.
pub fn message(account: &AccountId, message: &Value, last_read_outbox: i64) -> Option<Message> {
    let chat_id = message["chat_id"].as_i64()?;
    let id = message["id"].as_i64()?;
    let body = body(&message["content"], account.local())?;
    let sender = sender(message);
    let state = match (&sender, message["sending_state"]["@type"].as_str()) {
        (Sender::Me, Some("messageSendingStateFailed")) => MessageState::Failed {
            reason: message["sending_state"]["error"]["message"].as_str().unwrap_or("Not sent").to_owned(),
        },
        (Sender::Me, Some(_)) => MessageState::Sending,
        (Sender::Me, None) if id <= last_read_outbox => MessageState::Read,
        (Sender::Me, None) => MessageState::Sent,
        _ => MessageState::Received,
    };
    let reply_to = match message["reply_to"]["@type"].as_str() {
        Some("messageReplyToMessage") => {
            let chat = message["reply_to"]["chat_id"].as_i64().filter(|chat| *chat != 0).unwrap_or(chat_id);
            message["reply_to"]["message_id"].as_i64().map(|replied| message_remote_id(chat, replied))
        }
        _ => None,
    };
    Some(Message {
        id: message_id(account, chat_id, id),
        conversation: ConversationKey::new(account.clone(), chat_id.to_string()),
        remote_id: Some(message_remote_id(chat_id, id)),
        sender,
        sent_at_ms: message["date"].as_i64().unwrap_or_default() * 1000,
        body,
        state,
        reply_to,
        reactions: reactions(&message["interaction_info"]),
    })
}

/// The reactions of a message: the account's chosen one, and the recent reactors TDLib lists.
pub fn reactions(interaction_info: &Value) -> Vec<Reaction> {
    let mut reactions = Vec::new();
    for reaction in interaction_info["reactions"]["reactions"].as_array().into_iter().flatten() {
        let Some(emoji) = reaction["type"]["emoji"].as_str() else { continue };
        if reaction["is_chosen"].as_bool() == Some(true) {
            reactions.push(Reaction { sender: Sender::Me, emoji: emoji.to_owned() });
        }
        for person in reaction["recent_sender_ids"].as_array().into_iter().flatten() {
            if let Some(id) = person["user_id"].as_i64() {
                let sender = Sender::Participant(id.to_string());
                if !reactions.iter().any(|known| known.sender == sender) {
                    reactions.push(Reaction { sender, emoji: emoji.to_owned() });
                }
            }
        }
    }
    reactions
}

fn text(formatted: &Value) -> Option<String> {
    formatted["text"].as_str().filter(|text| !text.is_empty()).map(str::to_owned)
}

fn file(
    account_local: &str,
    kind: ContentKind,
    file: &Value,
    mime_type: Option<&str>,
    default_mime: &str,
) -> Option<Attachment> {
    let id = file["id"].as_i64()?;
    let size = file["size"].as_u64().filter(|size| *size > 0).or_else(|| file["expected_size"].as_u64());
    Some(Attachment {
        kind,
        mime_type: mime_type.filter(|mime| !mime.is_empty()).unwrap_or(default_mime).to_owned(),
        file_name: None,
        size_bytes: size,
        width: None,
        height: None,
        duration_ms: None,
        local_uri: None,
        remote_ref: Some(file_reference(account_local, id)),
        preview_ref: None,
    })
}

fn sized(mut attachment: Attachment, width: &Value, height: &Value, seconds: &Value) -> Attachment {
    attachment.width = width.as_u64().map(|value| value as u32);
    attachment.height = height.as_u64().map(|value| value as u32);
    attachment.duration_ms = seconds.as_u64().map(|value| value * 1000);
    attachment
}

fn media(attachment: Option<Attachment>, caption: &Value) -> Option<MessageBody> {
    Some(MessageBody::Media { attachments: vec![attachment?], caption: text(caption) })
}

/// A message's content. `None` for what Messenfeur leaves out (stories).
pub fn body(content: &Value, account_local: &str) -> Option<MessageBody> {
    let kind = content["@type"].as_str().unwrap_or_default();
    let caption = &content["caption"];
    let body = match kind {
        "messageText" => MessageBody::Text { text: content["text"]["text"].as_str().unwrap_or_default().to_owned() },
        "messagePhoto" => {
            // The largest size TDLib lists is the photo; its smallest can stand for it.
            let sizes = content["photo"]["sizes"].as_array().cloned().unwrap_or_default();
            let largest = sizes.last().cloned().unwrap_or(Value::Null);
            let attachment = file(account_local, ContentKind::Photo, &largest["photo"], None, "image/jpeg")
                .map(|attachment| sized(attachment, &largest["width"], &largest["height"], &Value::Null));
            if content["has_spoiler"].as_bool() == Some(true) || content["is_secret"].as_bool() == Some(true) {
                MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: attachment, views: 0 }
            } else {
                media(attachment, caption)?
            }
        }
        "messageVideo" => {
            let video = &content["video"];
            let attachment = file(account_local, ContentKind::Video, &video["video"], video["mime_type"].as_str(), "video/mp4")
                .map(|attachment| sized(attachment, &video["width"], &video["height"], &video["duration"]))
                .map(|mut attachment| {
                    attachment.preview_ref = video["thumbnail"]["file"]["id"].as_i64().map(|id| file_reference(account_local, id));
                    attachment
                });
            media(attachment, caption)?
        }
        "messageAnimation" => {
            let animation = &content["animation"];
            let attachment = file(account_local, ContentKind::Gif, &animation["animation"], animation["mime_type"].as_str(), "video/mp4")
                .map(|attachment| sized(attachment, &animation["width"], &animation["height"], &animation["duration"]));
            media(attachment, caption)?
        }
        "messageVoiceNote" => {
            let voice = &content["voice_note"];
            let attachment = file(account_local, ContentKind::Voice, &voice["voice"], voice["mime_type"].as_str(), "audio/ogg")
                .map(|attachment| sized(attachment, &Value::Null, &Value::Null, &voice["duration"]));
            media(attachment, caption)?
        }
        "messageVideoNote" => {
            let note = &content["video_note"];
            let attachment = file(account_local, ContentKind::Video, &note["video"], None, "video/mp4")
                .map(|attachment| sized(attachment, &note["length"], &note["length"], &note["duration"]));
            media(attachment, &Value::Null)?
        }
        "messageAudio" => {
            let audio = &content["audio"];
            let attachment = file(account_local, ContentKind::Audio, &audio["audio"], audio["mime_type"].as_str(), "audio/mpeg")
                .map(|mut attachment| {
                    attachment.file_name = audio["file_name"].as_str().filter(|name| !name.is_empty()).map(str::to_owned);
                    sized(attachment, &Value::Null, &Value::Null, &audio["duration"])
                });
            media(attachment, caption)?
        }
        "messageDocument" => {
            let document = &content["document"];
            let mime = document["mime_type"].as_str().unwrap_or("application/octet-stream");
            let attachment = file(account_local, ContentKind::File, &document["document"], Some(mime), "application/octet-stream")
                .map(|mut attachment| {
                    attachment.file_name = document["file_name"].as_str().filter(|name| !name.is_empty()).map(str::to_owned);
                    attachment
                });
            media(attachment, caption)?
        }
        "messageSticker" => {
            let sticker = &content["sticker"];
            let mime = match sticker["format"]["@type"].as_str() {
                Some("stickerFormatWebm") => "video/webm",
                Some("stickerFormatTgs") => "application/x-tgsticker",
                _ => "image/webp",
            };
            let attachment = file(account_local, ContentKind::Sticker, &sticker["sticker"], Some(mime), mime)
                .map(|attachment| sized(attachment, &sticker["width"], &sticker["height"], &Value::Null));
            media(attachment, &Value::Null)?
        }
        "messagePoll" => {
            let poll = &content["poll"];
            MessageBody::Poll {
                question: poll["question"]["text"].as_str().or_else(|| poll["question"].as_str()).unwrap_or_default().to_owned(),
                options: poll["options"]
                    .as_array()
                    .into_iter()
                    .flatten()
                    .map(|option| option["text"]["text"].as_str().or_else(|| option["text"].as_str()).unwrap_or_default().to_owned())
                    .collect(),
                multiple: poll["type"]["allow_multiple_answers"].as_bool() == Some(true),
                ended: poll["is_closed"].as_bool() == Some(true),
            }
        }
        "messageCall" => MessageBody::Call {
            video: content["is_video"].as_bool() == Some(true),
            outcome: match content["discard_reason"]["@type"].as_str() {
                Some("callDiscardReasonMissed") => CallOutcome::Missed,
                Some("callDiscardReasonDeclined") => CallOutcome::Declined,
                _ if content["duration"].as_i64().unwrap_or_default() > 0 => CallOutcome::Answered,
                _ => CallOutcome::Missed,
            },
        },
        "messageStory" => return None,
        "messageContact" => {
            let contact = &content["contact"];
            let name = [contact["first_name"].as_str(), contact["last_name"].as_str()].into_iter().flatten().collect::<Vec<_>>().join(" ");
            MessageBody::Unsupported { description: format!("{} {}", name.trim(), contact["phone_number"].as_str().unwrap_or_default()).trim().to_owned() }
        }
        "messageLocation" | "messageVenue" => {
            let location = if kind == "messageVenue" { &content["venue"]["location"] } else { &content["location"] };
            match (location["latitude"].as_f64(), location["longitude"].as_f64()) {
                (Some(latitude), Some(longitude)) => MessageBody::Text { text: format!("https://maps.google.com/?q={latitude},{longitude}") },
                _ => MessageBody::Unsupported { description: String::new() },
            }
        }
        _ => MessageBody::Unsupported { description: String::new() },
    };
    Some(body)
}

/// Waveform of a voice message, as Telegram packs it (5-bit values), in levels 0–255.
pub fn waveform(voice_note: &Value) -> Option<Vec<u8>> {
    let packed = base64::engine::general_purpose::STANDARD.decode(voice_note["waveform"].as_str()?).ok()?;
    let count = packed.len() * 8 / 5;
    let levels = (0..count)
        .map(|index| {
            let bit = index * 5;
            let byte = bit / 8;
            let word = packed[byte] as u16 | (*packed.get(byte + 1).unwrap_or(&0) as u16) << 8;
            let value = (word >> (bit % 8)) & 0x1f;
            (value * 255 / 31) as u8
        })
        .collect::<Vec<_>>();
    (!levels.is_empty()).then_some(levels)
}

#[cfg(test)]
mod tests {
    use super::*;
    use messenfeur_model::Service;
    use serde_json::json;

    fn account() -> AccountId {
        AccountId::new(Service::Telegram, "1001")
    }

    #[test]
    fn keeps_private_chats_and_groups_but_not_channels() {
        assert_eq!(chat_kind(&json!({ "@type": "chatTypePrivate", "user_id": 42 })), Some(ChatKind::Private { user_id: 42 }));
        assert_eq!(chat_kind(&json!({ "@type": "chatTypeBasicGroup", "basic_group_id": 7 })), Some(ChatKind::Group));
        assert_eq!(chat_kind(&json!({ "@type": "chatTypeSupergroup", "supergroup_id": 7, "is_channel": false })), Some(ChatKind::Group));
        assert_eq!(chat_kind(&json!({ "@type": "chatTypeSupergroup", "supergroup_id": 7, "is_channel": true })), None);
        assert_eq!(chat_kind(&json!({ "@type": "chatTypeSecret", "secret_chat_id": 1, "user_id": 2 })), None);
    }

    #[test]
    fn reads_a_chat_with_its_list_position() {
        let chat = json!({
            "@type": "chat", "id": 42, "type": { "@type": "chatTypePrivate", "user_id": 42 },
            "title": "Ada Example", "photo": { "small": { "id": 9 } },
            "positions": [{ "@type": "chatPosition", "list": { "@type": "chatListArchive" }, "order": "9000", "is_pinned": true }],
            "unread_count": 3, "last_read_outbox_message_id": 2048,
            "notification_settings": { "mute_for": 3600 }
        });
        let info = chat_info(&chat).unwrap();
        assert_eq!(info.title, "Ada Example");
        assert_eq!((info.archived, info.pinned, info.order), (Some(true), true, 9000));
        assert_eq!((info.unread_count, info.muted, info.photo_file, info.last_read_outbox), (3, true, Some(9), 2048));
    }

    #[test]
    fn names_people_by_name_then_username_then_phone() {
        let user = json!({
            "@type": "user", "id": 42, "first_name": "Ada", "last_name": "Example",
            "usernames": { "active_usernames": ["ada_ex"] }, "phone_number": "33600000000",
            "profile_photo": { "small": { "id": 5 } }
        });
        let person = participant(&user, "1001").unwrap();
        assert_eq!(person.display_name.as_deref(), Some("Ada Example"));
        assert_eq!(person.handle.as_deref(), Some("@ada_ex"));
        assert_eq!(person.avatar_ref.as_deref(), Some("telegram-file:1001:5"));
        let anonymous = participant(&json!({ "id": 43, "first_name": "", "phone_number": "33600000001" }), "1001").unwrap();
        assert_eq!((anonymous.display_name, anonymous.handle.as_deref()), (None, Some("+33600000001")));
    }

    #[test]
    fn maps_a_received_text_with_a_reply_and_reactions() {
        let message = json!({
            "@type": "message", "id": 3072, "chat_id": 42, "date": 1764547200, "is_outgoing": false,
            "sender_id": { "@type": "messageSenderUser", "user_id": 42 },
            "reply_to": { "@type": "messageReplyToMessage", "chat_id": 42, "message_id": 2048 },
            "content": { "@type": "messageText", "text": { "@type": "formattedText", "text": "TG-VECTOR-1", "entities": [] } },
            "interaction_info": { "reactions": { "reactions": [
                { "type": { "@type": "reactionTypeEmoji", "emoji": "👍" }, "total_count": 2, "is_chosen": true,
                  "recent_sender_ids": [{ "@type": "messageSenderUser", "user_id": 42 }] }
            ] } }
        });
        let mapped = super::message(&account(), &message, 0).unwrap();
        assert_eq!(mapped.id.0, "telegram:1001:42:3072");
        assert_eq!(mapped.remote_id.as_deref(), Some("42:3072"));
        assert_eq!(mapped.sender, Sender::Participant("42".into()));
        assert_eq!(mapped.sent_at_ms, 1_764_547_200_000);
        assert_eq!(mapped.reply_to.as_deref(), Some("42:2048"));
        assert_eq!(mapped.body, MessageBody::Text { text: "TG-VECTOR-1".into() });
        assert_eq!(mapped.state, MessageState::Received);
        assert_eq!(mapped.reactions.len(), 2);
        assert_eq!(mapped.reactions[0], Reaction { sender: Sender::Me, emoji: "👍".into() });
    }

    #[test]
    fn outgoing_messages_are_read_up_to_the_chat_marker() {
        let sent = |id: i64| json!({
            "id": id, "chat_id": 42, "date": 1, "is_outgoing": true,
            "sender_id": { "@type": "messageSenderUser", "user_id": 1001 },
            "content": { "@type": "messageText", "text": { "text": "TG-VECTOR-2" } }
        });
        assert_eq!(super::message(&account(), &sent(10), 10).unwrap().state, MessageState::Read);
        assert_eq!(super::message(&account(), &sent(11), 10).unwrap().state, MessageState::Sent);
        let mut failed = sent(12);
        failed["sending_state"] = json!({ "@type": "messageSendingStateFailed", "error": { "code": 400, "message": "CHAT_WRITE_FORBIDDEN" } });
        assert!(matches!(super::message(&account(), &failed, 0).unwrap().state, MessageState::Failed { .. }));
        let mut pending = sent(13);
        pending["sending_state"] = json!({ "@type": "messageSendingStatePending" });
        assert!(is_pending(&pending));
    }

    #[test]
    fn maps_media_to_file_references() {
        let photo = json!({ "@type": "messagePhoto", "caption": { "text": "TG-CAPTION" }, "photo": { "sizes": [
            { "type": "s", "width": 90, "height": 60, "photo": { "id": 1, "size": 900 } },
            { "type": "y", "width": 1280, "height": 853, "photo": { "id": 2, "size": 120000 } }
        ] } });
        let MessageBody::Media { attachments, caption } = body(&photo, "1001").unwrap() else { panic!("not media") };
        assert_eq!(caption.as_deref(), Some("TG-CAPTION"));
        assert_eq!(attachments[0].remote_ref.as_deref(), Some("telegram-file:1001:2"));
        assert_eq!((attachments[0].width, attachments[0].height, attachments[0].kind), (Some(1280), Some(853), ContentKind::Photo));

        let voice = json!({ "@type": "messageVoiceNote", "voice_note": { "duration": 4, "mime_type": "audio/ogg", "voice": { "id": 3, "size": 4000 } } });
        let MessageBody::Media { attachments, .. } = body(&voice, "1001").unwrap() else { panic!("not media") };
        assert_eq!((attachments[0].kind, attachments[0].duration_ms), (ContentKind::Voice, Some(4000)));

        let document = json!({ "@type": "messageDocument", "document": { "file_name": "notes.pdf", "mime_type": "application/pdf", "document": { "id": 4, "size": 10 } } });
        let MessageBody::Media { attachments, .. } = body(&document, "1001").unwrap() else { panic!("not media") };
        assert_eq!((attachments[0].file_name.as_deref(), attachments[0].mime_type.as_str()), (Some("notes.pdf"), "application/pdf"));
    }

    #[test]
    fn maps_polls_calls_and_leaves_stories_out() {
        let poll = json!({ "@type": "messagePoll", "poll": {
            "question": { "text": "Lunch?" }, "is_closed": false,
            "options": [{ "text": { "text": "Yes" } }, { "text": { "text": "No" } }],
            "type": { "@type": "pollTypeRegular", "allow_multiple_answers": true }
        } });
        assert_eq!(
            body(&poll, "1001"),
            Some(MessageBody::Poll { question: "Lunch?".into(), options: vec!["Yes".into(), "No".into()], multiple: true, ended: false })
        );
        let call = json!({ "@type": "messageCall", "is_video": true, "duration": 0, "discard_reason": { "@type": "callDiscardReasonMissed" } });
        assert_eq!(body(&call, "1001"), Some(MessageBody::Call { video: true, outcome: CallOutcome::Missed }));
        assert_eq!(body(&json!({ "@type": "messageStory", "story_id": 1 }), "1001"), None);
        assert_eq!(body(&json!({ "@type": "messageChatAddMembers" }), "1001"), Some(MessageBody::Unsupported { description: String::new() }));
    }

    #[test]
    fn unpacks_voice_waveforms() {
        // Five-bit samples 31, 0, 31, 0 … packed little-endian.
        let packed = base64::engine::general_purpose::STANDARD.encode([0x1f, 0x7c, 0xf0, 0x01, 0x00]);
        let levels = waveform(&json!({ "waveform": packed })).unwrap();
        assert_eq!(&levels[..4], &[255, 0, 255, 0]);
    }
}
