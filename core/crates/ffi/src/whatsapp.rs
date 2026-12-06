//! WhatsApp accounts in the core.
//!
//! Each account is a companion device of the person's phone, linked with a QR code or a
//! pairing code, as WhatsApp Web is. Its whatsmeow store is `whatsapp-<id>.db` next to
//! `messenfeur.db`, encrypted with a random key kept in the account's secret. The Go client
//! reports events from its own threads; one worker applies them to the store, in order.

use crate::{AccountRecord, ContactRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessenfeurCore, now_ms};
use messenfeur_model::{
    Account, AccountId, AccountState, Conversation, ConversationKey, ConversationKind, EventKind, Message, MessageBody,
    MessageId, MessageState, Participant, Sender, Service,
};
use messenfeur_store::InsertOutcome;
use messenfeur_whatsapp::{Chat, LinkResult, SendResult, WaEvent, WaMessage, WhatsAppClient, WhatsAppError, mapping};
use serde_json::json;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc::{Receiver, Sender as Channel, channel};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, Weak};
use std::time::Duration;
use zeroize::Zeroizing;

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

pub(crate) fn whatsapp_error(error: WhatsAppError) -> CoreError {
    match error {
        WhatsAppError::Network(detail) => CoreError::Network { detail },
        WhatsAppError::Invalid(detail) => CoreError::InvalidArgument { detail },
        WhatsAppError::SessionEnded(detail) | WhatsAppError::Service(detail) => CoreError::Service { detail },
    }
}

/// What Messenfeur keeps to reopen an account: its store's file name and key.
#[derive(serde::Serialize, serde::Deserialize)]
struct Secret {
    store: String,
    key: Vec<u8>,
}

impl Drop for Secret {
    fn drop(&mut self) {
        zeroize::Zeroize::zeroize(&mut self.key);
    }
}

/// One Go client and what the worker learned from it.
pub(crate) struct Session {
    id: u64,
    client: WhatsAppClient,
    store: PathBuf,
    account: Mutex<Option<AccountId>>,
    /// Set when Messenfeur itself ends the session.
    closing: AtomicBool,
    /// Conversations whose picture was asked for in this process.
    pictures: Mutex<std::collections::HashSet<String>>,
}

impl Session {
    fn account(&self) -> Option<AccountId> {
        lock(&self.account).clone()
    }
}

/// Where linking a new device stands.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Link {
    Idle,
    Qr(String),
    Code(String),
    Linked(AccountId),
    Failed(String),
}

pub(crate) struct WhatsApp {
    directory: PathBuf,
    next: AtomicU64,
    sessions: Mutex<HashMap<u64, Arc<Session>>>,
    accounts: Mutex<HashMap<AccountId, Arc<Session>>>,
    setup: Mutex<Option<Arc<Session>>>,
    link: Mutex<Link>,
    link_changed: Condvar,
    events: Mutex<Option<Channel<(u64, String)>>>,
    /// The secret of a device being linked, until it becomes an account.
    secrets: Mutex<HashMap<u64, Vec<u8>>>,
    /// Bytes of outgoing media, until the message is sent.
    pub(crate) pending_media: Mutex<HashMap<MessageId, Arc<Vec<u8>>>>,
}

impl WhatsApp {
    pub(crate) fn new(directory: PathBuf) -> WhatsApp {
        WhatsApp {
            directory,
            next: AtomicU64::new(1),
            sessions: Mutex::new(HashMap::new()),
            accounts: Mutex::new(HashMap::new()),
            setup: Mutex::new(None),
            link: Mutex::new(Link::Idle),
            link_changed: Condvar::new(),
            events: Mutex::new(None),
            secrets: Mutex::new(HashMap::new()),
            pending_media: Mutex::new(HashMap::new()),
        }
    }

    pub(crate) fn session(&self, account: &AccountId) -> Option<Arc<Session>> {
        lock(&self.accounts).get(account).cloned()
    }

    pub(crate) fn has_sessions(&self) -> bool {
        !lock(&self.accounts).is_empty()
    }

    /// Asks every account to connect again at once (the network came back).
    pub(crate) fn reconnect(&self) {
        let sessions: Vec<Arc<Session>> = lock(&self.accounts).values().cloned().collect();
        for session in sessions {
            std::thread::spawn(move || {
                let _ = session.client.call::<serde_json::Value>("connect", &json!({}));
            });
        }
    }

    fn open(&self, secret: &Secret) -> CoreResult<Arc<Session>> {
        let key: Zeroizing<[u8; 32]> = Zeroizing::new(
            secret.key.as_slice().try_into().map_err(|_| CoreError::Storage { detail: "WhatsApp key".into() })?,
        );
        let id = self.next.fetch_add(1, Ordering::SeqCst);
        let events = lock(&self.events).clone();
        let handler = Arc::new(move |text: &str| {
            if let Some(events) = &events {
                let _ = events.send((id, text.to_owned()));
            }
        });
        let store = self.directory.join(&secret.store);
        let client = WhatsAppClient::open(&store.to_string_lossy(), &key, handler).map_err(whatsapp_error)?;
        let session = Arc::new(Session {
            id,
            client,
            store,
            account: Mutex::new(None),
            closing: AtomicBool::new(false),
            pictures: Mutex::new(Default::default()),
        });
        lock(&self.sessions).insert(id, Arc::clone(&session));
        Ok(session)
    }

    /// Forgets a session and deletes its store.
    fn discard(&self, session: &Session) {
        session.closing.store(true, Ordering::SeqCst);
        lock(&self.sessions).remove(&session.id);
        for suffix in ["", "-wal", "-shm", "-journal"] {
            let mut path = session.store.clone().into_os_string();
            path.push(suffix);
            let _ = std::fs::remove_file(path);
        }
    }

    fn set_link(&self, state: Link) {
        *lock(&self.link) = state;
        self.link_changed.notify_all();
    }

    fn wait_link(&self, from: &Link, timeout: Duration) -> Link {
        let guard = lock(&self.link);
        let (guard, _) = self.link_changed.wait_timeout_while(guard, timeout, |state| state == from).unwrap_or_else(|p| p.into_inner());
        guard.clone()
    }
}

