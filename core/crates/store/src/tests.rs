use super::*;
use messenfeur_model::{AccountState, Attachment, ConversationKind, MessageBody, Participant, Reaction, Service};

const KEY: [u8; 32] = [7; 32];

fn account(service: Service, local: &str) -> Account {
    Account {
        id: AccountId::new(service, local),
        service,
        display_name: format!("{} {local}", service.code()),
        handle: None,
        state: AccountState::Active,
    }
}

fn conversation(account: &Account, remote_id: &str, name: &str, activity: i64) -> Conversation {
    Conversation {
        key: ConversationKey::new(account.id.clone(), remote_id),
        kind: ConversationKind::Direct,
        title: None,
        participants: vec![Participant { remote_id: format!("p-{remote_id}"), display_name: Some(name.into()), handle: None, avatar_ref: Some(format!("https://cdn.example/{remote_id}.jpg")) }],
        last_activity_ms: activity,
        unread_count: 0,
        muted: false,
        pinned: false,
        archived: false,
        request: false,
    }
}

fn text(key: &ConversationKey, id: &str, remote: Option<&str>, at: i64, body: &str, state: MessageState) -> Message {
    Message {
        id: MessageId(id.into()),
        conversation: key.clone(),
        remote_id: remote.map(Into::into),
        sender: if state == MessageState::Received { Sender::Participant("p".into()) } else { Sender::Me },
        sent_at_ms: at,
        body: MessageBody::Text { text: body.into() },
        state,
        reply_to: None,
        reactions: Vec::new(),
    }
}

#[test]
fn file_is_encrypted_and_wrong_key_is_rejected() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("messenfeur.db");
    {
        let store = Store::open(&path, &KEY).unwrap();
        let sms = account(Service::Sms, "default");
        store.upsert_account(&sms, 1).unwrap();
        let conv = conversation(&sms, "1", "Alice", 10);
        store.upsert_conversation(&conv).unwrap();
        store
            .insert_message(&text(&conv.key, "m1", Some("sms:1"), 10, "secret rendezvous", MessageState::Received))
            .unwrap();
    }
    let bytes = std::fs::read(&path).unwrap();
    assert!(!bytes.starts_with(b"SQLite format 3"));
    let wal = std::fs::read(dir.path().join("messenfeur.db-wal")).unwrap_or_default();
    for file in [&bytes, &wal] {
        assert!(!file.windows(17).any(|window| window == b"secret rendezvous"));
    }
    assert!(matches!(Store::open(&path, &[8; 32]), Err(StoreError::WrongKey)));
    let reopened = Store::open(&path, &KEY).unwrap();
    assert_eq!(reopened.accounts().unwrap().len(), 1);
}

#[test]
fn inbox_merges_services_and_filters() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    let signal = account(Service::Signal, "+33600000000");
    store.upsert_account(&sms, 1).unwrap();
    store.upsert_account(&signal, 2).unwrap();
    let a = conversation(&sms, "1", "Alice", 100);
    let mut b = conversation(&signal, "g1", "Bob", 300);
    b.title = Some("Climbing".into());
    let mut c = conversation(&sms, "2", "Chloé", 200);
    c.pinned = true;
    for conv in [&a, &b, &c] {
        store.upsert_conversation(conv).unwrap();
    }
    store.insert_message(&text(&b.key, "m1", Some("s1"), 300, "On y va ?\nÀ 18 h", MessageState::Received)).unwrap();

    let all = store.inbox(InboxFilter::All, None, false).unwrap();
    let titles: Vec<String> = all.iter().map(|s| s.conversation.display_title()).collect();
    assert_eq!(titles, ["Chloé", "Climbing", "Alice"]);
    assert_eq!(all[1].last_message.as_ref().unwrap().preview.text, "On y va ?");
    assert!(all[0].last_message.is_none());

    let only_sms = store.inbox(InboxFilter::Only(Service::Sms), None, false).unwrap();
    assert_eq!(only_sms.len(), 2);
    let search = store.inbox(InboxFilter::All, Some("chlo"), false).unwrap();
    assert_eq!(search.len(), 1);
    let by_title = store.inbox(InboxFilter::All, Some("CLIMB"), false).unwrap();
    assert_eq!(by_title.len(), 1);
    let wildcard = store.inbox(InboxFilter::All, Some("%"), false).unwrap();
    assert!(wildcard.is_empty());
}

