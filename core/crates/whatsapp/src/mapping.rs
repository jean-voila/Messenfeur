//! WhatsApp's messages in Messenfeur's model. Pure functions, tested offline.

use crate::types::{Attachment as WaAttachment, Chat, MediaRef, Person, WaMessage};
use crate::{MEDIA_PREFIX, THUMBNAIL_PREFIX};
use base64::Engine;
use messenfeur_model::{
    AccountId, Attachment, CallOutcome, ContentKind, Conversation, ConversationKey, ConversationKind, EphemeralView,
    EventKind, Message, MessageBody, MessageId, MessageState, Participant, Sender,
};
use sha2::{Digest, Sha256};

const URL_SAFE: base64::engine::GeneralPurpose = base64::engine::general_purpose::URL_SAFE_NO_PAD;

/// The local id of a WhatsApp message. WhatsApp's ids are unique per sender; two accounts on
/// one device may share a group, hence the account.
pub fn message_id(account: &AccountId, id: &str) -> MessageId {
    MessageId(format!("whatsapp:{}:{id}", account.local()))
}

/// An id for a message the account sends, in the form WhatsApp's own clients use.
pub fn new_message_id() -> String {
    let random = uuid::Uuid::new_v4();
    format!("3EB0{}", hex::encode_upper(&random.as_bytes()[..9]))
}

/// `whatsapp-media:<account>:<reference>`: what the core needs to download and decrypt it.
pub fn media_reference(account_local: &str, reference: &MediaRef) -> String {
    let json = serde_json::to_vec(reference).unwrap_or_default();
    format!("{MEDIA_PREFIX}{account_local}:{}", URL_SAFE.encode(json))
}

/// The account and download details of a `whatsapp-media:` reference.
pub fn parse_media_reference(reference: &str) -> Option<(String, MediaRef)> {
    let rest = reference.strip_prefix(MEDIA_PREFIX)?;
    let (account, encoded) = rest.rsplit_once(':')?;
    let reference = serde_json::from_slice(&URL_SAFE.decode(encoded).ok()?).ok()?;
    Some((account.to_owned(), reference))
}

pub fn thumbnail_reference(bytes: &[u8]) -> String {
    format!("{THUMBNAIL_PREFIX}{}", URL_SAFE.encode(bytes))
}

pub fn parse_thumbnail_reference(reference: &str) -> Option<Vec<u8>> {
    URL_SAFE.decode(reference.strip_prefix(THUMBNAIL_PREFIX)?).ok()
}

pub fn participant(person: &Person) -> Participant {
    Participant {
        remote_id: person.id.clone(),
        display_name: Some(person.name.trim().to_owned()).filter(|name| !name.is_empty()),
        handle: Some(person.handle.clone()).filter(|handle| !handle.is_empty()),
        avatar_ref: None,
    }
}

/// The conversation a chat stands for, keeping what Messenfeur already knows (`stored`).
pub fn conversation(account: &AccountId, chat: &Chat, stored: Option<&Conversation>) -> Conversation {
    let key = ConversationKey::new(account.clone(), chat.id.clone());
    let mut participants: Vec<Participant> = if chat.participants.is_empty() {
        stored.map(|stored| stored.participants.clone()).unwrap_or_default()
    } else {
        chat.participants
            .iter()
            .filter(|person| !(person.me && chat.group))
            .map(|person| {
                let mut participant = participant(person);
                // Keep a name or picture learned before.
                if let Some(known) = stored.and_then(|stored| stored.participants.iter().find(|known| known.remote_id == person.id)) {
                    participant.avatar_ref = known.avatar_ref.clone();
                    if participant.display_name.is_none() {
                        participant.display_name = known.display_name.clone();
                    }
                }
                participant
            })
            .collect()
    };
    if !chat.group && participants.is_empty() {
        participants.push(Participant { remote_id: chat.id.clone(), display_name: None, handle: None, avatar_ref: None });
    }
    participants.dedup_by(|a, b| a.remote_id == b.remote_id);
    Conversation {
        key,
        kind: if chat.group { ConversationKind::Group } else { ConversationKind::Direct },
        title: if chat.group {
            Some(chat.title.clone()).filter(|title| !title.is_empty()).or_else(|| stored.and_then(|stored| stored.title.clone()))
        } else {
            None
        },
        participants,
        last_activity_ms: stored.map(|stored| stored.last_activity_ms).unwrap_or_default().max(chat.last_ms),
        unread_count: chat.unread.unwrap_or_else(|| stored.map(|stored| stored.unread_count).unwrap_or_default()),
        muted: chat.muted.unwrap_or_else(|| stored.is_some_and(|stored| stored.muted)),
        pinned: chat.pinned.unwrap_or_else(|| stored.is_some_and(|stored| stored.pinned)),
        archived: chat.archived.unwrap_or_else(|| stored.is_some_and(|stored| stored.archived)),
        request: stored.is_some_and(|stored| stored.request),
    }
}

