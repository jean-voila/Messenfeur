//! Offline tests with contents built here: no fixture comes from a real account.

use super::*;
use chrono::TimeZone;
use presage::libsignal_service::content::Metadata;
use presage::libsignal_service::prelude::Uuid;
use presage::libsignal_service::proto::{GroupContextV2, sync_message::Sent};
use presage::libsignal_service::protocol::{Aci, DeviceId};
use messenfeur_model::Service;

const ME: &str = "11111111-1111-4111-8111-111111111111";
const ALICE: &str = "22222222-2222-4222-8222-222222222222";
const BOB: &str = "33333333-3333-4333-8333-333333333333";

fn local() -> Local {
    Local { account: AccountId::new(Service::Signal, ME), aci: ME.into() }
}

fn aci(text: &str) -> ServiceId {
    ServiceId::Aci(Aci::from(Uuid::parse_str(text).unwrap()))
}

fn content(sender: &str, body: ContentBody) -> Content {
    let at = chrono::Utc.timestamp_millis_opt(1_700_000_000_000).unwrap();
    Content {
        metadata: Metadata {
            sender: aci(sender),
            destination: aci(ME),
            sender_device: DeviceId::new(1).unwrap(),
            pni_verified: None,
            client_timestamp: at,
            server_timestamp: at,
            needs_receipt: true,
            unidentified_sender: true,
            was_plaintext: false,
            server_guid: None,
        },
        body,
    }
}

fn text(body: &str, timestamp: u64) -> DataMessage {
    DataMessage { body: Some(body.into()), timestamp: Some(timestamp), ..Default::default() }
}

fn only_message(updates: Vec<Update>) -> (Message, Option<GroupId>, u32) {
    match updates.as_slice() {
        [Update::Message { message, group, expires_in_secs }] => (message.clone(), *group, *expires_in_secs),
        other => panic!("expected one message, got {other:?}"),
    }
}

#[test]
fn incoming_text_is_keyed_by_author_and_timestamp() {
    let updates = updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(text("Raven at dawn", 1_700_000_000_123))));
    let (message, group, expires) = only_message(updates);
    assert_eq!(message.conversation.remote_id, ALICE);
    assert_eq!(message.remote_id.as_deref(), Some(format!("{ALICE}:1700000000123").as_str()));
    assert_eq!(message.sender, Sender::Participant(ALICE.into()));
    assert_eq!(message.state, MessageState::Received);
    assert_eq!(message.body, MessageBody::Text { text: "Raven at dawn".into() });
    assert_eq!(group, None);
    assert_eq!(expires, 0);
}

#[test]
fn group_messages_use_the_group_identifier_not_the_key() {
    let key = [5u8; 32];
    let mut data = text("Group hello", 42);
    data.group_v2 = Some(GroupContextV2 { master_key: Some(key.to_vec()), revision: Some(3), ..Default::default() });
    data.expire_timer = Some(3600);
    let (message, group, expires) = only_message(updates_from_content(&local(), &content(BOB, ContentBody::DataMessage(data))));
    let id = group_id_of(&key).unwrap();
    assert_eq!(group, Some(id));
    assert_eq!(message.conversation.remote_id, format!("group:{}", id.hex()));
    assert!(!message.conversation.remote_id.contains(&"05".repeat(32)));
    assert_eq!(expires, 3600);
}

#[test]
fn messages_sent_from_another_device_are_mine() {
    let sent = Sent {
        destination_service_id: Some(ALICE.into()),
        timestamp: Some(77),
        message: Some(text("From my phone", 77)),
        ..Default::default()
    };
    let sync = SyncMessage { content: Some(sync_message::Content::Sent(sent)), ..Default::default() };
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ME, ContentBody::SynchronizeMessage(sync))));
    assert_eq!(message.conversation.remote_id, ALICE);
    assert_eq!(message.sender, Sender::Me);
    assert_eq!(message.state, MessageState::Sent);
    assert_eq!(message.remote_id.as_deref(), Some(format!("{ME}:77").as_str()));
}

