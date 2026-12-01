//! Telegram accounts in the core.
//!
//! Each account is one TDLib instance (`messenfeur-telegram`) with its own database directory,
//! `telegram-<id>/` next to `messenfeur.db`, encrypted by TDLib with a random key kept in the
//! account's secret. TDLib keeps the account in sync on its own; one worker thread applies its
//! updates to Messenfeur's store, in order. Files are downloaded on demand, read into memory
//! and deleted from TDLib's directory at once.

use crate::{AccountRecord, ContactRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessenfeurCore, now_ms};
use messenfeur_model::{
    Account, AccountId, AccountState, Conversation, ConversationKey, ConversationKind, Message, MessageBody, MessageId,
    MessageState, Participant, Sender, Service,
};
use messenfeur_store::InsertOutcome;
use messenfeur_telegram::mapping::{self, ChatInfo, ChatKind};
use messenfeur_telegram::{AuthState, Event, Parameters, TelegramClient, TelegramError};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, Weak};
use std::time::Duration;
use zeroize::Zeroizing;

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

pub(crate) fn telegram_error(error: TelegramError) -> CoreError {
    match error {
        TelegramError::Timeout => CoreError::Network { detail: error.to_string() },
        TelegramError::Unavailable => CoreError::Service { detail: error.to_string() },
        TelegramError::Service { message, .. } => CoreError::Service { detail: message },
    }
}

/// What Messenfeur keeps to reopen an account: its TDLib directory and database key.
#[derive(serde::Serialize, serde::Deserialize)]
struct Secret {
    directory: String,
    key: Vec<u8>,
}

impl Drop for Secret {
    fn drop(&mut self) {
        zeroize::Zeroize::zeroize(&mut self.key);
    }
}

/// One TDLib instance and what the worker learned from it.
pub(crate) struct Session {
    client: TelegramClient,
    directory: PathBuf,
    account: Mutex<Option<AccountId>>,
    auth: Mutex<AuthState>,
    auth_changed: Condvar,
    /// Set when Messenfeur itself ends the session, so the end is not reported as a problem.
    closing: AtomicBool,
    chats: Mutex<HashMap<i64, ChatInfo>>,
    users: Mutex<HashMap<i64, Participant>>,
    /// Files written for outgoing media, deleted once Telegram has them.
    outgoing_files: Mutex<HashMap<String, PathBuf>>,
}

impl Session {
    pub(crate) fn client_react(&self, chat: i64, message: i64, emoji: &str, remove: bool) -> Result<(), TelegramError> {
        self.client.react(chat, message, emoji, remove)
    }

    pub(crate) fn client_delete(&self, chat: i64, message: i64) -> Result<(), TelegramError> {
        self.client.delete(chat, &[message], true)
    }

    pub(crate) fn client_edit(&self, chat: i64, message: i64, text: &str) -> Result<(), TelegramError> {
        self.client.edit_text(chat, message, text)
    }

    pub(crate) fn client_mute(&self, chat: i64, muted: bool) -> Result<(), TelegramError> {
        self.client.set_muted(chat, muted)
    }

    fn account(&self) -> Option<AccountId> {
        lock(&self.account).clone()
    }

    /// Waits until the sign-in state is no longer `from`.
    fn wait_change(&self, from: &AuthState, timeout: Duration) -> AuthState {
        let guard = lock(&self.auth);
        let (guard, _) = self
            .auth_changed
            .wait_timeout_while(guard, timeout, |state| state == from)
            .unwrap_or_else(|poison| poison.into_inner());
        guard.clone()
    }
}

pub(crate) struct Telegram {
    directory: PathBuf,
    language: String,
    /// The app's api_id and api_hash, from my.telegram.org.
    config: Mutex<Option<(i32, String)>>,
    sessions: Mutex<HashMap<i32, Arc<Session>>>,
    accounts: Mutex<HashMap<AccountId, Arc<Session>>>,
    setup: Mutex<Option<Arc<Session>>>,
    /// Bytes of outgoing media, until the message is handed to TDLib.
    pub(crate) pending_media: Mutex<HashMap<MessageId, Arc<Vec<u8>>>>,
}

impl Telegram {
    pub(crate) fn new(directory: PathBuf, language: String) -> Telegram {
        Telegram {
            directory,
            language,
            config: Mutex::new(None),
            sessions: Mutex::new(HashMap::new()),
            accounts: Mutex::new(HashMap::new()),
            setup: Mutex::new(None),
            pending_media: Mutex::new(HashMap::new()),
        }
    }

    pub(crate) fn session(&self, account: &AccountId) -> Option<Arc<Session>> {
        lock(&self.accounts).get(account).cloned()
    }

    pub(crate) fn has_sessions(&self) -> bool {
        !lock(&self.accounts).is_empty()
    }