#[test]
fn duplicates_are_recognized_by_service_id() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    let first = text(&conv.key, "m1", Some("sms:9"), 10, "hi", MessageState::Received);
    assert_eq!(store.insert_message(&first).unwrap(), InsertOutcome::Inserted);
    let again = text(&conv.key, "m2", Some("sms:9"), 10, "hi", MessageState::Received);
    assert_eq!(store.insert_message(&again).unwrap(), InsertOutcome::AlreadyKnown(MessageId("m1".into())));
    assert_eq!(store.conversation(&conv.key).unwrap().unwrap().last_activity_ms, 10);
}

#[test]
fn pages_go_backwards_in_time() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    for i in 0..5 {
        store
            .insert_message(&text(&conv.key, &format!("m{i}"), None, 100 + i, &format!("{i}"), MessageState::Sent))
            .unwrap();
    }
    // Same timestamp: ordered by id.
    store.insert_message(&text(&conv.key, "m9", None, 104, "same time", MessageState::Sent)).unwrap();
    let first = store.messages(&conv.key, None, 3).unwrap();
    let ids: Vec<&str> = first.iter().map(|m| m.id.as_str()).collect();
    assert_eq!(ids, ["m9", "m4", "m3"]);
    let second = store.messages(&conv.key, Some(&first[2].id), 10).unwrap();
    let ids: Vec<&str> = second.iter().map(|m| m.id.as_str()).collect();
    assert_eq!(ids, ["m2", "m1", "m0"]);
}

#[test]
fn delivery_state_only_moves_forward() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    let id = MessageId("m1".into());
    store.insert_message(&text(&conv.key, "m1", None, 1, "hi", MessageState::Queued)).unwrap();
    assert!(store.update_message_state(&id, &MessageState::Sending).unwrap());
    assert!(store.update_message_state(&id, &MessageState::Delivered).unwrap());
    assert!(!store.update_message_state(&id, &MessageState::Sent).unwrap());
    assert!(!store.update_message_state(&id, &MessageState::Failed { reason: "late".into() }).unwrap());
    assert_eq!(store.message(&id).unwrap().unwrap().state, MessageState::Delivered);
    assert!(store.pending_outgoing().unwrap().is_empty());
}

#[test]
fn failed_message_can_be_retried() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    let id = MessageId("m1".into());
    store.insert_message(&text(&conv.key, "m1", None, 1, "hi", MessageState::Sending)).unwrap();
    assert!(store.update_message_state(&id, &MessageState::Failed { reason: "No service".into() }).unwrap());
    assert!(store.update_message_state(&id, &MessageState::Queued).unwrap());
    assert_eq!(store.pending_outgoing().unwrap().len(), 1);
}

