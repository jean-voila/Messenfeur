//! The message history a primary device sends to a newly linked one ("link and sync").
//!
//! When the person chooses to transfer their history while linking, Signal on their phone
//! uploads an encrypted archive in the backup format and tells the server where it is. The
//! archive is decrypted with the one-time key that came with the link (the ephemeral backup
//! key) and read frame by frame: people and groups first, then conversations, then messages.
//! Attachments stay where they are on Signal's CDN; they are fetched when shown, as received
//! ones are.

use crate::ids::{MessageKey, attachment_ref, group_id_of, thread_remote_id};
use crate::mapping::{Local, Update};
use crate::{ConversationInfo, Person, SignalError};
use libsignal_message_backup::frame::FramesReader;
use libsignal_message_backup::frame::CursorFactory;
use libsignal_message_backup::key::MessageBackupKey;
use libsignal_message_backup::parse::VarintDelimitedReader;
use libsignal_message_backup::proto::backup as proto;
use messenfeur_model::{
    Attachment, ContentKind, ConversationKey, Message, MessageBody, MessageId, MessageState, Sender,
};
use presage::libsignal_service::libsignal_account_keys::BackupKey;
use presage::libsignal_service::prelude::Uuid;
use presage::libsignal_service::proto::{AttachmentPointer, attachment_pointer};
use presage::libsignal_service::protocol::Aci;
use protobuf::Message as _;
use std::collections::HashMap;

/// What the archive holds, in the model's terms.
#[derive(Debug, Default)]
pub struct History {
    pub conversations: Vec<ConversationInfo>,
    pub updates: Vec<Update>,
    pub messages: u32,
}

/// Reads the frames of an archive in order.
#[derive(Default)]
pub(crate) struct Reader {
    recipients: HashMap<u64, Recipient>,
    chats: HashMap<u64, u64>,
    pub(crate) history: History,
}

impl Reader {
    pub(crate) fn frame(&mut self, local: &Local, frame: proto::Frame) {
        match frame.item {
            Some(proto::frame::Item::Recipient(recipient)) => {
                let id = recipient.id;
                self.recipients.insert(id, recipient_of(recipient));
            }
            Some(proto::frame::Item::Chat(chat)) => {
                self.chats.insert(chat.id, chat.recipientId);
                if let Some(info) = self.recipients.get(&chat.recipientId).and_then(|recipient| info_of(recipient, &chat)) {
                    self.history.conversations.push(info);
                }
            }
            Some(proto::frame::Item::ChatItem(item)) => {
                let conversation = self.chats.get(&item.chatId).and_then(|recipient| self.recipients.get(recipient)).and_then(|recipient| match recipient {
                    Recipient::Me => Some(local.aci.clone()),
                    Recipient::Person(person) => Some(person.aci.clone()),
                    Recipient::Group { remote_id, .. } => Some(remote_id.clone()),
                    Recipient::Other => None,
                });
                let Some(conversation) = conversation else { return };
                let key = ConversationKey::new(local.account.clone(), conversation);
                if let Some(updates) = updates_of(local, &key, &self.recipients, &item) {
                    self.history.messages += 1;
                    self.history.updates.extend(updates);
                }
            }
            _ => {}
        }
    }
}

enum Recipient {
    Me,
    Person(Person),
    Group { remote_id: String, title: Option<String> },
    Other,
}

/// Decrypts and reads an archive.
pub async fn read_archive(bytes: &[u8], ephemeral_key: [u8; 32], local: &Local) -> Result<History, SignalError> {
    let aci = Aci::from(Uuid::parse_str(&local.aci).map_err(|_| SignalError::Other("account".into()))?);
    let backup_key: BackupKey = BackupKey(ephemeral_key);
    let backup_id = backup_key.derive_backup_id(&aci);
    let key = MessageBackupKey::derive(&backup_key, &backup_id, None);
    let factory = CursorFactory::new(bytes);
    let reader = FramesReader::new(&key, factory)
        .await
        .map_err(|error| SignalError::Other(format!("history archive: {error}")))?;
    let mut frames = VarintDelimitedReader::new(reader);
    // The first frame describes the archive.
    frames.read_next().await.map_err(|error| SignalError::Other(format!("history archive: {error}")))?;

    let mut reader = Reader::default();
    while let Some(frame) = frames.read_next().await.map_err(|error| SignalError::Other(format!("history archive: {error}")))? {
        if let Ok(frame) = proto::Frame::parse_from_bytes(&frame) {
            reader.frame(local, frame);
        }
    }
    Ok(reader.history)
}