#[test]
fn sync_messages_from_others_are_ignored() {
    let sync = SyncMessage { read: vec![sync_message::Read { sender_aci: Some(BOB.into()), timestamp: Some(1), ..Default::default() }], ..Default::default() };
    assert!(updates_from_content(&local(), &content(ALICE, ContentBody::SynchronizeMessage(sync))).is_empty());
}

#[test]
fn reads_on_other_devices_name_the_messages() {
    let sync = SyncMessage { read: vec![sync_message::Read { sender_aci: Some(ALICE.into()), timestamp: Some(9), ..Default::default() }], ..Default::default() };
    assert_eq!(
        updates_from_content(&local(), &content(ME, ContentBody::SynchronizeMessage(sync))),
        vec![Update::ReadElsewhere { targets: vec![format!("{ALICE}:9")] }]
    );
}

#[test]
fn quotes_reactions_deletions_and_edits_point_to_their_targets() {
    let mut reply = text("Agreed", 20);
    reply.quote = Some(data_message::Quote { id: Some(10), author_aci: Some(ME.into()), ..Default::default() });
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(reply))));
    assert_eq!(message.reply_to.as_deref(), Some(format!("{ME}:10").as_str()));

    let reaction = DataMessage {
        reaction: Some(data_message::Reaction { emoji: Some("🔥".into()), target_author_aci: Some(ME.into()), target_sent_timestamp: Some(10), ..Default::default() }),
        timestamp: Some(21),
        ..Default::default()
    };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(reaction))),
        vec![Update::Reaction {
            conversation: ConversationKey::new(local().account, ALICE),
            target: format!("{ME}:10"),
            sender: Sender::Participant(ALICE.into()),
            emoji: Some("🔥".into()),
        }]
    );

    let removal = DataMessage {
        reaction: Some(data_message::Reaction { emoji: Some("🔥".into()), remove: Some(true), target_author_aci: Some(ME.into()), target_sent_timestamp: Some(10), ..Default::default() }),
        ..Default::default()
    };
    assert!(matches!(
        updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(removal))).as_slice(),
        [Update::Reaction { emoji: None, .. }]
    ));

    let delete = DataMessage { delete: Some(data_message::Delete { target_sent_timestamp: Some(20) }), ..Default::default() };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(delete))),
        vec![Update::Deleted { conversation: ConversationKey::new(local().account, ALICE), target: format!("{ALICE}:20") }]
    );

    let edit = EditMessage { target_sent_timestamp: Some(20), data_message: Some(text("Agreed, see you", 22)) };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::EditMessage(edit))),
        vec![Update::Edited { conversation: ConversationKey::new(local().account, ALICE), target: format!("{ALICE}:20"), text: "Agreed, see you".into() }]
    );
}

