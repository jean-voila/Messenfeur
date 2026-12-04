//! Entry point of the Messenfeur core for the Android and iOS apps.
//!
//! The apps hold one [`MessenfeurCore`] for the lifetime of the process. They read the inbox
//! and conversations from it, observe changes, and send through it. Services whose transport
//! only exists on the platform (SMS on Android) register a [`PlatformTransport`] and feed their
//! data in with `import_platform_*`; the core still owns the state shown to the user.

mod appearance;
mod diagnostics;
mod instagram;
mod instagram_share;
mod instagram_stickers;
mod records;
mod signal;
mod signal_features;
mod groups;
mod stickers;
mod telegram;
mod whatsapp;

use messenfeur_model::{
    Account, AccountId, Conversation, ConversationKey, Message, MessageBody, MessageId, MessageState, Sender, Service,
};
use messenfeur_store::{InsertOutcome, Store, StoreError};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock, Weak};
use zeroize::Zeroizing;

pub use instagram::{ContactRecord, LoginFieldRecord, LoginOptionRecord, LoginProgressRecord, LoginStepRecord};
pub use appearance::*;
pub use instagram_share::*;
pub use records::*;
pub use signal_features::*;
pub use telegram::TelegramLoginStep;
pub use whatsapp::WhatsAppLinkStep;

uniffi::setup_scaffolding!();

/// Where the database lock was last taken, for the report of a caller that waits too long.
static STORE_HOLDER: Mutex<Option<&'static std::panic::Location<'static>>> = Mutex::new(None);

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum CoreError {
    #[error("the database key does not open this database")]
    WrongKey,
    #[error("storage error: {detail}")]
    Storage { detail: String },
    #[error("invalid argument: {detail}")]
    InvalidArgument { detail: String },
    #[error("not found: {detail}")]
    NotFound { detail: String },
    /// A sign-in step failed, with the service's explanation.
    #[error("{detail}")]
    Login { detail: String },
    #[error("network error: {detail}")]
    Network { detail: String },
    /// The service refused or failed.
    #[error("{detail}")]
    Service { detail: String },
}

impl From<StoreError> for CoreError {
    fn from(error: StoreError) -> Self {
        match error {
            StoreError::WrongKey => CoreError::WrongKey,
            StoreError::NotFound(detail) => CoreError::NotFound { detail },
            other => CoreError::Storage { detail: other.to_string() },
        }
    }
}

pub(crate) type CoreResult<T> = Result<T, CoreError>;

/// Receives change notifications. Called on the thread that made the change: hop to the main
/// thread before touching the interface.
#[uniffi::export(with_foreign)]
pub trait CoreObserver: Send + Sync {
    fn on_change(&self, change: CoreChange);
}

/// Sends messages for a service whose transport lives in the app. It must eventually call
/// [`MessenfeurCore::report_outgoing`] for each request.
#[uniffi::export(with_foreign)]
pub trait PlatformTransport: Send + Sync {
    fn send(&self, request: OutgoingRequest);
}

#[derive(uniffi::Object)]
pub struct MessenfeurCore {
    store: Mutex<Store>,
    observers: Mutex<Vec<Arc<dyn CoreObserver>>>,
    transports: Mutex<HashMap<Service, Arc<dyn PlatformTransport>>>,
    /// Bytes of media waiting for a platform transport, by message id.
    platform_media: Mutex<HashMap<MessageId, Vec<u8>>>,
    instagram: instagram::Instagram,
    signal: signal::Signal,
    telegram: telegram::Telegram,
    whatsapp: whatsapp::WhatsApp,
    this: OnceLock<Weak<MessenfeurCore>>,
}

pub(crate) fn now_ms() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|elapsed| elapsed.as_millis() as i64)
        .unwrap_or_default()
}

pub(crate) fn account_id_of(text: &str) -> CoreResult<AccountId> {
    account_id(text)
}