#[test]
fn attachments_round_trip_and_account_removal_cascades() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    let photo = Attachment {
        kind: messenfeur_model::ContentKind::Photo,
        mime_type: "image/jpeg".into(),
        file_name: Some("IMG_1.jpg".into()),
        size_bytes: Some(1234),
        width: Some(640),
        height: Some(480),
        duration_ms: None,
        local_uri: Some("content://mms/part/1".into()),
        remote_ref: None,
        preview_ref: Some("https://cdn.example/preview.jpg".into()),
    };
    let message = Message {
        id: MessageId("m1".into()),
        conversation: conv.key.clone(),
        remote_id: Some("mms:1".into()),
        sender: Sender::Participant("p".into()),
        sent_at_ms: 5,
        body: MessageBody::Media { attachments: vec![photo.clone()], caption: Some("Look".into()) },
        state: MessageState::Received,
        reply_to: None,
        reactions: Vec::new(),
    };
    store.insert_message(&message).unwrap();
    assert_eq!(store.message(&message.id).unwrap().unwrap(), message);
    let summary = &store.inbox(InboxFilter::All, None, false).unwrap()[0];
    assert_eq!(summary.last_message.as_ref().unwrap().preview.kind, messenfeur_model::ContentKind::Photo);

    // The service now describes the same message differently: the store follows it.
    assert!(!store.refresh_message(&message.id, &message).unwrap());
    let voice = Attachment { kind: messenfeur_model::ContentKind::Voice, mime_type: "audio/mp4".into(), ..photo.clone() };
    let changed = Message {
        body: MessageBody::Media { attachments: vec![voice], caption: None },
        reply_to: Some("mms:0".into()),
        reactions: vec![Reaction { sender: Sender::Me, emoji: "❤️".into() }],
        ..message.clone()
    };
    assert!(store.refresh_message(&message.id, &changed).unwrap());
    assert_eq!(store.message(&message.id).unwrap().unwrap(), changed);
    let voices = store.messages_with(&conv.key, &[messenfeur_model::ContentKind::Voice], 10).unwrap();
    assert_eq!(voices.len(), 1);
    assert!(store.messages_with(&conv.key, &[messenfeur_model::ContentKind::Link], 10).unwrap().is_empty());
    let summary = &store.inbox(InboxFilter::All, None, false).unwrap()[0];
    assert_eq!(summary.last_message.as_ref().unwrap().preview.kind, messenfeur_model::ContentKind::Voice);

    store.set_cursor(&sms.id, "provider", 1, 42, 9).unwrap();
    assert_eq!(store.cursor(&sms.id, "provider").unwrap(), Some((1, 42)));

    store.remove_account(&sms.id).unwrap();
    assert!(store.message(&message.id).unwrap().is_none());
    assert!(store.inbox(InboxFilter::All, None, false).unwrap().is_empty());
    assert_eq!(store.cursor(&sms.id, "provider").unwrap(), None);
}

#[test]
fn reactions_follow_the_service() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let ig = account(Service::Instagram, "1");
    store.upsert_account(&ig, 1).unwrap();
    let conv = conversation(&ig, "t", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    store.insert_message(&text(&conv.key, "m1", Some("mid.1"), 1, "hi", MessageState::Received)).unwrap();
    let alice = Sender::Participant("2".into());
    assert_eq!(store.set_reaction(&ig.id, "mid.1", &alice, Some("😂")).unwrap(), Some(conv.key.clone()));
    store.set_reaction(&ig.id, "mid.1", &Sender::Me, Some("❤️")).unwrap();
    store.set_reaction(&ig.id, "mid.1", &alice, Some("👍")).unwrap();
    let reactions = store.message(&MessageId("m1".into())).unwrap().unwrap().reactions;
    assert_eq!(reactions.len(), 2);
    assert!(reactions.contains(&Reaction { sender: alice.clone(), emoji: "👍".into() }));
    store.set_reaction(&ig.id, "mid.1", &Sender::Me, None).unwrap();
    assert_eq!(store.message(&MessageId("m1".into())).unwrap().unwrap().reactions, vec![Reaction { sender: alice, emoji: "👍".into() }]);
    assert_eq!(store.set_reaction(&ig.id, "unknown", &Sender::Me, Some("❤️")).unwrap(), None);
}

#[test]
fn message_requests_stay_out_of_the_inbox_until_accepted() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let ig = account(Service::Instagram, "1");
    store.upsert_account(&ig, 1).unwrap();
    let friend = conversation(&ig, "a", "Alice", 2);
    let stranger = Conversation { request: true, ..conversation(&ig, "b", "Bob", 3) };
    store.upsert_conversation(&friend).unwrap();
    store.upsert_conversation(&stranger).unwrap();
    let titles = |list: Vec<ConversationSummary>| list.into_iter().map(|s| s.conversation.display_title()).collect::<Vec<_>>();
    assert_eq!(titles(store.inbox(InboxFilter::All, None, false).unwrap()), ["Alice"]);
    assert_eq!(titles(store.message_requests(InboxFilter::All).unwrap()), ["Bob"]);
    store.accept_request(&stranger.key).unwrap();
    assert_eq!(titles(store.inbox(InboxFilter::All, None, false).unwrap()), ["Bob", "Alice"]);
    assert!(store.message_requests(InboxFilter::All).unwrap().is_empty());
}