fn uuid_text(bytes: &[u8]) -> Option<String> {
    Uuid::from_slice(bytes).ok().map(|uuid| uuid.to_string())
}

fn join_name(given: &str, family: &str) -> Option<String> {
    let name = format!("{} {}", given.trim(), family.trim()).trim().to_owned();
    (!name.is_empty()).then_some(name)
}

fn recipient_of(recipient: proto::Recipient) -> Recipient {
    match recipient.destination {
        Some(proto::recipient::Destination::Self_(_)) => Recipient::Me,
        Some(proto::recipient::Destination::Contact(contact)) => {
            let Some(aci) = contact.aci.as_deref().and_then(uuid_text) else { return Recipient::Other };
            let nickname = contact.nickname.as_ref().and_then(|name| join_name(&name.given, &name.family));
            let system = join_name(&contact.systemGivenName, &contact.systemFamilyName);
            let profile = join_name(
                contact.profileGivenName.as_deref().unwrap_or_default(),
                contact.profileFamilyName.as_deref().unwrap_or_default(),
            );
            Recipient::Person(Person {
                aci,
                name: nickname.or(system).or(profile),
                phone_number: contact.e164.map(|number| format!("+{number}")),
                avatar_ref: None,
            })
        }
        Some(proto::recipient::Destination::Group(group)) => {
            let Some(id) = group_id_of(&group.masterKey) else { return Recipient::Other };
            let snapshot = group.snapshot.as_ref();
            let title = snapshot
                .and_then(|snapshot| snapshot.title.as_ref())
                .and_then(|title| match &title.content {
                    Some(proto::group::group_attribute_blob::Content::Title(title)) => Some(title.clone()),
                    _ => None,
                })
                .filter(|title| !title.trim().is_empty());
            Recipient::Group { remote_id: thread_remote_id(Some(&id), ""), title }
        }
        _ => Recipient::Other,
    }
}

fn info_of(recipient: &Recipient, chat: &proto::Chat) -> Option<ConversationInfo> {
    let expire_secs = chat.expirationTimerMs.map(|ms| (ms / 1000) as u32).unwrap_or_default();
    match recipient {
        Recipient::Person(person) => Some(ConversationInfo {
            remote_id: person.aci.clone(),
            group: false,
            title: None,
            participants: vec![person.clone()],
            expire_secs,
            known: true,
        }),
        Recipient::Group { remote_id, title, .. } => Some(ConversationInfo {
            remote_id: remote_id.clone(),
            group: true,
            title: title.clone(),
            participants: Vec::new(),
            expire_secs,
            known: true,
        }),
        Recipient::Me | Recipient::Other => None,
    }
}

fn sender_of(local: &Local, recipients: &HashMap<u64, Recipient>, id: u64) -> Option<(Sender, String)> {
    match recipients.get(&id)? {
        Recipient::Me => Some((Sender::Me, local.aci.clone())),
        Recipient::Person(person) => Some((Sender::Participant(person.aci.clone()), person.aci.clone())),
        _ => None,
    }
}

/// An attachment of the archive. It can be fetched when the primary device left it on the
/// transit CDN with its digest; otherwise it is shown without its bytes.
fn attachment_of(pointer: &proto::FilePointer, flag: Option<proto::message_attachment::Flag>) -> Attachment {
    let mime_type = pointer.contentType.clone().unwrap_or_else(|| "application/octet-stream".into());
    let kind = match flag {
        Some(proto::message_attachment::Flag::VOICE_MESSAGE) => ContentKind::Voice,
        Some(proto::message_attachment::Flag::GIF) => ContentKind::Gif,
        _ => ContentKind::for_mime_type(&mime_type),
    };
    let remote_ref = pointer.locatorInfo.as_ref().and_then(|locator| {
        let digest = match &locator.integrityCheck {
            Some(proto::file_pointer::locator_info::IntegrityCheck::EncryptedDigest(digest)) => digest.clone(),
            _ => return None,
        };
        let key = locator.transitCdnKey.clone()?;
        let flags = match kind {
            ContentKind::Voice => Some(attachment_pointer::Flags::VoiceMessage as u32),
            ContentKind::Gif => Some(attachment_pointer::Flags::Gif as u32),
            _ => None,
        };
        Some(attachment_ref(&AttachmentPointer {
            attachment_identifier: Some(attachment_pointer::AttachmentIdentifier::CdnKey(key)),
            cdn_number: locator.transitCdnNumber,
            key: Some(locator.key.clone()),
            digest: Some(digest),
            size: Some(locator.size),
            content_type: Some(mime_type.clone()),
            file_name: pointer.fileName.clone(),
            width: pointer.width,
            height: pointer.height,
            flags,
            ..Default::default()
        }))
    });
    Attachment {
        kind,
        mime_type,
        file_name: pointer.fileName.clone().filter(|name| !name.is_empty()),
        size_bytes: pointer.locatorInfo.as_ref().map(|locator| u64::from(locator.size)),
        width: pointer.width.filter(|width| *width > 0),
        height: pointer.height.filter(|height| *height > 0),
        duration_ms: None,
        local_uri: None,
        remote_ref,
        preview_ref: None,
    }
}