    fn open(&self, secret: &Secret) -> CoreResult<Arc<Session>> {
        let (api_id, api_hash) = lock(&self.config).clone().ok_or_else(|| CoreError::Service { detail: "Telegram is not available".into() })?;
        let client = TelegramClient::new().map_err(telegram_error)?;
        let directory = self.directory.join(&secret.directory);
        let session = Arc::new(Session {
            client,
            directory: directory.clone(),
            account: Mutex::new(None),
            auth: Mutex::new(AuthState::WaitParameters),
            auth_changed: Condvar::new(),
            closing: AtomicBool::new(false),
            chats: Mutex::new(HashMap::new()),
            users: Mutex::new(HashMap::new()),
            outgoing_files: Mutex::new(HashMap::new()),
        });
        lock(&self.sessions).insert(session.client.id(), Arc::clone(&session));
        session.client.start();
        let parameters = Parameters {
            database_directory: directory.to_string_lossy().into_owned(),
            database_key: secret.key.clone(),
            api_id,
            api_hash,
            language: self.language.split(['_', '-']).next().unwrap_or("en").to_owned(),
            device_model: "Messenfeur".into(),
            application_version: env!("CARGO_PKG_VERSION").into(),
        };
        session.client.set_parameters(&parameters).map_err(telegram_error)?;
        Ok(session)
    }

    /// Stops an instance and deletes its directory.
    fn discard(&self, session: &Session) {
        session.closing.store(true, Ordering::SeqCst);
        session.client.destroy();
        lock(&self.sessions).remove(&session.client.id());
    }
}

/// Applies every instance's events, in TDLib's order.
pub(crate) fn start_worker(core: Weak<MessenfeurCore>) {
    let Some(updates) = messenfeur_telegram::take_updates() else { return };
    std::thread::Builder::new()
        .name("telegram-events".into())
        .spawn(move || {
            while let Ok((client, event)) = updates.recv() {
                let Some(core) = core.upgrade() else { return };
                let session = lock(&core.telegram.sessions).get(&client).cloned();
                if let Some(session) = session {
                    core.apply_telegram_event(&session, event);
                }
            }
        })
        .expect("start the Telegram event worker");
}

/// Where a Telegram sign-in stands.
#[derive(Debug, Clone, uniffi::Enum)]
pub enum TelegramLoginStep {
    PhoneNumber,
    /// A code was sent: in the Telegram app (`in_app`) or by SMS.
    Code { in_app: bool, length: u32 },
    /// The account's cloud password (two-step verification), with its hint.
    Password { hint: String },
    /// Telegram asks for something Messenfeur does not show (a new account, an email address):
    /// finish it in Telegram first.
    Unsupported { step: String },
    Done { account: AccountRecord },
}

#[uniffi::export]
impl MessenfeurCore {
    /// Gives the app's Telegram API credentials (api_id, api_hash from my.telegram.org).
    pub fn telegram_configure(&self, api_id: i32, api_hash: String) {
        if api_id > 0 && !api_hash.is_empty() {
            *lock(&self.telegram.config) = Some((api_id, api_hash));
        }
    }

    /// Whether Telegram can be used: TDLib ships with the app and it has API credentials.
    pub fn telegram_available(&self) -> bool {
        lock(&self.telegram.config).is_some() && messenfeur_telegram::available()
    }

    /// Starts a sign-in, or returns the step of the one in progress. Blocks briefly.
    pub fn telegram_login_begin(&self) -> CoreResult<TelegramLoginStep> {
        let existing = lock(&self.telegram.setup).clone();
        let session = match existing {
            Some(session) => session,
            None => {
                let mut key = Zeroizing::new(Vec::with_capacity(32));
                for _ in 0..2 {
                    key.extend_from_slice(uuid::Uuid::new_v4().as_bytes());
                }
                let secret = Secret { directory: format!("telegram-{}", uuid::Uuid::new_v4().simple()), key: key.to_vec() };
                let session = self.telegram.open(&secret)?;
                *lock(&self.telegram.setup) = Some(Arc::clone(&session));
                // The key goes with the account once it is signed in.
                std::fs::write(session.directory.join(".messenfeur-key"), serde_json::to_vec(&secret).unwrap_or_default())
                    .map_err(|error| CoreError::Storage { detail: error.to_string() })?;
                session
            }
        };
        let state = session.wait_change(&AuthState::WaitParameters, Duration::from_secs(20));
        self.telegram_step(&session, state)
    }

    /// Sends the phone number, in international format. Blocks on the network.
    pub fn telegram_login_phone(&self, phone_number: String) -> CoreResult<TelegramLoginStep> {
        let session = self.telegram_setup()?;
        session.client.set_phone_number(phone_number.trim()).map_err(login_error)?;
        let state = session.wait_change(&AuthState::WaitPhoneNumber, Duration::from_secs(30));
        self.telegram_step(&session, state)
    }

    /// Sends the code Telegram sent. Blocks on the network.
    pub fn telegram_login_code(&self, code: String) -> CoreResult<TelegramLoginStep> {
        let session = self.telegram_setup()?;
        let before = lock(&session.auth).clone();
        session.client.check_code(code.trim()).map_err(login_error)?;
        let state = session.wait_change(&before, Duration::from_secs(30));
        self.telegram_step(&session, state)
    }

    /// Sends the account's cloud password. It is not kept. Blocks on the network.
    pub fn telegram_login_password(&self, password: String) -> CoreResult<TelegramLoginStep> {
        let password = Zeroizing::new(password);
        let session = self.telegram_setup()?;
        let before = lock(&session.auth).clone();
        session.client.check_password(&password).map_err(login_error)?;
        let state = session.wait_change(&before, Duration::from_secs(30));
        self.telegram_step(&session, state)
    }

    /// Asks Telegram to send the code again, by another way when it has one.
    pub fn telegram_login_resend(&self) -> CoreResult<TelegramLoginStep> {
        let session = self.telegram_setup()?;
        session.client.resend_code().map_err(login_error)?;
        let state = lock(&session.auth).clone();
        self.telegram_step(&session, state)
    }