fn account_id(text: &str) -> CoreResult<AccountId> {
    AccountId::parse(text).ok_or_else(|| CoreError::InvalidArgument { detail: format!("account id {text}") })
}

fn key_service(reference: &ConversationRef) -> CoreResult<Service> {
    Ok(conversation_key(reference)?.service())
}

pub(crate) fn conversation_key(reference: &ConversationRef) -> CoreResult<ConversationKey> {
    Ok(ConversationKey::new(account_id(&reference.account_id)?, reference.remote_id.clone()))
}

#[uniffi::export]
impl MessenfeurCore {
    /// Opens the encrypted database at `database_path` with a 32-byte key. `locale` is the
    /// interface language, such as `fr_FR`, sent to services that localize their answers.
    #[uniffi::constructor]
    pub fn open(database_path: String, database_key: Vec<u8>, locale: String) -> CoreResult<Arc<MessenfeurCore>> {
        let database_key = Zeroizing::new(database_key);
        let key: Zeroizing<[u8; 32]> = Zeroizing::new(database_key.as_slice().try_into().map_err(|_| {
            CoreError::InvalidArgument { detail: "the database key must be 32 bytes".into() }
        })?);
        let store = Store::open(Path::new(&database_path), &key)?;
        let directory = Path::new(&database_path).parent().map(Path::to_path_buf).unwrap_or_default();
        Ok(MessenfeurCore::with_store(store, locale, directory))
    }

    pub fn add_observer(&self, observer: Arc<dyn CoreObserver>) {
        self.observers.lock().unwrap_or_else(|poison| poison.into_inner()).push(observer);
    }

    pub fn register_transport(&self, service: ServiceKind, transport: Arc<dyn PlatformTransport>) {
        self.transports
            .lock()
            .unwrap_or_else(|poison| poison.into_inner())
            .insert(service.into(), transport);
    }

    pub fn capabilities(&self, service: ServiceKind) -> ServiceCapabilities {
        Service::from(service).capabilities().into()
    }

    // Accounts

    pub fn accounts(&self) -> CoreResult<Vec<AccountRecord>> {
        Ok(self.store().accounts()?.into_iter().map(Into::into).collect())
    }

    /// Creates or updates an account whose session is held by the platform (the SMS account).
    pub fn upsert_platform_account(
        &self,
        service: ServiceKind,
        local_id: String,
        display_name: String,
        handle: Option<String>,
        status: AccountStatus,
    ) -> CoreResult<AccountRecord> {
        let service = Service::from(service);
        if local_id.is_empty() {
            return Err(CoreError::InvalidArgument { detail: "empty account id".into() });
        }
        let account = Account {
            id: AccountId::new(service, local_id),
            service,
            display_name,
            handle,
            state: status.into(),
        };
        self.store().upsert_account(&account, now_ms())?;
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(account.into())
    }

    /// Removes the account and everything stored for it on this device.
    pub fn remove_account(&self, account_id: String) -> CoreResult<()> {
        let id = self::account_id(&account_id)?;
        self.store().remove_account(&id)?;
        self.notify(&[CoreChange::Accounts, CoreChange::Inbox]);
        Ok(())
    }

    // Reading

    pub fn inbox(&self, filter: InboxFilterRecord, query: Option<String>, archived: bool) -> CoreResult<Vec<ConversationSummaryRecord>> {
        let summaries = self.store().inbox(filter.into(), query.as_deref(), archived)?;
        Ok(summaries.into_iter().map(Into::into).collect())
    }

    pub fn conversation(&self, reference: ConversationRef) -> CoreResult<Option<ConversationSummaryRecord>> {
        let key = conversation_key(&reference)?;
        let store = self.store();
        let Some(conversation) = store.conversation(&key)? else {
            return Ok(None);
        };
        let last = store.messages(&key, None, 1)?.into_iter().next();
        Ok(Some(
            messenfeur_store::ConversationSummary {
                conversation,
                last_message: last.map(|message| messenfeur_store::LastMessage {
                    preview: message.body.preview(),
                    sender: message.sender,
                    state: message.state,
                    sent_at_ms: message.sent_at_ms,
                }),
                space: store.conversation_space(&key)?,
            }
            .into(),
        ))
    }