/// Applies every account's events, in order.
pub(crate) fn start_worker(core: Weak<MessenfeurCore>) {
    let Some(strong) = core.upgrade() else { return };
    let (sender, receiver): (Channel<(u64, String)>, Receiver<(u64, String)>) = channel();
    *lock(&strong.whatsapp.events) = Some(sender);
    drop(strong);
    std::thread::Builder::new()
        .name("whatsapp-events".into())
        .spawn(move || {
            while let Ok((id, text)) = receiver.recv() {
                let Some(core) = core.upgrade() else { return };
                let session = lock(&core.whatsapp.sessions).get(&id).cloned();
                let Some(session) = session else { continue };
                // The event's type and the error only: the rest is messages and numbers.
                let event = match serde_json::from_str::<WaEvent>(&text) {
                    Ok(event) => event,
                    Err(error) => {
                        let kind = serde_json::from_str::<serde_json::Value>(&text)
                            .ok()
                            .and_then(|value| value.get("type").and_then(|kind| kind.as_str()).map(str::to_owned))
                            .unwrap_or_default();
                        crate::diagnostics::report(&format!("WhatsApp event {kind:?} not read: line {}, column {}, {:?}", error.line(), error.column(), error.classify()));
                        continue;
                    }
                };
                let kind = event.kind();
                match core.apply_whatsapp_event(&session, event) {
                    Ok(changes) => core.notify(&changes),
                    Err(error) => crate::diagnostics::report(&format!("WhatsApp {kind} event not applied: {}", mask_numbers(&error.to_string()))),
                }
            }
        })
        .expect("start the WhatsApp event worker");
}

/// Masks runs of six digits or more (phone numbers, ids) in a diagnostic.
fn mask_numbers(text: &str) -> String {
    let mut masked = String::with_capacity(text.len());
    let mut digits = String::new();
    for character in text.chars().chain(std::iter::once(' ')) {
        if character.is_ascii_digit() {
            digits.push(character);
            continue;
        }
        masked.push_str(if digits.len() >= 6 { "#" } else { &digits });
        digits.clear();
        masked.push(character);
    }
    masked.pop();
    masked
}

/// Where linking WhatsApp stands.
#[derive(Debug, Clone, uniffi::Enum)]
pub enum WhatsAppLinkStep {
    /// Scan this code with WhatsApp on the phone (Linked devices). It changes every ~20 s.
    Qr { code: String },
    /// Type this code in WhatsApp on the phone (Linked devices, link with phone number).
    PairingCode { code: String },
    Linked { account: AccountRecord },
    Failed { detail: String },
}

#[uniffi::export]
impl MessenfeurCore {
    /// Starts linking Messenfeur as a device of a WhatsApp account. Without a phone number,
    /// the step is a QR code; with one, a pairing code to type on the phone. Blocks on the
    /// network.
    pub fn whatsapp_link_begin(&self, phone_number: Option<String>) -> CoreResult<WhatsAppLinkStep> {
        let phone = phone_number.filter(|phone| !phone.trim().is_empty());
        let existing = lock(&self.whatsapp.setup).clone();
        let session = match (&existing, &phone) {
            // Switching from QR codes to a pairing code keeps the connection.
            (Some(session), Some(_)) if matches!(*lock(&self.whatsapp.link), Link::Qr(_)) => Arc::clone(session),
            _ => {
                if let Some(old) = lock(&self.whatsapp.setup).take() {
                    let _ = old.client.call::<serde_json::Value>("link.cancel", &json!({}));
                    self.whatsapp.discard(&old);
                }
                let secret = Secret { store: format!("whatsapp-{}.db", uuid::Uuid::new_v4().simple()), key: random_key() };
                let session = self.whatsapp.open(&secret)?;
                // The secret is kept with the account once linked.
                *lock(&self.whatsapp.setup) = Some(Arc::clone(&session));
                lock(&self.whatsapp.secrets).insert(session.id, serde_json::to_vec(&secret).unwrap_or_default());
                session
            }
        };
        self.whatsapp.set_link(Link::Idle);
        let result: LinkResult = session
            .client
            .call("link", &json!({ "phone": phone.clone().unwrap_or_default() }))
            .map_err(whatsapp_error)?;
        if phone.is_some() {
            self.whatsapp.set_link(Link::Code(result.code.clone()));
            return Ok(WhatsAppLinkStep::PairingCode { code: result.code });
        }
        Ok(self.whatsapp_step(self.whatsapp.wait_link(&Link::Idle, Duration::from_secs(30))))
    }

    /// Waits up to 30 s for the next step: a new QR code, the account once linked, or a
    /// failure. Returns the current step when nothing changed.
    pub fn whatsapp_link_wait(&self) -> WhatsAppLinkStep {
        let current = lock(&self.whatsapp.link).clone();
        self.whatsapp_step(self.whatsapp.wait_link(&current, Duration::from_secs(30)))
    }

    /// Stops linking and forgets the half-made device.
    pub fn whatsapp_link_cancel(&self) {
        if let Some(session) = lock(&self.whatsapp.setup).take() {
            let _ = session.client.call::<serde_json::Value>("link.cancel", &json!({}));
            self.whatsapp.discard(&session);
            lock(&self.whatsapp.secrets).remove(&session.id);
        }
        self.whatsapp.set_link(Link::Idle);
    }

    /// Connects the linked WhatsApp accounts. Returns at once; they connect in the background.
    pub fn connect_whatsapp(&self) -> CoreResult<()> {
        let accounts: Vec<Account> = self.store().accounts()?.into_iter().filter(|account| account.id.service() == Service::WhatsApp).collect();
        for account in accounts {
            if account.state != AccountState::Active || self.whatsapp.session(&account.id).is_some() {
                continue;
            }
            let Some(bytes) = self.store().secret(&account.id)? else { continue };
            let Ok(secret) = serde_json::from_slice::<Secret>(&bytes) else { continue };
            let session = self.whatsapp.open(&secret)?;
            *lock(&session.account) = Some(account.id.clone());
            lock(&self.whatsapp.accounts).insert(account.id.clone(), Arc::clone(&session));
            let core = self.this.get().cloned();
            std::thread::spawn(move || {
                let Some(core) = core.and_then(|core| core.upgrade()) else { return };
                if let Err(WhatsAppError::SessionEnded(reason)) = session.client.call::<serde_json::Value>("connect", &json!({})) {
                    core.end_whatsapp(&session, &reason);
                }
            });
        }
        Ok(())
    }

