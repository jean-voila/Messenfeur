//! Signal accounts: linking or registration, the presage client of each account, and its
//! events.
//!
//! Each account has its own presage store, a SQLCipher file next to Messenfeur's database
//! (`messenfeur-signal-<id>.db`), opened with a random passphrase kept in the account's
//! secret. Events are applied by one worker thread, in order, as for Instagram.

use crate::{AccountRecord, ContactRecord, ConversationRef, CoreChange, CoreError, CoreResult, MessenfeurCore, now_ms};
use messenfeur_model::{
    Account, AccountId, AccountState, ContentKind, Conversation, ConversationKey, ConversationKind, Message, MessageBody,
    MessageId, MessageState, Participant, Sender, Service,
};
use messenfeur_signal::{
    AccountInfo, ConversationInfo, Event, HistoryProgress, MessageKey, Outgoing, OutgoingAttachment, Person, Quote,
    RequestAnswer, SignalClient, SignalError, Update, group_of_remote_id,
};
use messenfeur_store::InsertOutcome;
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::mpsc::{Receiver, Sender as ChannelSender, channel};
use std::sync::{Arc, Mutex, Weak};
use zeroize::Zeroizing;

/// The account a client belongs to, known once it is linked or registered.
type AccountSlot = Arc<Mutex<Option<AccountId>>>;

pub(crate) struct QueuedEvent {
    slot: AccountSlot,
    event: Event,
}

/// A sign-in in progress: its client and the store it fills.
struct Setup {
    client: Arc<SignalClient>,
    secret: StoreSecret,
    slot: AccountSlot,
}

#[derive(Clone, serde::Serialize, serde::Deserialize)]
struct StoreSecret {
    /// File name of the presage store, next to Messenfeur's database.
    store: String,
    passphrase: String,
}

impl Drop for StoreSecret {
    fn drop(&mut self) {
        use zeroize::Zeroize;
        self.passphrase.zeroize();
    }
}

pub(crate) struct Signal {
    clients: Mutex<HashMap<AccountId, Arc<SignalClient>>>,
    setup: Mutex<Option<Setup>>,
    /// Bytes of media waiting to be sent, kept in memory only.
    pub(crate) pending_media: Mutex<HashMap<MessageId, Arc<Vec<u8>>>>,
    events: ChannelSender<QueuedEvent>,
    directory: PathBuf,
}

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

/// The detail of a [`CoreError::Login`] telling that the link code expired before it was scanned.
pub const LINK_EXPIRED: &str = "link_expired";

pub(crate) fn signal_error(error: SignalError) -> CoreError {
    match error {
        SignalError::Network(detail) => CoreError::Network { detail },
        SignalError::InvalidArgument(detail) => CoreError::InvalidArgument { detail },
        SignalError::NotFound(detail) => CoreError::NotFound { detail },
        SignalError::Auth(detail) => CoreError::Login { detail },
        // The app shows a new code.
        SignalError::LinkExpired => CoreError::Login { detail: LINK_EXPIRED.into() },
        other => CoreError::Service { detail: other.to_string() },
    }
}

impl Signal {
    pub(crate) fn new(directory: PathBuf) -> (Signal, Receiver<QueuedEvent>) {
        let (events, receiver) = channel();
        (
            Signal {
                clients: Mutex::default(),
                setup: Mutex::default(),
                pending_media: Mutex::default(),
                events,
                directory,
            },
            receiver,
        )
    }

    fn open(&self, secret: &StoreSecret, slot: AccountSlot) -> CoreResult<Arc<SignalClient>> {
        let events = self.events.clone();
        let handler_slot = Arc::clone(&slot);
        let client = SignalClient::open(
            self.directory.join(&secret.store),
            secret.passphrase.clone(),
            Arc::new(move |event| {
                let _ = events.send(QueuedEvent { slot: Arc::clone(&handler_slot), event });
            }),
        )
        .map_err(signal_error)?;
        Ok(Arc::new(client))
    }

    pub(crate) fn client(&self, account: &AccountId) -> Option<Arc<SignalClient>> {
        lock(&self.clients).get(account).cloned()
    }

    pub(crate) fn has_clients(&self) -> bool {
        !lock(&self.clients).is_empty()
    }

    pub(crate) fn all_clients(&self) -> Vec<Arc<SignalClient>> {
        lock(&self.clients).values().cloned().collect()
    }

    /// Deletes a presage store and its journal files.
    fn remove_store(&self, file: &str) {
        for suffix in ["", "-wal", "-shm", "-journal"] {
            let _ = std::fs::remove_file(self.directory.join(format!("{file}{suffix}")));
        }
    }

    /// Ends a sign-in: its client stops once dropped, and its store is deleted.
    fn drop_setup(&self, setup: Setup) {
        setup.client.link_cancel();
        let file = setup.secret.store.clone();
        drop(setup);
        self.remove_store(&file);
    }