    /// Abandons the sign-in in progress and deletes what it created.
    pub fn telegram_login_cancel(&self) {
        if let Some(session) = lock(&self.telegram.setup).take() {
            self.telegram.discard(&session);
        }
    }

    /// Opens the signed-in Telegram accounts. TDLib then keeps them in sync.
    pub fn connect_telegram(&self) -> CoreResult<()> {
        if !self.telegram_available() {
            return Ok(());
        }
        let accounts = self.store().accounts()?;
        for account in accounts.into_iter().filter(|account| account.service == Service::Telegram && account.state == AccountState::Active) {
            if self.telegram.session(&account.id).is_some() {
                continue;
            }
            let Some(secret) = self.store().secret(&account.id)? else { continue };
            let Ok(secret) = serde_json::from_slice::<Secret>(&secret) else { continue };
            let core = self.weak();
            std::thread::spawn(move || {
                let Some(core) = core.upgrade() else { return };
                if let Err(error) = core.open_telegram_account(&account, &secret) {
                    crate::diagnostics::report(&format!("Telegram connect: {error}"));
                }
            });
        }
        Ok(())
    }

    /// People and groups to write to: a username, a contact's name or phone number, a chat.
    /// Blocks on the network.
    pub fn telegram_search(&self, account_id: String, query: String) -> CoreResult<Vec<ContactRecord>> {
        let session = self.telegram_session(&account_id)?;
        let chats = session.client.search(query.trim()).map_err(telegram_error)?;
        let mut found = Vec::new();
        for chat_id in chats {
            let Ok(chat) = session.client.chat(chat_id) else { continue };
            let Some(info) = mapping::chat_info(&chat) else { continue };
            let person = match info.kind {
                ChatKind::Private { user_id } => self.telegram_user(&session, user_id),
                ChatKind::Group => None,
            };
            found.push(ContactRecord {
                id: chat_id.to_string(),
                profile_id: chat_id.to_string(),
                username: person.as_ref().and_then(|person| person.handle.clone()).unwrap_or_default(),
                name: person.as_ref().and_then(|person| person.display_name.clone()).unwrap_or(info.title),
                avatar_url: person.and_then(|person| person.avatar_ref),
                verified: false,
            });
        }
        Ok(found)
    }

    /// The conversation with a chat found by [`Self::telegram_search`], stored if it was not.
    pub fn telegram_conversation_with(&self, account_id: String, contact: ContactRecord) -> CoreResult<ConversationRef> {
        let session = self.telegram_session(&account_id)?;
        let account = crate::account_id_of(&account_id)?;
        let chat_id: i64 = contact.id.parse().map_err(|_| CoreError::InvalidArgument { detail: contact.id.clone() })?;
        let chat = session.client.chat(chat_id).map_err(telegram_error)?;
        let info = mapping::chat_info(&chat).ok_or_else(|| CoreError::InvalidArgument { detail: "not a conversation".into() })?;
        lock(&session.chats).insert(chat_id, info.clone());
        self.upsert_telegram_chat(&session, &account, &info, true)?;
        self.notify(&[CoreChange::Inbox]);
        Ok(ConversationRef { account_id, remote_id: chat_id.to_string() })
    }
}

fn login_error(error: TelegramError) -> CoreError {
    match error {
        TelegramError::Service { message, .. } => CoreError::Login { detail: message },
        other => telegram_error(other),
    }
}

impl MessenfeurCore {
    fn telegram_setup(&self) -> CoreResult<Arc<Session>> {
        lock(&self.telegram.setup).clone().ok_or_else(|| CoreError::Login { detail: "no sign-in in progress".into() })
    }

    pub(crate) fn telegram_session(&self, account_id: &str) -> CoreResult<Arc<Session>> {
        let id = crate::account_id_of(account_id)?;
        self.telegram.session(&id).ok_or_else(|| CoreError::Network { detail: "Telegram is not connected".into() })
    }

    fn telegram_step(&self, session: &Arc<Session>, state: AuthState) -> CoreResult<TelegramLoginStep> {
        Ok(match state {
            AuthState::WaitParameters => return Err(CoreError::Network { detail: "Telegram did not start".into() }),
            AuthState::WaitPhoneNumber => TelegramLoginStep::PhoneNumber,
            AuthState::WaitCode { in_app, length } => TelegramLoginStep::Code { in_app, length },
            AuthState::WaitPassword { hint } => TelegramLoginStep::Password { hint },
            AuthState::Unsupported { step } => TelegramLoginStep::Unsupported { step },
            AuthState::Ready => TelegramLoginStep::Done { account: self.complete_telegram_login(session)? },
            AuthState::LoggingOut | AuthState::Closed => {
                self.telegram_login_cancel();
                return Err(CoreError::Login { detail: "the sign-in ended".into() });
            }
        })
    }

