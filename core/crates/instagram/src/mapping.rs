//! From Instagram threads and messages to the Messenfeur model.

use crate::types::{Message as IgMessage, Thread};
use messenfeur_model::{
    AccountId, Attachment, ContentKind, Conversation, EphemeralView, ConversationKey, ConversationKind, Message, MessageBody, MessageId,
    MessageState, Participant, Reaction, Sender,
};

/// Local id of a message sent from this device, derived from its offline threading id so
/// that its echo from the service is recognized.
pub fn outgoing_message_id(otid: &str) -> MessageId {
    MessageId(format!("instagram-otid:{otid}"))
}

pub fn conversation_from_thread(account: &AccountId, thread: &Thread) -> Conversation {
    Conversation {
        key: ConversationKey::new(account.clone(), thread.id.clone()),
        kind: if thread.is_group { ConversationKind::Group } else { ConversationKind::Direct },
        title: Some(thread.title.clone()).filter(|title| thread.is_group && !title.trim().is_empty()),
        participants: thread
            .participants
            .iter()
            .map(|participant| Participant {
                remote_id: participant.id.clone(),
                display_name: Some(participant.name.clone())
                    .filter(|name| !name.trim().is_empty())
                    .or_else(|| Some(participant.username.clone()).filter(|name| !name.is_empty())),
                handle: Some(format!("@{}", participant.username)).filter(|_| !participant.username.is_empty()),
                avatar_ref: Some(participant.avatar.clone()).filter(|url| !url.is_empty()),
            })
            .collect(),
        last_activity_ms: thread.last_activity_ms,
        unread_count: thread.unread_count,
        muted: thread.muted,
        pinned: thread.pinned,
        archived: false,
        request: thread.request,
    }
}

/// The account's own reactions carry its FBID, which is the account's local id.
pub fn reaction_sender(key: &ConversationKey, sender: &str) -> Sender {
    if sender == key.account.local() { Sender::Me } else { Sender::Participant(sender.to_owned()) }
}

