use super::*;

const KEY: [u8; 32] = [3; 32];

#[derive(Default)]
struct Recorder {
    changes: Mutex<Vec<CoreChange>>,
}

impl CoreObserver for Recorder {
    fn on_change(&self, change: CoreChange) {
        self.changes.lock().unwrap().push(change);
    }
}

/// Answers synchronously, from inside `send`, as a fast transport could.
struct ImmediateTransport {
    core: Mutex<Option<Arc<MessenfeurCore>>>,
    sent: Mutex<Vec<OutgoingRequest>>,
}

impl PlatformTransport for ImmediateTransport {
    fn send(&self, request: OutgoingRequest) {
        let core = self.core.lock().unwrap().clone().unwrap();
        core.report_outgoing(request.message_id.clone(), OutgoingResult::Sent { remote_id: Some("sms:100".into()) })
            .unwrap();
        self.sent.lock().unwrap().push(request);
    }
}

fn core() -> Arc<MessenfeurCore> {
    MessenfeurCore::with_store(Store::open_in_memory(&KEY).unwrap(), "fr_FR".into(), std::env::temp_dir())
}

fn sms_conversation(core: &MessenfeurCore) -> ConversationRef {
    let account = core
        .upsert_platform_account(ServiceKind::Sms, "default".into(), "SMS".into(), None, AccountStatus::Active)
        .unwrap();
    core.import_platform_conversations(
        account.id.clone(),
        vec![PlatformConversation {
            remote_id: "12".into(),
            kind: ConversationKind::Direct,
            title: None,
            participants: vec![ParticipantRecord {
                remote_id: "+33600000001".into(),
                display_name: Some("Alice".into()),
                handle: Some("06 00 00 00 01".into()),
                avatar_url: None,
            }],
            unread_count: 1,
            last_activity_ms: 50,
        }],
    )
    .unwrap();
    ConversationRef { account_id: account.id, remote_id: "12".into() }
}

#[test]
fn rejects_a_key_of_the_wrong_size() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("db").to_string_lossy().into_owned();
    assert!(matches!(MessenfeurCore::open(path.clone(), vec![1; 16], "fr_FR".into()), Err(CoreError::InvalidArgument { .. })));
    assert!(MessenfeurCore::open(path.clone(), vec![1; 32], "fr_FR".into()).is_ok());
    assert!(matches!(MessenfeurCore::open(path, vec![2; 32], "fr_FR".into()), Err(CoreError::WrongKey)));
}

#[test]
fn import_is_idempotent_and_keeps_local_flags() {
    let core = core();
    let reference = sms_conversation(&core);
    core.set_conversation_flags(reference.clone(), true, false, false).unwrap();
    let message = PlatformMessage {
        remote_id: "sms:1".into(),
        sender_remote_id: Some("+33600000001".into()),
        sent_at_ms: 60,
        content: MessageContent::Text { text: "Salut".into() },
        state: DeliveryState::Received,
        reply_to: None,
        reactions: vec![ReactionRecord { sender_remote_id: None, emoji: "👍".into() }],
    };
    assert_eq!(core.import_platform_messages(reference.clone(), vec![message.clone()]).unwrap(), 1);
    assert_eq!(core.import_platform_messages(reference.clone(), vec![message]).unwrap(), 0);
    // A re-import of the conversation does not unpin it.
    sms_conversation(&core);
    let inbox = core.inbox(InboxFilterRecord::All, None, false).unwrap();
    assert_eq!(inbox.len(), 1);
    assert!(inbox[0].pinned);
    assert_eq!(inbox[0].title, "Alice");
    assert_eq!(inbox[0].last_message_preview.as_deref(), Some("Salut"));
    assert_eq!(inbox[0].last_activity_ms, 60);
}

#[test]
fn send_without_transport_fails_visibly() {
    let core = core();
    let reference = sms_conversation(&core);
    let message = core.send_text(reference, "Hello".into(), None).unwrap();
    assert!(matches!(message.state, DeliveryState::Failed { .. }));
}

#[test]
fn transport_may_answer_before_send_returns() {
    let core = core();
    let recorder = Arc::new(Recorder::default());
    core.add_observer(recorder.clone());
    let transport = Arc::new(ImmediateTransport { core: Mutex::new(Some(core.clone())), sent: Mutex::new(Vec::new()) });
    core.register_transport(ServiceKind::Sms, transport.clone());
    let reference = sms_conversation(&core);

    let message = core.send_text(reference.clone(), "On se voit à 18 h".into(), None).unwrap();
    assert_eq!(message.state, DeliveryState::Sent);
    assert_eq!(message.remote_id.as_deref(), Some("sms:100"));
    let sent = transport.sent.lock().unwrap();
    assert_eq!(sent[0].recipients, vec!["+33600000001".to_owned()]);

    // The provider later reports the same message: it is recognized, not duplicated.
    let echo = PlatformMessage {
        remote_id: "sms:100".into(),
        sender_remote_id: None,
        sent_at_ms: message.sent_at_ms,
        content: MessageContent::Text { text: "On se voit à 18 h".into() },
        state: DeliveryState::Delivered,
        reply_to: Some("sms:1".into()),
        reactions: Vec::new(),
    };
    assert_eq!(core.import_platform_messages(reference.clone(), vec![echo]).unwrap(), 0);
    let messages = core.messages(reference.clone(), None, 10).unwrap();
    assert_eq!(messages.len(), 1);
    assert_eq!(messages[0].state, DeliveryState::Delivered);
    assert!(recorder.changes.lock().unwrap().contains(&CoreChange::Conversation { reference }));
}

