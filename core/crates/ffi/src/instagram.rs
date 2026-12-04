//! Instagram and Messenger accounts: sign-in, the Go client of each account, and its events.
//! Both of Meta's services go through the same Go library and publish the same events.
//!
//! Events arrive on Go's threads. They are queued and applied by one worker thread, in
//! order, so the Go side is never blocked by the store and never called back while it
//! publishes.

use std::ops::Not;
use crate::{AccountRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessenfeurCore, now_ms};
use messenfeur_instagram::{
    AccountInfo, Event, GoClient, InstagramError, LoginProgress, LoginStep, Message as IgMessage, MessagePage, Person, Platform, Sent,
    ThreadLookup,
    conversation_from_thread, message_from_instagram, outgoing_message_id,
};
use messenfeur_model::{
    Account, AccountId, AccountState, Conversation, ConversationKey, ConversationKind, MessageBody, MessageId, MessageState,
    Sender, Service,
};
use messenfeur_store::{InsertOutcome, Store};
use std::collections::HashMap;
use std::sync::mpsc::{Receiver, Sender as ChannelSender, channel};
use std::path::PathBuf;
use std::sync::{Arc, Mutex, Weak};

/// The account a client belongs to, known once its session is.
type AccountSlot = Arc<Mutex<Option<AccountId>>>;

pub(crate) struct QueuedEvent {
    slot: AccountSlot,
    json: String,
}

/// Bytes of a photo, video or voice message waiting to be sent. Kept in memory only, while
/// the app runs, so a failed send can be retried.
pub(crate) struct PendingMedia {
    pub(crate) data: Vec<u8>,
    pub(crate) waveform: Vec<f32>,
}

pub(crate) struct Instagram {
    clients: Mutex<HashMap<AccountId, Arc<GoClient>>>,
    pub(crate) pending_media: Mutex<HashMap<MessageId, Arc<PendingMedia>>>,
    /// Tray ids of stickers waiting to be sent, while the app runs.
    pub(crate) pending_stickers: Mutex<HashMap<MessageId, String>>,
    /// Sign-ins in progress, one per platform.
    login: Mutex<HashMap<&'static str, (Arc<GoClient>, AccountSlot)>>,
    events: ChannelSender<QueuedEvent>,
    locale: String,
    /// Where Messenger keeps the stores of its encrypted chats, next to the database.
    directory: PathBuf,
}

impl Instagram {
    pub(crate) fn new(locale: String, directory: PathBuf) -> (Instagram, Receiver<QueuedEvent>) {
        let (events, receiver) = channel();
        (
            Instagram {
                clients: Mutex::default(),
                pending_media: Mutex::default(),
                pending_stickers: Mutex::default(),
                login: Mutex::default(),
                events,
                locale,
                directory,
            },
            receiver,
        )
    }

    fn new_client(&self, session: Option<&serde_json::Value>, platform: Platform, slot: AccountSlot) -> Arc<GoClient> {
        let events = self.events.clone();
        let handler_slot = Arc::clone(&slot);
        Arc::new(GoClient::for_platform(
            session,
            &self.locale,
            platform,
            &self.directory.to_string_lossy(),
            Arc::new(move |json: &str| {
                let _ = events.send(QueuedEvent { slot: Arc::clone(&handler_slot), json: json.to_owned() });
            }),
        ))
    }

    pub(crate) fn client(&self, account: &AccountId) -> Option<Arc<GoClient>> {
        lock(&self.clients).get(account).cloned()
    }
}

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

fn participant_of(contact: &ContactRecord) -> messenfeur_model::Participant {
    messenfeur_model::Participant {
        remote_id: contact.id.clone(),
        display_name: Some(contact.name.clone()).filter(|name| !name.is_empty()).or_else(|| Some(contact.username.clone())),
        handle: Some(format!("@{}", contact.username)).filter(|_| !contact.username.is_empty()),
        avatar_ref: contact.avatar_url.clone(),
    }
}

/// Media of Messenger's encrypted chats, which the Go client downloads and decrypts.
pub(crate) const MESSENGER_MEDIA_PREFIX: &str = "messenger-media:";

/// Why a media message cannot be retried: its bytes only lived while the app ran.
const MEDIA_GONE: &str = "Send this media again: Messenfeur no longer has it";

/// Starts the worker that applies Instagram events to the store.
pub(crate) fn start_worker(core: Weak<MessenfeurCore>, events: Receiver<QueuedEvent>) {
    std::thread::Builder::new()
        .name("instagram-events".into())
        .spawn(move || {
            while let Ok(event) = events.recv() {
                let Some(core) = core.upgrade() else { return };
                match serde_json::from_str::<Event>(&event.json) {
                    Ok(parsed) => core.apply_instagram_event(&event.slot, parsed),
                    Err(error) => {
                        let kind = serde_json::from_str::<serde_json::Value>(&event.json)
                            .ok()
                            .and_then(|value| value.get("type").and_then(|kind| kind.as_str()).map(str::to_owned))
                            .unwrap_or_default();
                        crate::diagnostics::report(&format!(
                            "Instagram event {kind:?} not read: {:?} error at column {}",
                            error.classify(),
                            error.column()
                        ));
                    }
                }
            }
        })
        .expect("start the Instagram event worker");
}

/// A client context in the app's format: the time in milliseconds shifted by 22 bits, with
/// random low bits.
pub(crate) fn new_otid() -> String {
    let now = now_ms() as u64;
    let random = u64::from(u32::from_le_bytes(uuid::Uuid::new_v4().as_bytes()[..4].try_into().unwrap())) & 0x3f_ffff;
    ((now << 22) | random).to_string()
}