    /// A page of messages, newest first. Pass the id of the oldest message already shown as
    /// `before` to load older ones.
    pub fn messages(&self, reference: ConversationRef, before: Option<String>, limit: u32) -> CoreResult<Vec<MessageRecord>> {
        let key = conversation_key(&reference)?;
        let before = before.map(MessageId);
        let store = self.store();
        let mut records: Vec<MessageRecord> =
            store.messages(&key, before.as_ref(), limit.clamp(1, 500))?.into_iter().map(Into::into).collect();
        for record in &mut records {
            record.expires_at_ms = store.expires_at(&MessageId(record.id.clone()))?;
            if let MessageContent::Poll { options, .. } = &mut record.content {
                for (voter, chosen, _) in store.poll_votes(&MessageId(record.id.clone()))? {
                    let voter = match voter {
                        Sender::Me => None,
                        Sender::Participant(id) => Some(id),
                    };
                    for index in chosen {
                        if let Some(option) = options.get_mut(index as usize) {
                            option.voters.push(voter.clone());
                        }
                    }
                }
            }
            if let MessageContent::Media { attachments, .. } = &mut record.content {
                for (position, levels) in store.waveforms(&MessageId(record.id.clone()))? {
                    if let Some(attachment) = attachments.get_mut(position as usize) {
                        attachment.waveform = Some(levels);
                    }
                }
            }
            if let Some(reply) = &mut record.reply_to {
                if let Some(answered) = store.message_by_remote_id(&key.account, &reply.remote_id)? {
                    let preview = answered.body.preview();
                    reply.found = true;
                    reply.sender_remote_id = match answered.sender {
                        Sender::Me => None,
                        Sender::Participant(id) => Some(id),
                    };
                    reply.preview = preview.text;
                    reply.kind = preview.kind.into();
                }
            }
        }
        Ok(records)
    }

    /// Photos, videos and GIFs of a conversation, or with `links` its shared posts, reels and
    /// pages; newest first.
    pub fn shared_content(&self, reference: ConversationRef, links: bool) -> CoreResult<Vec<MessageRecord>> {
        let key = conversation_key(&reference)?;
        let kinds: &[messenfeur_model::ContentKind] = if links {
            &[messenfeur_model::ContentKind::Link]
        } else {
            &[messenfeur_model::ContentKind::Photo, messenfeur_model::ContentKind::Video, messenfeur_model::ContentKind::Gif]
        };
        Ok(self.store().messages_with(&key, kinds, 300)?.into_iter().map(Into::into).collect())
    }

    // Conversation state