    /// People of the account's address book whose name or number matches. Blocks briefly.
    pub fn whatsapp_search(&self, account_id: String, query: String) -> CoreResult<Vec<ContactRecord>> {
        let session = self.whatsapp_session(&account_id)?;
        let mut people: Vec<messenfeur_whatsapp::Person> =
            session.client.call("contacts", &json!({ "query": query })).map_err(whatsapp_error)?;
        // A full number finds anyone on WhatsApp.
        let digits: String = query.chars().filter(char::is_ascii_digit).collect();
        if people.is_empty() && digits.len() >= 8 {
            if let Some(person) =
                session.client.call::<Option<messenfeur_whatsapp::Person>>("resolve", &json!({ "phone": query })).map_err(whatsapp_error)?
            {
                people.push(person);
            }
        }
        people.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
        Ok(people.into_iter().map(contact_of).collect())
    }

    /// The direct conversation with someone found by search, created if needed.
    pub fn whatsapp_conversation_with(&self, account_id: String, contact: ContactRecord) -> CoreResult<ConversationRef> {
        let account = crate::account_id_of(&account_id)?;
        let key = ConversationKey::new(account.clone(), contact.id.clone());
        let store = self.store();
        if store.conversation(&key)?.is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: ConversationKind::Direct,
                title: None,
                participants: vec![Participant {
                    remote_id: contact.id.clone(),
                    display_name: Some(contact.name.clone()).filter(|name| !name.is_empty()),
                    handle: Some(contact.username.clone()).filter(|handle| !handle.is_empty()),
                    avatar_ref: contact.avatar_url.clone(),
                }],
                last_activity_ms: now_ms(),
                unread_count: 0,
                muted: false,
                pinned: false,
                archived: false,
                request: false,
            })?;
        }
        drop(store);
        self.notify(&[CoreChange::Inbox]);
        Ok((&key).into())
    }

    /// Starts a WhatsApp group. Blocks on the network.
    pub fn whatsapp_create_group(&self, account_id: String, title: String, people: Vec<ContactRecord>) -> CoreResult<ConversationRef> {
        if people.is_empty() || title.trim().is_empty() {
            return Err(CoreError::InvalidArgument { detail: "a group needs a name and someone else".into() });
        }
        let session = self.whatsapp_session(&account_id)?;
        let ids: Vec<&str> = people.iter().map(|person| person.id.as_str()).collect();
        let group: String =
            session.client.call("group.create", &json!({ "title": title.trim(), "people": ids })).map_err(whatsapp_error)?;
        let key = ConversationKey::new(crate::account_id_of(&account_id)?, group);
        {
            let store = self.store();
            if store.conversation(&key)?.is_none() {
                store.upsert_conversation(&Conversation {
                    key: key.clone(),
                    kind: ConversationKind::Group,
                    title: Some(title.trim().to_owned()),
                    participants: people.iter().map(|person| Participant {
                        remote_id: person.id.clone(),
                        display_name: Some(person.name.clone()).filter(|name| !name.is_empty()),
                        handle: Some(person.username.clone()).filter(|handle| !handle.is_empty()),
                        avatar_ref: None,
                    }).collect(),
                    last_activity_ms: now_ms(),
                    unread_count: 0,
                    muted: false,
                    pinned: false,
                    archived: false,
                    request: false,
                })?;
            }
        }
        self.notify(&[CoreChange::Inbox]);
        Ok((&key).into())
    }
}

/// 32 bytes from the system's random source (two v4 UUIDs, as for Telegram's key).
fn random_key() -> Vec<u8> {
    let mut key = Vec::with_capacity(32);
    for _ in 0..2 {
        key.extend_from_slice(uuid::Uuid::new_v4().as_bytes());
    }
    key
}

fn contact_of(person: messenfeur_whatsapp::Person) -> ContactRecord {
    ContactRecord {
        id: person.id.clone(),
        profile_id: person.id,
        username: person.handle.clone(),
        name: if person.name.is_empty() { person.handle } else { person.name },
        avatar_url: None,
        verified: false,
    }
}

impl MessenfeurCore {
    fn whatsapp_step(&self, link: Link) -> WhatsAppLinkStep {
        match link {
            Link::Idle => WhatsAppLinkStep::Failed { detail: "WhatsApp did not answer".into() },
            Link::Qr(code) => WhatsAppLinkStep::Qr { code },
            Link::Code(code) => WhatsAppLinkStep::PairingCode { code },
            Link::Failed(detail) => WhatsAppLinkStep::Failed { detail },
            Link::Linked(id) => match self.store().account(&id) {
                Ok(Some(account)) => WhatsAppLinkStep::Linked { account: account.into() },
                _ => WhatsAppLinkStep::Failed { detail: "the account was not saved".into() },
            },
        }
    }

    pub(crate) fn whatsapp_session(&self, account_id: &str) -> CoreResult<Arc<Session>> {
        let id = crate::account_id_of(account_id)?;
        self.whatsapp.session(&id).ok_or_else(|| CoreError::Network { detail: "WhatsApp is not connected".into() })
    }

    /// The session ended on the phone: the account stays readable until removed.
    fn end_whatsapp(&self, session: &Session, reason: &str) {
        if session.closing.load(Ordering::SeqCst) {
            return;
        }
        let Some(id) = session.account() else { return };
        let stored = self.store().account(&id);
        if let Ok(Some(mut account)) = stored {
            account.state = AccountState::NeedsAttention { reason: format!("WhatsApp: {reason}") };
            let _ = self.store().upsert_account(&account, now_ms());
        }
        lock(&self.whatsapp.accounts).remove(&id);
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
    }

    pub(crate) fn sign_out_whatsapp(&self, id: &AccountId) {
        if let Some(session) = lock(&self.whatsapp.accounts).remove(id) {
            session.closing.store(true, Ordering::SeqCst);
            let _ = session.client.call::<serde_json::Value>("logout", &json!({}));
            self.whatsapp.discard(&session);
        } else if let Ok(Some(bytes)) = self.store().secret(id) {
            // Not connected: delete the store anyway.
            if let Ok(secret) = serde_json::from_slice::<Secret>(&bytes) {
                for suffix in ["", "-wal", "-shm", "-journal"] {
                    let _ = std::fs::remove_file(self.whatsapp.directory.join(format!("{}{suffix}", secret.store)));
                }
            }
        }
    }