    /// Deletes stores no account uses, left by a sign-in the app did not finish.
    fn remove_orphans(&self, used: &[String]) {
        if lock(&self.setup).is_some() {
            return;
        }
        let Ok(entries) = std::fs::read_dir(&self.directory) else { return };
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().into_owned();
            if let Some(store) = name.strip_prefix("messenfeur-signal-").and_then(|rest| rest.split(".db").next()) {
                let file = format!("messenfeur-signal-{store}.db");
                if !used.contains(&file) {
                    self.remove_store(&file);
                }
            }
        }
    }

    /// Starts a sign-in with a new, empty store.
    fn new_setup(&self) -> CoreResult<Arc<SignalClient>> {
        let previous = lock(&self.setup).take();
        if let Some(existing) = previous {
            self.drop_setup(existing);
        }
        let mut setup = lock(&self.setup);
        let random = uuid::Uuid::new_v4();
        let passphrase: String = (0..2).map(|_| uuid::Uuid::new_v4().simple().to_string()).collect();
        let secret = StoreSecret { store: format!("messenfeur-signal-{}.db", random.simple()), passphrase };
        let slot: AccountSlot = Arc::default();
        let client = self.open(&secret, Arc::clone(&slot))?;
        *setup = Some(Setup { client: Arc::clone(&client), secret, slot });
        Ok(client)
    }

    fn setup_client(&self) -> CoreResult<Arc<SignalClient>> {
        lock(&self.setup)
            .as_ref()
            .map(|setup| Arc::clone(&setup.client))
            .ok_or_else(|| CoreError::InvalidArgument { detail: "no Signal sign-in in progress".into() })
    }
}

/// Starts the worker that applies Signal events to the store.
pub(crate) fn start_worker(core: Weak<MessenfeurCore>, events: Receiver<QueuedEvent>) {
    std::thread::Builder::new()
        .name("signal-events".into())
        .spawn(move || {
            while let Ok(event) = events.recv() {
                let Some(core) = core.upgrade() else { return };
                core.apply_signal_event(&event.slot, event.event);
            }
        })
        .expect("start the Signal event worker");
}

/// Starts the thread that deletes disappearing messages once their time is up.
pub(crate) fn start_expiry(core: Weak<MessenfeurCore>) {
    std::thread::Builder::new()
        .name("expirations".into())
        .spawn(move || {
            loop {
                std::thread::sleep(std::time::Duration::from_secs(5));
                let Some(core) = core.upgrade() else { return };
                let expired = core.store().delete_expired(now_ms());
                if let Ok(conversations) = expired {
                    if !conversations.is_empty() {
                        let mut changes = vec![CoreChange::Inbox];
                        changes.extend(conversations.iter().map(|key| CoreChange::Conversation { reference: key.into() }));
                        core.notify(&changes);
                    }
                }
            }
        })
        .expect("start the expiry thread");
}

fn account_for(info: &AccountInfo) -> Account {
    Account {
        id: AccountId::new(Service::Signal, info.aci.clone()),
        service: Service::Signal,
        display_name: info.name.clone().unwrap_or_else(|| info.phone_number.clone()),
        handle: Some(info.phone_number.clone()).filter(|number| !number.is_empty()),
        state: AccountState::Active,
    }
}

fn participant_of(person: &Person) -> Participant {
    Participant {
        remote_id: person.aci.clone(),
        display_name: person.name.clone(),
        handle: person.phone_number.clone(),
        avatar_ref: person.avatar_ref.clone(),
    }
}

fn contact_of(person: Person) -> ContactRecord {
    ContactRecord {
        id: person.aci.clone(),
        profile_id: person.aci,
        username: person.phone_number.clone().unwrap_or_default(),
        name: person.name.or(person.phone_number).unwrap_or_default(),
        avatar_url: person.avatar_ref,
        verified: false,
    }
}

#[uniffi::export]
impl MessenfeurCore {
    /// Starts linking Messenfeur as a new device of a Signal account, as Signal Desktop does.
    /// Returns the `sgnl://linkdevice` address to show as a QR code, or to open in Signal on
    /// the same phone. Then call [`MessenfeurCore::signal_link_finish`]. Blocks on the network.
    pub fn signal_link_begin(&self, device_name: String) -> CoreResult<String> {
        let client = self.signal.new_setup()?;
        client.link(device_name).map_err(signal_error)
    }

    /// Waits until the link is confirmed in Signal, then stores the account and starts
    /// receiving its messages. Blocks until then (up to 15 minutes).
    pub fn signal_link_finish(&self) -> CoreResult<AccountRecord> {
        let client = self.signal.setup_client()?;
        let info = client.link_finish().map_err(signal_error)?;
        self.complete_signal_setup(info)
    }