    pub fn mark_read(&self, reference: ConversationRef) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        let unread = self.store().conversation(&key)?.map(|conversation| conversation.unread_count).unwrap_or_default();
        self.store().set_unread_count(&key, 0)?;
        match key.service() {
            Service::Instagram | Service::Messenger => self.mark_instagram_read(&key),
            Service::Signal => self.mark_signal_read(&key, unread),
            Service::Telegram => self.mark_telegram_read(&key),
            Service::WhatsApp => self.mark_whatsapp_read(&key, unread),
            Service::Sms => {}
        }
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    pub fn set_conversation_flags(&self, reference: ConversationRef, pinned: bool, muted: bool, archived: bool) -> CoreResult<()> {
        let key = conversation_key(&reference)?;
        self.store().set_flags(&key, pinned, muted, archived)?;
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    // Platform data

    /// Stores conversations read from a platform store. Existing local flags (pinned, muted,
    /// archived) are kept.
    pub fn import_platform_conversations(&self, account_id: String, conversations: Vec<PlatformConversation>) -> CoreResult<()> {
        let account = self::account_id(&account_id)?;
        self.store().transaction(|store| {
            for incoming in conversations {
                let key = ConversationKey::new(account.clone(), incoming.remote_id);
                let existing = store.conversation(&key)?;
                let conversation = Conversation {
                    kind: incoming.kind.into(),
                    title: incoming.title,
                    participants: incoming.participants.into_iter().map(Into::into).collect(),
                    last_activity_ms: incoming.last_activity_ms,
                    unread_count: incoming.unread_count,
                    muted: existing.as_ref().is_some_and(|c| c.muted),
                    pinned: existing.as_ref().is_some_and(|c| c.pinned),
                    archived: existing.as_ref().is_some_and(|c| c.archived),
                    request: false,
                    key,
                };
                store.upsert_conversation(&conversation)?;
            }
            Ok(())
        })?;
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Stores messages read from a platform store and returns how many were new. Messages
    /// already known by their remote id get their delivery state moved forward instead.
    pub fn import_platform_messages(
        &self,
        reference: ConversationRef,
        messages: Vec<PlatformMessage>,
    ) -> CoreResult<u32> {
        let key = conversation_key(&reference)?;
        let inserted = self.store().transaction(|store| {
            if store.conversation(&key)?.is_none() {
                return Err(StoreError::NotFound(format!("conversation {}", key.remote_id)));
            }
            let mut inserted = 0;
            for incoming in messages {
                let state: MessageState = incoming.state.into();
                // Votes a platform already knows, by voter.
                let votes: Vec<(Sender, Vec<u32>)> = match &incoming.content {
                    MessageContent::Poll { options, .. } => {
                        let mut by_voter: Vec<(Sender, Vec<u32>)> = Vec::new();
                        for (index, option) in options.iter().enumerate() {
                            for voter in &option.voters {
                                let voter = voter.clone().map(Sender::Participant).unwrap_or(Sender::Me);
                                match by_voter.iter_mut().find(|(known, _)| *known == voter) {
                                    Some((_, chosen)) => chosen.push(index as u32),
                                    None => by_voter.push((voter, vec![index as u32])),
                                }
                            }
                        }
                        by_voter
                    }
                    _ => Vec::new(),
                };
                let waveforms: Vec<(u32, Vec<u8>)> = match &incoming.content {
                    MessageContent::Media { attachments, .. } => attachments
                        .iter()
                        .enumerate()
                        .filter_map(|(position, attachment)| attachment.waveform.clone().map(|levels| (position as u32, levels)))
                        .collect(),
                    _ => Vec::new(),
                };
                let message = Message {
                    id: MessageId(uuid::Uuid::new_v4().to_string()),
                    conversation: key.clone(),
                    remote_id: Some(incoming.remote_id),
                    sender: incoming.sender_remote_id.map(Sender::Participant).unwrap_or(Sender::Me),
                    sent_at_ms: incoming.sent_at_ms,
                    body: incoming.content.into(),
                    state: state.clone(),
                    reply_to: incoming.reply_to,
                    reactions: incoming
                        .reactions
                        .into_iter()
                        .map(|reaction| messenfeur_model::Reaction {
                            sender: reaction.sender_remote_id.map(Sender::Participant).unwrap_or(Sender::Me),
                            emoji: reaction.emoji,
                        })
                        .collect(),
                };
                let id = match store.insert_message(&message)? {
                    InsertOutcome::Inserted => {
                        inserted += 1;
                        message.id.clone()
                    }
                    InsertOutcome::AlreadyKnown(id) => {
                        store.update_message_state(&id, &state)?;
                        id
                    }
                };
                for (position, levels) in &waveforms {
                    store.set_waveform(&id, *position, levels)?;
                }
                for (voter, chosen) in &votes {
                    store.set_poll_vote(&id, voter, chosen, 1)?;
                }
            }
            Ok(inserted)
        })?;
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(inserted)
    }

    /// Records the waveform the app measured for the voice message at `position` of a message.
    pub fn set_waveform(&self, message_id: String, position: u32, levels: Vec<u8>) -> CoreResult<()> {
        let id = MessageId(message_id);
        let store = self.store();
        let Some(message) = store.message(&id)? else {
            return Err(CoreError::NotFound { detail: format!("message {}", id.0) });
        };
        store.set_waveform(&id, position, &levels)?;
        drop(store);
        self.notify(&[CoreChange::Conversation { reference: (&message.conversation).into() }]);
        Ok(())
    }

    // Sending

    /// Stores a text message and hands it to the service's transport. The returned record
    /// is already in the conversation, in the `Sending` state, or `Failed` without transport.
    /// Sends a text, answering `reply_to` (a local message id) when given.
    pub fn send_text(&self, reference: ConversationRef, text: String, reply_to: Option<String>) -> CoreResult<MessageRecord> {
        if text.trim().is_empty() {
            return Err(CoreError::InvalidArgument { detail: "empty message".into() });
        }
        self.send_with(reference, MessageBody::Text { text }, reply_to, |_, _| {})
    }

    /// Sends a photo, video, GIF or voice message. The bytes stay in memory until the service
    /// has them; `local_uri` lets the app show the media meanwhile.
    pub fn send_media(&self, reference: ConversationRef, media: OutgoingMedia, reply_to: Option<String>) -> CoreResult<MessageRecord> {
        if media.data.is_empty() {
            return Err(CoreError::InvalidArgument { detail: "empty media".into() });
        }
        let attachment = messenfeur_model::Attachment {
            kind: media.kind.into(),
            mime_type: media.mime_type,
            file_name: media.file_name,
            size_bytes: Some(media.data.len() as u64),
            width: media.width,
            height: media.height,
            duration_ms: media.duration_ms,
            local_uri: media.local_uri,
            remote_ref: None,
            preview_ref: None,
        };
        let body = MessageBody::Media { attachments: vec![attachment], caption: None };
        let levels = waveform_levels(&media.waveform);
        let mut record = match key_service(&reference)? {
            Service::Instagram | Service::Messenger => {
                let pending = Arc::new(instagram::PendingMedia { data: media.data, waveform: media.waveform });
                self.send_with(reference, body, reply_to, |core, id| {
                    core.instagram.pending_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), pending);
                })
            }
            Service::Signal => {
                let pending = Arc::new(media.data);
                self.send_with(reference, body, reply_to, |core, id| {
                    core.signal.pending_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), pending);
                })
            }
            Service::Telegram => {
                let pending = Arc::new(media.data);
                self.send_with(reference, body, reply_to, |core, id| {
                    core.telegram.pending_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), pending);
                })
            }
            Service::WhatsApp => {
                let pending = Arc::new(media.data);
                self.send_with(reference, body, reply_to, |core, id| {
                    core.whatsapp.pending_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), pending);
                })
            }
            Service::Sms => {
                let data = media.data;
                self.send_with(reference, body, reply_to, |core, id| {
                    core.platform_media.lock().unwrap_or_else(|p| p.into_inner()).insert(id.clone(), data);
                })
            }
        }?;
        // The recording's own levels are the waveform of the sent voice message.
        if let Some(levels) = levels {
            self.store().set_waveform(&MessageId(record.id.clone()), 0, &levels)?;
            if let MessageContent::Media { attachments, .. } = &mut record.content {
                if let Some(first) = attachments.first_mut() {
                    first.waveform = Some(levels);
                }
            }
        }
        Ok(record)
    }

    /// Reports what happened to a message handed to a [`PlatformTransport`].
    pub fn report_outgoing(&self, message_id: String, result: OutgoingResult) -> CoreResult<()> {
        let id = MessageId(message_id);
        let reference = {
            let store = self.store();
            let Some(message) = store.message(&id)? else {
                return Err(CoreError::NotFound { detail: format!("message {}", id.0) });
            };
            match result {
                OutgoingResult::Sent { remote_id } => {
                    if let Some(remote_id) = remote_id {
                        store.set_remote_id(&id, &remote_id)?;
                    }
                    store.update_message_state(&id, &MessageState::Sent)?;
                }
                OutgoingResult::Delivered => {
                    store.update_message_state(&id, &MessageState::Delivered)?;
                }
                OutgoingResult::Failed { reason } => {
                    store.update_message_state(&id, &MessageState::Failed { reason })?;
                }
            }
            ConversationRef::from(&message.conversation)
        };
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }

    /// Ties an outgoing message to the id its platform store gave it, as soon as it exists,
    /// so a synchronization running before the send completes recognizes it.
    pub fn link_outgoing(&self, message_id: String, remote_id: String) -> CoreResult<()> {
        let id = MessageId(message_id);
        let reference = {
            let store = self.store();
            let message = store.message(&id)?.ok_or_else(|| CoreError::NotFound { detail: format!("message {}", id.0) })?;
            store.set_remote_id(&id, &remote_id)?;
            ConversationRef::from(&message.conversation)
        };
        self.notify(&[CoreChange::Conversation { reference }]);
        Ok(())
    }

    /// Sends a failed message again.
    pub fn retry(&self, message_id: String) -> CoreResult<()> {
        let id = MessageId(message_id);
        let message = {
            let store = self.store();
            let message = store.message(&id)?.ok_or_else(|| CoreError::NotFound { detail: format!("message {}", id.0) })?;
            if !store.update_message_state(&id, &MessageState::Queued)? {
                return Err(CoreError::InvalidArgument { detail: "only a failed message can be retried".into() });
            }
            message
        };
        self.dispatch(message)
    }

    /// Hands queued messages to their transports again, and marks the ones that were on their
    /// way when the app stopped as uncertain. Call once the transports are registered.
    pub fn resume_outgoing(&self) -> CoreResult<()> {
        let pending = self.store().pending_outgoing()?;
        let mut queued = Vec::new();
        {
            let store = self.store();
            for message in pending {
                match message.state {
                    MessageState::Queued => queued.push(message),
                    MessageState::Sending => {
                        store.update_message_state(&message.id, &MessageState::Uncertain)?;
                    }
                    _ => {}
                }
            }
        }
        for message in queued {
            self.dispatch(message)?;
        }
        self.notify(&[CoreChange::Inbox]);
        Ok(())
    }

    /// Removes a message from this device only.
    pub fn delete_local_message(&self, message_id: String) -> CoreResult<()> {
        let id = MessageId(message_id);
        let reference = {
            let store = self.store();
            let message = store.message(&id)?.ok_or_else(|| CoreError::NotFound { detail: format!("message {}", id.0) })?;
            store.delete_message(&id)?;
            ConversationRef::from(&message.conversation)
        };
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        Ok(())
    }
}