    fn complete_whatsapp_link(&self, session: &Arc<Session>, info: &messenfeur_whatsapp::AccountInfo) -> CoreResult<Vec<CoreChange>> {
        let id = AccountId::new(Service::WhatsApp, info.id.clone());
        let secret = lock(&self.whatsapp.secrets).remove(&session.id).ok_or_else(|| CoreError::Storage { detail: "WhatsApp secret".into() })?;
        let account = Account {
            id: id.clone(),
            service: Service::WhatsApp,
            display_name: if info.name.is_empty() { info.phone.clone() } else { info.name.clone() },
            handle: Some(info.phone.clone()).filter(|phone| !phone.is_empty()),
            state: AccountState::Active,
        };
        {
            let store = self.store();
            store.upsert_account(&account, now_ms())?;
            store.set_secret(&id, &secret, now_ms())?;
        }
        *lock(&session.account) = Some(id.clone());
        // A device linked again replaces the old one.
        if let Some(old) = lock(&self.whatsapp.accounts).insert(id.clone(), Arc::clone(session)) {
            if old.id != session.id {
                self.whatsapp.discard(&old);
            }
        }
        lock(&self.whatsapp.setup).take();
        self.whatsapp.set_link(Link::Linked(id));
        Ok(vec![CoreChange::Accounts, CoreChange::Inbox])
    }

    fn apply_whatsapp_event(&self, session: &Arc<Session>, event: WaEvent) -> CoreResult<Vec<CoreChange>> {
        match event {
            WaEvent::Pair { qr } => {
                self.whatsapp.set_link(Link::Qr(qr));
                return Ok(Vec::new());
            }
            WaEvent::Paired { account } => return self.complete_whatsapp_link(session, &account),
            WaEvent::PairCode { code } => {
                if session.account().is_none() {
                    self.whatsapp.set_link(Link::Code(code));
                }
                return Ok(Vec::new());
            }
            WaEvent::PairFailed { message } => {
                if session.account().is_none() {
                    self.whatsapp.set_link(Link::Failed(message));
                }
                return Ok(Vec::new());
            }
            _ => {}
        }
        let Some(account) = session.account() else { return Ok(Vec::new()) };
        let key = |chat: &str| ConversationKey::new(account.clone(), chat.to_owned());
        let mut changes = Vec::new();
        match event {
            WaEvent::State { state, detail } => match state.as_str() {
                "connected" => {
                    let store = self.store();
                    if let Some(mut stored) = store.account(&account)? {
                        if stored.state != AccountState::Active {
                            stored.state = AccountState::Active;
                            store.upsert_account(&stored, now_ms())?;
                            changes.push(CoreChange::Accounts);
                        }
                    }
                }
                "logged_out" | "banned" | "replaced" | "outdated" => {
                    let reason = if detail.is_empty() { state.clone() } else { format!("{state}: {detail}") };
                    self.end_whatsapp(session, &reason);
                }
                _ => {}
            },
            WaEvent::Message { message, chat, history } => {
                self.upsert_whatsapp_chat(&account, &chat, false)?;
                let reference: ConversationRef = (&key(&chat.id)).into();
                if let Some(incoming) = self.apply_whatsapp_message(session, &account, &message, history)? {
                    if incoming {
                        changes.push(CoreChange::Incoming { reference: reference.clone() });
                    }
                }
                changes.extend([CoreChange::Inbox, CoreChange::Conversation { reference }]);
                self.whatsapp_picture(session, &account, &chat.id, false);
            }
            WaEvent::History { chat, messages } => {
                self.upsert_whatsapp_chat(&account, &chat, true)?;
                if let Some(timer) = chat.timer {
                    self.store().set_disappearing(&key(&chat.id), timer)?;
                }
                // One message that cannot be stored does not cost the rest of the conversation.
                for message in &messages {
                    if let Err(error) = self.apply_whatsapp_message(session, &account, message, true) {
                        crate::diagnostics::report(&format!("WhatsApp history message not stored: {}", mask_numbers(&error.to_string())));
                    }
                }
                if let Some(unread) = chat.unread {
                    self.store().set_unread_count(&key(&chat.id), unread)?;
                }
                changes.extend([CoreChange::Inbox, CoreChange::Conversation { reference: (&key(&chat.id)).into() }]);
                self.whatsapp_picture(session, &account, &chat.id, false);
            }
            WaEvent::Receipt { chat, ids, kind, from_me, .. } => {
                let store = self.store();
                if kind == "read_self" {
                    // Read on another device of the account.
                    if from_me || store.conversation(&key(&chat))?.is_some() {
                        store.set_unread_count(&key(&chat), 0)?;
                        changes.push(CoreChange::Inbox);
                    }
                } else {
                    let state = if kind == "read" { MessageState::Read } else { MessageState::Delivered };
                    for id in &ids {
                        if let Some(message) = store.message_by_remote_id(&account, id)? {
                            if message.sender == Sender::Me {
                                store.update_message_state(&message.id, &state)?;
                            }
                        }
                    }
                    changes.push(CoreChange::Conversation { reference: (&key(&chat)).into() });
                }
            }
            WaEvent::Typing { chat, sender, typing } => {
                changes.push(CoreChange::Typing { reference: (&key(&chat)).into(), participant: sender, active: typing });
            }
            WaEvent::Chat { chat } => {
                self.upsert_whatsapp_chat(&account, &chat, true)?;
                if let Some(timer) = chat.timer {
                    self.store().set_disappearing(&key(&chat.id), timer)?;
                }
                changes.extend([CoreChange::Inbox, CoreChange::Conversation { reference: (&key(&chat.id)).into() }]);
            }
            WaEvent::Person { person } => {
                let store = self.store();
                if let Some(mut stored) = store.conversation(&key(&person.id))? {
                    if stored.kind == ConversationKind::Direct {
                        let fresh = mapping::participant(&person);
                        if let Some(participant) = stored.participants.first_mut() {
                            if fresh.display_name.is_some() && participant.display_name != fresh.display_name {
                                participant.display_name = fresh.display_name;
                                store.upsert_conversation(&stored)?;
                                changes.push(CoreChange::Inbox);
                            }
                        }
                    }
                }
            }
            WaEvent::Flags { chat, muted, pinned, archived, read } => {
                let store = self.store();
                if let Some(stored) = store.conversation(&key(&chat))? {
                    store.set_flags(
                        &key(&chat),
                        pinned.unwrap_or(stored.pinned),
                        muted.unwrap_or(stored.muted),
                        archived.unwrap_or(stored.archived),
                    )?;
                    if read == Some(true) {
                        store.set_unread_count(&key(&chat), 0)?;
                    }
                    changes.push(CoreChange::Inbox);
                }
            }
            WaEvent::DeleteChat { chat } => {
                self.store().delete_conversation(&key(&chat))?;
                changes.push(CoreChange::Inbox);
            }
            WaEvent::Delete { chat, id } => {
                self.store().delete_by_remote_id(&account, &id)?;
                changes.extend([CoreChange::Inbox, CoreChange::Conversation { reference: (&key(&chat)).into() }]);
            }
            WaEvent::Picture { chat, removed } => {
                lock(&session.pictures).remove(&chat);
                if removed {
                    self.set_whatsapp_avatar(&account, &chat, None)?;
                    changes.push(CoreChange::Inbox);
                } else {
                    self.whatsapp_picture(session, &account, &chat, true);
                }
            }
            WaEvent::Identity { chat, timestamp_ms } => {
                let store = self.store();
                if store.conversation(&key(&chat))?.is_some() {
                    let message = Message {
                        id: MessageId(format!("whatsapp:{}:identity:{chat}:{timestamp_ms}", account.local())),
                        conversation: key(&chat),
                        remote_id: None,
                        sender: Sender::Participant(chat.clone()),
                        sent_at_ms: timestamp_ms,
                        body: MessageBody::Event { kind: EventKind::SafetyNumberChanged, actor: None, people: Vec::new(), value: None },
                        state: MessageState::Received,
                        reply_to: None,
                        reactions: Vec::new(),
                    };
                    store.insert_message(&message)?;
                    changes.push(CoreChange::Conversation { reference: (&key(&chat)).into() });
                }
            }
            _ => {}
        }
        Ok(changes)
    }