    fn complete_telegram_login(&self, session: &Arc<Session>) -> CoreResult<AccountRecord> {
        let me = session.client.me().map_err(telegram_error)?;
        let id = me["id"].as_i64().ok_or_else(|| CoreError::Service { detail: "no account".into() })?;
        let account_id = AccountId::new(Service::Telegram, id.to_string());
        let person = mapping::participant(&me, account_id.local());
        let account = Account {
            id: account_id.clone(),
            service: Service::Telegram,
            display_name: person.as_ref().and_then(|person| person.display_name.clone()).unwrap_or_else(|| "Telegram".into()),
            handle: person.and_then(|person| person.handle),
            state: AccountState::Active,
        };
        let key_file = session.directory.join(".messenfeur-key");
        let secret = Zeroizing::new(std::fs::read(&key_file).map_err(|error| CoreError::Storage { detail: error.to_string() })?);
        // The same account signed in again: its previous instance and directory go.
        if let Ok(Some(old)) = self.store().secret(&account_id) {
            if let Ok(old) = serde_json::from_slice::<Secret>(&old) {
                if let Some(previous) = lock(&self.telegram.accounts).remove(&account_id) {
                    self.telegram.discard(&previous);
                } else if self.telegram.directory.join(&old.directory) != session.directory {
                    let _ = std::fs::remove_dir_all(self.telegram.directory.join(&old.directory));
                }
            }
        }
        {
            let store = self.store();
            store.upsert_account(&account, now_ms())?;
            store.set_secret(&account_id, &secret, now_ms())?;
        }
        let _ = std::fs::remove_file(key_file);
        *lock(&session.account) = Some(account_id.clone());
        lock(&self.telegram.setup).take();
        lock(&self.telegram.accounts).insert(account_id.clone(), Arc::clone(session));
        self.start_telegram_sync(session);
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(account.into())
    }

    fn open_telegram_account(&self, account: &Account, secret: &Secret) -> CoreResult<()> {
        let session = self.telegram.open(secret)?;
        *lock(&session.account) = Some(account.id.clone());
        let state = session.wait_change(&AuthState::WaitParameters, Duration::from_secs(30));
        if state != AuthState::Ready {
            // The session ended elsewhere: the person signs in again.
            session.closing.store(true, Ordering::SeqCst);
            session.client.close();
            lock(&self.telegram.sessions).remove(&session.client.id());
            let mut ended = account.clone();
            ended.state = AccountState::NeedsAttention { reason: "Telegram ended the session".into() };
            self.store().upsert_account(&ended, now_ms())?;
            self.notify(&[CoreChange::Accounts]);
            return Ok(());
        }
        lock(&self.telegram.accounts).insert(account.id.clone(), Arc::clone(&session));
        self.start_telegram_sync(&session);
        Ok(())
    }

    /// Loads the chat lists the way Telegram's apps do on start: the main list, then the
    /// archive. Chats arrive as updates.
    fn start_telegram_sync(&self, session: &Arc<Session>) {
        let session = Arc::clone(session);
        std::thread::spawn(move || {
            for archive in [false, true] {
                for _ in 0..3 {
                    match session.client.load_chats(archive, if archive { 50 } else { 100 }) {
                        Ok(true) => {}
                        _ => break,
                    }
                }
            }
        });
    }

    /// Ends the session on Telegram's side; TDLib deletes its data.
    pub(crate) fn sign_out_telegram(&self, id: &AccountId) {
        if let Some(session) = lock(&self.telegram.accounts).remove(id) {
            session.closing.store(true, Ordering::SeqCst);
            if session.client.log_out().is_err() {
                session.client.destroy();
            }
            lock(&self.telegram.sessions).remove(&session.client.id());
        } else if let Ok(Some(secret)) = self.store().secret(id) {
            if let Ok(secret) = serde_json::from_slice::<Secret>(&secret) {
                let _ = std::fs::remove_dir_all(self.telegram.directory.join(&secret.directory));
            }
        }
    }

    pub(crate) fn telegram_load_media(&self, reference: &str) -> CoreResult<Vec<u8>> {
        let (account, file) = messenfeur_telegram::parse_file_reference(reference)
            .ok_or_else(|| CoreError::InvalidArgument { detail: "not a Telegram file".into() })?;
        let session = self
            .telegram
            .session(&AccountId::new(Service::Telegram, account))
            .ok_or_else(|| CoreError::Network { detail: "Telegram is not connected".into() })?;
        session.client.file_bytes(file).map_err(telegram_error)
    }

    fn telegram_user(&self, session: &Session, user_id: i64) -> Option<Participant> {
        if let Some(known) = lock(&session.users).get(&user_id) {
            return Some(known.clone());
        }
        let account = session.account().map(|account| account.local().to_owned()).unwrap_or_default();
        let user = session.client.user(user_id).ok()?;
        let person = mapping::participant(&user, &account)?;
        lock(&session.users).insert(user_id, person.clone());
        Some(person)
    }

    /// Stores a chat as a conversation. `force` stores it even outside the chat lists (a chat
    /// just opened from search).
    fn upsert_telegram_chat(&self, session: &Session, account: &AccountId, info: &ChatInfo, force: bool) -> CoreResult<bool> {
        if info.order == 0 && !force {
            return Ok(false);
        }
        let key = ConversationKey::new(account.clone(), info.id.to_string());
        let store = self.store();
        let stored = store.conversation(&key)?;
        let participants = match info.kind {
            ChatKind::Private { user_id } => {
                let person = lock(&session.users).get(&user_id).cloned().unwrap_or(Participant {
                    remote_id: user_id.to_string(),
                    display_name: Some(info.title.clone()).filter(|title| !title.is_empty()),
                    handle: None,
                    avatar_ref: None,
                });
                vec![person]
            }
            ChatKind::Group => stored.as_ref().map(|stored| stored.participants.clone()).unwrap_or_default(),
        };
        store.upsert_conversation(&Conversation {
            key,
            kind: if matches!(info.kind, ChatKind::Group) { ConversationKind::Group } else { ConversationKind::Direct },
            title: matches!(info.kind, ChatKind::Group).then(|| info.title.clone()),
            participants,
            last_activity_ms: stored.as_ref().map(|stored| stored.last_activity_ms).unwrap_or_default(),
            unread_count: info.unread_count,
            muted: info.muted,
            pinned: info.pinned,
            archived: info.archived.unwrap_or(false),
            request: false,
        })?;
        Ok(true)
    }