impl MessenfeurCore {
    fn with_store(store: Store, locale: String, directory: PathBuf) -> Arc<MessenfeurCore> {
        let telegram = telegram::Telegram::new(directory.clone(), locale.clone());
        let whatsapp = whatsapp::WhatsApp::new(directory.clone());
        let (instagram, events) = instagram::Instagram::new(locale.clone(), directory.clone());
        let (signal, signal_events) = signal::Signal::new(directory);
        let core = Arc::new(MessenfeurCore {
            store: Mutex::new(store),
            observers: Mutex::new(Vec::new()),
            transports: Mutex::new(HashMap::new()),
            platform_media: Mutex::new(HashMap::new()),
            instagram,
            signal,
            telegram,
            whatsapp,
            this: OnceLock::new(),
        });
        let _ = core.this.set(Arc::downgrade(&core));
        instagram::start_worker(Arc::downgrade(&core), events);
        signal::start_worker(Arc::downgrade(&core), signal_events);
        signal::start_expiry(Arc::downgrade(&core));
        telegram::start_worker(Arc::downgrade(&core));
        whatsapp::start_worker(Arc::downgrade(&core));
        core
    }

    pub(crate) fn weak(&self) -> Weak<MessenfeurCore> {
        self.this.get().cloned().unwrap_or_default()
    }