fn content_kind(kind: &str) -> ContentKind {
    match kind {
        "photo" => ContentKind::Photo,
        "video" => ContentKind::Video,
        "voice" => ContentKind::Voice,
        "audio" => ContentKind::Audio,
        "gif" => ContentKind::Gif,
        "sticker" => ContentKind::Sticker,
        _ => ContentKind::File,
    }
}

pub fn attachment(account_local: &str, attachment: &WaAttachment) -> Attachment {
    Attachment {
        kind: content_kind(&attachment.kind),
        mime_type: if attachment.mime.is_empty() { "application/octet-stream".into() } else { attachment.mime.clone() },
        file_name: Some(attachment.file_name.clone()).filter(|name| !name.is_empty()),
        size_bytes: Some(attachment.size).filter(|size| *size > 0),
        width: Some(attachment.width).filter(|width| *width > 0),
        height: Some(attachment.height).filter(|height| *height > 0),
        duration_ms: Some(attachment.duration_ms).filter(|duration| *duration > 0),
        local_uri: None,
        remote_ref: attachment.r#ref.as_ref().map(|reference| media_reference(account_local, reference)),
        preview_ref: attachment.thumbnail.as_deref().filter(|bytes| !bytes.is_empty()).map(thumbnail_reference),
    }
}

fn event_kind(kind: &str) -> EventKind {
    EventKind::from_code(kind)
}

/// What a message shows. `None` for reactions, edits, deletions and votes, which change
/// other messages.
pub fn body(account_local: &str, message: &WaMessage, names: &dyn Fn(&str) -> String) -> Option<MessageBody> {
    let text = Some(message.text.clone()).filter(|text| !text.trim().is_empty());
    Some(match message.kind.as_str() {
        "text" => MessageBody::Text { text: text? },
        "media" => {
            let attachments: Vec<Attachment> = message.attachments.iter().map(|item| attachment(account_local, item)).collect();
            if message.view_once {
                let media = attachments.into_iter().next();
                let video = media.as_ref().is_some_and(|media| media.kind == ContentKind::Video);
                MessageBody::Ephemeral { video, view: EphemeralView::Once, media, views: 0 }
            } else {
                MessageBody::Media { attachments, caption: text }
            }
        }
        "poll" => {
            let poll = message.poll.as_ref()?;
            MessageBody::Poll { question: poll.question.clone(), options: poll.options.clone(), multiple: poll.multiple, ended: false }
        }
        "call" => MessageBody::Call { video: message.video, outcome: CallOutcome::Missed },
        "event" => {
            let event = message.event.as_ref()?;
            MessageBody::Event {
                kind: event_kind(&event.kind),
                actor: Some(message.sender_name.clone()).filter(|name| !name.is_empty() && !message.from_me),
                people: event.people.iter().map(|id| names(id)).collect(),
                value: Some(event.value.clone()).filter(|value| !value.is_empty()),
            }
        }
        "unsupported" => MessageBody::Unsupported { description: String::new() },
        _ => return None,
    })
}

/// The message in the model, or `None` for what only changes others.
pub fn message(account: &AccountId, message: &WaMessage, names: &dyn Fn(&str) -> String) -> Option<Message> {
    let body = body(account.local(), message, names)?;
    let sender = if message.from_me { Sender::Me } else { Sender::Participant(message.sender.clone()) };
    let state = match (message.from_me, message.state.as_str()) {
        (false, _) => MessageState::Received,
        (true, "read") => MessageState::Read,
        (true, "delivered") => MessageState::Delivered,
        (true, _) => MessageState::Sent,
    };
    Some(Message {
        id: message_id(account, &message.id),
        conversation: ConversationKey::new(account.clone(), message.chat.clone()),
        remote_id: Some(message.id.clone()),
        sender,
        sent_at_ms: message.timestamp_ms,
        body,
        state,
        reply_to: Some(message.reply_to.clone()).filter(|id| !id.is_empty()),
        reactions: Vec::new(),
    })
}

/// WhatsApp names a vote's choices by the SHA-256 of their text: their positions in the poll.
pub fn vote_indices(options: &[String], hashes: &[String]) -> Vec<u32> {
    options
        .iter()
        .enumerate()
        .filter(|(_, option)| {
            let digest = hex::encode(Sha256::digest(option.as_bytes()));
            hashes.iter().any(|hash| hash.eq_ignore_ascii_case(&digest))
        })
        .map(|(index, _)| index as u32)
        .collect()
}