    /// Stores what a chat says, keeping what Messenfeur knows. `full` applies its flags too.
    fn upsert_whatsapp_chat(&self, account: &AccountId, chat: &Chat, full: bool) -> CoreResult<()> {
        let key = ConversationKey::new(account.clone(), chat.id.clone());
        let store = self.store();
        let stored = store.conversation(&key)?;
        if stored.is_some() && !full && chat.participants.iter().all(|person| person.name.is_empty()) && chat.title.is_empty() {
            return Ok(());
        }
        let mut conversation = mapping::conversation(account, chat, stored.as_ref());
        if !full {
            if let Some(stored) = &stored {
                (conversation.pinned, conversation.muted, conversation.archived) = (stored.pinned, stored.muted, stored.archived);
                conversation.unread_count = stored.unread_count;
            }
        }
        if stored.as_ref() != Some(&conversation) {
            store.upsert_conversation(&conversation)?;
        }
        Ok(())
    }

    /// Applies a message, reaction, edit, deletion or vote. Returns whether a new message
    /// from someone else arrived (for notifications), `None` when nothing was stored.
    fn apply_whatsapp_message(&self, _session: &Session, account: &AccountId, message: &WaMessage, history: bool) -> CoreResult<Option<bool>> {
        let store = self.store();
        let sender = if message.from_me { Sender::Me } else { Sender::Participant(message.sender.clone()) };
        match message.kind.as_str() {
            "reaction" => {
                let emoji = Some(message.emoji.as_str()).filter(|emoji| !emoji.is_empty());
                store.set_reaction(account, &message.target, &sender, emoji)?;
                return Ok(Some(false));
            }
            "edit" => {
                store.edit_text(account, &message.target, &message.text)?;
                return Ok(Some(false));
            }
            "revoke" => {
                store.delete_by_remote_id(account, &message.target)?;
                return Ok(Some(false));
            }
            "vote" => {
                if let Some(poll) = store.message_by_remote_id(account, &message.target)? {
                    if let MessageBody::Poll { options, .. } = &poll.body {
                        let chosen = mapping::vote_indices(options, &message.votes);
                        store.set_poll_vote(&poll.id, &sender, &chosen, (message.timestamp_ms / 1000) as u32)?;
                    }
                }
                return Ok(Some(false));
            }
            _ => {}
        }
        let names = |id: &str| -> String {
            let conversation = store.conversation(&ConversationKey::new(account.clone(), message.chat.clone())).ok().flatten();
            conversation
                .and_then(|conversation| conversation.participants.into_iter().find(|person| person.remote_id == id))
                .map(|person| person.label().to_owned())
                .or_else(|| id.split('@').next().map(|user| format!("+{user}")))
                .unwrap_or_else(|| id.to_owned())
        };
        let Some(model) = mapping::message(account, message, &names) else { return Ok(None) };
        let key = model.conversation.clone();
        match store.insert_message(&model)? {
            InsertOutcome::Inserted => {
                if let Some(levels) = message.attachments.first().and_then(|attachment| attachment.waveform.as_deref()) {
                    store.set_waveform(&model.id, 0, &mapping::waveform(levels))?;
                }
                if message.timer > 0 {
                    store.set_expiration(&model.id, message.timer, Some(model.sent_at_ms))?;
                }
                // Group members are known by the messages they send.
                if let Sender::Participant(id) = &model.sender {
                    if let Some(mut conversation) = store.conversation(&key)? {
                        if conversation.kind == ConversationKind::Group && !conversation.participants.iter().any(|known| &known.remote_id == id) {
                            conversation.participants.push(Participant {
                                remote_id: id.clone(),
                                display_name: Some(message.sender_name.clone()).filter(|name| !name.is_empty()),
                                handle: id.split('@').next().filter(|_| id.ends_with("@s.whatsapp.net")).map(|user| format!("+{user}")),
                                avatar_ref: None,
                            });
                            store.upsert_conversation(&conversation)?;
                        }
                    }
                }
                let incoming = model.sender != Sender::Me && !history;
                if incoming && !matches!(model.body, MessageBody::Event { .. }) {
                    store.increment_unread(&key)?;
                }
                if model.sender == Sender::Me && !history {
                    // Sent from the phone: read there.
                    store.set_unread_count(&key, 0)?;
                }
                Ok(Some(incoming && !matches!(model.body, MessageBody::Event { .. })))
            }
            InsertOutcome::AlreadyKnown(id) => {
                // The account's own message, sent from here: the echo confirms it.
                if model.sender == Sender::Me {
                    let stored = store.message(&id)?;
                    if stored.is_some_and(|stored| stored.state.rank() < MessageState::Sent.rank()) {
                        store.update_message_state(&id, &MessageState::Sent)?;
                    }
                } else {
                    store.refresh_message(&id, &model)?;
                }
                Ok(Some(false))
            }
        }
    }