    /// The local database. A caller that waits for it more than three seconds is reported, with
    /// the place that holds it, so a stuck lock shows in the platform log.
    #[track_caller]
    pub(crate) fn store(&self) -> MutexGuard<'_, Store> {
        let caller = std::panic::Location::caller();
        let started = std::time::Instant::now();
        let guard = loop {
            match self.store.try_lock() {
                Ok(guard) => break guard,
                Err(std::sync::TryLockError::Poisoned(poison)) => break poison.into_inner(),
                Err(std::sync::TryLockError::WouldBlock) if started.elapsed() < std::time::Duration::from_secs(3) => {
                    std::thread::sleep(std::time::Duration::from_millis(1));
                }
                Err(std::sync::TryLockError::WouldBlock) => {
                    let holder = *STORE_HOLDER.lock().unwrap_or_else(|poison| poison.into_inner());
                    crate::diagnostics::report(&format!("database lock: {caller} has waited 3 s for {holder:?}"));
                    break self.store.lock().unwrap_or_else(|poison| poison.into_inner());
                }
            }
        };
        *STORE_HOLDER.lock().unwrap_or_else(|poison| poison.into_inner()) = Some(caller);
        guard
    }


    /// Calls observers without holding any lock, so they may read the core again.
    pub(crate) fn notify(&self, changes: &[CoreChange]) {
        let observers = self.observers.lock().unwrap_or_else(|poison| poison.into_inner()).clone();
        for change in changes {
            for observer in &observers {
                observer.on_change(change.clone());
            }
        }
    }

    /// Stores an outgoing message, lets `prepare` keep what its transport needs besides the
    /// stored message (media bytes, a sticker id), then dispatches it.
    fn send_with(
        &self,
        reference: ConversationRef,
        body: MessageBody,
        reply_to: Option<String>,
        prepare: impl FnOnce(&MessenfeurCore, &MessageId),
    ) -> CoreResult<MessageRecord> {
        let key = conversation_key(&reference)?;
        let message = {
            let store = self.store();
            if store.conversation(&key)?.is_none() {
                return Err(CoreError::NotFound { detail: format!("conversation {}", key.remote_id) });
            }
            // The service knows the answered message by its own id.
            let reply_to = match reply_to {
                Some(local) => store.message(&MessageId(local))?.and_then(|answered| answered.remote_id),
                None => None,
            };
            let sent_at_ms = now_ms();
            let (id, remote_id) = match key.service() {
                // Instagram correlates the echo of a sent message by its offline threading id.
                Service::Instagram | Service::Messenger => (messenfeur_instagram::outgoing_message_id(&instagram::new_otid()), None),
                // Signal knows a message by its author and timestamp, chosen here.
                Service::Signal => {
                    let remote = messenfeur_signal::MessageKey::new(key.account.local().to_owned(), sent_at_ms as u64).remote_id();
                    (MessageId(format!("signal:{remote}")), Some(remote))
                }
                // Telegram numbers a message once it reaches the server; the core's id stands until then.
                Service::Telegram => (MessageId(format!("telegram:out:{}", uuid::Uuid::new_v4().simple())), None),
                // WhatsApp lets the sender choose the id.
                Service::WhatsApp => {
                    let remote = messenfeur_whatsapp::mapping::new_message_id();
                    (messenfeur_whatsapp::mapping::message_id(&key.account, &remote), Some(remote))
                }
                Service::Sms => (MessageId(uuid::Uuid::new_v4().to_string()), None),
            };
            let message = Message {
                id,
                conversation: key,
                remote_id,
                sender: Sender::Me,
                sent_at_ms,
                body,
                state: MessageState::Queued,
                reply_to,
                reactions: Vec::new(),
            };
            store.insert_message(&message)?;
            message
        };
        prepare(self, &message.id);
        let id = message.id.clone();
        self.dispatch(message)?;
        let stored = self.store().message(&id)?.ok_or_else(|| CoreError::NotFound { detail: id.0.clone() })?;
        Ok(stored.into())
    }

    /// Hands a queued message to its transport, outside every lock: the transport may report
    /// its result before returning.
    fn dispatch(&self, message: Message) -> CoreResult<()> {
        let service = message.conversation.service();
        if matches!(service, Service::Instagram | Service::Messenger | Service::Signal | Service::Telegram | Service::WhatsApp) {
            self.store().update_message_state(&message.id, &MessageState::Sending)?;
            let reference = ConversationRef::from(&message.conversation);
            match service {
                Service::Instagram | Service::Messenger => self.send_instagram(message),
                Service::Signal => self.send_signal(message),
                Service::WhatsApp => {
                    let media = self.whatsapp.pending_media.lock().unwrap_or_else(|p| p.into_inner()).remove(&message.id);
                    self.send_whatsapp(message, media);
                }
                _ => {
                    let media = self.telegram.pending_media.lock().unwrap_or_else(|p| p.into_inner()).remove(&message.id);
                    self.send_telegram(message, media);
                }
            }
            self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
            return Ok(());
        }
        let transport = self.transports.lock().unwrap_or_else(|poison| poison.into_inner()).get(&service).cloned();
        let media = self.platform_media.lock().unwrap_or_else(|p| p.into_inner()).remove(&message.id);
        let reference = ConversationRef::from(&message.conversation);
        let request = {
            let store = self.store();
            match &transport {
                Some(_) => {
                    store.update_message_state(&message.id, &MessageState::Sending)?;
                    let recipients = store
                        .conversation(&message.conversation)?
                        .map(|conversation| conversation.participants.into_iter().map(|p| p.remote_id).collect())
                        .unwrap_or_default();
                    Some(OutgoingRequest {
                        message_id: message.id.0.clone(),
                        conversation: reference.clone(),
                        recipients,
                        content: message.body.clone().into(),
                        media,
                    })
                }
                None => {
                    store.update_message_state(
                        &message.id,
                        &MessageState::Failed { reason: "This service is not connected".into() },
                    )?;
                    None
                }
            }
        };
        self.notify(&[CoreChange::Inbox, CoreChange::Conversation { reference }]);
        if let (Some(transport), Some(request)) = (transport, request) {
            transport.send(request);
        }
        Ok(())
    }
}

#[cfg(test)]
mod tests;

/// Number of bars in a stored waveform.
pub const WAVEFORM_BARS: usize = 48;

/// The recorder's levels (0 to 1, about ten a second) as a stored waveform: [`WAVEFORM_BARS`]
/// levels from 0 to 255, the loudest bar at full height. `None` without levels.
pub(crate) fn waveform_levels(samples: &[f32]) -> Option<Vec<u8>> {
    if samples.is_empty() {
        return None;
    }
    let bars: Vec<f32> = (0..WAVEFORM_BARS)
        .map(|bar| {
            let start = bar * samples.len() / WAVEFORM_BARS;
            let end = ((bar + 1) * samples.len() / WAVEFORM_BARS).max(start + 1).min(samples.len());
            let slice = &samples[start.min(samples.len() - 1)..end];
            slice.iter().copied().fold(0.0, f32::max)
        })
        .collect();
    let loudest = bars.iter().copied().fold(0.0, f32::max);
    if loudest <= 0.0 {
        return Some(vec![0; WAVEFORM_BARS]);
    }
    Some(bars.iter().map(|level| ((level / loudest).clamp(0.0, 1.0) * 255.0).round() as u8).collect())
}