#[test]
fn an_empty_service_id_is_refused() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    let message = text(&conv.key, "m1", Some(""), 1, "hi", MessageState::Received);
    assert!(matches!(store.insert_message(&message), Err(StoreError::Invalid(_))));
}

#[test]
fn transaction_rolls_back_on_error() {
    let mut store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    let result: Result<()> = store.transaction(|store| {
        store.upsert_account(&sms, 1)?;
        Err(StoreError::NotFound("forced".into()))
    });
    assert!(result.is_err());
    assert!(store.accounts().unwrap().is_empty());
}

#[test]
fn linking_a_remote_id_replaces_an_imported_copy() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let sms = account(Service::Sms, "default");
    store.upsert_account(&sms, 1).unwrap();
    let conv = conversation(&sms, "1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    store.insert_message(&text(&conv.key, "local", None, 5, "hi", MessageState::Sending)).unwrap();
    store.insert_message(&text(&conv.key, "imported", Some("sms:3"), 5, "hi", MessageState::Sent)).unwrap();
    store.set_remote_id(&MessageId("local".into()), "sms:3").unwrap();
    let messages = store.messages(&conv.key, None, 10).unwrap();
    assert_eq!(messages.len(), 1);
    assert_eq!(messages[0].id.as_str(), "local");
    assert_eq!(messages[0].remote_id.as_deref(), Some("sms:3"));
}

#[test]
fn secrets_edits_and_read_receipts() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let ig = account(Service::Instagram, "17840000000000001");
    store.upsert_account(&ig, 1).unwrap();
    assert_eq!(store.secret(&ig.id).unwrap(), None);
    store.set_secret(&ig.id, b"{\"cookies\":{}}", 2).unwrap();
    store.set_secret(&ig.id, b"{\"cookies\":{\"a\":1}}", 3).unwrap();
    assert_eq!(store.secret(&ig.id).unwrap().as_deref(), Some(&b"{\"cookies\":{\"a\":1}}"[..]));

    let conv = conversation(&ig, "t1", "Alice", 0);
    store.upsert_conversation(&conv).unwrap();
    store.insert_message(&text(&conv.key, "m1", Some("mid.1"), 10, "Salut", MessageState::Received)).unwrap();
    store.insert_message(&text(&conv.key, "m2", Some("mid.2"), 20, "Coucou", MessageState::Sent)).unwrap();
    store.insert_message(&text(&conv.key, "m3", Some("mid.3"), 30, "Tu viens ?", MessageState::Sent)).unwrap();

    assert_eq!(store.edit_text(&ig.id, "mid.1", "Salut !").unwrap(), Some(conv.key.clone()));
    assert_eq!(store.message(&MessageId("m1".into())).unwrap().unwrap().body, MessageBody::Text { text: "Salut !".into() });
    assert_eq!(store.mark_outgoing_read_until(&conv.key, 25).unwrap(), 1);
    assert_eq!(store.message(&MessageId("m2".into())).unwrap().unwrap().state, MessageState::Read);
    assert_eq!(store.message(&MessageId("m3".into())).unwrap().unwrap().state, MessageState::Sent);
    assert_eq!(store.delete_by_remote_id(&ig.id, "mid.3").unwrap(), Some(conv.key.clone()));
    assert_eq!(store.delete_by_remote_id(&ig.id, "mid.3").unwrap(), None);

    store.delete_conversation(&conv.key).unwrap();
    assert!(store.inbox(InboxFilter::All, None, false).unwrap().is_empty());
    store.remove_account(&ig.id).unwrap();
    assert_eq!(store.secret(&ig.id).unwrap(), None);
}