/// Waveforms come as 64 levels of 0–100; the apps draw 0–255.
pub fn waveform(levels: &[u8]) -> Vec<u8> {
    levels.iter().map(|level| ((*level as u32).min(100) * 255 / 100) as u8).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use messenfeur_model::Service;

    fn account() -> AccountId {
        AccountId::new(Service::WhatsApp, "33600000000@s.whatsapp.net")
    }

    fn names(id: &str) -> String {
        if id == "33600000002@s.whatsapp.net" { "Ben".into() } else { id.into() }
    }

    fn incoming(kind: &str) -> WaMessage {
        WaMessage {
            id: "3EB0VECTOR1".into(),
            chat: "33600000001@s.whatsapp.net".into(),
            sender: "33600000001@s.whatsapp.net".into(),
            sender_name: "Ada".into(),
            timestamp_ms: 1_764_547_200_000,
            kind: kind.into(),
            ..Default::default()
        }
    }

    #[test]
    fn maps_texts_with_replies() {
        let mut text = incoming("text");
        text.text = "WA-VECTOR-1".into();
        text.reply_to = "3EB0QUOTED".into();
        let mapped = message(&account(), &text, &names).unwrap();
        assert_eq!(mapped.id.0, "whatsapp:33600000000@s.whatsapp.net:3EB0VECTOR1");
        assert_eq!(mapped.remote_id.as_deref(), Some("3EB0VECTOR1"));
        assert_eq!(mapped.sender, Sender::Participant("33600000001@s.whatsapp.net".into()));
        assert_eq!(mapped.reply_to.as_deref(), Some("3EB0QUOTED"));
        assert_eq!(mapped.body, MessageBody::Text { text: "WA-VECTOR-1".into() });
        assert_eq!(mapped.state, MessageState::Received);
        // Reactions, edits and deletions change other messages.
        assert!(message(&account(), &incoming("reaction"), &names).is_none());
        assert!(message(&account(), &incoming("revoke"), &names).is_none());
    }

    #[test]
    fn media_references_round_trip() {
        let reference = MediaRef { direct_path: "/v/t62/x".into(), media_key: vec![1, 2, 3], enc_sha256: vec![4], sha256: vec![5], length: 10, kind: "WhatsApp Image Keys".into() };
        let text = media_reference("33600000000@s.whatsapp.net", &reference);
        assert!(text.starts_with("whatsapp-media:33600000000@s.whatsapp.net:"));
        assert_eq!(parse_media_reference(&text), Some(("33600000000@s.whatsapp.net".into(), reference.clone())));
        let mut voice = incoming("media");
        voice.attachments = vec![WaAttachment { kind: "voice".into(), mime: "audio/ogg; codecs=opus".into(), duration_ms: 4000, r#ref: Some(reference), ..Default::default() }];
        let MessageBody::Media { attachments, .. } = message(&account(), &voice, &names).unwrap().body else { panic!() };
        assert_eq!((attachments[0].kind, attachments[0].duration_ms), (ContentKind::Voice, Some(4000)));
        assert_eq!(parse_thumbnail_reference(&thumbnail_reference(&[9, 9])), Some(vec![9, 9]));
    }

    #[test]
    fn view_once_media_is_ephemeral() {
        let mut photo = incoming("media");
        photo.view_once = true;
        photo.attachments = vec![WaAttachment { kind: "photo".into(), mime: "image/jpeg".into(), ..Default::default() }];
        assert!(matches!(message(&account(), &photo, &names).unwrap().body, MessageBody::Ephemeral { video: false, view: EphemeralView::Once, .. }));
    }

    #[test]
    fn maps_events_with_names() {
        let mut added = incoming("event");
        added.chat = "120363000000000000@g.us".into();
        added.event = Some(crate::types::Event { kind: "members_added".into(), people: vec!["33600000002@s.whatsapp.net".into()], value: String::new() });
        assert_eq!(
            message(&account(), &added, &names).unwrap().body,
            MessageBody::Event { kind: EventKind::MembersAdded, actor: Some("Ada".into()), people: vec!["Ben".into()], value: None }
        );
    }

    #[test]
    fn keeps_known_names_and_flags() {
        let chat = Chat { id: "33600000001@s.whatsapp.net".into(), participants: vec![Person { id: "33600000001@s.whatsapp.net".into(), handle: "+33600000001".into(), ..Default::default() }], ..Default::default() };
        let mut stored = conversation(&account(), &chat, None);
        stored.participants[0].display_name = Some("Ada".into());
        stored.pinned = true;
        let refreshed = conversation(&account(), &chat, Some(&stored));
        assert_eq!(refreshed.participants[0].display_name.as_deref(), Some("Ada"));
        assert!(refreshed.pinned);
        assert_eq!(refreshed.kind, ConversationKind::Direct);
    }

    #[test]
    fn reads_votes_by_option_hashes() {
        let options = vec!["Yes".to_owned(), "No".to_owned()];
        let yes = hex::encode(Sha256::digest(b"Yes"));
        assert_eq!(vote_indices(&options, &[yes]), vec![0]);
        assert!(vote_indices(&options, &[]).is_empty());
        assert_eq!(waveform(&[0, 50, 100, 200]), vec![0, 127, 255, 255]);
    }

    #[test]
    fn new_ids_look_like_whatsapp_ids() {
        let id = new_message_id();
        assert!(id.starts_with("3EB0") && id.len() == 22, "{id}");
    }
}