    /// Abandons the link or registration in progress.
    pub fn signal_link_cancel(&self) {
        let setup = lock(&self.signal.setup).take();
        if let Some(setup) = setup {
            self.signal.drop_setup(setup);
        }
    }

    /// Asks Signal to send a verification code to this phone number (SMS, or a call with
    /// `voice`), to make Messenfeur the number's primary Signal device. This replaces the
    /// Signal app registered on that number. `captcha` is the token from Signal's captcha
    /// page, when the first attempt answers that one is needed. Blocks on the network.
    pub fn signal_register(&self, phone_number: String, captcha: Option<String>, voice: bool) -> CoreResult<()> {
        let client = match self.signal.setup_client() {
            Ok(client) => client,
            Err(_) => self.signal.new_setup()?,
        };
        client.register(phone_number, captcha, voice).map_err(|error| match error {
            SignalError::CaptchaRequired => CoreError::Login { detail: "captcha".into() },
            other => signal_error(other),
        })
    }

    /// Completes the registration with the code Signal sent. Blocks on the network.
    pub fn signal_confirm(&self, code: String) -> CoreResult<AccountRecord> {
        let client = self.signal.setup_client()?;
        let info = client.confirm(code).map_err(signal_error)?;
        self.complete_signal_setup(info)
    }

    /// Opens the stored Signal accounts and starts receiving. Returns at once.
    pub fn connect_signal(&self) -> CoreResult<()> {
        let accounts = self.store().accounts()?;
        let used: Vec<String> = accounts
            .iter()
            .filter(|account| account.service == Service::Signal)
            .filter_map(|account| self.store().secret(&account.id).ok().flatten())
            .filter_map(|secret| serde_json::from_slice::<StoreSecret>(&secret).ok().map(|secret| secret.store.clone()))
            .collect();
        self.signal.remove_orphans(&used);
        for account in accounts.into_iter().filter(|account| account.service == Service::Signal && account.state == AccountState::Active) {
            if self.signal.client(&account.id).is_some() {
                continue;
            }
            let Some(secret) = self.store().secret(&account.id)? else { continue };
            let Ok(secret) = serde_json::from_slice::<StoreSecret>(&secret) else { continue };
            let slot: AccountSlot = Arc::new(Mutex::new(Some(account.id.clone())));
            let client = match self.signal.open(&secret, slot) {
                Ok(client) => client,
                Err(error) => {
                    crate::diagnostics::report(&format!("Signal store not opened: {error}"));
                    continue;
                }
            };
            lock(&self.signal.clients).insert(account.id.clone(), Arc::clone(&client));
            client.connect(account.id.clone(), self.signal_conversations(&account.id)?);
        }
        Ok(())
    }

    /// The people of a Signal account's contacts who are on Signal, by name.
    /// Without a connection, the people of the account's stored direct conversations.
    pub fn signal_contacts(&self, account_id: String) -> CoreResult<Vec<ContactRecord>> {
        if let Ok(client) = self.signal_client(&account_id) {
            if let Ok(people) = client.contacts() {
                if !people.is_empty() {
                    return Ok(people.into_iter().map(contact_of).collect());
                }
            }
        }
        let account = crate::account_id_of(&account_id)?;
        let mut known: Vec<ContactRecord> = self
            .store()
            .inbox(messenfeur_model::InboxFilter::Only(Service::Signal), None, false)?
            .into_iter()
            .filter(|summary| summary.conversation.key.account == account && summary.conversation.kind == ConversationKind::Direct)
            .filter_map(|summary| summary.conversation.participants.into_iter().next())
            .filter(|person| person.remote_id != account.local())
            .map(|person| {
                contact_of(Person { aci: person.remote_id, name: person.display_name, phone_number: person.handle, avatar_ref: person.avatar_ref })
            })
            .collect();
        known.sort_by_key(|contact| contact.name.to_lowercase());
        Ok(known)
    }