#[test]
fn media_for_a_platform_transport_carries_its_bytes() {
    let core = core();
    let transport = Arc::new(ImmediateTransport { core: Mutex::new(Some(core.clone())), sent: Mutex::new(Vec::new()) });
    core.register_transport(ServiceKind::Sms, transport.clone());
    let reference = sms_conversation(&core);
    let media = OutgoingMedia {
        kind: ContentKind::Photo,
        mime_type: "image/jpeg".into(),
        file_name: Some("photo.jpg".into()),
        data: vec![0xFF, 0xD8, 0xFF, 0xD9],
        width: Some(2),
        height: Some(2),
        duration_ms: None,
        waveform: Vec::new(),
        local_uri: None,
    };
    let message = core.send_media(reference, media, None).unwrap();
    assert_eq!(message.state, DeliveryState::Sent);
    let sent = transport.sent.lock().unwrap();
    assert_eq!(sent[0].media.as_deref(), Some(&[0xFF, 0xD8, 0xFF, 0xD9][..]));
    assert!(matches!(&sent[0].content, MessageContent::Media { attachments, .. } if attachments[0].mime_type == "image/jpeg"));
}

#[test]
fn failed_message_is_retried_and_restart_marks_in_flight_as_uncertain() {
    let core = core();
    let reference = sms_conversation(&core);
    let failed = core.send_text(reference.clone(), "Hello".into(), None).unwrap();
    assert!(core.retry(failed.id.clone()).is_ok());
    // Still no transport: it fails again rather than staying queued.
    assert!(matches!(core.messages(reference.clone(), None, 1).unwrap()[0].state, DeliveryState::Failed { .. }));

    let store = core.store();
    let stuck = Message {
        id: MessageId("stuck".into()),
        conversation: conversation_key(&reference).unwrap(),
        remote_id: None,
        sender: Sender::Me,
        sent_at_ms: 99,
        body: MessageBody::Text { text: "…".into() },
        state: MessageState::Sending,
        reply_to: None,
        reactions: Vec::new(),
    };
    store.insert_message(&stuck).unwrap();
    drop(store);
    core.resume_outgoing().unwrap();
    assert_eq!(core.store().message(&stuck.id).unwrap().unwrap().state, MessageState::Uncertain);
}

#[test]
fn mark_read_and_account_removal() {
    let core = core();
    let reference = sms_conversation(&core);
    assert_eq!(core.inbox(InboxFilterRecord::All, None, false).unwrap()[0].unread_count, 1);
    core.mark_read(reference.clone()).unwrap();
    assert_eq!(core.inbox(InboxFilterRecord::All, None, false).unwrap()[0].unread_count, 0);
    assert_eq!(
        core.inbox(InboxFilterRecord::Service { service: ServiceKind::Signal }, None, false).unwrap().len(),
        0
    );
    core.remove_account(reference.account_id).unwrap();
    assert!(core.inbox(InboxFilterRecord::All, None, false).unwrap().is_empty());
    assert!(core.accounts().unwrap().is_empty());
}