pub(crate) fn instagram_error(error: InstagramError) -> CoreError {
    match error {
        InstagramError::Login(detail) => CoreError::Login { detail },
        InstagramError::Network(detail) => CoreError::Network { detail },
        other => CoreError::Service { detail: other.to_string() },
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LoginOptionRecord {
    pub value: String,
    pub label: String,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LoginFieldRecord {
    pub id: String,
    /// `username`, `password`, `2fa_code`, `email`, `phone_number`, `select`…
    pub kind: String,
    pub name: String,
    pub description: String,
    pub default_value: String,
    pub autofill_domain: String,
    pub options: Vec<LoginOptionRecord>,
    pub optional: bool,
}

/// One step of a service's sign-in, rendered by the app with native fields.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct LoginStepRecord {
    /// `user_input` (fill the fields), `display_and_wait` (wait, e.g. for an approval on
    /// another device), or another kind the app cannot complete.
    pub kind: String,
    pub id: String,
    /// The service's own instructions.
    pub instructions: String,
    pub fields: Vec<LoginFieldRecord>,
    pub display_kind: Option<String>,
    pub display_data: Option<String>,
    pub can_cancel: bool,
}

impl From<LoginStep> for LoginStepRecord {
    fn from(step: LoginStep) -> Self {
        LoginStepRecord {
            kind: step.kind,
            id: step.id,
            instructions: step.instructions,
            fields: step
                .fields
                .into_iter()
                .map(|field| LoginFieldRecord {
                    id: field.id,
                    kind: field.kind,
                    name: field.name,
                    description: field.description,
                    default_value: field.default_value,
                    autofill_domain: field.autofill_domain,
                    options: field.options.into_iter().map(|option| LoginOptionRecord { value: option.value, label: option.label }).collect(),
                    optional: field.optional,
                })
                .collect(),
            display_kind: step.display.as_ref().map(|display| display.kind.clone()),
            display_data: step.display.map(|display| display.data).filter(|data| !data.is_empty()),
            can_cancel: step.can_cancel,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum LoginProgressRecord {
    Step { step: LoginStepRecord },
    Complete { account: AccountRecord },
}

/// An account of a service someone can write to.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ContactRecord {
    /// The service's id for messaging.
    pub id: String,
    /// The service's id for the profile.
    pub profile_id: String,
    pub username: String,
    pub name: String,
    pub avatar_url: Option<String>,
    pub verified: bool,
}

impl From<Person> for ContactRecord {
    fn from(person: Person) -> Self {
        ContactRecord {
            id: person.fbid,
            profile_id: person.igid,
            username: person.username,
            name: person.name,
            avatar_url: Some(person.avatar).filter(|url| !url.is_empty()),
            verified: person.verified,
        }
    }
}

fn service_of(platform: Platform) -> Service {
    match platform {
        Platform::Instagram => Service::Instagram,
        Platform::Messenger => Service::Messenger,
    }
}

fn platform_of(service: Service) -> Platform {
    if service == Service::Messenger { Platform::Messenger } else { Platform::Instagram }
}

fn account_for(info: &AccountInfo, platform: Platform) -> Account {
    let service = service_of(platform);
    let id = AccountId::new(service, info.fbid.clone());
    Account {
        service,
        display_name: Some(info.name.clone())
            .filter(|name| !name.is_empty())
            .or_else(|| Some(format!("@{}", info.username)).filter(|_| !info.username.is_empty()))
            .unwrap_or_else(|| "Messenger".to_owned()),
        handle: Some(format!("@{}", info.username)).filter(|_| !info.username.is_empty()),
        state: AccountState::Active,
        id,
    }
}

#[uniffi::export]
impl MessenfeurCore {
    /// Advances the Instagram sign-in. Start with the `username` and `password` fields, then
    /// send the fields of each step the service returns (an empty map keeps waiting on a
    /// display step). Blocks on the network: call it off the main thread.
    pub fn instagram_login(&self, input: HashMap<String, String>) -> CoreResult<LoginProgressRecord> {
        self.meta_login(Platform::Instagram, input)
    }

    /// Abandons the sign-in in progress.
    pub fn instagram_login_cancel(&self) {
        self.meta_login_cancel(Platform::Instagram);
    }

    /// Advances the Messenger sign-in, as `instagram_login` does for Instagram: Meta's own
    /// screens, field by field. Blocks on the network.
    pub fn messenger_login(&self, input: HashMap<String, String>) -> CoreResult<LoginProgressRecord> {
        self.meta_login(Platform::Messenger, input)
    }

    /// Abandons the Messenger sign-in in progress.
    pub fn messenger_login_cancel(&self) {
        self.meta_login_cancel(Platform::Messenger);
    }

    /// Opens the stored Instagram and Messenger sessions and starts receiving messages. Returns at once;
    /// the inbox arrives through change notifications.
    pub fn connect_instagram(&self) -> CoreResult<()> {
        let accounts = self.store().accounts()?;
        // An account that needs the person (an ended session, a check) is not retried on its
        // own: each attempt would be one more request Instagram refuses.
        for account in accounts.into_iter().filter(|account| account.service.is_meta() && account.state == AccountState::Active) {
            if self.instagram.client(&account.id).is_some() {
                continue;
            }
            let Some(secret) = self.store().secret(&account.id)? else { continue };
            // What the local cache already has, so the client fetches only what changed.
            let known = self.store().latest_service_message_times(&account.id)?;
            let Ok(session) = serde_json::from_slice::<serde_json::Value>(&secret) else { continue };
            let slot: AccountSlot = Arc::new(Mutex::new(Some(account.id.clone())));
            let client = self.instagram.new_client(Some(&session), platform_of(account.service), slot);
            lock(&self.instagram.clients).insert(account.id.clone(), Arc::clone(&client));
            let core = self.weak();
            let id = account.id.clone();
            std::thread::spawn(move || {
                if let Err(error) = client.call::<serde_json::Value>("connect", &serde_json::json!({ "known": known })) {
                    if let Some(core) = core.upgrade() {
                        core.instagram_failed(&id, &error);
                    }
                }
            });
        }
        Ok(())
    }

    /// Reconnects the real-time streams at once, for example when the network comes back,
    /// instead of waiting for the next retry.
    pub fn reconnect(&self) {
        for client in self.signal.all_clients() {
            client.reconnect();
        }
        self.whatsapp.reconnect();
        let clients: Vec<_> = lock(&self.instagram.clients).values().cloned().collect();
        for client in clients {
            std::thread::spawn(move || {
                let _ = client.call::<serde_json::Value>("reconnect", &serde_json::json!({}));
            });
        }
    }

    /// Whether some account needs a permanent connection (no push channel reaches the app).
    pub fn needs_connection(&self) -> bool {
        !lock(&self.instagram.clients).is_empty() || self.signal.has_clients() || self.telegram.has_sessions() || self.whatsapp.has_sessions()
    }

    /// Signs out of a service account and deletes everything Messenfeur kept for it.
    pub fn sign_out(&self, account_id: String) -> CoreResult<()> {
        let id = AccountId::parse(&account_id).ok_or_else(|| CoreError::InvalidArgument { detail: account_id.clone() })?;
        if id.service().is_meta() {
            if let Some(client) = lock(&self.instagram.clients).remove(&id) {
                let _ = client.call::<serde_json::Value>("logout", &serde_json::json!({}));
            }
        }
        if id.service() == Service::Signal {
            self.sign_out_signal(&id);
        }
        if id.service() == Service::Telegram {
            self.sign_out_telegram(&id);
        }
        if id.service() == Service::WhatsApp {
            self.sign_out_whatsapp(&id);
        }
        self.store().remove_account(&id)?;
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(())
    }

    /// Finds Instagram accounts to write to. Blocks on the network.
    pub fn instagram_search(&self, account_id: String, query: String) -> CoreResult<Vec<ContactRecord>> {
        let client = self.instagram_client(&account_id)?;
        let people: Vec<Person> = client.call("users.search", &serde_json::json!({ "query": query })).map_err(instagram_error)?;
        Ok(people.into_iter().map(Into::into).collect())
    }

    /// The direct conversation with a person, or `None` if the accounts never wrote to each
    /// other (send the first message with `instagram_start_conversation`).
    pub fn instagram_conversation_with(&self, account_id: String, contact: ContactRecord) -> CoreResult<Option<ConversationRef>> {
        let client = self.instagram_client(&account_id)?;
        let lookup: ThreadLookup = client.call("thread.with", &serde_json::json!({ "fbid": contact.id })).map_err(instagram_error)?;
        if lookup.thread.is_empty() {
            return Ok(None);
        }
        let key = ConversationKey::new(AccountId::parse(&account_id).unwrap(), lookup.thread);
        self.ensure_direct_conversation(&key, &contact)?;
        Ok(Some((&key).into()))
    }

    /// Starts a direct conversation with a first text message and returns the conversation.
    pub fn instagram_start_conversation(&self, account_id: String, contact: ContactRecord, text: String) -> CoreResult<ConversationRef> {
        let client = self.instagram_client(&account_id)?;
        let otid = new_otid();
        let lookup: ThreadLookup = client
            .call("send_to_user", &serde_json::json!({ "igid": contact.profile_id, "fbid": contact.id, "text": text, "otid": otid }))
            .map_err(instagram_error)?;
        if lookup.thread.is_empty() {
            return Err(CoreError::Service { detail: "Instagram did not create the conversation".into() });
        }
        let key = ConversationKey::new(AccountId::parse(&account_id).unwrap(), lookup.thread);
        self.ensure_direct_conversation(&key, &contact)?;
        let message = messenfeur_model::Message {
            id: outgoing_message_id(&otid),
            conversation: key.clone(),
            remote_id: Some(lookup.message_id).filter(|id| !id.is_empty()),
            sender: Sender::Me,
            sent_at_ms: if lookup.timestamp_ms > 0 { lookup.timestamp_ms } else { now_ms() },
            body: messenfeur_model::MessageBody::Text { text },
            state: MessageState::Sent,
            reply_to: None,
            reactions: Vec::new(),
        };
        if self.store().message(&message.id)?.is_none() {
            self.store().insert_message(&message)?;
        }
        let reference: ConversationRef = (&key).into();
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: reference.clone() }]);
        Ok(reference)
    }

    /// Sets the account's reaction to a message, or removes it with `None`. Shown at once,
    /// undone if the service refuses. Blocks on the network.
    pub fn react(&self, message_id: String, emoji: Option<String>) -> CoreResult<()> {
        if let Some(message) = self.service_message(&message_id, Service::WhatsApp)? {
            let account = message.conversation.account.clone();
            let remote_id = message.remote_id.clone().unwrap_or_default();
            let previous = message.reactions.iter().find(|reaction| reaction.sender == Sender::Me).map(|r| r.emoji.clone());
            let reference: ConversationRef = (&message.conversation).into();
            self.store().set_reaction(&account, &remote_id, &Sender::Me, emoji.as_deref())?;
            self.notify(&[CoreChange::Conversation { reference: reference.clone() }]);
            if let Err(error) = self.whatsapp_react(&message, emoji.as_deref()) {
                self.store().set_reaction(&account, &remote_id, &Sender::Me, previous.as_deref())?;
                self.notify(&[CoreChange::Conversation { reference }]);
                return Err(error);
            }
            return Ok(());
        }
        if let Some(message) = self.service_message(&message_id, Service::Telegram)? {
            let (session, chat, id) = self.telegram_message(&message)?;
            let account = message.conversation.account.clone();
            let remote_id = message.remote_id.clone().unwrap_or_default();
            let previous = message.reactions.iter().find(|reaction| reaction.sender == Sender::Me).map(|r| r.emoji.clone());
            let reference: ConversationRef = (&message.conversation).into();
            self.store().set_reaction(&account, &remote_id, &Sender::Me, emoji.as_deref())?;
            self.notify(&[CoreChange::Conversation { reference: reference.clone() }]);
            let result = match (&emoji, &previous) {
                (Some(emoji), _) => session.client_react(chat, id, emoji, false),
                (None, Some(previous)) => session.client_react(chat, id, previous, true),
                (None, None) => Ok(()),
            };
            if let Err(error) = result {
                self.store().set_reaction(&account, &remote_id, &Sender::Me, previous.as_deref())?;
                self.notify(&[CoreChange::Conversation { reference }]);
                return Err(crate::telegram::telegram_error(error));
            }
            return Ok(());
        }
        if let Some(message) = self.signal_message(&message_id)? {
            let account = message.conversation.account.clone();
            let remote_id = message.remote_id.clone().unwrap_or_default();
            let previous = message.reactions.iter().find(|reaction| reaction.sender == Sender::Me).map(|r| r.emoji.clone());
            let reference: ConversationRef = (&message.conversation).into();
            self.store().set_reaction(&account, &remote_id, &Sender::Me, emoji.as_deref())?;
            self.notify(&[CoreChange::Conversation { reference: reference.clone() }]);
            if let Err(error) = self.react_signal(&message, emoji, previous.clone()) {
                self.store().set_reaction(&account, &remote_id, &Sender::Me, previous.as_deref())?;
                self.notify(&[CoreChange::Conversation { reference }]);
                return Err(error);
            }
            return Ok(());
        }
        let (message, remote_id, client) = self.sent_instagram_message(&message_id)?;
        let account = message.conversation.account.clone();
        let previous = message.reactions.iter().find(|reaction| reaction.sender == Sender::Me).map(|r| r.emoji.clone());
        let reference: ConversationRef = (&message.conversation).into();
        self.store().set_reaction(&account, &remote_id, &Sender::Me, emoji.as_deref())?;
        self.notify(&[CoreChange::Conversation { reference: reference.clone() }]);
        let result = client.call::<serde_json::Value>(
            "react",
            &serde_json::json!({
                "thread": message.conversation.remote_id,
                "message_id": remote_id,
                "emoji": emoji.clone().or(previous.clone()).unwrap_or_default(),
                "remove": emoji.is_none(),
            }),
        );
        if let Err(error) = result {
            self.store().set_reaction(&account, &remote_id, &Sender::Me, previous.as_deref())?;
            self.notify(&[CoreChange::Conversation { reference }]);
            return Err(instagram_error(error));
        }
        Ok(())
    }

    /// Removes a message for everyone: the account's own, or, where the service lets group
    /// admins do it (Telegram, WhatsApp), someone else's. Blocks on the network.
    pub fn unsend(&self, message_id: String) -> CoreResult<()> {
        if let Some(message) = self.service_message(&message_id, Service::WhatsApp)? {
            if message.sender != Sender::Me && message.conversation.remote_id.ends_with("@g.us").not() {
                return Err(CoreError::InvalidArgument { detail: "only your own messages can be removed for everyone".into() });
            }
            self.whatsapp_revoke(&message)?;
            self.store().delete_message(&message.id)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        if let Some(message) = self.service_message(&message_id, Service::Telegram)? {
            let (session, chat, id) = self.telegram_message(&message)?;
            session.client_delete(chat, id).map_err(crate::telegram::telegram_error)?;
            self.store().delete_message(&message.id)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        if let Some(message) = self.signal_message(&message_id)? {
            if message.sender != Sender::Me {
                return Err(CoreError::InvalidArgument { detail: "only your own messages can be removed for everyone".into() });
            }
            self.unsend_signal(&message)?;
            self.store().delete_message(&message.id)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        let (message, remote_id, client) = self.sent_instagram_message(&message_id)?;
        if message.sender != Sender::Me {
            return Err(CoreError::InvalidArgument { detail: "only your own messages can be removed for everyone".into() });
        }
        client
            .call::<serde_json::Value>("unsend", &serde_json::json!({ "thread": message.conversation.remote_id, "message_id": remote_id }))
            .map_err(instagram_error)?;
        self.store().delete_by_remote_id(&message.conversation.account, &remote_id)?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        Ok(())
    }

    /// Replaces the text of one of the account's messages. Blocks on the network.
    pub fn edit_message(&self, message_id: String, text: String) -> CoreResult<()> {
        if text.trim().is_empty() {
            return Err(CoreError::InvalidArgument { detail: "empty message".into() });
        }
        if let Some(message) = self.service_message(&message_id, Service::WhatsApp)? {
            if message.sender != Sender::Me || !matches!(message.body, MessageBody::Text { .. }) {
                return Err(CoreError::InvalidArgument { detail: "only your own texts can be edited".into() });
            }
            self.whatsapp_edit(&message, &text)?;
            let remote_id = message.remote_id.clone().unwrap_or_default();
            self.store().edit_text(&message.conversation.account, &remote_id, &text)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        if let Some(message) = self.service_message(&message_id, Service::Telegram)? {
            if message.sender != Sender::Me || !matches!(message.body, MessageBody::Text { .. }) {
                return Err(CoreError::InvalidArgument { detail: "only your own texts can be edited".into() });
            }
            let (session, chat, id) = self.telegram_message(&message)?;
            session.client_edit(chat, id, &text).map_err(crate::telegram::telegram_error)?;
            let remote_id = message.remote_id.clone().unwrap_or_default();
            self.store().edit_text(&message.conversation.account, &remote_id, &text)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        if let Some(message) = self.signal_message(&message_id)? {
            if message.sender != Sender::Me || !matches!(message.body, MessageBody::Text { .. }) {
                return Err(CoreError::InvalidArgument { detail: "only your own texts can be edited".into() });
            }
            self.edit_signal(&message, &text)?;
            let remote_id = message.remote_id.clone().unwrap_or_default();
            self.store().edit_text(&message.conversation.account, &remote_id, &text)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
            return Ok(());
        }
        let (message, remote_id, client) = self.sent_instagram_message(&message_id)?;
        if message.sender != Sender::Me || !matches!(message.body, MessageBody::Text { .. }) {
            return Err(CoreError::InvalidArgument { detail: "only your own texts can be edited".into() });
        }
        client
            .call::<serde_json::Value>(
                "edit",
                &serde_json::json!({ "thread": message.conversation.remote_id, "message_id": remote_id, "text": text, "otid": new_otid() }),
            )
            .map_err(instagram_error)?;
        self.store().edit_text(&message.conversation.account, &remote_id, &text)?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        Ok(())
    }

    /// Starts an Instagram group with these people and returns it. Blocks on the network.
    pub fn instagram_create_group(&self, account_id: String, contacts: Vec<ContactRecord>) -> CoreResult<ConversationRef> {
        if contacts.len() < 2 {
            return Err(CoreError::InvalidArgument { detail: "a group needs at least two other people".into() });
        }
        let client = self.instagram_client(&account_id)?;
        let fbids: Vec<&str> = contacts.iter().map(|contact| contact.id.as_str()).collect();
        let lookup: ThreadLookup = client
            .call("group.create", &serde_json::json!({ "fbids": fbids, "otid": new_otid() }))
            .map_err(instagram_error)?;
        if lookup.thread.is_empty() {
            return Err(CoreError::Service { detail: "Instagram did not create the group".into() });
        }
        let key = ConversationKey::new(AccountId::parse(&account_id).unwrap(), lookup.thread);
        {
            let store = self.store();
            // The thread event may come after this returns: show the group at once.
            if store.conversation(&key)?.is_none() {
                store.upsert_conversation(&Conversation {
                    key: key.clone(),
                    kind: ConversationKind::Group,
                    title: None,
                    participants: contacts.iter().map(participant_of).collect(),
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

    /// Mutes or unmutes a conversation. On Instagram the service keeps it, for every device
    /// of the account. Blocks on the network.
    pub fn set_muted(&self, reference: ConversationRef, muted: bool) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if key.service().is_meta() {
            self.instagram_client(&reference.account_id)?
                .call::<serde_json::Value>("thread.mute", &serde_json::json!({ "thread": key.remote_id, "muted": muted }))
                .map_err(instagram_error)?;
        }
        if key.service() == Service::Telegram {
            let session = self.telegram_session(&reference.account_id)?;
            let chat: i64 = key.remote_id.parse().map_err(|_| CoreError::InvalidArgument { detail: key.remote_id.clone() })?;
            session.client_mute(chat, muted).map_err(crate::telegram::telegram_error)?;
        }
        if key.service() == Service::WhatsApp {
            self.whatsapp_call(&reference.account_id, "chat.mute", serde_json::json!({ "chat": key.remote_id, "value": muted }))?;
        }
        let store = self.store();
        if let Some(conversation) = store.conversation(&key)? {
            store.set_flags(&key, conversation.pinned, muted, conversation.archived)?;
        }
        drop(store);
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Leaves an Instagram group; it disappears from Messenfeur. Blocks on the network.
    pub fn leave_group(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if matches!(key.service(), Service::WhatsApp | Service::Telegram) {
            self.edit_group(reference, crate::GroupChangeRecord::Leave)?;
            self.store().delete_conversation(&key)?;
            self.notify(&[CoreChange::Inbox]);
            return Ok(());
        }
        if key.service() == Service::Signal {
            self.signal_client(&reference.account_id)?
                .edit_group(key.remote_id.clone(), messenfeur_signal::GroupChange::Leave)
                .map_err(crate::signal::signal_error)?;
            self.store().delete_conversation(&key)?;
            self.notify(&[CoreChange::Inbox]);
            return Ok(());
        }
        self.instagram_client(&reference.account_id)?
            .call::<serde_json::Value>("group.leave", &serde_json::json!({ "thread": key.remote_id }))
            .map_err(instagram_error)?;
        self.store().delete_conversation(&key)?;
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Adds people found by search to an Instagram group. Blocks on the network.
    pub fn add_to_group(&self, reference: ConversationRef, contacts: Vec<ContactRecord>) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if matches!(key.service(), Service::Signal | Service::WhatsApp | Service::Telegram) {
            let people = contacts.into_iter().map(|contact| contact.id).collect();
            return self.edit_group(reference, crate::GroupChangeRecord::Add { people });
        }
        let people: Vec<&str> = contacts.iter().map(|contact| contact.profile_id.as_str()).collect();
        self.instagram_client(&reference.account_id)?
            .call::<serde_json::Value>("group.add", &serde_json::json!({ "thread": key.remote_id, "people": people }))
            .map_err(instagram_error)?;
        Ok(())
    }

    /// Takes someone out of an Instagram group. Blocks on the network.
    pub fn remove_from_group(&self, reference: ConversationRef, participant_remote_id: String) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if matches!(key.service(), Service::Signal | Service::WhatsApp | Service::Telegram) {
            return self.edit_group(reference, crate::GroupChangeRecord::Remove { person: participant_remote_id });
        }
        self.instagram_client(&reference.account_id)?
            .call::<serde_json::Value>("group.remove", &serde_json::json!({ "thread": key.remote_id, "person": participant_remote_id }))
            .map_err(instagram_error)?;
        Ok(())
    }

    /// Blocks or unblocks someone on Instagram. Blocks on the network.
    pub fn set_blocked(&self, account_id: String, participant_remote_id: String, blocked: bool) -> CoreResult<()> {
        if AccountId::parse(&account_id).is_some_and(|id| id.service() == Service::WhatsApp) {
            self.whatsapp_call(&account_id, "block", serde_json::json!({ "person": participant_remote_id, "blocked": blocked }))?;
            return Ok(());
        }
        if AccountId::parse(&account_id).is_some_and(|id| id.service() == Service::Telegram) {
            return self.telegram_block(&account_id, &participant_remote_id, blocked);
        }
        if AccountId::parse(&account_id).is_some_and(|id| id.service() == Service::Signal) {
            return self
                .signal_client(&account_id)?
                .set_blocked(participant_remote_id, blocked)
                .map_err(crate::signal::signal_error);
        }
        self.instagram_client(&account_id)?
            .call::<serde_json::Value>("user.block", &serde_json::json!({ "person": participant_remote_id, "blocked": blocked }))
            .map_err(instagram_error)?;
        Ok(())
    }

    /// Message requests of every account, newest first.
    pub fn message_requests(&self) -> CoreResult<Vec<crate::ConversationSummaryRecord>> {
        Ok(self.store().message_requests(messenfeur_model::InboxFilter::All)?.into_iter().map(Into::into).collect())
    }

    /// Loads the next page of older conversations, as the official app does when the list is
    /// scrolled to its end. Returns whether more remain. Blocks on the network.
    pub fn load_more_conversations(&self) -> CoreResult<bool> {
        self.page_instagram_folders("inbox.more")
    }

    /// Loads the first page of message requests, when the person opens them. Blocks on the
    /// network.
    pub fn load_message_requests(&self) -> CoreResult<()> {
        self.page_instagram_folders("requests.load").map(|_| ())
    }

    /// Accepts a message request: the conversation joins the inbox. Blocks on the network.
    pub fn accept_request(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if key.service() == Service::Signal {
            self.signal_client(&reference.account_id)?
                .answer_request(key.remote_id.clone(), messenfeur_signal::RequestAnswer::Accept)
                .map_err(crate::signal::signal_error)?;
            self.store().accept_request(&key)?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
            return Ok(());
        }
        let client = self.instagram_client(&reference.account_id)?;
        client
            .call::<serde_json::Value>("request.accept", &serde_json::json!({ "thread": key.remote_id, "otid": new_otid() }))
            .map_err(instagram_error)?;
        self.store().accept_request(&key)?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }

    /// Declines a message request: Instagram deletes it for the account, and so does
    /// Messenfeur. The sender is not told. Blocks on the network.
    pub fn decline_request(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if key.service() == Service::Signal {
            self.signal_client(&reference.account_id)?
                .answer_request(key.remote_id.clone(), messenfeur_signal::RequestAnswer::Delete)
                .map_err(crate::signal::signal_error)?;
            self.store().delete_conversation(&key)?;
            self.notify(&[CoreChange::Inbox]);
            return Ok(());
        }
        let client = self.instagram_client(&reference.account_id)?;
        client
            .call::<serde_json::Value>("thread.delete", &serde_json::json!({ "thread": key.remote_id }))
            .map_err(instagram_error)?;
        self.store().delete_conversation(&key)?;
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Renames a group. Blocks on the network.
    pub fn rename_group(&self, reference: ConversationRef, title: String) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if matches!(key.service(), Service::Signal | Service::WhatsApp | Service::Telegram) {
            self.edit_group(reference.clone(), crate::GroupChangeRecord::Title { title: title.clone() })?;
            self.store().set_title(&key, Some(title.trim()).filter(|title| !title.is_empty()))?;
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
            return Ok(());
        }
        let client = self.instagram_client(&reference.account_id)?;
        client
            .call::<serde_json::Value>("group.rename", &serde_json::json!({ "thread": key.remote_id, "title": title.trim() }))
            .map_err(instagram_error)?;
        self.store().set_title(&key, Some(title.trim()).filter(|title| !title.is_empty()))?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }

    /// Loads older messages of an Instagram conversation from the service. Returns how many
    /// were new. Blocks on the network.
    pub fn load_older_messages(&self, reference: ConversationRef) -> CoreResult<u32> {
        let key = crate::conversation_key(&reference)?;
        if key.service() == Service::Telegram {
            let inserted = self.load_older_telegram(&key)?;
            self.notify(&[CoreChange::Conversation { reference }]);
            return Ok(inserted);
        }
        if !key.service().is_meta() {
            return Ok(0);
        }
        let client = self.instagram.client(&key.account).ok_or_else(|| CoreError::Network { detail: "not connected".into() })?;
        let oldest = self.store().messages(&key, None, u32::MAX)?.last().and_then(|message| message.remote_id.clone());
        let page: MessagePage = client
            .call("messages.before", &serde_json::json!({ "thread": key.remote_id, "before_message_id": oldest.unwrap_or_default(), "count": 30 }))
            .map_err(instagram_error)?;
        let inserted = self.import_instagram_messages(&key, &page.messages, false)?;
        self.notify(&[CoreChange::Conversation { reference }]);
        Ok(inserted)
    }
}

impl MessenfeurCore {
    fn meta_login(&self, platform: Platform, input: HashMap<String, String>) -> CoreResult<LoginProgressRecord> {
        let (client, slot) = {
            let mut login = lock(&self.instagram.login);
            login
                .entry(platform.code())
                .or_insert_with(|| {
                    let slot: AccountSlot = Arc::default();
                    (self.instagram.new_client(None, platform, Arc::clone(&slot)), slot)
                })
                .clone()
        };
        // The client stays after a failure: retries come from the same app installation,
        // as they would from the official app.
        let progress: LoginProgress = client.call("login.submit", &serde_json::json!(input)).map_err(instagram_error)?;
        if let Some(step) = progress.step {
            return Ok(LoginProgressRecord::Step { step: step.into() });
        }
        let Some(info) = progress.complete else {
            return Err(CoreError::Service { detail: "The service returned no sign-in result".into() });
        };
        let account = account_for(&info, platform);
        self.store().upsert_account(&account, now_ms())?;
        *lock(&slot) = Some(account.id.clone());
        lock(&self.instagram.clients).insert(account.id.clone(), client);
        lock(&self.instagram.login).remove(platform.code());
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(LoginProgressRecord::Complete { account: account.into() })
    }

    fn meta_login_cancel(&self, platform: Platform) {
        let client = lock(&self.instagram.login).get(platform.code()).map(|(client, _)| Arc::clone(client));
        if let Some(client) = client {
            let _ = client.call::<serde_json::Value>("login.cancel", &serde_json::json!({}));
        }
    }

    /// The bytes of a Messenger encrypted-chat media: any connected Messenger client can
    /// fetch it, since the reference carries its key.
    pub(crate) fn messenger_load_media(&self, reference: &str) -> CoreResult<Vec<u8>> {
        use base64::Engine;
        #[derive(serde::Deserialize)]
        struct Downloaded {
            data: String,
        }
        let clients: Vec<_> = lock(&self.instagram.clients)
            .iter()
            .filter(|(id, _)| id.service() == Service::Messenger)
            .map(|(_, client)| Arc::clone(client))
            .collect();
        let mut last = CoreError::Network { detail: "Messenger is not connected".into() };
        for client in clients {
            match client.call::<Downloaded>("media.download", &serde_json::json!({ "ref": reference })) {
                Ok(downloaded) => {
                    return base64::engine::general_purpose::STANDARD
                        .decode(downloaded.data)
                        .map_err(|error| CoreError::Service { detail: error.to_string() });
                }
                Err(error) => last = instagram_error(error),
            }
        }
        Err(last)
    }

    fn page_instagram_folders(&self, method: &str) -> CoreResult<bool> {
        let clients: Vec<_> = lock(&self.instagram.clients).values().cloned().collect();
        let mut more = false;
        let mut failure = None;
        for client in clients {
            match client.call::<serde_json::Value>(method, &serde_json::json!({})) {
                Ok(page) => more |= page.get("has_more").and_then(serde_json::Value::as_bool).unwrap_or(false),
                Err(error) => failure = Some(error),
            }
        }
        match failure {
            Some(error) if !more => Err(instagram_error(error)),
            _ => Ok(more),
        }
    }

    pub(crate) fn instagram_client(&self, account_id: &str) -> CoreResult<Arc<GoClient>> {
        let id = AccountId::parse(account_id).ok_or_else(|| CoreError::InvalidArgument { detail: account_id.to_owned() })?;
        self.instagram.client(&id).ok_or_else(|| CoreError::Network { detail: "Instagram is not connected".into() })
    }

    /// The message, if it belongs to a conversation of this service.
    fn service_message(&self, message_id: &str, service: Service) -> CoreResult<Option<messenfeur_model::Message>> {
        let message = self
            .store()
            .message(&MessageId(message_id.to_owned()))?
            .ok_or_else(|| CoreError::NotFound { detail: format!("message {message_id}") })?;
        Ok((message.conversation.service() == service).then_some(message))
    }

    /// The message, if it belongs to a Signal conversation.
    fn signal_message(&self, message_id: &str) -> CoreResult<Option<messenfeur_model::Message>> {
        let message = self
            .store()
            .message(&MessageId(message_id.to_owned()))?
            .ok_or_else(|| CoreError::NotFound { detail: format!("message {message_id}") })?;
        Ok((message.conversation.service() == Service::Signal).then_some(message))
    }

    /// A message of an Instagram conversation the service already has, with its client.
    fn sent_instagram_message(&self, message_id: &str) -> CoreResult<(messenfeur_model::Message, String, Arc<GoClient>)> {
        let message = self
            .store()
            .message(&MessageId(message_id.to_owned()))?
            .ok_or_else(|| CoreError::NotFound { detail: format!("message {message_id}") })?;
        if !message.conversation.service().is_meta() {
            return Err(CoreError::InvalidArgument { detail: "this service does not allow it".into() });
        }
        let remote_id = message
            .remote_id
            .clone()
            .ok_or_else(|| CoreError::InvalidArgument { detail: "the message is not sent yet".into() })?;
        let client = self
            .instagram
            .client(&message.conversation.account)
            .ok_or_else(|| CoreError::Network { detail: "Instagram is not connected".into() })?;
        Ok((message, remote_id, client))
    }

    fn ensure_direct_conversation(&self, key: &ConversationKey, contact: &ContactRecord) -> CoreResult<()> {
        let store = self.store();
        if store.conversation(key)?.is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: ConversationKind::Direct,
                title: None,
                participants: vec![participant_of(contact)],
                last_activity_ms: now_ms(),
                unread_count: 0,
                muted: false,
                pinned: false,
                archived: false,
                request: false,
            })?;
        }
        Ok(())
    }

    pub(crate) fn instagram_failed(&self, account: &AccountId, error: &InstagramError) {
        if error.needs_attention() {
            // One lock for the read and the write: the store's mutex is not reentrant, and a
            // guard taken in an `if let` lives until the end of its block.
            let updated = {
                let store = self.store();
                match store.account(account) {
                    Ok(Some(mut stored)) => {
                        stored.state = AccountState::NeedsAttention { reason: error.to_string() };
                        store.upsert_account(&stored, now_ms()).is_ok()
                    }
                    _ => false,
                }
            };
            if updated {
                self.notify(&[CoreChange::Accounts]);
            }
        }
    }

    /// Hands an outgoing Instagram message to its client, on a worker thread.
    pub(crate) fn send_instagram(&self, message: messenfeur_model::Message) {
        let account = message.conversation.account.clone();
        let core = self.weak();
        let Some(client) = self.instagram.client(&account) else {
            let _ = self.store().update_message_state(
                &message.id,
                &MessageState::Failed { reason: "Instagram is not connected".into() },
            );
            return;
        };
        let otid = message.id.as_str().trim_start_matches("instagram-otid:").to_owned();
        let thread = message.conversation.remote_id.clone();
        let reply_to = message.reply_to.clone().unwrap_or_default();
        enum Outgoing {
            Text(String),
            Media(messenfeur_model::Attachment, Arc<PendingMedia>),
            Sticker(String),
        }
        let sticker = lock(&self.instagram.pending_stickers).get(&message.id).cloned();
        let outgoing = match &message.body {
            MessageBody::Text { text } => Outgoing::Text(text.clone()),
            MessageBody::Media { attachments, .. }
                if attachments.len() == 1 && attachments[0].kind == messenfeur_model::ContentKind::Sticker =>
            {
                match sticker {
                    Some(id) => Outgoing::Sticker(id),
                    None => {
                        let _ = self.store().update_message_state(&message.id, &MessageState::Failed { reason: MEDIA_GONE.into() });
                        return;
                    }
                }
            }
            MessageBody::Media { attachments, .. } if attachments.len() == 1 => {
                match lock(&self.instagram.pending_media).get(&message.id).cloned() {
                    Some(pending) => Outgoing::Media(attachments[0].clone(), pending),
                    None => {
                        let _ = self.store().update_message_state(&message.id, &MessageState::Failed { reason: MEDIA_GONE.into() });
                        return;
                    }
                }
            }
            _ => {
                let _ = self.store().update_message_state(
                    &message.id,
                    &MessageState::Failed { reason: "Messenfeur cannot send this kind of message to Instagram yet".into() },
                );
                return;
            }
        };
        std::thread::spawn(move || {
            let result: Result<Sent, InstagramError> = match &outgoing {
                Outgoing::Text(text) => client.call(
                    "send_text",
                    &serde_json::json!({ "thread": thread, "text": text, "otid": otid, "reply_to": reply_to }),
                ),
                Outgoing::Media(attachment, pending) => client.call_data(
                    "send_media",
                    &serde_json::json!({
                        "thread": thread,
                        "otid": otid,
                        "mime_type": attachment.mime_type,
                        "file_name": attachment.file_name,
                        "voice": attachment.kind == messenfeur_model::ContentKind::Voice,
                        "duration_ms": attachment.duration_ms.unwrap_or_default(),
                        "waveform": pending.waveform,
                        "reply_to": reply_to,
                    }),
                    &pending.data,
                ),
                Outgoing::Sticker(sticker) => client.call(
                    "send_sticker",
                    &serde_json::json!({ "thread": thread, "sticker": sticker, "otid": otid, "reply_to": reply_to }),
                ),
            };
            let Some(core) = core.upgrade() else { return };
            {
                let store = core.store();
                match &result {
                    Ok(sent) => {
                        lock(&core.instagram.pending_media).remove(&message.id);
                        lock(&core.instagram.pending_stickers).remove(&message.id);
                        let _ = store.set_remote_id(&message.id, &sent.message_id);
                        if sent.timestamp_ms > 0 {
                            let _ = store.set_sent_at(&message.id, sent.timestamp_ms);
                        }
                        let _ = store.update_message_state(&message.id, &MessageState::Sent);
                    }
                    Err(error) => {
                        let _ = store.update_message_state(&message.id, &MessageState::Failed { reason: error.to_string() });
                    }
                }
            }
            if let Err(error) = &result {
                core.instagram_failed(&account, error);
            }
            core.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        });
    }

    /// Tells the thread the account is typing, or stopped. Instagram's client drops it when its
    /// request budget has no slot free at once.
    pub(crate) fn instagram_typing(&self, key: &ConversationKey, typing: bool) {
        let Some(client) = self.instagram.client(&key.account) else { return };
        if matches!(self.store().conversation(key), Ok(Some(conversation)) if conversation.request) {
            return;
        }
        let thread = key.remote_id.clone();
        std::thread::spawn(move || {
            let _ = client.call::<serde_json::Value>("typing", &serde_json::json!({ "thread": thread, "typing": typing }));
        });
    }

    /// Tells Instagram the conversation was read up to its latest received message.
    pub(crate) fn mark_instagram_read(&self, key: &ConversationKey) {
        let Some(client) = self.instagram.client(&key.account) else { return };
        // Reading a request tells nobody anything until the account accepts it, as in Instagram.
        if matches!(self.store().conversation(key), Ok(Some(conversation)) if conversation.request) {
            return;
        }
        let latest = self
            .store()
            .messages(key, None, 50)
            .ok()
            .and_then(|messages| messages.into_iter().find(|message| message.sender != Sender::Me && message.remote_id.is_some()));
        let Some(latest) = latest else { return };
        let thread = key.remote_id.clone();
        std::thread::spawn(move || {
            let _ = client.call::<serde_json::Value>(
                "mark_read",
                &serde_json::json!({ "thread": thread, "message_id": latest.remote_id, "timestamp_ms": latest.sent_at_ms }),
            );
        });
    }

    /// Imports messages: echoes of messages sent from this device settle them, the rest is
    /// stored once. Returns how many were new.
    fn import_instagram_messages(&self, key: &ConversationKey, messages: &[IgMessage], count_unread: bool) -> CoreResult<u32> {
        let mut store = self.store();
        let inserted = store.transaction(|store: &Store| {
            let mut inserted = 0;
            for incoming in messages {
                // A message without its service id could never be matched again.
                if incoming.id.is_empty() {
                    continue;
                }
                // "X reacted to a message": the reaction is shown on the message itself.
                if incoming.kind == "reaction_log" {
                    store.delete_by_remote_id(&key.account, &incoming.id)?;
                    continue;
                }
                let message = message_from_instagram(key, incoming);
                if message.sender == Sender::Me && !incoming.otid.is_empty() {
                    let local = outgoing_message_id(&incoming.otid);
                    if store.message(&local)?.is_some() {
                        store.set_remote_id(&local, &incoming.id)?;
                        store.set_sent_at(&local, incoming.timestamp_ms)?;
                        store.update_message_state(&local, &MessageState::Sent)?;
                        // The service's copy replaces the local one (media on its servers).
                        store.refresh_message(&local, &message)?;
                        continue;
                    }
                }
                match store.insert_message(&message)? {
                    InsertOutcome::Inserted => {
                        inserted += 1;
                        if count_unread && message.sender != Sender::Me {
                            store.increment_unread(key)?;
                        }
                    }
                    // The service is the reference for its messages: a newer reading replaces the stored one.
                    InsertOutcome::AlreadyKnown(id) => {
                        store.refresh_message(&id, &message)?;
                    }
                }
            }
            Ok(inserted)
        })?;
        Ok(inserted)
    }

    fn ensure_conversation(&self, key: &ConversationKey) -> CoreResult<()> {
        let store = self.store();
        if store.conversation(key)?.is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: ConversationKind::Direct,
                title: None,
                participants: Vec::new(),
                last_activity_ms: 0,
                unread_count: 0,
                muted: false,
                pinned: false,
                archived: false,
                request: false,
            })?;
        }
        Ok(())
    }

    pub(crate) fn apply_instagram_event(&self, slot: &AccountSlot, event: Event) {
        if let Event::Session { session } = &event {
            self.store_instagram_session(slot, session);
            return;
        }
        let Some(account) = lock(slot).clone() else { return };
        let key = |thread: &str| ConversationKey::new(account.clone(), thread.to_owned());
        let result: CoreResult<Vec<CoreChange>> = (|| {
            Ok(match event {
                Event::Threads { threads } => {
                    for thread in &threads {
                        let mut conversation = conversation_from_thread(&account, thread);
                        if let Some(existing) = self.store().conversation(&conversation.key)? {
                            conversation.archived = existing.archived;
                        }
                        self.store().upsert_conversation(&conversation)?;
                        self.import_instagram_messages(&conversation.key, &thread.messages, false)?;
                        if let Some(own) = thread.read_watermarks.iter().filter(|(id, _)| *id != account.local()).map(|(_, ts)| *ts).max() {
                            self.store().mark_outgoing_read_until(&conversation.key, own)?;
                        }
                    }
                    vec![CoreChange::Inbox]
                }
                Event::Messages { thread, messages, unread } => {
                    let key = key(&thread);
                    self.ensure_conversation(&key)?;
                    let inserted = self.import_instagram_messages(&key, &messages, unread)?;
                    let mut changes = vec![CoreChange::Inbox, CoreChange::Conversation { reference: (&key).into() }];
                    // Only new messages from the real-time stream notify; history fetched to fill
                    // the inbox is old news.
                    let request = matches!(self.store().conversation(&key)?, Some(conversation) if conversation.request);
                    if unread && !request && inserted > 0 && messages.iter().any(|message| !message.from_me) {
                        changes.push(CoreChange::Incoming { reference: (&key).into() });
                    }
                    changes
                }
                Event::MessageEdited { message_id, text, .. } => match self.store().edit_text(&account, &message_id, &text)? {
                    Some(key) => vec![CoreChange::Inbox, CoreChange::Conversation { reference: (&key).into() }],
                    None => vec![],
                },
                Event::MessageDeleted { message_id, .. } => match self.store().delete_by_remote_id(&account, &message_id)? {
                    Some(key) => vec![CoreChange::Inbox, CoreChange::Conversation { reference: (&key).into() }],
                    None => vec![],
                },
                Event::ThreadRead { thread, .. } => {
                    self.store().set_unread_count(&key(&thread), 0)?;
                    vec![CoreChange::Inbox]
                }
                Event::Reaction { message_id, sender, emoji, .. } => {
                    let sender = if sender == account.local() { Sender::Me } else { Sender::Participant(sender) };
                    let emoji = Some(emoji.as_str()).filter(|emoji| !emoji.is_empty());
                    match self.store().set_reaction(&account, &message_id, &sender, emoji)? {
                        Some(key) => vec![CoreChange::Conversation { reference: (&key).into() }],
                        None => vec![],
                    }
                }
                Event::ReadReceipt { thread, participant, timestamp_ms } if participant != account.local() => {
                    let key = key(&thread);
                    self.store().mark_outgoing_read_until(&key, timestamp_ms)?;
                    vec![CoreChange::Inbox, CoreChange::Conversation { reference: (&key).into() }]
                }
                Event::ThreadMuted { thread, muted } => {
                    let key = key(&thread);
                    let store = self.store();
                    if let Some(conversation) = store.conversation(&key)? {
                        store.set_flags(&key, conversation.pinned, muted, conversation.archived)?;
                    }
                    vec![CoreChange::Inbox]
                }
                Event::ThreadPinned { thread, pinned } => {
                    let key = key(&thread);
                    let store = self.store();
                    if let Some(conversation) = store.conversation(&key)? {
                        store.set_flags(&key, pinned, conversation.muted, conversation.archived)?;
                    }
                    vec![CoreChange::Inbox]
                }
                Event::ThreadRenamed { thread, title } => {
                    self.store().set_title(&key(&thread), Some(&title).filter(|title| !title.is_empty()).map(String::as_str))?;
                    vec![CoreChange::Inbox]
                }
                Event::Typing { thread, sender, active } => {
                    vec![CoreChange::Typing { reference: (&key(&thread)).into(), participant: sender, active }]
                }
                Event::ThreadTheme { thread, theme } => self.apply_shared_theme(&key(&thread), &theme)?,
                Event::ThreadDeleted { thread } => {
                    self.store().delete_conversation(&key(&thread))?;
                    vec![CoreChange::Inbox]
                }
                Event::AuthError { error } => {
                    let error = messenfeur_instagram::InstagramError::Other(
                        error.get("message").and_then(|message| message.as_str()).unwrap_or("Instagram ended the session").to_owned(),
                    );
                    let store = self.store();
                    if let Ok(Some(mut stored)) = store.account(&account) {
                        stored.state = AccountState::NeedsAttention { reason: error.to_string() };
                        store.upsert_account(&stored, now_ms())?;
                    }
                    vec![CoreChange::Accounts]
                }
                _ => vec![],
            })
        })();
        match result {
            Ok(changes) => self.notify(&changes),
            Err(error) => crate::diagnostics::report(&format!("Instagram event not applied: {error}")),
        }
    }

    fn store_instagram_session(&self, slot: &AccountSlot, session: &serde_json::Value) {
        let fbid = match session.get("fbid") {
            Some(serde_json::Value::String(text)) => text.clone(),
            Some(serde_json::Value::Number(number)) => number.to_string(),
            _ => return,
        };
        if fbid.is_empty() || fbid == "0" {
            return;
        }
        let info = AccountInfo {
            fbid,
            username: session.get("username").and_then(|v| v.as_str()).unwrap_or_default().to_owned(),
            name: session.get("name").and_then(|v| v.as_str()).unwrap_or_default().to_owned(),
        };
        let account = account_for(&info, Platform::of_session(session));
        let store = self.store();
        let existing = store.account(&account.id).ok().flatten();
        if existing.as_ref().map(|existing| (&existing.display_name, &existing.handle, &existing.state))
            != Some((&account.display_name, &account.handle, &account.state))
        {
            let _ = store.upsert_account(&account, now_ms());
        }
        let _ = store.set_secret(&account.id, session.to_string().as_bytes(), now_ms());
        drop(store);
        let first = lock(slot).replace(account.id.clone()).is_none();
        if first || existing.is_none() {
            self.notify(&[CoreChange::Accounts]);
        }
        // A sign-in in progress that just completed becomes the account's client.
        let mut login = lock(&self.instagram.login);
        let platform = login.iter().find(|(_, (_, login_slot))| Arc::ptr_eq(login_slot, slot)).map(|(platform, _)| *platform);
        if let Some((client, _)) = platform.and_then(|platform| login.remove(platform)) {
            lock(&self.instagram.clients).insert(account.id.clone(), client);
        }
    }
}