    /// The direct conversation with someone on Signal, created here if needed: on Signal a
    /// conversation exists as soon as one writes.
    pub fn signal_conversation_with(&self, account_id: String, contact: ContactRecord) -> CoreResult<ConversationRef> {
        let account = crate::account_id_of(&account_id)?;
        let key = ConversationKey::new(account, contact.id.clone());
        let store = self.store();
        if store.conversation(&key)?.is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: ConversationKind::Direct,
                title: None,
                participants: vec![Participant {
                    remote_id: contact.id.clone(),
                    display_name: Some(contact.name.clone()).filter(|name| !name.is_empty()),
                    handle: Some(contact.username.clone()).filter(|number| !number.is_empty()),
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

    /// The bytes of a picture or file a service only gives encrypted (`signal-attachment:`,
    /// `signal-avatar:`, `signal-group-avatar:` references). They stay in memory: the app
    /// must not write them to disk. Blocks on the network.
    pub fn load_media(&self, reference: String) -> CoreResult<Vec<u8>> {
        if reference.starts_with(messenfeur_telegram::FILE_PREFIX) {
            return self.telegram_load_media(&reference);
        }
        if reference.starts_with(messenfeur_whatsapp::MEDIA_PREFIX) || reference.starts_with(messenfeur_whatsapp::THUMBNAIL_PREFIX) {
            return self.whatsapp_load_media(&reference);
        }
        if reference.starts_with(crate::appearance::WALLPAPER_IMAGE_PREFIX) {
            return self.load_wallpaper_image(&reference);
        }
        if reference.starts_with(crate::instagram::MESSENGER_MEDIA_PREFIX) {
            return self.messenger_load_media(&reference);
        }
        let clients = self.signal.all_clients();
        if clients.is_empty() {
            return Err(CoreError::Network { detail: "Signal is not connected".into() });
        }
        let avatar = reference.starts_with(messenfeur_signal::ids::AVATAR_PREFIX)
            || reference.starts_with(messenfeur_signal::ids::GROUP_AVATAR_PREFIX);
        let mut last = None;
        for client in clients {
            let result = if avatar { client.avatar(reference.clone()) } else { client.attachment(reference.clone()) };
            match result {
                Ok(bytes) => return Ok(bytes),
                Err(error) => last = Some(error),
            }
        }
        Err(last.map(signal_error).unwrap_or_else(|| CoreError::NotFound { detail: "media".into() }))
    }

    /// Tells the other side the account started or stopped typing, where the service shows it.
    pub fn set_typing(&self, reference: ConversationRef, typing: bool) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if key.service() == Service::Signal {
            if let Some(client) = self.signal.client(&key.account) {
                client.typing(key.remote_id.clone(), typing);
            }
        }
        if key.service() == Service::Telegram {
            self.telegram_typing(&key, typing);
        }
        if key.service() == Service::WhatsApp {
            self.whatsapp_typing(&key, typing);
        }
        if key.service().is_meta() {
            self.instagram_typing(&key, typing);
        }
        Ok(())
    }

    /// Seconds after which new messages of the conversation disappear, 0 when they stay.
    pub fn disappearing_timer(&self, reference: ConversationRef) -> CoreResult<u32> {
        let key = crate::conversation_key(&reference)?;
        Ok(self.store().disappearing(&key)?)
    }

    /// Changes the disappearing-message timer of a direct conversation, for both sides.
    /// Blocks on the network.
    pub fn set_disappearing_timer(&self, reference: ConversationRef, seconds: u32) -> CoreResult<()> {
        let key = crate::conversation_key(&reference)?;
        if key.service() == Service::WhatsApp {
            self.whatsapp_call(&reference.account_id, "disappearing", serde_json::json!({ "chat": key.remote_id, "seconds": seconds }))?;
            self.store().set_disappearing(&key, seconds)?;
            self.notify(&[CoreChange::Conversation { reference }]);
            return Ok(());
        }
        if key.service() != Service::Signal {
            return Err(CoreError::InvalidArgument { detail: "this service does not allow it".into() });
        }
        let client = self.signal_client(&reference.account_id)?;
        if group_of_remote_id(&key.remote_id).is_some() {
            // A group's timer is one of its attributes, changed on the groups server.
            client.edit_group(key.remote_id.clone(), messenfeur_signal::GroupChange::Timer(seconds)).map_err(signal_error)?;
        } else {
            client.set_expiration(key.remote_id.clone(), seconds).map_err(signal_error)?;
        }
        self.store().set_disappearing(&key, seconds)?;
        self.notify(&[CoreChange::Conversation { reference }]);
        Ok(())
    }
}

impl MessenfeurCore {
    fn complete_signal_setup(&self, info: AccountInfo) -> CoreResult<AccountRecord> {
        let setup = lock(&self.signal.setup).take().ok_or_else(|| CoreError::InvalidArgument { detail: "no Signal sign-in in progress".into() })?;
        let account = account_for(&info);
        // A device linked again replaces the previous store of the same account.
        if let Some(previous) = lock(&self.signal.clients).remove(&account.id) {
            drop(previous);
        }
        if let Ok(Some(old)) = self.store().secret(&account.id) {
            if let Ok(old) = serde_json::from_slice::<StoreSecret>(&old) {
                if old.store != setup.secret.store {
                    self.signal.remove_store(&old.store);
                }
            }
        }
        let secret = Zeroizing::new(serde_json::to_vec(&setup.secret).map_err(|error| CoreError::Storage { detail: error.to_string() })?);
        {
            let store = self.store();
            store.upsert_account(&account, now_ms())?;
            store.set_secret(&account.id, &secret, now_ms())?;
        }
        *lock(&setup.slot) = Some(account.id.clone());
        lock(&self.signal.clients).insert(account.id.clone(), Arc::clone(&setup.client));
        setup.client.connect(account.id.clone(), self.signal_conversations(&account.id)?);
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(account.into())
    }

    pub(crate) fn signal_conversations(&self, account: &AccountId) -> CoreResult<Vec<String>> {
        // One guard for both reads: a second `self.store()` in the same expression would wait
        // for the first, which lives until the end of the statement.
        let store = self.store();
        let inbox = store.inbox(messenfeur_model::InboxFilter::Only(Service::Signal), None, false)?;
        let archived = store.inbox(messenfeur_model::InboxFilter::Only(Service::Signal), None, true)?;
        Ok(inbox
            .into_iter()
            .chain(archived)
            .filter(|summary| &summary.conversation.key.account == account)
            .map(|summary| summary.conversation.key.remote_id)
            .collect())
    }

    pub(crate) fn signal_client(&self, account_id: &str) -> CoreResult<Arc<SignalClient>> {
        let id = crate::account_id_of(account_id)?;
        self.signal.client(&id).ok_or_else(|| CoreError::Network { detail: "Signal is not connected".into() })
    }

    /// Forgets the device on Signal's side and deletes its store.
    pub(crate) fn sign_out_signal(&self, id: &AccountId) {
        let client = lock(&self.signal.clients).remove(id);
        if let Some(client) = client {
            if let Err(error) = client.unlink() {
                crate::diagnostics::report(&format!("Signal unlink: {error}"));
            }
        }
        if let Ok(Some(secret)) = self.store().secret(id) {
            if let Ok(secret) = serde_json::from_slice::<StoreSecret>(&secret) {
                self.signal.remove_store(&secret.store);
            }
        }
    }

    /// A message of a Signal conversation, with its key and the conversation's client.
    pub(crate) fn sent_signal_message(&self, message: &Message) -> CoreResult<(MessageKey, Arc<SignalClient>)> {
        let key = message
            .remote_id
            .as_deref()
            .and_then(MessageKey::parse)
            .ok_or_else(|| CoreError::InvalidArgument { detail: "the message is not sent yet".into() })?;
        let client = self
            .signal
            .client(&message.conversation.account)
            .ok_or_else(|| CoreError::Network { detail: "Signal is not connected".into() })?;
        Ok((key, client))
    }

    /// Sends the account's reaction to a Signal message.
    pub(crate) fn react_signal(&self, message: &Message, emoji: Option<String>, previous: Option<String>) -> CoreResult<()> {
        let (target, client) = self.sent_signal_message(message)?;
        let (emoji, remove) = match emoji {
            Some(emoji) => (emoji, false),
            None => (previous.unwrap_or_default(), true),
        };
        client.react(message.conversation.remote_id.clone(), target, emoji, remove).map_err(signal_error)
    }

    pub(crate) fn unsend_signal(&self, message: &Message) -> CoreResult<()> {
        let (target, client) = self.sent_signal_message(message)?;
        client.delete(message.conversation.remote_id.clone(), target.sent_at).map_err(signal_error)
    }

    pub(crate) fn edit_signal(&self, message: &Message, text: &str) -> CoreResult<()> {
        let (target, client) = self.sent_signal_message(message)?;
        let revision = now_ms() as u64;
        client.edit(message.conversation.remote_id.clone(), target.sent_at, text.to_owned(), revision).map_err(signal_error)?;
        // From now on Signal names the message by this revision (reactions, deletions).
        let alias = messenfeur_signal::MessageKey::new(target.author.clone(), revision).remote_id();
        self.store().add_remote_alias(&message.conversation.account, &alias, &message.id)?;
        Ok(())
    }

    /// Sends read receipts for the conversation's unread messages and starts their countdown
    /// if they disappear.
    pub(crate) fn mark_signal_read(&self, key: &ConversationKey, unread: u32) {
        let _ = self.store().start_expirations(key, now_ms());
        let Some(client) = self.signal.client(&key.account) else { return };
        if unread == 0 {
            return;
        }
        let targets: Vec<MessageKey> = self
            .store()
            .messages(key, None, unread.min(200))
            .unwrap_or_default()
            .into_iter()
            .filter(|message| message.sender != Sender::Me)
            .filter_map(|message| message.remote_id.as_deref().and_then(MessageKey::parse))
            .collect();
        client.mark_read(key.remote_id.clone(), targets);
    }

    /// Hands an outgoing Signal message to its client, on a worker thread.
    pub(crate) fn send_signal(&self, message: Message) {
        let account = message.conversation.account.clone();
        let Some(client) = self.signal.client(&account) else {
            let _ = self.store().update_message_state(&message.id, &MessageState::Failed { reason: "Signal is not connected".into() });
            return;
        };
        let mut outgoing = Outgoing::default();
        match &message.body {
            MessageBody::Text { text } => outgoing.text = Some(text.clone()),
            MessageBody::Media { attachments, caption } => {
                let Some(data) = lock(&self.signal.pending_media).get(&message.id).cloned() else {
                    let _ = self.store().update_message_state(
                        &message.id,
                        &MessageState::Failed { reason: "Send this media again: Messenfeur no longer has it".into() },
                    );
                    return;
                };
                outgoing.text = caption.clone();
                if let Some(attachment) = attachments.first() {
                    outgoing.attachments.push(OutgoingAttachment {
                        mime_type: attachment.mime_type.clone(),
                        file_name: attachment.file_name.clone(),
                        data: data.as_ref().clone(),
                        width: attachment.width,
                        height: attachment.height,
                        voice: attachment.kind == ContentKind::Voice,
                        gif: attachment.kind == ContentKind::Gif,
                    });
                }
            }
            MessageBody::Poll { question, options, multiple, .. } => {
                let (question, options, multiple) = (question.clone(), options.clone(), *multiple);
                let core = self.weak();
                let thread = message.conversation.remote_id.clone();
                let timestamp = message.sent_at_ms as u64;
                std::thread::spawn(move || {
                    let result = client.poll(thread, question, options, multiple, timestamp);
                    let Some(core) = core.upgrade() else { return };
                    let state = match &result {
                        Ok(()) => MessageState::Sent,
                        Err(error) => MessageState::Failed { reason: error.to_string() },
                    };
                    let _ = core.store().update_message_state(&message.id, &state);
                    if let Err(error) = &result {
                        core.signal_failed(&account, error);
                    }
                    core.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
                });
                return;
            }
            _ => {
                let _ = self.store().update_message_state(
                    &message.id,
                    &MessageState::Failed { reason: "Messenfeur cannot send this kind of message to Signal yet".into() },
                );
                return;
            }
        }
        if let Some(reply) = message.reply_to.as_deref().and_then(MessageKey::parse) {
            let text = self
                .store()
                .message_by_remote_id(&account, &reply.remote_id())
                .ok()
                .flatten()
                .map(|answered| answered.body.preview().text)
                .filter(|text| !text.is_empty());
            outgoing.quote = Some(Quote { target: reply, text });
        }
        let core = self.weak();
        let thread = message.conversation.remote_id.clone();
        let timestamp = message.sent_at_ms as u64;
        std::thread::spawn(move || {
            let result = client.send(thread, outgoing, timestamp);
            let Some(core) = core.upgrade() else { return };
            {
                let store = core.store();
                match &result {
                    Ok(references) => {
                        lock(&core.signal.pending_media).remove(&message.id);
                        let _ = store.set_uploaded_attachments(&message.id, references);
                        let _ = store.update_message_state(&message.id, &MessageState::Sent);
                        let seconds = store.disappearing(&message.conversation).unwrap_or_default();
                        let _ = store.set_expiration(&message.id, seconds, Some(now_ms()));
                    }
                    Err(error) => {
                        let _ = store.update_message_state(&message.id, &MessageState::Failed { reason: error.to_string() });
                    }
                }
            }
            if let Err(error) = &result {
                core.signal_failed(&account, error);
            }
            core.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference: (&message.conversation).into() }]);
        });
    }

    fn signal_failed(&self, account: &AccountId, error: &SignalError) {
        if !error.needs_attention() {
            return;
        }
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
            lock(&self.signal.clients).remove(account);
            self.notify(&[CoreChange::Accounts]);
        }
    }

    fn apply_signal_event(&self, slot: &AccountSlot, event: Event) {
        let Some(account) = lock(slot).clone() else { return };
        let result: CoreResult<Vec<CoreChange>> = match event {
            Event::Conversations(infos) => self.apply_signal_conversations(&account, infos),
            Event::Updates { updates, live } => self.apply_signal_updates(&account, updates, live),
            Event::Ended { reason } => {
                self.signal_failed(&account, &SignalError::Auth(reason));
                Ok(vec![])
            }
            Event::Diagnostic(text) => {
                crate::diagnostics::report(&text);
                Ok(vec![])
            }
            Event::History(progress) => self.apply_signal_history(&account, progress),
            Event::Connected | Event::Synced | Event::Disconnected => Ok(vec![]),
        };
        match result {
            Ok(changes) => self.notify(&changes),
            Err(error) => crate::diagnostics::report(&format!("Signal event not applied: {error}")),
        }
    }

    fn apply_signal_conversations(&self, account: &AccountId, infos: Vec<ConversationInfo>) -> CoreResult<Vec<CoreChange>> {
        let store = self.store();
        for info in infos {
            let key = ConversationKey::new(account.clone(), info.remote_id.clone());
            let existing = store.conversation(&key)?;
            // Only conversations with messages are listed: contacts alone are not conversations.
            let Some(existing) = existing else { continue };
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: if info.group { ConversationKind::Group } else { ConversationKind::Direct },
                title: info.title.clone(),
                participants: info.participants.iter().map(participant_of).collect(),
                ..existing
            })?;
            store.set_disappearing(&key, info.expire_secs)?;
            // Someone the account does not know writes first: a message request, as in Signal.
            if info.known {
                if existing.request {
                    store.accept_request(&key)?;
                }
            } else {
                store.mark_request(&key)?;
            }
        }
        Ok(vec![CoreChange::Inbox])
    }

    fn apply_signal_history(&self, account: &AccountId, progress: HistoryProgress) -> CoreResult<Vec<CoreChange>> {
        use crate::HistoryStateRecord as State;
        let account_id = account.to_string();
        let state = match progress {
            HistoryProgress::Waiting => State::Waiting,
            HistoryProgress::Downloading => State::Downloading,
            HistoryProgress::Imported { conversations, updates } => {
                for info in &conversations {
                    let key = ConversationKey::new(account.clone(), info.remote_id.clone());
                    self.ensure_signal_conversation(&key, info.group)?;
                    self.store().accept_request(&key)?;
                }
                self.apply_signal_conversations(account, conversations)?;
                let messages = updates.iter().filter(|update| matches!(update, Update::Message { .. })).count() as u32;
                self.apply_signal_updates_from(account, updates, true)?;
                State::Importing { messages }
            }
            HistoryProgress::Done { messages } => State::Done { messages },
            HistoryProgress::Skipped => State::Skipped,
            HistoryProgress::Failed(detail) => State::Failed { detail },
        };
        Ok(vec![CoreChange::Inbox, CoreChange::History { account_id, state }])
    }

    fn ensure_signal_conversation(&self, key: &ConversationKey, group: bool) -> CoreResult<()> {
        let store = self.store();
        if store.conversation(key)?.is_none() {
            store.upsert_conversation(&Conversation {
                key: key.clone(),
                kind: if group { ConversationKind::Group } else { ConversationKind::Direct },
                title: None,
                participants: if group {
                    Vec::new()
                } else {
                    vec![Participant { remote_id: key.remote_id.clone(), display_name: None, handle: None, avatar_ref: None }]
                },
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

    fn apply_signal_updates(&self, account: &AccountId, updates: Vec<Update>, _live: bool) -> CoreResult<Vec<CoreChange>> {
        self.apply_signal_updates_from(account, updates, false)
    }

    /// Applies updates; `history` for messages imported from the archive of the account's
    /// phone, which neither count as unread nor notify.
    fn apply_signal_updates_from(&self, account: &AccountId, updates: Vec<Update>, history: bool) -> CoreResult<Vec<CoreChange>> {
        let mut changes = vec![CoreChange::Inbox];
        let mut touched: Vec<ConversationKey> = Vec::new();
        let mut incoming: Vec<ConversationKey> = Vec::new();
        let mut typing = Vec::new();
        for update in updates {
            match update {
                Update::Message { message, group, expires_in_secs } => {
                    let key = message.conversation.clone();
                    self.ensure_signal_conversation(&key, group.is_some() || group_of_remote_id(&key.remote_id).is_some())?;
                    let store = self.store();
                    match store.insert_message(&message)? {
                        InsertOutcome::Inserted => {
                            if message.sender != Sender::Me && !history {
                                store.increment_unread(&key)?;
                                if !incoming.contains(&key) {
                                    incoming.push(key.clone());
                                }
                            }
                            let started = (message.sender == Sender::Me).then(now_ms);
                            store.set_expiration(&message.id, expires_in_secs, started)?;
                        }
                        InsertOutcome::AlreadyKnown(id) => {
                            store.update_message_state(&id, &MessageState::Sent)?;
                        }
                    }
                    if expires_in_secs > 0 {
                        store.set_disappearing(&key, expires_in_secs)?;
                    }
                    touched.push(key);
                }
                Update::Reaction { target, sender, emoji, .. } => {
                    if let Some(key) = self.store().set_reaction(account, &target, &sender, emoji.as_deref())? {
                        touched.push(key);
                    }
                }
                Update::Deleted { target, .. } => {
                    if let Some(key) = self.store().delete_by_remote_id(account, &target)? {
                        touched.push(key);
                    }
                }
                Update::Edited { target, text, revision, .. } => {
                    let store = self.store();
                    if let Some(key) = store.edit_text(account, &target, &text)? {
                        if let (Some(revision), Some(message)) = (revision, store.message_by_remote_id(account, &target)?) {
                            store.add_remote_alias(account, &revision, &message.id)?;
                        }
                        touched.push(key);
                    }
                }
                Update::DeletedElsewhere { targets } => {
                    let store = self.store();
                    for target in targets {
                        if let Some(key) = store.delete_by_remote_id(account, &target)? {
                            touched.push(key);
                        }
                    }
                }
                Update::ConversationDeletedElsewhere { conversation } => {
                    self.store().delete_conversation(&conversation)?;
                    changes.push(CoreChange::Conversation { reference: (&conversation).into() });
                }
                Update::Receipt { read, targets, .. } => {
                    let state = if read { MessageState::Read } else { MessageState::Delivered };
                    let store = self.store();
                    for target in targets {
                        if let Some(message) = store.message_by_remote_id(account, &target)? {
                            if message.sender == Sender::Me {
                                store.update_message_state(&message.id, &state)?;
                                touched.push(message.conversation);
                            }
                        }
                    }
                }
                Update::ReadElsewhere { targets } => {
                    let store = self.store();
                    for target in targets {
                        if let Some(message) = store.message_by_remote_id(account, &target)? {
                            let key = message.conversation;
                            if !touched.contains(&key) || incoming.contains(&key) {
                                store.set_unread_count(&key, 0)?;
                                store.start_expirations(&key, now_ms())?;
                                incoming.retain(|other| other != &key);
                            }
                            touched.push(key);
                        }
                    }
                }
                Update::Typing { conversation, participant, started } => {
                    typing.push(CoreChange::Typing { reference: (&conversation).into(), participant, active: started });
                }
                Update::ExpirationTimer { conversation, seconds } => {
                    self.ensure_signal_conversation(&conversation, group_of_remote_id(&conversation.remote_id).is_some())?;
                    self.store().set_disappearing(&conversation, seconds)?;
                    touched.push(conversation);
                }
                Update::GroupChanged { .. } => {}
                Update::PollVote { target, voter, options, vote_count, .. } => {
                    let store = self.store();
                    if let Some(message) = store.message_by_remote_id(account, &target)? {
                        if store.set_poll_vote(&message.id, &voter, &options, vote_count)? {
                            touched.push(message.conversation);
                        }
                    }
                }
                Update::PollEnded { target, .. } => {
                    let store = self.store();
                    if let Some(message) = store.message_by_remote_id(account, &target)? {
                        if let MessageBody::Poll { question, options, multiple, .. } = message.body {
                            store.set_body(&message.id, &MessageBody::Poll { question, options, multiple, ended: true })?;
                            touched.push(message.conversation);
                        }
                    }
                }
                Update::ViewedElsewhere { targets } => {
                    let store = self.store();
                    for target in targets {
                        if let Some(message) = store.message_by_remote_id(account, &target)? {
                            if store.close_ephemeral(&message.id)? {
                                touched.push(message.conversation);
                            }
                        }
                    }
                }
                Update::CallSignal(signal) => {
                    for record in crate::signal_features::call_records(account, signal) {
                        changes.push(CoreChange::Call { signal: record });
                    }
                }
                Update::CallEvent { conversation, call_id, at_ms, video, incoming, outcome } => match outcome {
                    Some(outcome) => {
                        let peer = conversation.remote_id.clone();
                        for change in self.store_call(account, &peer, call_id, at_ms, video, incoming, outcome)? {
                            if !changes.contains(&change) {
                                changes.push(change);
                            }
                        }
                    }
                    None => {
                        let _ = self.store().delete_message(&MessageId(format!("signal:call:{call_id}")));
                        touched.push(conversation);
                    }
                },
                Update::RequestAnswered { conversation, answer } => {
                    let store = self.store();
                    match answer {
                        RequestAnswer::Accept => store.accept_request(&conversation)?,
                        RequestAnswer::Delete | RequestAnswer::BlockAndDelete => store.delete_conversation(&conversation)?,
                        RequestAnswer::Block => {}
                    }
                }
            }
        }
        touched.dedup();
        for key in &touched {
            let reference: ConversationRef = key.into();
            let change = CoreChange::Conversation { reference };
            if !changes.contains(&change) {
                changes.push(change);
            }
        }
        for key in incoming.into_iter().filter(|_| !history) {
            let muted = self.store().conversation(&key)?.is_some_and(|conversation| conversation.muted);
            if !muted {
                changes.push(CoreChange::Incoming { reference: (&key).into() });
            }
        }
        changes.extend(typing);
        Ok(changes)
    }
}

#[cfg(test)]
pub(crate) fn apply_for_test(core: &MessenfeurCore, account: &AccountId, updates: Vec<Update>) -> CoreResult<Vec<CoreChange>> {
    core.apply_signal_updates(account, updates, true)
}

#[cfg(test)]
pub(crate) fn conversations_for_test(core: &MessenfeurCore, account: &AccountId, infos: Vec<ConversationInfo>) -> CoreResult<Vec<CoreChange>> {
    core.apply_signal_conversations(account, infos)
}