fn updates_of(local: &Local, key: &ConversationKey, recipients: &HashMap<u64, Recipient>, item: &proto::ChatItem) -> Option<Vec<Update>> {
    let (sender, author) = sender_of(local, recipients, item.authorId)?;
    let remote_id = MessageKey::new(author, item.dateSent).remote_id();
    let reactions;
    let mut votes = Vec::new();
    let mut reply_to = None;
    let body = match item.item.as_ref()? {
        proto::chat_item::Item::StandardMessage(standard) => {
            reactions = standard.reactions.clone();
            if let Some(quote) = standard.quote.as_ref() {
                if let (Some((_, author)), Some(sent)) = (sender_of(local, recipients, quote.authorId), quote.targetSentTimestamp) {
                    reply_to = Some(MessageKey::new(author, sent).remote_id());
                }
            }
            let text = standard.text.as_ref().map(|text| text.body.clone()).filter(|text| !text.is_empty());
            let attachments: Vec<Attachment> = standard
                .attachments
                .iter()
                .filter_map(|attachment| attachment.pointer.as_ref().map(|pointer| attachment_of(pointer, attachment.flag.enum_value().ok())))
                .collect();
            match (attachments.is_empty(), text) {
                (false, caption) => MessageBody::Media { attachments, caption },
                (true, Some(text)) => MessageBody::Text { text },
                (true, None) => return None,
            }
        }
        proto::chat_item::Item::StickerMessage(sticker) => {
            reactions = sticker.reactions.clone();
            let data = sticker.sticker.as_ref()?;
            let mut attachment = data.data.as_ref().map(|pointer| attachment_of(pointer, None));
            if let Some(attachment) = attachment.as_mut() {
                attachment.kind = ContentKind::Sticker;
            }
            MessageBody::Media { attachments: attachment.into_iter().collect(), caption: data.emoji.clone() }
        }
        proto::chat_item::Item::Poll(poll) => {
            reactions = poll.reactions.clone();
            for (index, option) in poll.options.iter().enumerate() {
                for vote in &option.votes {
                    votes.push((vote.voterId, index as u32, vote.voteCount));
                }
            }
            MessageBody::Poll {
                question: poll.question.clone(),
                options: poll.options.iter().map(|option| option.option.clone()).collect(),
                multiple: poll.allowMultiple,
                ended: poll.hasEnded,
            }
        }
        proto::chat_item::Item::DirectStoryReplyMessage(reply) => {
            reactions = reply.reactions.clone();
            match reply.reply.as_ref()? {
                proto::direct_story_reply_message::Reply::Emoji(emoji) => MessageBody::Text { text: emoji.clone() },
                proto::direct_story_reply_message::Reply::TextReply(text) => {
                    MessageBody::Text { text: text.text.as_ref().map(|text| text.body.clone()).filter(|text| !text.is_empty())? }
                }
                _ => return None,
            }
        }
        _ => return None,
    };
    let state = match &item.directionalDetails {
        Some(proto::chat_item::DirectionalDetails::Outgoing(_)) => MessageState::Sent,
        _ => MessageState::Received,
    };
    let mut updates = vec![Update::Message {
        message: Message {
            id: MessageId(format!("signal:{remote_id}")),
            conversation: key.clone(),
            remote_id: Some(remote_id.clone()),
            sender,
            sent_at_ms: item.dateSent as i64,
            body,
            state,
            reply_to,
            reactions: Vec::new(),
        },
        group: None,
        // Messages already read on the phone do not count down again here.
        expires_in_secs: 0,
    }];
    for reaction in reactions {
        if let Some((sender, _)) = sender_of(local, recipients, reaction.authorId) {
            updates.push(Update::Reaction {
                conversation: key.clone(),
                target: remote_id.clone(),
                sender,
                emoji: Some(reaction.emoji).filter(|emoji| !emoji.is_empty()),
            });
        }
    }
    let mut by_voter: HashMap<u64, (Vec<u32>, u32)> = HashMap::new();
    for (voter, option, count) in votes {
        let entry = by_voter.entry(voter).or_default();
        entry.0.push(option);
        entry.1 = entry.1.max(count);
    }
    for (voter, (options, vote_count)) in by_voter {
        if let Some((voter, _)) = sender_of(local, recipients, voter) {
            updates.push(Update::PollVote { conversation: key.clone(), target: remote_id.clone(), voter, options, vote_count });
        }
    }
    Some(updates)
}