#[test]
fn receipts_name_the_accounts_own_messages() {
    let receipt = ReceiptMessage { r#type: Some(receipt_message::Type::Read as i32), timestamp: vec![10, 11] };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::ReceiptMessage(receipt))),
        vec![Update::Receipt { from: ALICE.into(), read: true, targets: vec![format!("{ME}:10"), format!("{ME}:11")] }]
    );
    let delivery = ReceiptMessage { r#type: Some(receipt_message::Type::Delivery as i32), timestamp: vec![10] };
    assert!(matches!(
        updates_from_content(&local(), &content(ALICE, ContentBody::ReceiptMessage(delivery))).as_slice(),
        [Update::Receipt { read: false, .. }]
    ));
}

#[test]
fn attachments_keep_their_kind_and_pointer() {
    let voice = AttachmentPointer {
        content_type: Some("audio/aac".into()),
        flags: Some(attachment_pointer::Flags::VoiceMessage as u32),
        size: Some(2048),
        key: Some(vec![1; 64]),
        ..Default::default()
    };
    let gif = AttachmentPointer { content_type: Some("video/mp4".into()), flags: Some(attachment_pointer::Flags::Gif as u32), ..Default::default() };
    let photo = AttachmentPointer { content_type: Some("image/jpeg".into()), width: Some(640), height: Some(480), ..Default::default() };
    let data = DataMessage { attachments: vec![voice.clone(), gif, photo], body: Some("caption".into()), timestamp: Some(5), ..Default::default() };
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(data))));
    let MessageBody::Media { attachments, caption } = message.body else { panic!("media expected") };
    assert_eq!(caption.as_deref(), Some("caption"));
    assert_eq!(attachments.iter().map(|a| a.kind).collect::<Vec<_>>(), vec![ContentKind::Voice, ContentKind::Gif, ContentKind::Photo]);
    assert_eq!(attachments[2].width, Some(640));
    assert_eq!(crate::ids::pointer_of_ref(attachments[0].remote_ref.as_deref().unwrap()), Some(voice));
}

#[test]
fn view_once_and_stickers_have_their_own_bodies() {
    let photo = AttachmentPointer { content_type: Some("image/jpeg".into()), ..Default::default() };
    let once = DataMessage { attachments: vec![photo.clone()], is_view_once: Some(true), timestamp: Some(1), ..Default::default() };
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(once))));
    assert!(matches!(message.body, MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: Some(_), views: 0 }));

    let sticker = DataMessage {
        sticker: Some(data_message::Sticker { data: Some(photo), emoji: Some("🐦".into()), sticker_id: Some(3), ..Default::default() }),
        timestamp: Some(2),
        ..Default::default()
    };
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(sticker))));
    let MessageBody::Media { attachments, .. } = message.body else { panic!("sticker expected") };
    assert_eq!(attachments[0].kind, ContentKind::Sticker);
}

#[test]
fn timer_changes_typing_and_group_changes_are_not_messages() {
    let timer = DataMessage { flags: Some(data_message::Flags::ExpirationTimerUpdate as u32), expire_timer: Some(604800), timestamp: Some(3), ..Default::default() };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(timer))),
        vec![Update::ExpirationTimer { conversation: ConversationKey::new(local().account, ALICE), seconds: 604800 }]
    );

    let typing = TypingMessage { timestamp: Some(4), action: Some(typing_message::Action::Started as i32), group_id: None };
    assert_eq!(
        updates_from_content(&local(), &content(ALICE, ContentBody::TypingMessage(typing))),
        vec![Update::Typing { conversation: ConversationKey::new(local().account, ALICE), participant: ALICE.into(), started: true }]
    );

    let key = [8u8; 32];
    let change = DataMessage {
        group_v2: Some(GroupContextV2 { master_key: Some(key.to_vec()), revision: Some(4), group_change: Some(vec![1, 2, 3]) }),
        timestamp: Some(6),
        ..Default::default()
    };
    assert!(matches!(
        updates_from_content(&local(), &content(BOB, ContentBody::DataMessage(change))).as_slice(),
        [Update::GroupChanged { .. }]
    ));
}

#[test]
fn link_previews_become_link_attachments() {
    let mut data = text("Look https://example.org/raven", 8);
    data.preview = vec![presage::libsignal_service::proto::Preview {
        url: Some("https://example.org/raven".into()),
        title: Some("Ravens".into()),
        ..Default::default()
    }];
    let (message, _, _) = only_message(updates_from_content(&local(), &content(ALICE, ContentBody::DataMessage(data))));
    let MessageBody::Media { attachments, caption } = message.body else { panic!("link expected") };
    assert_eq!(attachments[0].kind, ContentKind::Link);
    assert_eq!(attachments[0].remote_ref.as_deref(), Some("https://example.org/raven"));
    assert_eq!(caption.as_deref(), Some("Look https://example.org/raven"));
}