#[test]
fn instagram_events_build_the_inbox_and_settle_sent_messages() {
    use messenfeur_instagram::Event;
    let core = core();
    let slot: std::sync::Arc<std::sync::Mutex<Option<AccountId>>> = Default::default();
    let event = |json: &str| serde_json::from_str::<Event>(json).unwrap();

    // Events before the session are ignored: the account is not known yet.
    core.apply_instagram_event(&slot, event(r#"{"type":"threads","threads":[]}"#));
    core.apply_instagram_event(&slot, event(r#"{"type":"session","session":{"fbid":"1001","username":"me","name":"Moi","cookies":{}}}"#));
    let accounts = core.accounts().unwrap();
    assert_eq!(accounts[0].id, "instagram:1001");
    assert_eq!(accounts[0].handle.as_deref(), Some("@me"));
    let account = AccountId::parse("instagram:1001").unwrap();
    assert!(core.store().secret(&account).unwrap().is_some());

    core.apply_instagram_event(&slot, event(r#"{"type":"threads","threads":[{"id":"t1","participants":[{"id":"2002","username":"alice","name":"Alice"}],
        "last_activity_ms":2000,"unread_count":1,"messages":[{"id":"mid.1","sender":"2002","timestamp_ms":2000,"kind":"text","text":"Salut"}],
        "read_watermarks":{"2002":1500,"1001":1000}}]}"#));
    let inbox = core.inbox(InboxFilterRecord::Service { service: ServiceKind::Instagram }, None, false).unwrap();
    assert_eq!(inbox[0].title, "Alice");
    assert_eq!(inbox[0].unread_count, 1);
    let reference = inbox[0].reference.clone();

    // Sending without a connected client fails visibly, but the message keeps its otid id.
    let sent = core.send_text(reference.clone(), "On y va ?".into(), None).unwrap();
    assert!(sent.id.starts_with("instagram-otid:"));
    let otid = sent.id.trim_start_matches("instagram-otid:").to_owned();
    // The echo of that message settles it instead of adding a copy.
    core.apply_instagram_event(&slot, event(&format!(
        r#"{{"type":"messages","thread":"t1","messages":[{{"id":"mid.2","otid":"{otid}","sender":"1001","from_me":true,"timestamp_ms":3000,"kind":"text","text":"On y va ?"}}]}}"#
    )));
    let messages = core.messages(reference.clone(), None, 10).unwrap();
    assert_eq!(messages.len(), 2);
    assert_eq!(messages[0].remote_id.as_deref(), Some("mid.2"));
    assert_eq!(messages[0].state, DeliveryState::Sent);

    // Alice reads it.
    core.apply_instagram_event(&slot, event(r#"{"type":"read_receipt","thread":"t1","participant":"2002","timestamp_ms":3500}"#));
    assert_eq!(core.messages(reference.clone(), None, 1).unwrap()[0].state, DeliveryState::Read);

    // A new message counts as unread; an edit and a deletion apply by service id.
    core.apply_instagram_event(&slot, event(r#"{"type":"messages","thread":"t1","unread":true,"messages":[{"id":"mid.3","sender":"2002","timestamp_ms":4000,"kind":"text","text":"Oui"}]}"#));
    assert_eq!(core.inbox(InboxFilterRecord::All, None, false).unwrap()[0].unread_count, 2);
    core.apply_instagram_event(&slot, event(r#"{"type":"message_edited","thread":"t1","message_id":"mid.3","text":"Oui !"}"#));
    assert_eq!(core.messages(reference.clone(), None, 1).unwrap()[0].content, MessageContent::Text { text: "Oui !".into() });
    core.apply_instagram_event(&slot, event(r#"{"type":"message_deleted","thread":"t1","message_id":"mid.3"}"#));
    assert_eq!(core.messages(reference.clone(), None, 10).unwrap().len(), 2);

    // Reactions apply by service id; the account's own comes back without a sender.
    core.apply_instagram_event(&slot, event(r#"{"type":"reaction","thread":"t1","message_id":"mid.2","sender":"2002","emoji":"❤️"}"#));
    core.apply_instagram_event(&slot, event(r#"{"type":"reaction","thread":"t1","message_id":"mid.2","sender":"1001","emoji":"😂"}"#));
    let reactions = &core.messages(reference.clone(), None, 1).unwrap()[0].reactions;
    assert_eq!(reactions.len(), 2);
    assert!(reactions.contains(&ReactionRecord { sender_remote_id: None, emoji: "😂".into() }));
    core.apply_instagram_event(&slot, event(r#"{"type":"reaction","thread":"t1","message_id":"mid.2","sender":"2002","emoji":""}"#));
    assert_eq!(core.messages(reference.clone(), None, 1).unwrap()[0].reactions.len(), 1);

    // A reply names the message it answers, with its preview when it is stored.
    core.apply_instagram_event(&slot, event(r#"{"type":"messages","thread":"t1","messages":[{"id":"mid.4","sender":"2002","timestamp_ms":5000,"kind":"text","text":"Vers 18 h","reply_to":"mid.2"}]}"#));
    let reply = core.messages(reference, None, 1).unwrap()[0].reply_to.clone().unwrap();
    assert!(reply.found);
    assert_eq!((reply.sender_remote_id, reply.preview.as_str()), (None, "On y va ?"));
}

#[test]
fn a_messenger_session_becomes_a_messenger_account_with_its_own_inbox() {
    use messenfeur_instagram::Event;
    let core = core();
    let recorder = Arc::new(Recorder::default());
    core.add_observer(recorder.clone());
    let slot: std::sync::Arc<std::sync::Mutex<Option<AccountId>>> = Default::default();
    let event = |json: &str| serde_json::from_str::<Event>(json).unwrap();

    // Messenger has names and no usernames; the session says which platform it belongs to.
    core.apply_instagram_event(&slot, event(r#"{"type":"session","session":{"platform":"messenger","fbid":"1000","name":"Synthetic Me","cookies":{}}}"#));
    let accounts = core.accounts().unwrap();
    assert_eq!(accounts[0].id, "messenger:1000");
    assert_eq!(accounts[0].service, ServiceKind::Messenger);
    assert_eq!((accounts[0].display_name.as_str(), accounts[0].handle.as_deref()), ("Synthetic Me", None));

    core.apply_instagram_event(&slot, event(r#"{"type":"threads","threads":[{"id":"2000","title":"Ada Example","participants":[{"id":"2000","name":"Ada Example"}],
        "last_activity_ms":2000,"unread_count":1,"read_watermarks":{}}]}"#));
    core.apply_instagram_event(&slot, event(r#"{"type":"messages","thread":"2000","unread":true,"messages":[{"id":"mid.1","sender":"2000","timestamp_ms":2000,"kind":"text","text":"MS-TEST-1"}]}"#));
    let inbox = core.inbox(InboxFilterRecord::Service { service: ServiceKind::Messenger }, None, false).unwrap();
    assert_eq!(inbox.len(), 1);
    assert_eq!(inbox[0].title, "Ada Example");
    assert!(core.inbox(InboxFilterRecord::Service { service: ServiceKind::Instagram }, None, false).unwrap().is_empty());
    let reference = inbox[0].reference.clone();

    // Typing and seen reach the app as for Instagram.
    core.apply_instagram_event(&slot, event(r#"{"type":"typing","thread":"2000","sender":"2000","active":true}"#));
    assert!(recorder.changes.lock().unwrap().iter().any(|change| matches!(change, CoreChange::Typing { active: true, .. })));
    let sent = core.send_text(reference.clone(), "MS-TEST-2".into(), None).unwrap();
    let otid = sent.id.trim_start_matches("instagram-otid:").to_owned();
    core.apply_instagram_event(&slot, event(&format!(
        r#"{{"type":"messages","thread":"2000","messages":[{{"id":"mid.2","otid":"{otid}","sender":"1000","from_me":true,"timestamp_ms":3000,"kind":"text","text":"MS-TEST-2"}}]}}"#
    )));
    core.apply_instagram_event(&slot, event(r#"{"type":"read_receipt","thread":"2000","participant":"2000","timestamp_ms":3500}"#));
    let messages = core.messages(reference, None, 10).unwrap();
    assert_eq!(messages.len(), 2);
    assert_eq!(messages[0].state, DeliveryState::Read);
}

#[test]
fn an_ended_session_and_flags_from_another_device_do_not_lock_the_store() {
    use messenfeur_instagram::{Event, InstagramError};
    let (done, finished) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        let core = core();
        let slot: std::sync::Arc<std::sync::Mutex<Option<AccountId>>> = Default::default();
        let event = |json: &str| serde_json::from_str::<Event>(json).unwrap();
        core.apply_instagram_event(&slot, event(r#"{"type":"session","session":{"fbid":"1001","username":"me","name":"Moi","cookies":{}}}"#));
        core.apply_instagram_event(&slot, event(r#"{"type":"threads","threads":[{"id":"t1","participants":[{"id":"2002","username":"alice"}],"last_activity_ms":1}]}"#));
        core.apply_instagram_event(&slot, event(r#"{"type":"thread_muted","thread":"t1","muted":true}"#));
        core.apply_instagram_event(&slot, event(r#"{"type":"thread_pinned","thread":"t1","pinned":true}"#));
        core.apply_instagram_event(&slot, event(r#"{"type":"auth_error","error":{"message":"ended"}}"#));
        let account = AccountId::parse("instagram:1001").unwrap();
        core.instagram_failed(&account, &InstagramError::SessionEnded("sessionid cookie was deleted".into()));
        let summary = &core.inbox(InboxFilterRecord::All, None, false).unwrap()[0];
        done.send((summary.muted, summary.pinned, matches!(core.accounts().unwrap()[0].status, AccountStatus::Active))).unwrap();
    });
    let (muted, pinned, active) = finished.recv_timeout(std::time::Duration::from_secs(10)).expect("the store stayed locked");
    assert!(muted && pinned);
    assert!(!active);
}

mod signal_events {
    use super::*;
    use messenfeur_model::{AccountId, ConversationKey, Message, MessageBody, MessageId, MessageState, Sender};
    use messenfeur_signal::{ConversationInfo, Person, Update};

    const ME: &str = "11111111-1111-4111-8111-111111111111";
    const ALICE: &str = "22222222-2222-4222-8222-222222222222";

    fn signal_core() -> (Arc<MessenfeurCore>, AccountId, Arc<Recorder>) {
        let core = core();
        let recorder = Arc::new(Recorder::default());
        core.add_observer(recorder.clone());
        let account = core
            .upsert_platform_account(ServiceKind::Signal, ME.into(), "Me".into(), Some("+33600000000".into()), AccountStatus::Active)
            .unwrap();
        (core, AccountId::parse(&account.id).unwrap(), recorder)
    }

    #[test]
    fn the_conversations_handed_to_a_connecting_account_are_read_without_waiting() {
        // Connecting a linked account read the database twice in one expression and waited for
        // itself: linking never ended and the app froze at every start.
        let (core, account, _) = signal_core();
        signal::apply_for_test(&core, &account, vec![Update::Message { message: incoming(&account, ALICE, 1000, "Hi"), group: None, expires_in_secs: 0 }]).unwrap();
        let (done, wait) = std::sync::mpsc::channel();
        let reader = Arc::clone(&core);
        let account_id = account.clone();
        std::thread::spawn(move || {
            let _ = done.send(reader.signal_conversations(&account_id).unwrap());
        });
        let conversations = wait.recv_timeout(std::time::Duration::from_secs(10)).expect("signal_conversations did not return");
        assert_eq!(conversations, vec![ALICE.to_string()]);
    }

    #[test]
    fn the_accounts_own_conversation_is_note_to_self() {
        let (core, account, _) = signal_core();
        signal::apply_for_test(
            &core,
            &account,
            vec![
                Update::Message { message: incoming(&account, ME, 1000, "Groceries"), group: None, expires_in_secs: 0 },
                Update::Message { message: incoming(&account, ALICE, 2000, "Hi"), group: None, expires_in_secs: 0 },
            ],
        )
        .unwrap();
        let own = core.conversation(ConversationRef { account_id: account.to_string(), remote_id: ME.into() }).unwrap().unwrap();
        assert!(own.note_to_self);
        let other = core.conversation(ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() }).unwrap().unwrap();
        assert!(!other.note_to_self);
    }

    fn incoming(account: &AccountId, author: &str, at: i64, text: &str) -> Message {
        let remote = format!("{author}:{at}");
        Message {
            id: MessageId(format!("signal:{remote}")),
            conversation: ConversationKey::new(account.clone(), author),
            remote_id: Some(remote),
            sender: if author == ME { Sender::Me } else { Sender::Participant(author.into()) },
            sent_at_ms: at,
            body: MessageBody::Text { text: text.into() },
            state: if author == ME { MessageState::Sent } else { MessageState::Received },
            reply_to: None,
            reactions: Vec::new(),
        }
    }

    #[test]
    fn incoming_messages_create_the_conversation_and_count_unread() {
        let (core, account, recorder) = signal_core();
        let changes = signal::apply_for_test(
            &core,
            &account,
            vec![Update::Message { message: incoming(&account, ALICE, 100, "Hello raven"), group: None, expires_in_secs: 0 }],
        )
        .unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        assert!(changes.contains(&CoreChange::Incoming { reference: reference.clone() }));
        let summary = core.conversation(reference.clone()).unwrap().unwrap();
        assert_eq!(summary.unread_count, 1);

        // Names arrive afterwards and replace the bare ACI.
        signal::conversations_for_test(
            &core,
            &account,
            vec![ConversationInfo {
                remote_id: ALICE.into(),
                group: false,
                title: None,
                participants: vec![Person { aci: ALICE.into(), name: Some("Alice".into()), phone_number: Some("+33600000001".into()), avatar_ref: None }],
                expire_secs: 604800,
                known: true,
            }],
        )
        .unwrap();
        let summary = core.conversation(reference.clone()).unwrap().unwrap();
        assert_eq!(summary.title, "Alice");
        assert_eq!(summary.unread_count, 1, "a description keeps the unread count");
        assert_eq!(core.disappearing_timer(reference.clone()).unwrap(), 604800);
        drop(recorder);

        // Read on the phone: the unread count clears here too.
        signal::apply_for_test(&core, &account, vec![Update::ReadElsewhere { targets: vec![format!("{ALICE}:100")] }]).unwrap();
        assert_eq!(core.conversation(reference).unwrap().unwrap().unread_count, 0);
    }

    #[test]
    fn receipts_reactions_edits_and_deletions_apply_to_stored_messages() {
        let (core, account, _) = signal_core();
        let mine = incoming(&account, ME, 200, "Sent from my phone");
        let mut in_alice = mine.clone();
        in_alice.conversation = ConversationKey::new(account.clone(), ALICE);
        signal::apply_for_test(&core, &account, vec![Update::Message { message: in_alice, group: None, expires_in_secs: 0 }]).unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        assert_eq!(core.conversation(reference.clone()).unwrap().unwrap().unread_count, 0, "own messages are not unread");

        let target = format!("{ME}:200");
        signal::apply_for_test(
            &core,
            &account,
            vec![
                Update::Receipt { from: ALICE.into(), read: false, targets: vec![target.clone()] },
                Update::Receipt { from: ALICE.into(), read: true, targets: vec![target.clone()] },
                Update::Receipt { from: ALICE.into(), read: false, targets: vec![target.clone()] },
                Update::Reaction { conversation: ConversationKey::new(account.clone(), ALICE), target: target.clone(), sender: Sender::Participant(ALICE.into()), emoji: Some("❤️".into()) },
                Update::Edited {
                    conversation: ConversationKey::new(account.clone(), ALICE),
                    target: target.clone(),
                    text: "Sent, then edited".into(),
                    revision: Some(format!("{ME}:777")),
                },
                // Signal names the edited message by its revision from then on.
                Update::Reaction {
                    conversation: ConversationKey::new(account.clone(), ALICE),
                    target: format!("{ME}:777"),
                    sender: Sender::Me,
                    emoji: Some("👍".into()),
                },
            ],
        )
        .unwrap();
        let messages = core.messages(reference.clone(), None, 10).unwrap();
        assert_eq!(messages.len(), 1);
        assert_eq!(messages[0].state, DeliveryState::Read, "a late delivery receipt does not hide the read one");
        assert_eq!(messages[0].reactions.len(), 2);
        assert!(matches!(&messages[0].content, MessageContent::Text { text } if text == "Sent, then edited"));

        // Deleted on the account's phone, by its latest revision.
        let _ = target;
        signal::apply_for_test(&core, &account, vec![Update::DeletedElsewhere { targets: vec![format!("{ME}:777")] }]).unwrap();
        assert!(core.messages(reference, None, 10).unwrap().is_empty());
    }

    #[test]
    fn sending_without_a_connection_fails_visibly_with_a_signal_id() {
        let (core, account, _) = signal_core();
        signal::apply_for_test(&core, &account, vec![Update::Message { message: incoming(&account, ALICE, 100, "Hi"), group: None, expires_in_secs: 0 }]).unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        let sent = core.send_text(reference, "Reply".into(), None).unwrap();
        assert!(matches!(sent.state, DeliveryState::Failed { .. }));
        let remote = sent.remote_id.unwrap();
        assert!(remote.starts_with(&format!("{ME}:")), "Signal messages are keyed by author and timestamp");
        assert_eq!(remote, format!("{ME}:{}", sent.sent_at_ms));
    }


    fn info(remote_id: &str, known: bool) -> ConversationInfo {
        ConversationInfo {
            remote_id: remote_id.into(),
            group: false,
            title: None,
            participants: vec![Person { aci: remote_id.into(), name: Some("Stranger".into()), phone_number: None, avatar_ref: None }],
            expire_secs: 0,
            known,
        }
    }

    #[test]
    fn strangers_start_as_message_requests_until_accepted() {
        let (core, account, _) = signal_core();
        signal::apply_for_test(&core, &account, vec![Update::Message { message: incoming(&account, ALICE, 100, "Hello?"), group: None, expires_in_secs: 0 }]).unwrap();
        signal::conversations_for_test(&core, &account, vec![info(ALICE, false)]).unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        assert!(core.inbox(InboxFilterRecord::All, None, false).unwrap().is_empty());
        assert_eq!(core.message_requests().unwrap().len(), 1);

        // Accepted on the phone: it joins the inbox and stays there.
        signal::apply_for_test(
            &core,
            &account,
            vec![Update::RequestAnswered { conversation: ConversationKey::new(account.clone(), ALICE), answer: messenfeur_signal::RequestAnswer::Accept }],
        )
        .unwrap();
        signal::conversations_for_test(&core, &account, vec![info(ALICE, false)]).unwrap();
        assert!(core.message_requests().unwrap().is_empty());
        assert_eq!(core.inbox(InboxFilterRecord::All, None, false).unwrap().len(), 1);
        drop(reference);
    }

    #[test]
    fn polls_count_votes_and_close() {
        let (core, account, _) = signal_core();
        let mut poll = incoming(&account, ALICE, 100, "");
        poll.body = MessageBody::Poll { question: "Dinner?".into(), options: vec!["Soup".into(), "Salad".into()], multiple: true, ended: false };
        let conversation = ConversationKey::new(account.clone(), ALICE);
        let target = format!("{ALICE}:100");
        signal::apply_for_test(
            &core,
            &account,
            vec![
                Update::Message { message: poll, group: None, expires_in_secs: 0 },
                Update::PollVote { conversation: conversation.clone(), target: target.clone(), voter: Sender::Participant(ALICE.into()), options: vec![0, 1], vote_count: 1 },
                Update::PollVote { conversation: conversation.clone(), target: target.clone(), voter: Sender::Me, options: vec![1], vote_count: 1 },
            ],
        )
        .unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        let MessageContent::Poll { options, ended, .. } = core.messages(reference.clone(), None, 1).unwrap()[0].content.clone() else { panic!("a poll") };
        assert!(!ended);
        assert_eq!(options[0].voters, vec![Some(ALICE.to_string())]);
        assert_eq!(options[1].voters.len(), 2);
        assert!(options[1].voters.contains(&None));

        signal::apply_for_test(&core, &account, vec![Update::PollEnded { conversation, target }]).unwrap();
        assert!(matches!(core.messages(reference, None, 1).unwrap()[0].content, MessageContent::Poll { ended: true, .. }));
    }

    #[test]
    fn view_once_and_calls_from_other_devices() {
        use messenfeur_model::{Attachment, ContentKind, EphemeralView};
        let (core, account, _) = signal_core();
        // A view-once photo opened on the phone can no longer be opened here.
        let remote_id = format!("{ALICE}:900");
        let photo = Attachment {
            kind: ContentKind::Photo,
            mime_type: "image/jpeg".into(),
            file_name: None,
            size_bytes: Some(10),
            width: None,
            height: None,
            duration_ms: None,
            local_uri: None,
            remote_ref: Some("cdn".into()),
            preview_ref: None,
        };
        let message = Message {
            id: MessageId(format!("signal:{remote_id}")),
            conversation: ConversationKey::new(account.clone(), ALICE),
            remote_id: Some(remote_id.clone()),
            sender: Sender::Participant(ALICE.into()),
            sent_at_ms: 900,
            body: MessageBody::Ephemeral { video: false, view: EphemeralView::Once, media: Some(photo), views: 0 },
            state: MessageState::Received,
            reply_to: None,
            reactions: Vec::new(),
        };
        signal::apply_for_test(&core, &account, vec![Update::Message { message: message.clone(), group: None, expires_in_secs: 0 }]).unwrap();
        signal::apply_for_test(&core, &account, vec![Update::ViewedElsewhere { targets: vec![remote_id] }]).unwrap();
        assert!(!core.store().message(&message.id).unwrap().unwrap().body.can_open_ephemeral());

        // A call missed on every device shows in the conversation and counts as unread.
        let conversation = ConversationKey::new(account.clone(), ALICE);
        signal::apply_for_test(
            &core,
            &account,
            vec![Update::CallEvent { conversation, call_id: 42, at_ms: 1000, video: true, incoming: true, outcome: Some(messenfeur_model::CallOutcome::Missed) }],
        )
        .unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        let messages = core.messages(reference.clone(), None, 10).unwrap();
        assert!(matches!(messages[0].content, MessageContent::Call { video: true, outcome: CallOutcomeRecord::Missed }));
        // The call and the view-once photo.
        assert_eq!(core.conversation(reference).unwrap().unwrap().unread_count, 2);
    }

    #[test]
    fn call_signaling_reaches_the_app() {
        use messenfeur_signal::proto::{CallMessage, call_message};
        let (_core, account, _) = signal_core();
        let signal = messenfeur_signal::CallSignal {
            peer: ALICE.into(),
            device: 2,
            server_ms: 5,
            message: CallMessage {
                offer: Some(call_message::Offer { id: Some(7), r#type: Some(call_message::offer::Type::OfferVideoCall as i32), opaque: Some(vec![1, 2]) }),
                ice_update: vec![call_message::IceUpdate { id: Some(7), opaque: Some(vec![3]) }, call_message::IceUpdate { id: Some(7), opaque: Some(vec![4]) }],
                ..Default::default()
            },
        };
        let records = crate::signal_features::call_records(&account, signal);
        assert_eq!(records.len(), 2);
        assert_eq!(records[0].kind, crate::CallSignalKind::Offer { video: true, opaque: vec![1, 2] });
        assert_eq!(records[1].kind, crate::CallSignalKind::Ice { candidates: vec![vec![3], vec![4]] });
        assert!(records.iter().all(|record| record.call_id == 7 && record.device == 2 && record.peer == ALICE));
    }

    #[test]
    fn disappearing_incoming_messages_wait_until_read() {
        let (core, account, _) = signal_core();
        signal::apply_for_test(&core, &account, vec![Update::Message { message: incoming(&account, ALICE, 100, "Soon gone"), group: None, expires_in_secs: 30 }]).unwrap();
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ALICE.into() };
        assert_eq!(core.messages(reference.clone(), None, 10).unwrap()[0].expires_at_ms, None);
        core.mark_read(reference.clone()).unwrap();
        let expires = core.messages(reference, None, 10).unwrap()[0].expires_at_ms.expect("counting down once read");
        assert!(expires > now_ms() + 25_000 && expires <= now_ms() + 30_000);
    }
}

#[test]
fn recorder_levels_become_a_waveform() {
    assert_eq!(crate::waveform_levels(&[]), None);
    let levels = crate::waveform_levels(&[0.1, 0.5, 0.25]).unwrap();
    assert_eq!(levels.len(), crate::WAVEFORM_BARS);
    assert_eq!(*levels.iter().max().unwrap(), 255);
    let long: Vec<f32> = (0..300).map(|i| (i % 10) as f32 / 10.0).collect();
    assert_eq!(crate::waveform_levels(&long).unwrap().len(), crate::WAVEFORM_BARS);
}

#[test]
fn telegram_updates_become_conversations_and_messages() {
    use serde_json::json;
    let core = core();
    let account = messenfeur_model::AccountId::new(messenfeur_model::Service::Telegram, "1001");
    let stored_account = messenfeur_model::Account {
        id: account.clone(),
        service: messenfeur_model::Service::Telegram,
        display_name: "Test".into(),
        handle: None,
        state: messenfeur_model::AccountState::Active,
    };
    core.store().upsert_account(&stored_account, 0).unwrap();
    let apply = |update: serde_json::Value| crate::telegram::apply_update_for_test(&core, &account, update).unwrap();
    apply(json!({ "@type": "updateUser", "user": { "id": 42, "first_name": "Ada", "last_name": "Example", "usernames": { "active_usernames": ["ada_ex"] } } }));
    apply(json!({ "@type": "updateNewChat", "chat": {
        "id": 42, "type": { "@type": "chatTypePrivate", "user_id": 42 }, "title": "Ada Example",
        "positions": [{ "list": { "@type": "chatListMain" }, "order": "100", "is_pinned": false }],
        "unread_count": 0, "notification_settings": { "mute_for": 0 }
    } }));
    let changes = apply(json!({ "@type": "updateNewMessage", "message": {
        "id": 2048, "chat_id": 42, "date": 1764547200, "is_outgoing": false,
        "sender_id": { "@type": "messageSenderUser", "user_id": 42 },
        "content": { "@type": "messageText", "text": { "text": "TG-CORE-1" } }
    } }));
    assert!(changes.iter().any(|change| matches!(change, CoreChange::Incoming { .. })));
    apply(json!({ "@type": "updateChatReadInbox", "chat_id": 42, "last_read_inbox_message_id": 0, "unread_count": 1 }));

    let reference = ConversationRef { account_id: account.to_string(), remote_id: "42".into() };
    let conversation = core.conversation(reference.clone()).unwrap().unwrap();
    assert_eq!(conversation.title, "Ada Example");
    assert_eq!(conversation.unread_count, 1);
    assert_eq!(conversation.participants[0].handle.as_deref(), Some("@ada_ex"));

    // A message sent from Messenfeur: stored first, then named by TDLib's temporary id, then
    // by the server's.
    let sent = core.send_text(reference.clone(), "TG-CORE-2".into(), None).unwrap();
    let local = MessageId(sent.id.clone());
    let session = core.telegram.session(&account).unwrap();
    core.apply_telegram_response(&session, &format!("send:{}", sent.id), &json!({ "@type": "message", "id": 1, "chat_id": 42 })).unwrap();
    assert_eq!(core.store().message(&local).unwrap().unwrap().remote_id.as_deref(), Some("42:1"));
    apply(json!({ "@type": "updateMessageSendSucceeded", "old_message_id": 1, "message": {
        "id": 3072, "chat_id": 42, "date": 1764547300, "is_outgoing": true,
        "sender_id": { "@type": "messageSenderUser", "user_id": 1001 },
        "content": { "@type": "messageText", "text": { "text": "TG-CORE-2" } }
    } }));
    let stored = core.store().message(&local).unwrap().unwrap();
    assert_eq!((stored.remote_id.as_deref(), stored.state.clone()), (Some("42:3072"), MessageState::Sent));
    apply(json!({ "@type": "updateChatReadOutbox", "chat_id": 42, "last_read_outbox_message_id": 3072 }));
    assert_eq!(core.store().message(&local).unwrap().unwrap().state, MessageState::Read);

    apply(json!({ "@type": "updateDeleteMessages", "chat_id": 42, "message_ids": [2048], "is_permanent": true, "from_cache": false }));
    let messages = core.messages(reference, None, 10).unwrap();
    assert_eq!(messages.len(), 1);
    assert_eq!(messages[0].id, sent.id);
}

#[test]
fn spaces_and_looks_through_the_interface() {
    let core = core();
    let reference = sms_conversation(&core);
    let work = core.save_space(None, "Work".into(), "icon:work".into(), 0xFF2F80ED).unwrap();
    assert!(core.save_space(None, "   ".into(), "x".into(), 0).is_err());
    core.set_conversation_space(reference.clone(), Some(work.id.clone())).unwrap();
    let inbox = core.space_inbox(InboxFilterRecord::All, None, false, Some(work.id.clone())).unwrap();
    assert_eq!(inbox.len(), 1);
    assert_eq!(inbox[0].space_id.as_deref(), Some(work.id.as_str()));
    assert_eq!(core.conversation(reference.clone()).unwrap().unwrap().space_id.as_deref(), Some(work.id.as_str()));
    core.delete_space(work.id.clone()).unwrap();
    assert!(core.spaces().unwrap().is_empty());
    assert_eq!(core.space_inbox(InboxFilterRecord::All, None, false, None).unwrap()[0].space_id, None);

    // No look by default; choices stay on this device and SMS has no shared theme.
    let appearance = core.conversation_appearance(reference.clone()).unwrap();
    assert_eq!(appearance.dark, LookRecord { bubbles: None, wallpaper: None });
    assert!(!appearance.can_share);
    core.set_conversation_appearance(reference.clone(), Some("messenfeur:wave".into()), Some("palette:gold".into()), None).unwrap();
    let appearance = core.conversation_appearance(reference.clone()).unwrap();
    assert_eq!(appearance.dark.bubbles.unwrap().outgoing[0], 0xFFFF_C83D);
    assert!(matches!(appearance.dark.wallpaper, Some(WallpaperRecord::Picture { ref reference, .. }) if reference == "asset:wallpapers/wave.jpg"));
    assert!(core.set_conversation_appearance(reference.clone(), Some("unknown".into()), None, None).is_err());
    assert!(core.set_shared_theme(reference.clone(), "instagram:1".into()).is_err());

    let photo = core.add_wallpaper_photo(vec![1, 2, 3], "image/jpeg".into()).unwrap();
    core.set_conversation_appearance(reference.clone(), None, None, Some(photo.clone())).unwrap();
    assert_eq!(core.load_media(format!("wallpaper-image:{photo}")).unwrap(), vec![1, 2, 3]);
    assert!(core.keep_wallpaper_image("photo:x".into(), vec![1], "image/jpeg".into()).is_err(), "only theme backgrounds are kept this way");
}