    /// Stores a message from Telegram. Returns whether it is new and from someone else.
    fn insert_telegram_message(&self, session: &Session, account: &AccountId, value: &Value) -> CoreResult<Option<(ConversationKey, bool)>> {
        if mapping::is_pending(value) {
            return Ok(None);
        }
        let Some(chat_id) = value["chat_id"].as_i64() else { return Ok(None) };
        let info = lock(&session.chats).get(&chat_id).cloned();
        let Some(info) = info else { return Ok(None) };
        let Some(message) = mapping::message(account, value, info.last_read_outbox) else { return Ok(None) };
        let key = message.conversation.clone();
        if self.store().conversation(&key)?.is_none() && !self.upsert_telegram_chat(session, account, &info, true)? {
            return Ok(None);
        }
        // Group members are known by the messages they send.
        if let (ChatKind::Group, Sender::Participant(sender)) = (info.kind, &message.sender) {
            if let Ok(user_id) = sender.parse::<i64>() {
                let missing = self.store().conversation(&key)?.is_some_and(|stored| !stored.participants.iter().any(|p| &p.remote_id == sender));
                if missing {
                    if let Some(person) = self.telegram_user(session, user_id) {
                        let store = self.store();
                        if let Some(mut stored) = store.conversation(&key)? {
                            stored.participants.push(person);
                            store.upsert_conversation(&stored)?;
                        }
                    }
                }
            }
        }
        let store = self.store();
        let fresh = match store.insert_message(&message)? {
            InsertOutcome::Inserted => {
                if let MessageBody::Media { .. } = &message.body {
                    if let Some(levels) = mapping::waveform(&value["content"]["voice_note"]) {
                        store.set_waveform(&message.id, 0, &levels)?;
                    }
                }
                true
            }
            InsertOutcome::AlreadyKnown(id) => {
                store.refresh_message(&id, &message)?;
                false
            }
        };
        Ok(Some((key, fresh && message.sender != Sender::Me)))
    }

    fn apply_telegram_event(&self, session: &Arc<Session>, event: Event) {
        let changes = match event {
            Event::Response { tag, value } => self.apply_telegram_response(session, &tag, &value),
            Event::Update(update) => self.apply_telegram_update(session, &update),
        };
        match changes {
            Ok(changes) if !changes.is_empty() => self.notify(&changes),
            Ok(_) => {}
            Err(error) => crate::diagnostics::report(&format!("Telegram update: {error}")),
        }
    }

    pub(crate) fn apply_telegram_response(&self, session: &Session, tag: &str, value: &Value) -> CoreResult<Vec<CoreChange>> {
        let Some(local) = tag.strip_prefix("send:") else { return Ok(Vec::new()) };
        let id = MessageId(local.to_owned());
        let store = self.store();
        let Some(message) = store.message(&id)? else { return Ok(Vec::new()) };
        if value["@type"] == "error" {
            store.update_message_state(&id, &MessageState::Failed { reason: value["message"].as_str().unwrap_or("Not sent").to_owned() })?;
            drop(store);
            self.forget_outgoing_file(session, local);
        } else if let (Some(chat), Some(temporary)) = (value["chat_id"].as_i64(), value["id"].as_i64()) {
            // The temporary id TDLib gives until the server confirms; "sent" names it.
            store.set_remote_id(&id, &messenfeur_telegram::message_remote_id(chat, temporary))?;
        }
        Ok(vec![CoreChange::Conversation { reference: (&message.conversation).into() }])
    }

    fn forget_outgoing_file(&self, session: &Session, local: &str) {
        if let Some(path) = lock(&session.outgoing_files).remove(local) {
            let _ = std::fs::remove_file(path);
        }
    }