#[test]
fn ephemeral_media_opens_as_often_as_its_mode_allows() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let instagram = account(Service::Instagram, "1");
    store.upsert_account(&instagram, 1).unwrap();
    let conv = conversation(&instagram, "t", "Alice", 10);
    store.upsert_conversation(&conv).unwrap();
    let photo = Attachment {
        kind: messenfeur_model::ContentKind::Photo,
        mime_type: "image/jpeg".into(),
        file_name: None,
        size_bytes: None,
        width: Some(720),
        height: Some(1280),
        duration_ms: None,
        local_uri: None,
        remote_ref: Some("https://cdn.example/raven.jpg".into()),
        preview_ref: None,
    };
    let from_service = |view| Message {
        body: MessageBody::Ephemeral { video: false, view, media: Some(photo.clone()), views: 0 },
        sender: Sender::Participant("p".into()),
        ..text(&conv.key, "e1", Some("mid.e1"), 20, "", MessageState::Received)
    };
    let id = MessageId("e1".into());
    store.insert_message(&from_service(messenfeur_model::EphemeralView::Replay)).unwrap();
    assert!(store.message(&id).unwrap().unwrap().body.can_open_ephemeral());

    // First opening: the media comes back and one replay is left.
    assert_eq!(store.open_ephemeral(&id).unwrap(), Some(photo.clone()));
    assert!(store.message(&id).unwrap().unwrap().body.can_open_ephemeral());
    // Second opening: the last one; the reference is removed.
    assert_eq!(store.open_ephemeral(&id).unwrap(), Some(photo.clone()));
    let opened = store.message(&id).unwrap().unwrap();
    assert!(matches!(opened.body, MessageBody::Ephemeral { media: None, views: 2, .. }));
    assert_eq!(store.open_ephemeral(&id).unwrap(), None);

    // The service does not know: a new copy of the message does not reopen it.
    store.refresh_message(&id, &from_service(messenfeur_model::EphemeralView::Replay)).unwrap();
    assert!(!store.message(&id).unwrap().unwrap().body.can_open_ephemeral());
}

#[test]
fn latest_service_message_times_skip_local_only_messages() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let instagram = account(Service::Instagram, "1");
    store.upsert_account(&instagram, 1).unwrap();
    let a = conversation(&instagram, "a", "Alice", 10);
    let b = conversation(&instagram, "b", "Bob", 10);
    store.upsert_conversation(&a).unwrap();
    store.upsert_conversation(&b).unwrap();
    store.insert_message(&text(&a.key, "a1", Some("mid.1"), 100, "old", MessageState::Received)).unwrap();
    store.insert_message(&text(&a.key, "a2", Some("mid.2"), 300, "new", MessageState::Sent)).unwrap();
    // Not on the service yet: it says nothing about what the service has.
    store.insert_message(&text(&a.key, "a3", None, 900, "queued", MessageState::Queued)).unwrap();
    store.insert_message(&text(&b.key, "b1", None, 50, "queued", MessageState::Queued)).unwrap();
    let times = store.latest_service_message_times(&instagram.id).unwrap();
    assert_eq!(times.get("a"), Some(&300));
    assert!(!times.contains_key("b"));
}