pub fn message_from_instagram(key: &ConversationKey, message: &IgMessage) -> Message {
    let attachments: Vec<Attachment> = message
        .attachments
        .iter()
        .map(|attachment| Attachment {
            kind: match attachment.kind.as_str() {
                "image" => ContentKind::Photo,
                "video" => ContentKind::Video,
                "voice" => ContentKind::Voice,
                "gif" => ContentKind::Gif,
                "sticker" => ContentKind::Sticker,
                "share" => ContentKind::Link,
                _ => ContentKind::for_mime_type(&attachment.mime_type),
            },
            mime_type: match attachment.kind.as_str() {
                "share" => "application/x-instagram-share".into(),
                _ if attachment.mime_type.is_empty() => "application/octet-stream".into(),
                _ => attachment.mime_type.clone(),
            },
            file_name: Some(attachment.title.clone()).filter(|title| !title.is_empty()),
            size_bytes: None,
            width: Some(attachment.width).filter(|width| *width > 0),
            height: Some(attachment.height).filter(|height| *height > 0),
            duration_ms: Some(attachment.duration_ms).filter(|duration| *duration > 0),
            local_uri: None,
            remote_ref: Some(attachment.url.clone())
                .filter(|url| !url.is_empty())
                .or_else(|| Some(attachment.target_url.clone()).filter(|url| !url.is_empty())),
            // No stories in Messenfeur: a shared story stays a link, without its picture.
            preview_ref: Some(attachment.preview_url.clone())
                .filter(|url| !url.is_empty())
                .filter(|_| !(attachment.kind == "share" && crate::share::is_story_link(&attachment.target_url))),
        })
        .collect();
    let text = Some(message.text.clone()).filter(|text| !text.is_empty());
    let body = if message.kind == "admin" {
        MessageBody::Notice { text: message.text.clone() }
    } else if message.kind == "ephemeral_image" || message.kind == "ephemeral_video" {
        MessageBody::Ephemeral {
            video: message.kind == "ephemeral_video",
            view: EphemeralView::from_code(&message.view_mode),
            media: attachments.into_iter().next(),
            views: 0,
        }
    } else if !attachments.is_empty() {
        MessageBody::Media { attachments, caption: text }
    } else if let Some(text) = text {
        MessageBody::Text { text }
    } else {
        MessageBody::Unsupported {
            description: message.description.clone(),
        }
    };
    Message {
        id: if message.from_me && !message.otid.is_empty() {
            outgoing_message_id(&message.otid)
        } else {
            MessageId(format!("instagram:{}", message.id))
        },
        conversation: key.clone(),
        remote_id: Some(message.id.clone()),
        sender: if message.from_me { Sender::Me } else { Sender::Participant(message.sender.clone()) },
        sent_at_ms: message.timestamp_ms,
        body,
        state: if message.from_me { MessageState::Sent } else { MessageState::Received },
        reply_to: Some(message.reply_to.clone()).filter(|id| !id.is_empty()),
        reactions: message
            .reactions
            .iter()
            .filter(|reaction| !reaction.emoji.is_empty())
            .map(|reaction| Reaction { sender: reaction_sender(key, &reaction.sender), emoji: reaction.emoji.clone() })
            .collect(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::Event;
    use messenfeur_model::Service;

    /// Invented values in the shape the Go library publishes.
    const THREADS: &str = r#"{"type":"threads","threads":[{
        "id":"1180000000000001","title":"","is_group":false,
        "participants":[{"id":"17840000000000002","igid":"2000","username":"alice","name":"Alice"}],
        "last_activity_ms":1764400000000,"unread_count":1,"muted":false,"pinned":true,
        "messages":[
          {"id":"mid.1","otid":"7400000000000000001","sender":"17840000000000002","from_me":false,"timestamp_ms":1764400000000,"kind":"text","text":"Salut"},
          {"id":"mid.2","otid":"7400000000000000002","sender":"17840000000000001","from_me":true,"timestamp_ms":1764399000000,"kind":"sticker",
           "attachments":[{"kind":"sticker","url":"https://cdn.example/s.webp","mime_type":"image/webp","width":160,"height":160}]},
          {"id":"mid.3","sender":"17840000000000002","timestamp_ms":1764398000000,"kind":"ephemeral_image"},
          {"id":"mid.4","sender":"17840000000000002","timestamp_ms":1764397000000,"kind":"voice",
           "attachments":[{"kind":"voice","url":"https://cdn.example/v.mp4","mime_type":"audio/mp4","duration_ms":4200}]}
        ]}]}"#;

    #[test]
    fn maps_threads_and_messages() {
        let Event::Threads { threads } = serde_json::from_str(THREADS).unwrap() else { panic!("not threads") };
        let account = AccountId::new(Service::Instagram, "17840000000000001");
        let conversation = conversation_from_thread(&account, &threads[0]);
        assert_eq!(conversation.display_title(), "Alice");
        assert_eq!(conversation.participants[0].handle.as_deref(), Some("@alice"));
        assert!(conversation.pinned);

        let messages: Vec<_> = threads[0].messages.iter().map(|m| message_from_instagram(&conversation.key, m)).collect();
        assert_eq!(messages[0].body, MessageBody::Text { text: "Salut".into() });
        assert_eq!(messages[0].id.as_str(), "instagram:mid.1");
        assert_eq!(messages[1].id, outgoing_message_id("7400000000000000002"));
        assert_eq!(messages[1].sender, Sender::Me);
        assert!(matches!(&messages[1].body, MessageBody::Media { attachments, .. }
            if attachments[0].kind == ContentKind::Sticker && attachments[0].mime_type == "image/webp"));
        assert_eq!(messages[2].body, MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: None, views: 0 });
        assert!(matches!(&messages[3].body, MessageBody::Media { attachments, .. }
            if attachments[0].kind == ContentKind::Voice && attachments[0].duration_ms == Some(4200)));
    }

    #[test]
    fn ephemeral_media_keeps_its_view_mode_and_picture() {
        let key = ConversationKey::new(AccountId::new(Service::Instagram, "1"), "t");
        let raven: IgMessage = serde_json::from_str(
            r#"{"id":"mid.7","sender":"2","timestamp_ms":1,"kind":"ephemeral_video","view_mode":"replay",
                "attachments":[{"kind":"video","url":"https://cdn.example/r.mp4","preview_url":"https://cdn.example/r.jpg","mime_type":"video/mp4"}]}"#,
        )
        .unwrap();
        let MessageBody::Ephemeral { video, view, media, views } = message_from_instagram(&key, &raven).body else {
            panic!("not ephemeral")
        };
        assert!(video);
        assert_eq!(view, EphemeralView::Replay);
        assert_eq!(views, 0);
        let media = media.expect("media");
        assert_eq!(media.kind, ContentKind::Video);
        assert_eq!(media.remote_ref.as_deref(), Some("https://cdn.example/r.mp4"));
    }

    #[test]
    fn admin_texts_become_notices() {
        let key = ConversationKey::new(AccountId::new(Service::Instagram, "1"), "t");
        let admin: IgMessage = serde_json::from_str(
            r#"{"id":"mid.9","sender":"1","from_me":true,"timestamp_ms":1,"kind":"admin","text":"Vous avez créé le groupe."}"#,
        )
        .unwrap();
        assert_eq!(message_from_instagram(&key, &admin).body, MessageBody::Notice { text: "Vous avez créé le groupe.".into() });
    }

    #[test]
    fn empty_lists_written_as_null_are_read() {
        let json = r#"{"type":"threads","threads":[{"id":"1","is_group":false,"participants":null,
            "last_activity_ms":1,"unread_count":0,"muted":false,"pinned":false,"messages":null,"read_watermarks":null}]}"#;
        let Event::Threads { threads } = serde_json::from_str(json).unwrap() else { panic!("not threads") };
        assert!(threads[0].participants.is_empty() && threads[0].messages.is_empty());
    }

    #[test]
    fn unknown_events_are_tolerated() {
        let event: Event = serde_json::from_str(r#"{"type":"something_new","x":1}"#).unwrap();
        assert!(matches!(event, Event::Unknown));
        let event: Event = serde_json::from_str(r#"{"type":"connection","state":"connected"}"#).unwrap();
        assert!(matches!(event, Event::Connection { .. }));
    }
}