#[cfg(test)]
mod tests {
    use super::*;
    use messenfeur_model::{AccountId, Service};

    const ME: &str = "11111111-1111-4111-8111-111111111111";
    const ALICE: &str = "22222222-2222-4222-8222-222222222222";

    fn uuid_bytes(text: &str) -> Vec<u8> {
        Uuid::parse_str(text).unwrap().as_bytes().to_vec()
    }

    fn frame(item: proto::frame::Item) -> proto::Frame {
        proto::Frame { item: Some(item), ..Default::default() }
    }

    #[test]
    fn archive_frames_become_conversations_and_messages() {
        let local = Local { account: AccountId::new(Service::Signal, ME), aci: ME.into() };
        let mut reader = Reader::default();
        let me = proto::Recipient { id: 1, destination: Some(proto::recipient::Destination::Self_(Default::default())), ..Default::default() };
        let alice = proto::Recipient {
            id: 2,
            destination: Some(proto::recipient::Destination::Contact(proto::Contact {
                aci: Some(uuid_bytes(ALICE)),
                profileGivenName: Some("Alice".into()),
                e164: Some(33600000001),
                ..Default::default()
            })),
            ..Default::default()
        };
        reader.frame(&local, frame(proto::frame::Item::Recipient(me)));
        reader.frame(&local, frame(proto::frame::Item::Recipient(alice)));
        reader.frame(&local, frame(proto::frame::Item::Chat(proto::Chat { id: 7, recipientId: 2, expirationTimerMs: Some(60_000), ..Default::default() })));

        let text = proto::StandardMessage {
            text: protobuf::MessageField::some(proto::Text { body: "Old news".into(), ..Default::default() }),
            reactions: vec![proto::Reaction { emoji: "👍".into(), authorId: 1, sentTimestamp: 6, ..Default::default() }],
            ..Default::default()
        };
        let incoming = proto::ChatItem {
            chatId: 7,
            authorId: 2,
            dateSent: 5,
            directionalDetails: Some(proto::chat_item::DirectionalDetails::Incoming(Default::default())),
            item: Some(proto::chat_item::Item::StandardMessage(text)),
            ..Default::default()
        };
        let reply = proto::StandardMessage {
            text: protobuf::MessageField::some(proto::Text { body: "Indeed".into(), ..Default::default() }),
            quote: protobuf::MessageField::some(proto::Quote { targetSentTimestamp: Some(5), authorId: 2, ..Default::default() }),
            ..Default::default()
        };
        let outgoing = proto::ChatItem {
            chatId: 7,
            authorId: 1,
            dateSent: 8,
            directionalDetails: Some(proto::chat_item::DirectionalDetails::Outgoing(Default::default())),
            item: Some(proto::chat_item::Item::StandardMessage(reply)),
            ..Default::default()
        };
        reader.frame(&local, frame(proto::frame::Item::ChatItem(incoming)));
        reader.frame(&local, frame(proto::frame::Item::ChatItem(outgoing)));

        let history = reader.history;
        assert_eq!(history.messages, 2);
        assert_eq!(history.conversations.len(), 1);
        let info = &history.conversations[0];
        assert_eq!((info.remote_id.as_str(), info.expire_secs, info.known), (ALICE, 60, true));
        assert_eq!(info.participants[0].name.as_deref(), Some("Alice"));
        assert_eq!(info.participants[0].phone_number.as_deref(), Some("+33600000001"));
        let messages: Vec<&Message> = history
            .updates
            .iter()
            .filter_map(|update| match update {
                Update::Message { message, .. } => Some(message),
                _ => None,
            })
            .collect();
        assert_eq!(messages[0].remote_id.as_deref(), Some(format!("{ALICE}:5").as_str()));
        assert_eq!(messages[0].state, MessageState::Received);
        assert_eq!(messages[1].sender, Sender::Me);
        assert_eq!(messages[1].reply_to.as_deref(), Some(format!("{ALICE}:5").as_str()));
        assert!(history.updates.iter().any(|update| matches!(update, Update::Reaction { sender: Sender::Me, emoji: Some(emoji), .. } if emoji == "👍")));
    }
}