#[test]
fn disappearing_messages_count_down_from_reading_or_sending() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let chat = conversation(&signal, "alice", "Alice", 10);
    store.upsert_conversation(&chat).unwrap();
    assert_eq!(store.disappearing(&chat.key).unwrap(), 0);
    store.set_disappearing(&chat.key, 3600).unwrap();
    assert_eq!(store.disappearing(&chat.key).unwrap(), 3600);

    store.insert_message(&text(&chat.key, "in", Some("a:1"), 100, "incoming", MessageState::Received)).unwrap();
    store.insert_message(&text(&chat.key, "out", Some("me:2"), 200, "outgoing", MessageState::Sent)).unwrap();
    store.insert_message(&text(&chat.key, "keep", Some("a:3"), 300, "stays", MessageState::Received)).unwrap();
    store.set_expiration(&MessageId("in".into()), 60, None).unwrap();
    store.set_expiration(&MessageId("out".into()), 30, Some(1_000)).unwrap();

    // Unread: nothing counts down yet, except the sent message.
    assert_eq!(store.expires_at(&MessageId("in".into())).unwrap(), None);
    assert_eq!(store.expires_at(&MessageId("out".into())).unwrap(), Some(31_000));
    assert_eq!(store.delete_expired(31_000).unwrap(), vec![chat.key.clone()]);
    assert!(store.message(&MessageId("out".into())).unwrap().is_none());

    store.start_expirations(&chat.key, 50_000).unwrap();
    assert_eq!(store.expires_at(&MessageId("in".into())).unwrap(), Some(110_000));
    assert!(store.delete_expired(109_999).unwrap().is_empty());
    assert_eq!(store.delete_expired(110_000).unwrap().len(), 1);
    assert!(store.message(&MessageId("in".into())).unwrap().is_none());
    assert!(store.message(&MessageId("keep".into())).unwrap().is_some());

    store.set_disappearing(&chat.key, 0).unwrap();
    assert_eq!(store.disappearing(&chat.key).unwrap(), 0);
}

#[test]
fn waveforms_survive_updates_and_go_with_their_message() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let chat = conversation(&signal, "alice", "Alice", 10);
    store.upsert_conversation(&chat).unwrap();
    store.insert_message(&text(&chat.key, "voice", Some("a:1"), 100, "", MessageState::Received)).unwrap();
    let id = MessageId("voice".into());
    assert!(store.waveforms(&id).unwrap().is_empty());
    store.set_waveform(&id, 0, &[1, 2, 3]).unwrap();
    store.set_waveform(&id, 0, &[4, 5]).unwrap();
    assert_eq!(store.waveforms(&id).unwrap(), vec![(0, vec![4, 5])]);
    store.delete_message(&id).unwrap();
    assert!(store.waveforms(&id).unwrap().is_empty());
}

#[test]
fn polls_keep_each_voters_latest_vote() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let chat = conversation(&signal, "group", "Group", 10);
    store.upsert_conversation(&chat).unwrap();
    let mut poll = text(&chat.key, "poll", Some("a:1"), 100, "", MessageState::Received);
    poll.body = MessageBody::Poll { question: "Lunch?".into(), options: vec!["Pizza".into(), "Ramen".into()], multiple: false, ended: false };
    store.insert_message(&poll).unwrap();
    let id = MessageId("poll".into());
    assert_eq!(store.message(&id).unwrap().unwrap().body, poll.body);

    assert!(store.set_poll_vote(&id, &Sender::Participant("b".into()), &[0], 1).unwrap());
    assert!(store.set_poll_vote(&id, &Sender::Me, &[1], 1).unwrap());
    assert!(store.set_poll_vote(&id, &Sender::Participant("b".into()), &[1], 2).unwrap());
    // An older vote arriving late changes nothing.
    assert!(!store.set_poll_vote(&id, &Sender::Participant("b".into()), &[0], 1).unwrap());
    assert_eq!(
        store.poll_votes(&id).unwrap(),
        vec![(Sender::Participant("b".into()), vec![1], 2), (Sender::Me, vec![1], 1)]
    );
    store.set_poll_vote(&id, &Sender::Me, &[], 2).unwrap();
    assert_eq!(store.poll_votes(&id).unwrap()[1], (Sender::Me, vec![], 2));

    let MessageBody::Poll { question, options, multiple, .. } = poll.body.clone() else { unreachable!() };
    store.set_body(&id, &MessageBody::Poll { question, options, multiple, ended: true }).unwrap();
    assert!(matches!(store.message(&id).unwrap().unwrap().body, MessageBody::Poll { ended: true, .. }));
}