    fn set_whatsapp_avatar(&self, account: &AccountId, chat: &str, url: Option<String>) -> CoreResult<bool> {
        let key = ConversationKey::new(account.clone(), chat.to_owned());
        let store = self.store();
        let Some(mut conversation) = store.conversation(&key)? else { return Ok(false) };
        if conversation.kind != ConversationKind::Direct {
            // Group pictures have no place in the model yet: the members' do.
            return Ok(false);
        }
        let Some(participant) = conversation.participants.first_mut() else { return Ok(false) };
        if participant.avatar_ref == url {
            return Ok(false);
        }
        participant.avatar_ref = url;
        store.upsert_conversation(&conversation)?;
        Ok(true)
    }

    /// Looks up a direct conversation's picture once per process, in the background.
    fn whatsapp_picture(&self, session: &Arc<Session>, account: &AccountId, chat: &str, force: bool) {
        if !chat.ends_with("@s.whatsapp.net") || (!force && !lock(&session.pictures).insert(chat.to_owned())) {
            return;
        }
        let Some(core) = self.this.get().cloned() else { return };
        let session = Arc::clone(session);
        let (account, chat) = (account.clone(), chat.to_owned());
        PICTURES.get_or_init(start_pictures).lock().unwrap_or_else(|p| p.into_inner()).send(Box::new(move || {
            let Some(core) = core.upgrade() else { return };
            if let Ok(url) = session.client.call::<String>("picture", &json!({ "chat": chat })) {
                let url = Some(url).filter(|url| !url.is_empty());
                if core.set_whatsapp_avatar(&account, &chat, url).unwrap_or(false) {
                    core.notify(&[CoreChange::Inbox]);
                }
            }
        })).ok();
    }

    // Sending and actions

    pub(crate) fn send_whatsapp(&self, message: Message, media: Option<Arc<Vec<u8>>>) {
        let Some(core) = self.this.get().cloned() else { return };
        std::thread::spawn(move || {
            let Some(core) = core.upgrade() else { return };
            let result = core.send_whatsapp_now(&message, media);
            let state = match result {
                Ok(()) => MessageState::Sent,
                Err(error) => MessageState::Failed { reason: error.to_string() },
            };
            let _ = core.store().update_message_state(&message.id, &state);
            core.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        });
    }

    fn send_whatsapp_now(&self, message: &Message, media: Option<Arc<Vec<u8>>>) -> CoreResult<()> {
        let session = self.whatsapp.session(&message.conversation.account).ok_or_else(|| CoreError::Network { detail: "WhatsApp is not connected".into() })?;
        let remote_id = message.remote_id.clone().ok_or_else(|| CoreError::InvalidArgument { detail: "no message id".into() })?;
        let reply_to = match &message.reply_to {
            Some(remote) => self.store().message_by_remote_id(&message.conversation.account, remote)?.map(|answered| {
                let (sender, from_me) = match &answered.sender {
                    Sender::Me => (String::new(), true),
                    Sender::Participant(id) => (id.clone(), false),
                };
                json!({ "id": remote, "sender": sender, "from_me": from_me, "text": answered.body.preview().text })
            }),
            None => None,
        };
        let timer = self.store().disappearing(&message.conversation)?;
        let mut params = json!({ "chat": message.conversation.remote_id, "id": remote_id, "reply_to": reply_to, "timer_s": timer });
        let result: SendResult = match &message.body {
            MessageBody::Text { text } => {
                params["text"] = json!(text);
                session.client.call("send", &params).map_err(whatsapp_error)?
            }
            MessageBody::Media { attachments, caption } => {
                let (Some(attachment), Some(data)) = (attachments.first(), media) else {
                    return Err(CoreError::InvalidArgument { detail: "media is missing".into() });
                };
                let waveform: Vec<u8> = self
                    .store()
                    .waveforms(&message.id)?
                    .into_iter()
                    .next()
                    .map(|(_, levels)| levels.iter().map(|level| (*level as u32 * 100 / 255) as u8).collect())
                    .unwrap_or_default();
                params["text"] = json!(caption.clone().unwrap_or_default());
                params["kind"] = json!(attachment.kind.code());
                params["mime"] = json!(attachment.mime_type);
                params["file_name"] = json!(attachment.file_name.clone().unwrap_or_default());
                params["width"] = json!(attachment.width.unwrap_or_default());
                params["height"] = json!(attachment.height.unwrap_or_default());
                params["duration_ms"] = json!(attachment.duration_ms.unwrap_or_default());
                params["waveform"] = json!(base64_standard(&waveform));
                session.client.call_data("send", &params, &data).map_err(whatsapp_error)?
            }
            MessageBody::Poll { question, options, multiple, .. } => {
                params["poll"] = json!({ "question": question, "options": options, "multiple": multiple });
                session.client.call("send", &params).map_err(whatsapp_error)?
            }
            _ => return Err(CoreError::InvalidArgument { detail: "this message cannot be sent to WhatsApp".into() }),
        };
        if result.timestamp_ms > 0 {
            self.store().set_sent_at(&message.id, result.timestamp_ms)?;
        }
        // The uploaded copy: what the sender plays, opens or saves from here afterwards.
        if let Some(uploaded) = &result.r#ref {
            let reference = mapping::media_reference(message.conversation.account.local(), uploaded);
            self.store().set_uploaded_attachments(&message.id, &[reference])?;
        }
        if timer > 0 {
            self.store().set_expiration(&message.id, timer, Some(now_ms()))?;
        }
        Ok(())
    }

    /// The message's session, its chat and its WhatsApp id.
    pub(crate) fn whatsapp_message(&self, message: &Message) -> CoreResult<(Arc<Session>, String)> {
        let session = self.whatsapp.session(&message.conversation.account).ok_or_else(|| CoreError::Network { detail: "WhatsApp is not connected".into() })?;
        let id = message.remote_id.clone().ok_or_else(|| CoreError::InvalidArgument { detail: "the message is not sent yet".into() })?;
        Ok((session, id))
    }

    pub(crate) fn whatsapp_react(&self, message: &Message, emoji: Option<&str>) -> CoreResult<()> {
        let (session, id) = self.whatsapp_message(message)?;
        let (sender, from_me) = sender_parts(&message.sender);
        session
            .client
            .call::<serde_json::Value>(
                "react",
                &json!({ "chat": message.conversation.remote_id, "id": id, "sender": sender, "from_me": from_me, "emoji": emoji.unwrap_or_default() }),
            )
            .map_err(whatsapp_error)?;
        Ok(())
    }

    /// Deletes a message for everyone: the account's own, or someone else's for a group admin.
    pub(crate) fn whatsapp_revoke(&self, message: &Message) -> CoreResult<()> {
        let (session, id) = self.whatsapp_message(message)?;
        let (sender, _) = sender_parts(&message.sender);
        session
            .client
            .call::<serde_json::Value>("revoke", &json!({ "chat": message.conversation.remote_id, "id": id, "sender": sender }))
            .map_err(whatsapp_error)?;
        Ok(())
    }

    pub(crate) fn whatsapp_edit(&self, message: &Message, text: &str) -> CoreResult<()> {
        let (session, id) = self.whatsapp_message(message)?;
        session
            .client
            .call::<serde_json::Value>("edit", &json!({ "chat": message.conversation.remote_id, "id": id, "text": text }))
            .map_err(whatsapp_error)?;
        Ok(())
    }

    pub(crate) fn whatsapp_vote(&self, message: &Message, options: &[String]) -> CoreResult<()> {
        let (session, id) = self.whatsapp_message(message)?;
        let (sender, from_me) = sender_parts(&message.sender);
        session
            .client
            .call::<serde_json::Value>(
                "poll.vote",
                &json!({ "chat": message.conversation.remote_id, "id": id, "sender": sender, "from_me": from_me, "options": options }),
            )
            .map_err(whatsapp_error)?;
        Ok(())
    }

    /// Sends read receipts for the unread messages of a conversation.
    pub(crate) fn mark_whatsapp_read(&self, key: &ConversationKey, unread: u32) {
        let Some(session) = self.whatsapp.session(&key.account) else { return };
        let Ok(messages) = self.store().messages(key, None, unread.clamp(1, 50)) else { return };
        let items: Vec<serde_json::Value> = messages
            .iter()
            .filter_map(|message| match (&message.sender, &message.remote_id) {
                (Sender::Participant(sender), Some(id)) => Some(json!({ "id": id, "sender": sender })),
                _ => None,
            })
            .collect();
        if items.is_empty() {
            return;
        }
        let chat = key.remote_id.clone();
        std::thread::spawn(move || {
            let _ = session.client.call::<serde_json::Value>("read", &json!({ "chat": chat, "messages": items }));
        });
    }

    pub(crate) fn whatsapp_typing(&self, key: &ConversationKey, typing: bool) {
        if let Some(session) = self.whatsapp.session(&key.account) {
            let chat = key.remote_id.clone();
            std::thread::spawn(move || {
                let _ = session.client.call::<serde_json::Value>("typing", &json!({ "chat": chat, "typing": typing }));
            });
        }
    }

    pub(crate) fn whatsapp_load_media(&self, reference: &str) -> CoreResult<Vec<u8>> {
        if let Some(bytes) = mapping::parse_thumbnail_reference(reference) {
            return Ok(bytes);
        }
        let (account, media) = mapping::parse_media_reference(reference).ok_or_else(|| CoreError::InvalidArgument { detail: "media reference".into() })?;
        let session = self
            .whatsapp
            .session(&AccountId::new(Service::WhatsApp, account))
            .ok_or_else(|| CoreError::Network { detail: "WhatsApp is not connected".into() })?;
        let encoded: String = session.client.call("media", &serde_json::to_value(&media).unwrap_or_default()).map_err(whatsapp_error)?;
        base64_decode(&encoded).ok_or_else(|| CoreError::Service { detail: "unreadable media".into() })
    }

    pub(crate) fn whatsapp_call(&self, account_id: &str, method: &str, params: serde_json::Value) -> CoreResult<serde_json::Value> {
        self.whatsapp_session(account_id)?.client.call(method, &params).map_err(whatsapp_error)
    }

    pub(crate) fn whatsapp_call_data(&self, account_id: &str, method: &str, params: serde_json::Value, data: &[u8]) -> CoreResult<serde_json::Value> {
        self.whatsapp_session(account_id)?.client.call_data(method, &params, data).map_err(whatsapp_error)
    }

    pub(crate) fn whatsapp_group(&self, account_id: &str, chat: &str) -> CoreResult<messenfeur_whatsapp::GroupDetails> {
        self.whatsapp_session(account_id)?.client.call("group.info", &json!({ "chat": chat })).map_err(whatsapp_error)
    }
}