    fn apply_telegram_update(&self, session: &Arc<Session>, update: &Value) -> CoreResult<Vec<CoreChange>> {
        let kind = update["@type"].as_str().unwrap_or_default();
        if kind == "updateAuthorizationState" {
            let state = AuthState::from_json(&update["authorization_state"]);
            *lock(&session.auth) = state.clone();
            session.auth_changed.notify_all();
            return self.telegram_session_state(session, &state);
        }
        let Some(account) = session.account() else {
            if kind == "updateUser" {
                self.remember_telegram_user(session, update);
            }
            return Ok(Vec::new());
        };
        let chat_key = |chat_id: i64| ConversationKey::new(account.clone(), chat_id.to_string());
        let mut changes = Vec::new();
        match kind {
            "updateUser" => {
                if let Some(user_id) = self.remember_telegram_user(session, update) {
                    let info = lock(&session.chats).get(&user_id).cloned();
                    if let Some(info) = info {
                        if self.store().conversation(&chat_key(user_id))?.is_some() {
                            self.upsert_telegram_chat(session, &account, &info, true)?;
                            changes.push(CoreChange::Inbox);
                        }
                    }
                }
            }
            "updateNewChat" => {
                let chat = &update["chat"];
                if let Some(info) = mapping::chat_info(chat) {
                    if let ChatKind::Private { user_id } = info.kind {
                        self.telegram_user(session, user_id);
                    }
                    lock(&session.chats).insert(info.id, info.clone());
                    if self.upsert_telegram_chat(session, &account, &info, false)? {
                        if !chat["last_message"].is_null() {
                            self.insert_telegram_message(session, &account, &chat["last_message"])?;
                        }
                        changes.push(CoreChange::Inbox);
                    }
                }
            }
            "updateChatPosition" | "updateChatLastMessage" | "updateChatTitle" | "updateChatReadInbox"
            | "updateChatNotificationSettings" | "updateChatReadOutbox" => {
                let Some(chat_id) = update["chat_id"].as_i64() else { return Ok(changes) };
                let info = {
                    let mut chats = lock(&session.chats);
                    let Some(info) = chats.get_mut(&chat_id) else { return Ok(changes) };
                    let positions: Vec<Value> = match kind {
                        "updateChatPosition" => vec![update["position"].clone()],
                        "updateChatLastMessage" => update["positions"].as_array().cloned().unwrap_or_default(),
                        _ => Vec::new(),
                    };
                    for position in positions.iter().filter_map(mapping::list_position) {
                        if position.order > 0 || info.archived == Some(position.archive) {
                            info.order = position.order;
                            info.pinned = position.pinned;
                            info.archived = Some(position.archive);
                        }
                    }
                    match kind {
                        "updateChatTitle" => info.title = update["title"].as_str().unwrap_or_default().to_owned(),
                        "updateChatReadInbox" => info.unread_count = update["unread_count"].as_u64().unwrap_or_default() as u32,
                        "updateChatNotificationSettings" => {
                            info.muted = update["notification_settings"]["mute_for"].as_i64().unwrap_or_default() > 0
                        }
                        "updateChatReadOutbox" => info.last_read_outbox = update["last_read_outbox_message_id"].as_i64().unwrap_or_default(),
                        _ => {}
                    }
                    info.clone()
                };
                let key = chat_key(chat_id);
                let known = self.store().conversation(&key)?.is_some();
                if known || info.order > 0 {
                    self.upsert_telegram_chat(session, &account, &info, known)?;
                    if kind == "updateChatReadInbox" {
                        self.store().set_unread_count(&key, info.unread_count)?;
                    }
                    if kind == "updateChatLastMessage" && !update["last_message"].is_null() {
                        self.insert_telegram_message(session, &account, &update["last_message"])?;
                        changes.push(CoreChange::Conversation { reference: (&key).into() });
                    }
                    if kind == "updateChatReadOutbox" {
                        let remote = messenfeur_telegram::message_remote_id(chat_id, info.last_read_outbox);
                        let store = self.store();
                        if let Some(read) = store.message_by_remote_id(&account, &remote)? {
                            store.mark_outgoing_read_until(&key, read.sent_at_ms)?;
                        }
                        changes.push(CoreChange::Conversation { reference: (&key).into() });
                    }
                    changes.push(CoreChange::Inbox);
                }
            }
            "updateNewMessage" => {
                if let Some((key, incoming)) = self.insert_telegram_message(session, &account, &update["message"])? {
                    changes.push(CoreChange::Inbox);
                    changes.push(CoreChange::Conversation { reference: (&key).into() });
                    if incoming {
                        changes.push(CoreChange::Incoming { reference: (&key).into() });
                    }
                }
            }
            "updateMessageSendSucceeded" | "updateMessageSendFailed" => {
                let message = &update["message"];
                let (Some(chat_id), Some(old), Some(new)) =
                    (message["chat_id"].as_i64(), update["old_message_id"].as_i64(), message["id"].as_i64())
                else {
                    return Ok(changes);
                };
                let key = chat_key(chat_id);
                let store = self.store();
                let temporary = messenfeur_telegram::message_remote_id(chat_id, old);
                let found = store.message_by_remote_id(&account, &temporary)?;
                match found {
                    Some(local) => {
                        if kind == "updateMessageSendSucceeded" {
                            store.set_remote_id(&local.id, &messenfeur_telegram::message_remote_id(chat_id, new))?;
                            store.update_message_state(&local.id, &MessageState::Sent)?;
                        } else {
                            let reason = update["error"]["message"].as_str().unwrap_or("Not sent").to_owned();
                            store.update_message_state(&local.id, &MessageState::Failed { reason })?;
                        }
                        drop(store);
                        self.forget_outgoing_file(session, &local.id.0);
                    }
                    None if kind == "updateMessageSendSucceeded" => {
                        drop(store);
                        self.insert_telegram_message(session, &account, message)?;
                    }
                    None => {}
                }
                changes.push(CoreChange::Inbox);
                changes.push(CoreChange::Conversation { reference: (&key).into() });
            }
            "updateMessageContent" => {
                let (Some(chat_id), Some(message_id)) = (update["chat_id"].as_i64(), update["message_id"].as_i64()) else { return Ok(changes) };
                let remote = messenfeur_telegram::message_remote_id(chat_id, message_id);
                let store = self.store();
                if let (Some(stored), Some(body)) =
                    (store.message_by_remote_id(&account, &remote)?, mapping::body(&update["new_content"], account.local()))
                {
                    store.set_body(&stored.id, &body)?;
                    changes.push(CoreChange::Inbox);
                    changes.push(CoreChange::Conversation { reference: (&chat_key(chat_id)).into() });
                }
            }
            "updateMessageInteractionInfo" => {
                let (Some(chat_id), Some(message_id)) = (update["chat_id"].as_i64(), update["message_id"].as_i64()) else { return Ok(changes) };
                let remote = messenfeur_telegram::message_remote_id(chat_id, message_id);
                let store = self.store();
                if let Some(mut stored) = store.message_by_remote_id(&account, &remote)? {
                    stored.reactions = mapping::reactions(&update["interaction_info"]);
                    let id = stored.id.clone();
                    if store.refresh_message(&id, &stored)? {
                        changes.push(CoreChange::Conversation { reference: (&chat_key(chat_id)).into() });
                    }
                }
            }
            "updateDeleteMessages" => {
                if update["is_permanent"].as_bool() != Some(true) {
                    return Ok(changes);
                }
                let Some(chat_id) = update["chat_id"].as_i64() else { return Ok(changes) };
                let store = self.store();
                for message_id in update["message_ids"].as_array().into_iter().flatten().filter_map(Value::as_i64) {
                    store.delete_by_remote_id(&account, &messenfeur_telegram::message_remote_id(chat_id, message_id))?;
                }
                changes.push(CoreChange::Inbox);
                changes.push(CoreChange::Conversation { reference: (&chat_key(chat_id)).into() });
            }
            "updateChatAction" => {
                let (Some(chat_id), Some(user_id)) = (update["chat_id"].as_i64(), update["sender_id"]["user_id"].as_i64()) else { return Ok(changes) };
                let active = update["action"]["@type"].as_str() != Some("chatActionCancel");
                changes.push(CoreChange::Typing { reference: (&chat_key(chat_id)).into(), participant: user_id.to_string(), active });
            }
            _ => {}
        }
        Ok(changes)
    }