#[test]
fn calls_and_payments_round_trip() {
    use messenfeur_model::{CallOutcome, PaymentKind};
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let chat = conversation(&signal, "alice", "Alice", 10);
    store.upsert_conversation(&chat).unwrap();
    for (id, body) in [
        ("call", MessageBody::Call { video: true, outcome: CallOutcome::Missed }),
        ("pay", MessageBody::Payment { kind: PaymentKind::Payment, note: Some("Rent".into()) }),
        ("ask", MessageBody::Payment { kind: PaymentKind::ActivationRequest, note: None }),
    ] {
        let mut message = text(&chat.key, id, Some(id), 100, "", MessageState::Received);
        message.body = body.clone();
        store.insert_message(&message).unwrap();
        assert_eq!(store.message(&MessageId(id.into())).unwrap().unwrap().body, body);
    }
}

#[test]
fn stories_last_a_day() {
    use messenfeur_model::{Story, StoryContent, TextStyle, STORY_LIFESPAN_MS};
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let text_story = Story {
        account: signal.id.clone(),
        remote_id: "a:1000".into(),
        author: Sender::Participant("a".into()),
        sent_at_ms: 1000,
        group: None,
        content: StoryContent::Text {
            text: "Hello".into(),
            foreground: Some(0xFFFFFFFF),
            background: vec![0xFF112233, 0xFF445566],
            angle: 90,
            style: TextStyle::Serif,
        },
        allows_replies: true,
        viewed: false,
    };
    let media_story = Story {
        remote_id: "b:2000".into(),
        author: Sender::Me,
        sent_at_ms: 2000,
        group: Some("group:ab".into()),
        content: StoryContent::Media(Attachment {
            kind: ContentKind::Photo,
            mime_type: "image/jpeg".into(),
            file_name: None,
            size_bytes: Some(10),
            width: Some(4),
            height: Some(5),
            duration_ms: None,
            local_uri: None,
            remote_ref: Some("signal-attachment:x".into()),
            preview_ref: None,
        }),
        allows_replies: false,
        ..text_story.clone()
    };
    store.upsert_story(&text_story).unwrap();
    store.upsert_story(&media_story).unwrap();
    assert_eq!(store.stories(&signal.id, 3000).unwrap(), vec![media_story.clone(), text_story.clone()]);
    assert!(store.set_story_viewed(&signal.id, "a:1000").unwrap());
    assert!(!store.set_story_viewed(&signal.id, "a:1000").unwrap());
    // Seen stays seen when the story is described again.
    store.upsert_story(&text_story).unwrap();
    assert!(store.story(&signal.id, "a:1000").unwrap().unwrap().viewed);
    assert_eq!(store.stories(&signal.id, 1000 + STORY_LIFESPAN_MS).unwrap().len(), 1);
    assert_eq!(store.delete_old_stories(1000 + STORY_LIFESPAN_MS).unwrap(), 1);
    assert!(store.delete_story(&signal.id, "b:2000").unwrap());
}

#[test]
fn requests_stay_accepted_and_never_cover_conversations_the_account_wrote_in() {
    let store = Store::open_in_memory(&KEY).unwrap();
    let signal = account(Service::Signal, "me");
    store.upsert_account(&signal, 1).unwrap();
    let stranger = conversation(&signal, "stranger", "Stranger", 10);
    store.upsert_conversation(&stranger).unwrap();
    store.insert_message(&text(&stranger.key, "hi", Some("s:1"), 100, "Hi", MessageState::Received)).unwrap();
    assert!(store.mark_request(&stranger.key).unwrap());
    assert!(store.conversation(&stranger.key).unwrap().unwrap().request);
    store.accept_request(&stranger.key).unwrap();
    assert!(!store.mark_request(&stranger.key).unwrap());
    assert!(!store.conversation(&stranger.key).unwrap().unwrap().request);

    let friend = conversation(&signal, "friend", "Friend", 10);
    store.upsert_conversation(&friend).unwrap();
    store.insert_message(&text(&friend.key, "out", Some("me:2"), 100, "Hello", MessageState::Sent)).unwrap();
    assert!(!store.mark_request(&friend.key).unwrap());
}