fn sender_parts(sender: &Sender) -> (String, bool) {
    match sender {
        Sender::Me => (String::new(), true),
        Sender::Participant(id) => (id.clone(), false),
    }
}

fn base64_standard(bytes: &[u8]) -> String {
    use base64::Engine;
    base64::engine::general_purpose::STANDARD.encode(bytes)
}

fn base64_decode(text: &str) -> Option<Vec<u8>> {
    use base64::Engine;
    base64::engine::general_purpose::STANDARD.decode(text).ok()
}

type Job = Box<dyn FnOnce() + Send>;

/// Profile pictures are looked up one at a time, a little apart, as an app does while the
/// list scrolls in.
static PICTURES: std::sync::OnceLock<Mutex<Channel<Job>>> = std::sync::OnceLock::new();

fn start_pictures() -> Mutex<Channel<Job>> {
    let (sender, receiver) = channel::<Job>();
    std::thread::Builder::new()
        .name("whatsapp-pictures".into())
        .spawn(move || {
            while let Ok(job) = receiver.recv() {
                job();
                std::thread::sleep(Duration::from_millis(400));
            }
        })
        .expect("start the WhatsApp picture worker");
    Mutex::new(sender)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{CoreObserver, MessageContent};
    use messenfeur_store::Store;

    #[derive(Default)]
    struct Recorder(Mutex<Vec<CoreChange>>);

    impl CoreObserver for Recorder {
        fn on_change(&self, change: CoreChange) {
            self.0.lock().unwrap().push(change);
        }
    }

    const ME: &str = "33600000000@s.whatsapp.net";
    const ADA: &str = "33600000001@s.whatsapp.net";

    /// A core with a WhatsApp device linked through the events the Go client sends.
    fn linked() -> (Arc<MessenfeurCore>, tempfile::TempDir, Arc<Session>, AccountId) {
        let directory = tempfile::tempdir().unwrap();
        let core = MessenfeurCore::with_store(Store::open_in_memory(&[5; 32]).unwrap(), "fr_FR".into(), directory.path().to_path_buf());
        let secret = Secret { store: "whatsapp-test.db".into(), key: random_key() };
        let session = core.whatsapp.open(&secret).unwrap();
        lock(&core.whatsapp.secrets).insert(session.id, serde_json::to_vec(&secret).unwrap());
        *lock(&core.whatsapp.setup) = Some(Arc::clone(&session));
        let event: WaEvent = serde_json::from_value(json!({ "type": "paired", "account": { "id": ME, "phone": "+33600000000", "name": "" } })).unwrap();
        core.apply_whatsapp_event(&session, event).unwrap();
        let account = AccountId::new(Service::WhatsApp, ME);
        (core, directory, session, account)
    }

    fn apply(core: &MessenfeurCore, session: &Arc<Session>, event: serde_json::Value) -> Vec<CoreChange> {
        core.apply_whatsapp_event(session, serde_json::from_value(event).unwrap()).unwrap()
    }

    fn message(id: &str, kind: &str, extra: serde_json::Value) -> serde_json::Value {
        let mut message = json!({ "id": id, "chat": ADA, "sender": ADA, "sender_name": "Ada", "from_me": false, "timestamp_ms": 1_000, "kind": kind });
        for (key, value) in extra.as_object().unwrap() {
            message[key] = value.clone();
        }
        json!({ "type": "message", "message": message, "chat": { "id": ADA, "participants": [{ "id": ADA, "name": "Ada", "handle": "+33600000001" }] } })
    }

    #[test]
    fn linking_stores_the_account_and_its_secret() {
        let (core, _directory, _session, account) = linked();
        let stored = core.store().account(&account).unwrap().unwrap();
        assert_eq!((stored.display_name.as_str(), stored.handle.as_deref()), ("+33600000000", Some("+33600000000")));
        assert!(core.store().secret(&account).unwrap().is_some());
        let link = lock(&core.whatsapp.link).clone();
        assert!(matches!(core.whatsapp_step(link), WhatsAppLinkStep::Linked { .. }));
        assert!(core.whatsapp.has_sessions());
    }

    #[test]
    fn messages_reactions_edits_receipts_and_deletions() {
        let (core, _directory, session, account) = linked();
        let recorder = Arc::new(Recorder::default());
        core.add_observer(recorder.clone());
        let changes = apply(&core, &session, message("WA-1", "text", json!({ "text": "WA-TEST-1" })));
        assert!(changes.iter().any(|change| matches!(change, CoreChange::Incoming { .. })));
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ADA.into() };
        let summary = core.conversation(reference.clone()).unwrap().unwrap();
        assert_eq!((summary.title.as_str(), summary.unread_count, summary.service), ("Ada", 1, crate::ServiceKind::WhatsApp));

        apply(&core, &session, message("WA-2", "reaction", json!({ "target": "WA-1", "emoji": "❤️" })));
        apply(&core, &session, message("WA-3", "edit", json!({ "target": "WA-1", "text": "WA-TEST-1 edited" })));
        let stored = core.messages(reference.clone(), None, 10).unwrap();
        assert_eq!(stored.len(), 1);
        assert_eq!(stored[0].content, MessageContent::Text { text: "WA-TEST-1 edited".into() });
        assert_eq!(stored[0].reactions[0].emoji, "❤️");

        // The account's own message, sent from the phone, then read by Ada.
        apply(&core, &session, message("WA-4", "text", json!({ "text": "WA-TEST-2", "from_me": true, "sender": ME })));
        apply(&core, &session, json!({ "type": "receipt", "chat": ADA, "ids": ["WA-4"], "kind": "read" }));
        let stored = core.messages(reference.clone(), None, 10).unwrap();
        assert_eq!(stored[0].state, crate::DeliveryState::Read);
        assert_eq!(core.conversation(reference.clone()).unwrap().unwrap().unread_count, 0);

        apply(&core, &session, message("WA-5", "revoke", json!({ "target": "WA-1" })));
        assert_eq!(core.messages(reference.clone(), None, 10).unwrap().len(), 1);

        // Group changes read as events, named.
        let group = "120363000000000001@g.us";
        apply(&core, &session, json!({ "type": "chat", "chat": { "id": group, "group": true, "title": "WA Crew",
            "participants": [{ "id": ADA, "name": "Ada" }, { "id": ME, "me": true }] } }));
        apply(&core, &session, json!({ "type": "message", "chat": { "id": group, "group": true }, "message": {
            "id": "group-1-join", "chat": group, "sender": ADA, "sender_name": "Ada", "timestamp_ms": 2_000, "kind": "event",
            "event": { "kind": "members_added", "people": [ME] } } }));
        let group_reference = ConversationRef { account_id: account.to_string(), remote_id: group.into() };
        let summary = core.conversation(group_reference.clone()).unwrap().unwrap();
        assert_eq!((summary.title.as_str(), summary.participants.len(), summary.unread_count), ("WA Crew", 1, 0));
        let events = core.messages(group_reference, None, 10).unwrap();
        assert!(matches!(&events[0].content, MessageContent::Event { kind: crate::EventKindRecord::MembersAdded, actor: Some(actor), .. } if actor == "Ada"));
    }

    #[test]
    fn history_brings_flags_and_states_and_the_session_can_end() {
        let (core, _directory, session, account) = linked();
        apply(&core, &session, json!({ "type": "history", "chat": { "id": ADA, "participants": [{ "id": ADA, "name": "Ada" }],
            "unread": 2, "pinned": true, "muted": false, "archived": false, "timer_s": 0 },
            "messages": [
                { "id": "H-1", "chat": ADA, "sender": ADA, "timestamp_ms": 10, "kind": "text", "text": "old" },
                { "id": "H-2", "chat": ADA, "sender": ME, "from_me": true, "timestamp_ms": 20, "kind": "text", "text": "mine", "state": "read" },
                { "id": "H-3", "chat": ADA, "sender": ADA, "timestamp_ms": 30, "kind": "call", "video": true }
            ] }));
        let reference = ConversationRef { account_id: account.to_string(), remote_id: ADA.into() };
        let summary = core.conversation(reference.clone()).unwrap().unwrap();
        assert!(summary.pinned);
        assert_eq!(summary.unread_count, 2);
        let messages = core.messages(reference, None, 10).unwrap();
        assert_eq!(messages.len(), 3);
        assert!(matches!(messages[0].content, MessageContent::Call { video: true, .. }));
        assert_eq!(messages[1].state, crate::DeliveryState::Read);

        apply(&core, &session, json!({ "type": "state", "state": "logged_out", "detail": "unlinked from the phone" }));
        let stored = core.store().account(&account).unwrap().unwrap();
        assert!(matches!(stored.state, AccountState::NeedsAttention { .. }));
        assert!(!core.whatsapp.has_sessions());
    }
}