    fn remember_telegram_user(&self, session: &Session, update: &Value) -> Option<i64> {
        let account = session.account().map(|account| account.local().to_owned()).unwrap_or_default();
        let person = mapping::participant(&update["user"], &account)?;
        let id = person.remote_id.parse().ok()?;
        lock(&session.users).insert(id, person);
        Some(id)
    }

    /// An account's session that ends without Messenfeur asking needs the person.
    fn telegram_session_state(&self, session: &Arc<Session>, state: &AuthState) -> CoreResult<Vec<CoreChange>> {
        let ended = matches!(state, AuthState::LoggingOut | AuthState::Closed | AuthState::WaitPhoneNumber);
        if !ended || session.closing.load(Ordering::SeqCst) {
            if *state == AuthState::Closed {
                lock(&self.telegram.sessions).remove(&session.client.id());
            }
            return Ok(Vec::new());
        }
        let Some(account) = session.account() else { return Ok(Vec::new()) };
        lock(&self.telegram.accounts).remove(&account);
        let store = self.store();
        if let Some(mut stored) = store.account(&account)? {
            stored.state = AccountState::NeedsAttention { reason: "Telegram ended the session".into() };
            store.upsert_account(&stored, now_ms())?;
        }
        Ok(vec![CoreChange::Accounts])
    }

    pub(crate) fn telegram_typing(&self, key: &ConversationKey, typing: bool) {
        if let (Some(session), Ok(chat)) = (self.telegram.session(&key.account), key.remote_id.parse::<i64>()) {
            session.client.typing(chat, typing);
        }
    }

    /// Reads the conversation's messages on Telegram.
    pub(crate) fn mark_telegram_read(&self, key: &ConversationKey) {
        let Some(session) = self.telegram.session(&key.account) else { return };
        let Ok(chat_id) = key.remote_id.parse::<i64>() else { return };
        let ids: Vec<i64> = self
            .store()
            .messages(key, None, 50)
            .unwrap_or_default()
            .into_iter()
            .filter(|message| message.sender != Sender::Me)
            .filter_map(|message| message.remote_id.as_deref().and_then(messenfeur_telegram::parse_message_remote_id))
            .map(|(_, id)| id)
            .collect();
        if !ids.is_empty() {
            session.client.view_messages(chat_id, &ids);
        }
    }

    /// Hands an outgoing message to TDLib. Its temporary id comes back as a response, in
    /// order with the updates that later confirm it.
    pub(crate) fn send_telegram(&self, message: Message, media: Option<Arc<Vec<u8>>>) {
        let fail = |core: &MessenfeurCore, reason: &str| {
            let _ = core.store().update_message_state(&message.id, &MessageState::Failed { reason: reason.into() });
        };
        let Some(session) = self.telegram.session(&message.conversation.account) else {
            return fail(self, "Telegram is not connected");
        };
        let Ok(chat_id) = message.conversation.remote_id.parse::<i64>() else { return fail(self, "unknown chat") };
        let reply_to = message.reply_to.as_deref().and_then(messenfeur_telegram::parse_message_remote_id).map(|(_, id)| id);
        let content = match &message.body {
            MessageBody::Text { text } => messenfeur_telegram::text_content(text),
            MessageBody::Media { attachments, caption } => {
                let (Some(attachment), Some(data)) = (attachments.first(), media) else { return fail(self, "media is missing") };
                let folder = session.directory.join("outgoing");
                let _ = std::fs::create_dir_all(&folder);
                let extension = attachment.mime_type.split('/').nth(1).unwrap_or("bin").split(';').next().unwrap_or("bin");
                let path = folder.join(format!("{}.{extension}", uuid::Uuid::new_v4().simple()));
                if std::fs::write(&path, data.as_slice()).is_err() {
                    return fail(self, "cannot prepare the file");
                }
                lock(&session.outgoing_files).insert(message.id.0.clone(), path.clone());
                media_content(attachment, &path, caption.as_deref())
            }
            _ => return fail(self, "this message cannot be sent to Telegram"),
        };
        session.client.send_message(chat_id, reply_to, content, &format!("send:{}", message.id.0));
    }

    pub(crate) fn telegram_message(&self, message: &Message) -> CoreResult<(Arc<Session>, i64, i64)> {
        let session = self
            .telegram
            .session(&message.conversation.account)
            .ok_or_else(|| CoreError::Network { detail: "Telegram is not connected".into() })?;
        let (chat, id) = message
            .remote_id
            .as_deref()
            .and_then(messenfeur_telegram::parse_message_remote_id)
            .ok_or_else(|| CoreError::InvalidArgument { detail: "the message is not sent yet".into() })?;
        Ok((session, chat, id))
    }

    /// Older messages of a Telegram chat, from TDLib (its database, then the server).
    pub(crate) fn load_older_telegram(&self, key: &ConversationKey) -> CoreResult<u32> {
        let session = self.telegram.session(&key.account).ok_or_else(|| CoreError::Network { detail: "Telegram is not connected".into() })?;
        let chat_id: i64 = key.remote_id.parse().map_err(|_| CoreError::InvalidArgument { detail: key.remote_id.clone() })?;
        if !lock(&session.chats).contains_key(&chat_id) {
            if let Some(info) = session.client.chat(chat_id).ok().as_ref().and_then(mapping::chat_info) {
                lock(&session.chats).insert(chat_id, info);
            }
        }
        let oldest = self
            .store()
            .messages(key, None, u32::MAX)?
            .into_iter()
            .rev()
            .find_map(|message| message.remote_id.as_deref().and_then(messenfeur_telegram::parse_message_remote_id))
            .map(|(_, id)| id)
            .unwrap_or(0);
        let messages = session.client.history(chat_id, oldest, 30).map_err(telegram_error)?;
        let mut inserted = 0;
        for value in &messages {
            if let Some((_, _)) = self.insert_telegram_message(&session, &key.account, value)? {
                inserted += 1;
            }
        }
        Ok(inserted)
    }
}

/// The input content for a file Telegram should send.
fn media_content(attachment: &messenfeur_model::Attachment, path: &Path, caption: Option<&str>) -> Value {
    use messenfeur_model::ContentKind;
    let file = json!({ "@type": "inputFileLocal", "path": path.to_string_lossy() });
    let caption = json!({ "@type": "formattedText", "text": caption.unwrap_or_default(), "entities": [] });
    let seconds = attachment.duration_ms.map(|ms| (ms / 1000) as i64).unwrap_or_default();
    match attachment.kind {
        ContentKind::Photo => json!({
            "@type": "inputMessagePhoto", "photo": file, "caption": caption,
            "width": attachment.width.unwrap_or_default(), "height": attachment.height.unwrap_or_default(),
        }),
        ContentKind::Video => json!({
            "@type": "inputMessageVideo", "video": file, "caption": caption, "duration": seconds,
            "width": attachment.width.unwrap_or_default(), "height": attachment.height.unwrap_or_default(), "supports_streaming": true,
        }),
        ContentKind::Gif => json!({
            "@type": "inputMessageAnimation", "animation": file, "caption": caption, "duration": seconds,
            "width": attachment.width.unwrap_or_default(), "height": attachment.height.unwrap_or_default(),
        }),
        ContentKind::Voice => json!({ "@type": "inputMessageVoiceNote", "voice_note": file, "duration": seconds, "caption": caption }),
        ContentKind::Audio => json!({ "@type": "inputMessageAudio", "audio": file, "duration": seconds, "caption": caption }),
        _ => json!({ "@type": "inputMessageDocument", "document": file, "caption": caption }),
    }
}

#[cfg(test)]
pub(crate) fn apply_update_for_test(core: &MessenfeurCore, account: &AccountId, update: Value) -> CoreResult<Vec<CoreChange>> {
    let session = test_session(core, account);
    core.apply_telegram_update(&session, &update)
}

#[cfg(test)]
fn test_session(core: &MessenfeurCore, account: &AccountId) -> Arc<Session> {
    if let Some(session) = core.telegram.session(account) {
        return session;
    }
    // No TDLib in tests: a session without a running instance, fed updates directly.
    let session = Arc::new(Session {
        client: TelegramClient::detached(),
        directory: std::env::temp_dir(),
        account: Mutex::new(Some(account.clone())),
        auth: Mutex::new(AuthState::Ready),
        auth_changed: Condvar::new(),
        closing: AtomicBool::new(false),
        chats: Mutex::new(HashMap::new()),
        users: Mutex::new(HashMap::new()),
        outgoing_files: Mutex::new(HashMap::new()),
    });
    lock(&core.telegram.accounts).insert(account.clone(), Arc::clone(&session));
    session
}
