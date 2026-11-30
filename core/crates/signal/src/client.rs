//! One Signal account: presage's manager on its own thread.
//!
//! presage's futures are not `Send`, so each account runs a single-threaded Tokio runtime
//! with a local task set on a dedicated thread. Callers send it commands and block on the
//! answer; decrypted contents come back as [`Event`]s through a callback, in order.

use crate::ids::{
    AVATAR_PREFIX, GROUP_AVATAR_PREFIX, GroupId, MessageKey, group_id_of, group_of_remote_id, pointer_of_ref,
};
use crate::mapping::{Local, Update, updates_from_content};
use crate::{AccountInfo, ConversationInfo, Event, EventHandler, Outgoing, Person, SignalError};
use futures::channel::oneshot as future_oneshot;
use futures::{StreamExt, future};
use messenfeur_model::AccountId;
use presage::Manager;
use presage::libsignal_service::configuration::SignalServers;
use presage::libsignal_service::content::ContentBody;
use presage::libsignal_service::prelude::{ProfileKey, Uuid};
use presage::libsignal_service::proto::{
    DataMessage, EditMessage, GroupContextV2, ReceiptMessage, SyncMessage, TypingMessage, data_message,
    receipt_message, sync_message, typing_message,
};
use presage::libsignal_service::protocol::{Aci, ServiceId};
use presage::libsignal_service::sender::AttachmentSpec;
use presage::manager::{Confirmation, Registered, RegistrationOptions};
use presage::model::identity::OnNewIdentity;
use presage::model::messages::Received;
use presage::store::{ContentsStore, Store};
use presage_store_sqlite::SqliteStore;
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::rc::Rc;
use std::sync::mpsc as std_mpsc;
use std::time::Duration;
use tokio::sync::mpsc;

type Reply<T> = std_mpsc::Sender<Result<T, SignalError>>;
type SignalManager = Manager<SqliteStore, Registered>;

/// Wait for an answer to a command, longer for uploads and downloads.
const COMMAND_TIMEOUT: Duration = Duration::from_secs(90);
const TRANSFER_TIMEOUT: Duration = Duration::from_secs(600);
/// Linking waits for the person to confirm on their phone.
const LINK_TIMEOUT: Duration = Duration::from_secs(15 * 60);

enum Command {
    Account(Reply<Option<AccountInfo>>),
    Link { device_name: String, url: Reply<String> },
    LinkFinish(Reply<AccountInfo>),
    LinkCancel,
    Register { phone_number: String, captcha: Option<String>, voice: bool, reply: Reply<()> },
    Confirm { code: String, reply: Reply<AccountInfo> },
    Connect { account: AccountId, known: Vec<String> },
    Reconnect,
    Describe(Vec<String>),
    Send { thread: String, outgoing: Outgoing, timestamp: u64, reply: Reply<()> },
    React { thread: String, target: MessageKey, emoji: String, remove: bool, reply: Reply<()> },
    Delete { thread: String, sent_at: u64, reply: Reply<()> },
    Edit { thread: String, sent_at: u64, text: String, timestamp: u64, reply: Reply<()> },
    MarkRead { thread: String, targets: Vec<MessageKey> },
    Typing { thread: String, started: bool },
    SetExpiration { thread: String, seconds: u32, reply: Reply<()> },
    Attachment { reference: String, reply: Reply<Vec<u8>> },
    Avatar { reference: String, reply: Reply<Vec<u8>> },
    Contacts(Reply<Vec<Person>>),
    SetBlocked { thread: String, blocked: bool, reply: Reply<()> },
    Unlink(Reply<()>),
}

/// A Signal account, or the sign-in of a new one.
pub struct SignalClient {
    commands: mpsc::UnboundedSender<Command>,
}

impl SignalClient {
    /// Opens (or creates) presage's encrypted store at `path` and starts the account's thread.
    pub fn open(path: PathBuf, passphrase: String, events: EventHandler) -> Result<SignalClient, SignalError> {
        let (commands, receiver) = mpsc::unbounded_channel();
        let (opened, wait_opened) = std_mpsc::channel();
        std::thread::Builder::new()
            .name("signal".into())
            .spawn(move || {
                let runtime = match tokio::runtime::Builder::new_current_thread().enable_all().build() {
                    Ok(runtime) => runtime,
                    Err(error) => {
                        let _ = opened.send(Err(SignalError::Other(error.to_string())));
                        return;
                    }
                };
                let local = tokio::task::LocalSet::new();
                local.block_on(&runtime, async move {
                    let url = format!("sqlite://{}", path.display());
                    let store = match SqliteStore::open_with_passphrase(&url, Some(&passphrase), OnNewIdentity::Trust).await {
                        Ok(store) => store,
                        Err(error) => {
                            let _ = opened.send(Err(SignalError::Other(format!("Signal store: {error}"))));
                            return;
                        }
                    };
                    drop(passphrase);
                    let _ = opened.send(Ok(()));
                    run(store, receiver, events).await;
                });
            })
            .map_err(|error| SignalError::Other(error.to_string()))?;
        wait_opened.recv().map_err(|_| SignalError::Other("the Signal thread stopped".into()))??;
        Ok(SignalClient { commands })
    }

    fn ask<T>(&self, timeout: Duration, make: impl FnOnce(Reply<T>) -> Command) -> Result<T, SignalError> {
        let (reply, answer) = std_mpsc::channel();
        self.commands.send(make(reply)).map_err(|_| SignalError::Other("the Signal thread stopped".into()))?;
        answer.recv_timeout(timeout).map_err(|_| SignalError::Network("Signal did not answer in time".into()))?
    }

    fn tell(&self, command: Command) {
        let _ = self.commands.send(command);
    }

    /// The registered account, if this store holds one.
    pub fn account(&self) -> Result<Option<AccountInfo>, SignalError> {
        self.ask(COMMAND_TIMEOUT, Command::Account)
    }

    /// Starts linking as a new device of an existing account. Returns the `sgnl://linkdevice`
    /// URL to show as a QR code or open in Signal on the same phone.
    pub fn link(&self, device_name: String) -> Result<String, SignalError> {
        self.ask(COMMAND_TIMEOUT, |url| Command::Link { device_name, url })
    }

    /// Waits until the person confirmed the link in Signal.
    pub fn link_finish(&self) -> Result<AccountInfo, SignalError> {
        self.ask(LINK_TIMEOUT, Command::LinkFinish)
    }

    pub fn link_cancel(&self) {
        self.tell(Command::LinkCancel);
    }

    /// Asks Signal for a verification code by SMS or voice call, to register this phone
    /// number with Messenfeur as its primary device. `captcha` is the token from
    /// signalcaptchas.org when Signal asks for one.
    pub fn register(&self, phone_number: String, captcha: Option<String>, voice: bool) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Register { phone_number, captcha, voice, reply })
    }

    /// Completes the registration with the code Signal sent.
    pub fn confirm(&self, code: String) -> Result<AccountInfo, SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Confirm { code, reply })
    }

    /// Opens the message stream. `known` lists conversation remote ids already stored, whose
    /// names and members are read again.
    pub fn connect(&self, account: AccountId, known: Vec<String>) {
        self.tell(Command::Connect { account, known });
    }

    pub fn reconnect(&self) {
        self.tell(Command::Reconnect);
    }

    /// Reads again the names and members of these conversations.
    pub fn describe(&self, threads: Vec<String>) {
        self.tell(Command::Describe(threads));
    }

    pub fn send(&self, thread: String, outgoing: Outgoing, timestamp: u64) -> Result<(), SignalError> {
        let timeout = if outgoing.attachments.is_empty() { COMMAND_TIMEOUT } else { TRANSFER_TIMEOUT };
        self.ask(timeout, |reply| Command::Send { thread, outgoing, timestamp, reply })
    }

    pub fn react(&self, thread: String, target: MessageKey, emoji: String, remove: bool) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::React { thread, target, emoji, remove, reply })
    }

    /// Deletes one of the account's messages for everyone.
    pub fn delete(&self, thread: String, sent_at: u64) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Delete { thread, sent_at, reply })
    }

    pub fn edit(&self, thread: String, sent_at: u64, text: String, timestamp: u64) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Edit { thread, sent_at, text, timestamp, reply })
    }

    /// Sends read receipts for these messages (if the account sends them) and tells the
    /// account's other devices.
    pub fn mark_read(&self, thread: String, targets: Vec<MessageKey>) {
        self.tell(Command::MarkRead { thread, targets });
    }

    pub fn typing(&self, thread: String, started: bool) {
        self.tell(Command::Typing { thread, started });
    }

    pub fn set_expiration(&self, thread: String, seconds: u32) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::SetExpiration { thread, seconds, reply })
    }

    /// Downloads and decrypts an attachment, in memory.
    pub fn attachment(&self, reference: String) -> Result<Vec<u8>, SignalError> {
        self.ask(TRANSFER_TIMEOUT, |reply| Command::Attachment { reference, reply })
    }

    /// A profile or group picture.
    pub fn avatar(&self, reference: String) -> Result<Vec<u8>, SignalError> {
        self.ask(TRANSFER_TIMEOUT, |reply| Command::Avatar { reference, reply })
    }

    /// The people of the account's contact list who are on Signal.
    pub fn contacts(&self) -> Result<Vec<Person>, SignalError> {
        self.ask(COMMAND_TIMEOUT, Command::Contacts)
    }

    pub fn set_blocked(&self, thread: String, blocked: bool) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::SetBlocked { thread, blocked, reply })
    }

    /// Removes this device from the account and forgets its keys.
    pub fn unlink(&self) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, Command::Unlink)
    }
}

/// What the account's thread keeps between commands.
struct State {
    store: SqliteStore,
    manager: Option<SignalManager>,
    confirmation: Option<Manager<SqliteStore, Confirmation>>,
    link_task: Option<tokio::task::JoinHandle<()>>,
    link_outcome: Option<Result<AccountInfo, SignalError>>,
    link_waiters: Vec<Reply<AccountInfo>>,
    account: Option<AccountId>,
    receiving: bool,
    /// Ends the current message stream so it opens again at once.
    restart: Option<future_oneshot::Sender<()>>,
    /// Conversations described during this session.
    described: HashSet<String>,
    /// Master keys by group identifier.
    groups: HashMap<GroupId, [u8; 32]>,
    /// Profiles fetched during this session (one attempt each).
    fetched_profiles: HashSet<Uuid>,
    events: EventHandler,
}

type Shared = Rc<RefCell<State>>;

async fn run(store: SqliteStore, mut commands: mpsc::UnboundedReceiver<Command>, events: EventHandler) {
    let manager = Manager::load_registered(store.clone()).await.ok();
    let state: Shared = Rc::new(RefCell::new(State {
        store,
        manager,
        confirmation: None,
        link_task: None,
        link_outcome: None,
        link_waiters: Vec::new(),
        account: None,
        receiving: false,
        restart: None,
        described: HashSet::new(),
        groups: HashMap::new(),
        fetched_profiles: HashSet::new(),
        events,
    }));
    while let Some(command) = commands.recv().await {
        handle(&state, command);
    }
}

fn manager_of(state: &Shared) -> Result<SignalManager, SignalError> {
    state.borrow().manager.clone().ok_or_else(|| SignalError::Auth("Signal is not set up on this device".into()))
}

fn account_info(manager: &SignalManager) -> AccountInfo {
    let data = manager.registration_data();
    AccountInfo {
        aci: Uuid::from(data.service_ids.aci).to_string(),
        phone_number: data.phone_number.format().mode(presage::libsignal_service::prelude::phonenumber::Mode::E164).to_string(),
        device_id: u32::from(manager.device_id()),
        name: None,
    }
}

async fn account_with_name(manager: &mut SignalManager) -> AccountInfo {
    let mut info = account_info(manager);
    if let Ok(profile) = manager.retrieve_profile().await {
        info.name = profile.name.map(|name| name.to_string()).filter(|name| !name.trim().is_empty());
    }
    info
}

/// Runs a command that answers, on its own local task so slow ones do not hold the others.
fn spawn_reply<T: 'static>(reply: Reply<T>, work: impl Future<Output = Result<T, SignalError>> + 'static) {
    tokio::task::spawn_local(async move {
        let _ = reply.send(work.await);
    });
}

fn handle(state: &Shared, command: Command) {
    match command {
        Command::Account(reply) => {
            let manager = state.borrow().manager.clone();
            spawn_reply(reply, async move {
                Ok(match manager {
                    Some(mut manager) => Some(account_with_name(&mut manager).await),
                    None => None,
                })
            });
        }
        Command::Link { device_name, url } => start_link(state, device_name, url),
        Command::LinkFinish(reply) => {
            let mut state = state.borrow_mut();
            match state.link_outcome.clone() {
                Some(outcome) => {
                    let _ = reply.send(outcome);
                }
                None => state.link_waiters.push(reply),
            }
        }
        Command::LinkCancel => {
            let mut state = state.borrow_mut();
            if let Some(task) = state.link_task.take() {
                task.abort();
            }
            for waiter in state.link_waiters.drain(..) {
                let _ = waiter.send(Err(SignalError::Cancelled));
            }
        }
        Command::Register { phone_number, captcha, voice, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let store = shared.borrow().store.clone();
                let phone_number = presage::libsignal_service::prelude::phonenumber::parse(None, &phone_number)
                    .map_err(|_| SignalError::InvalidArgument("phone number".into()))?;
                let captcha = captcha.as_deref().map(clean_captcha);
                let confirmation = Manager::register(
                    store,
                    RegistrationOptions {
                        signal_servers: SignalServers::Production,
                        phone_number,
                        use_voice_call: voice,
                        captcha: captcha.as_deref(),
                        force: true,
                    },
                )
                .await
                .map_err(SignalError::from_presage)?;
                shared.borrow_mut().confirmation = Some(confirmation);
                Ok(())
            });
        }
        Command::Confirm { code, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let confirmation = shared
                    .borrow_mut()
                    .confirmation
                    .take()
                    .ok_or_else(|| SignalError::InvalidArgument("no registration in progress".into()))?;
                let code: String = code.chars().filter(char::is_ascii_digit).collect();
                let mut manager = confirmation.confirm_verification_code(code).await.map_err(SignalError::from_presage)?;
                let info = account_with_name(&mut manager).await;
                shared.borrow_mut().manager = Some(manager);
                Ok(info)
            });
        }
        Command::Connect { account, known } => {
            {
                let mut state = state.borrow_mut();
                state.account = Some(account);
            }
            describe(state, known, false);
            start_receiving(state);
        }
        Command::Reconnect => {
            if let Some(restart) = state.borrow_mut().restart.take() {
                let _ = restart.send(());
            }
        }
        Command::Describe(threads) => describe(state, threads, true),
        Command::Send { thread, outgoing, timestamp, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move { send(&shared, &thread, outgoing, timestamp).await });
        }
        Command::React { thread, target, emoji, remove, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let message = DataMessage {
                    reaction: Some(data_message::Reaction {
                        emoji: Some(emoji),
                        remove: Some(remove),
                        target_author_aci: Some(target.author.clone()),
                        target_sent_timestamp: Some(target.sent_at),
                        ..Default::default()
                    }),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, now_ms()).await
            });
        }
        Command::Delete { thread, sent_at, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let message = DataMessage {
                    delete: Some(data_message::Delete { target_sent_timestamp: Some(sent_at) }),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, now_ms()).await
            });
        }
        Command::Edit { thread, sent_at, text, timestamp, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let mut data = DataMessage { body: Some(text), timestamp: Some(timestamp), ..Default::default() };
                let target = resolve(&shared, &thread).await?;
                if let Target::Group(key, revision) = &target {
                    data.group_v2 = Some(group_context(key, *revision));
                }
                let edit = EditMessage { target_sent_timestamp: Some(sent_at), data_message: Some(data) };
                deliver(&shared, target, ContentBody::EditMessage(edit), timestamp).await
            });
        }
        Command::MarkRead { thread, targets } => {
            let shared = Rc::clone(state);
            tokio::task::spawn_local(async move {
                if let Err(error) = mark_read(&shared, &thread, targets).await {
                    report(&shared, format!("read receipts not sent: {error}"));
                }
            });
        }
        Command::Typing { thread, started } => {
            let shared = Rc::clone(state);
            tokio::task::spawn_local(async move {
                let Ok(target) = resolve(&shared, &thread).await else { return };
                let timestamp = now_ms();
                let group_id = match &target {
                    Target::Group(key, _) => group_id_of(key).map(|id| id.0.to_vec()),
                    Target::Contact(_) => None,
                };
                let action = if started { typing_message::Action::Started } else { typing_message::Action::Stopped };
                let typing = TypingMessage { timestamp: Some(timestamp), action: Some(action as i32), group_id };
                let _ = deliver(&shared, target, ContentBody::TypingMessage(typing), timestamp).await;
            });
        }
        Command::SetExpiration { thread, seconds, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                if group_of_remote_id(&thread).is_some() {
                    return Err(SignalError::InvalidArgument("a group's timer is changed by its admins in Signal".into()));
                }
                let message = DataMessage {
                    flags: Some(data_message::Flags::ExpirationTimerUpdate as u32),
                    expire_timer: Some(seconds),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, now_ms()).await
            });
        }
        Command::Attachment { reference, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let pointer = pointer_of_ref(&reference).ok_or_else(|| SignalError::InvalidArgument("attachment".into()))?;
                let manager = manager_of(&shared)?;
                manager.get_attachment(&pointer).await.map_err(SignalError::from_presage)
            });
        }
        Command::Avatar { reference, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move { avatar(&shared, &reference).await });
        }
        Command::Contacts(reply) => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move { contacts(&shared).await });
        }
        Command::SetBlocked { thread, blocked, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let target = resolve(&shared, &thread).await?;
                let presage_thread = match target {
                    Target::Contact(service_id) => presage::store::Thread::Contact(service_id),
                    Target::Group(key, _) => presage::store::Thread::Group(key),
                };
                let mut store = shared.borrow().store.clone();
                store.set_blocked(&presage_thread, blocked).await.map_err(|error| SignalError::Other(error.to_string()))
            });
        }
        Command::Unlink(reply) => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let manager = shared.borrow_mut().manager.take();
                if let Some(restart) = shared.borrow_mut().restart.take() {
                    let _ = restart.send(());
                }
                if let Some(manager) = manager {
                    if manager.registration_type() == presage::manager::RegistrationType::Secondary {
                        // The device is forgotten locally even if the server cannot be told now.
                        if let Err(error) = manager.unlink_self().await {
                            report(&shared, format!("unlinking: {error}"));
                        }
                    }
                }
                let mut store = shared.borrow().store.clone();
                store.clear().await.map_err(|error| SignalError::Other(error.to_string()))?;
                Ok(())
            });
        }
    }
}

/// Signal's captcha page ends with a `signalcaptcha://` link whose host is the token.
fn clean_captcha(captcha: &str) -> String {
    captcha.trim().trim_start_matches("signalcaptcha://").trim_end_matches('/').to_owned()
}

fn start_link(state: &Shared, device_name: String, url: Reply<String>) {
    {
        let mut state = state.borrow_mut();
        if let Some(task) = state.link_task.take() {
            task.abort();
        }
        state.link_outcome = None;
    }
    let shared = Rc::clone(state);
    let task = tokio::task::spawn_local(async move {
        let store = shared.borrow().store.clone();
        let (provisioning, wait_url) = future_oneshot::channel();
        let url_reply = url.clone();
        let (linked, _) = future::join(
            Manager::link_secondary_device(store, SignalServers::Production, device_name, provisioning),
            async move {
                match wait_url.await {
                    Ok(link) => {
                        let _ = url_reply.send(Ok(link.to_string()));
                    }
                    Err(_) => {
                        let _ = url_reply.send(Err(SignalError::Network("Signal did not start the link".into())));
                    }
                }
            },
        )
        .await;
        let outcome = match linked {
            Ok(mut manager) => {
                let info = account_with_name(&mut manager).await;
                shared.borrow_mut().manager = Some(manager);
                Ok(info)
            }
            Err(error) => Err(SignalError::from_presage(error)),
        };
        // If linking failed before the URL was handed out, the caller is told now.
        let _ = url.send(Err(SignalError::Other("linking ended".into())));
        let mut state = shared.borrow_mut();
        state.link_outcome = Some(outcome.clone());
        for waiter in state.link_waiters.drain(..) {
            let _ = waiter.send(outcome.clone());
        }
    });
    state.borrow_mut().link_task = Some(task);
}

fn report(state: &Shared, message: String) {
    let events = state.borrow().events.clone();
    events(Event::Diagnostic(message));
}

fn emit(state: &Shared, event: Event) {
    let events = state.borrow().events.clone();
    events(event);
}

fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|elapsed| elapsed.as_millis() as u64).unwrap_or_default()
}

fn start_receiving(state: &Shared) {
    if state.borrow().receiving || state.borrow().manager.is_none() {
        return;
    }
    state.borrow_mut().receiving = true;
    let shared = Rc::clone(state);
    tokio::task::spawn_local(async move {
        let mut delay = Duration::from_secs(2);
        loop {
            let Some(mut manager) = shared.borrow().manager.clone() else { break };
            let Some(account) = shared.borrow().account.clone() else { break };
            let local = Local { account, aci: account_info(&manager).aci };
            let (restart, restarted) = future_oneshot::channel();
            shared.borrow_mut().restart = Some(restart);
            match manager.receive_messages().await {
                Ok(stream) => {
                    emit(&shared, Event::Connected);
                    let mut stream = Box::pin(stream.take_until(restarted));
                    let mut backlog: Vec<Update> = Vec::new();
                    let mut synced = false;
                    while let Some(received) = stream.next().await {
                        delay = Duration::from_secs(2);
                        match received {
                            Received::QueueEmpty => {
                                synced = true;
                                deliver_updates(&shared, std::mem::take(&mut backlog), false).await;
                                emit(&shared, Event::Synced);
                            }
                            Received::Content(content) => {
                                let updates = updates_from_content(&local, &content);
                                if synced {
                                    deliver_updates(&shared, updates, true).await;
                                } else {
                                    // Messages waiting on the server arrive in a burst: they are
                                    // applied together, a hundred at a time.
                                    backlog.extend(updates);
                                    if backlog.len() >= 100 {
                                        deliver_updates(&shared, std::mem::take(&mut backlog), false).await;
                                    }
                                }
                            }
                            Received::DecryptionError(_) => {}
                        }
                    }
                    deliver_updates(&shared, backlog, false).await;
                    emit(&shared, Event::Disconnected);
                }
                Err(error) => {
                    let error = SignalError::from_presage(error);
                    if matches!(error, SignalError::Auth(_)) {
                        emit(&shared, Event::Ended { reason: error.to_string() });
                        break;
                    }
                    report(&shared, format!("Signal connection: {error}"));
                    emit(&shared, Event::Disconnected);
                }
            }
            if shared.borrow().manager.is_none() {
                break;
            }
            tokio::time::sleep(delay).await;
            delay = (delay * 2).min(Duration::from_secs(300));
        }
        shared.borrow_mut().receiving = false;
    });
}

/// Hands updates to the core, then the descriptions of the conversations it did not know.
async fn deliver_updates(state: &Shared, updates: Vec<Update>, live: bool) {
    if updates.is_empty() {
        return;
    }
    let mut threads = Vec::new();
    for update in &updates {
        let (remote_id, force) = match update {
            Update::Message { message, .. } => (message.conversation.remote_id.clone(), false),
            Update::GroupChanged { conversation, .. } => (conversation.remote_id.clone(), true),
            _ => continue,
        };
        if (force || !state.borrow().described.contains(&remote_id)) && !threads.contains(&remote_id) {
            threads.push(remote_id);
        }
    }
    // The messages first: they create the conversations their descriptions then complete.
    emit(state, Event::Updates { updates, live });
    if !threads.is_empty() {
        let infos = describe_now(state, &threads, true).await;
        if !infos.is_empty() {
            emit(state, Event::Conversations(infos));
        }
    }
}

fn describe(state: &Shared, threads: Vec<String>, fetch: bool) {
    let shared = Rc::clone(state);
    tokio::task::spawn_local(async move {
        let infos = describe_now(&shared, &threads, fetch).await;
        if !infos.is_empty() {
            emit(&shared, Event::Conversations(infos));
        }
    });
}

async fn describe_now(state: &Shared, threads: &[String], fetch: bool) -> Vec<ConversationInfo> {
    let mut infos = Vec::new();
    for thread in threads {
        let info = match group_of_remote_id(thread) {
            Some(group) => describe_group(state, thread, group, fetch).await,
            None => describe_contact(state, thread, fetch).await,
        };
        if let Some(info) = info {
            state.borrow_mut().described.insert(thread.clone());
            infos.push(info);
        }
    }
    infos
}

async fn describe_contact(state: &Shared, thread: &str, fetch: bool) -> Option<ConversationInfo> {
    let uuid = Uuid::parse_str(thread).ok()?;
    let person = person(state, uuid, fetch).await;
    let store = state.borrow().store.clone();
    let expire = store
        .contact_by_id(&ServiceId::Aci(Aci::from(uuid)))
        .await
        .ok()
        .flatten()
        .map(|contact| contact.expire_timer)
        .unwrap_or_default();
    Some(ConversationInfo { remote_id: thread.to_owned(), group: false, title: None, participants: vec![person], expire_secs: expire })
}

async fn describe_group(state: &Shared, thread: &str, group: GroupId, fetch: bool) -> Option<ConversationInfo> {
    let key = master_key(state, &group).await?;
    let store = state.borrow().store.clone();
    let stored = store.group(key).await.ok().flatten()?;
    let own = state.borrow().manager.as_ref().map(|manager| Uuid::from(manager.registration_data().service_ids.aci));
    let mut participants = Vec::new();
    for member in &stored.members {
        let uuid = Uuid::from(member.aci);
        if Some(uuid) == own {
            continue;
        }
        // Names come from contacts and stored profiles; only small groups fetch missing ones.
        participants.push(person(state, uuid, fetch && stored.members.len() <= 12).await);
    }
    Some(ConversationInfo {
        remote_id: thread.to_owned(),
        group: true,
        title: Some(stored.title.clone()).filter(|title| !title.trim().is_empty()),
        participants,
        expire_secs: stored.disappearing_messages_timer.as_ref().map(|timer| timer.duration).unwrap_or_default(),
    })
}

/// A person's name, phone number and picture, from contacts and profiles.
async fn person(state: &Shared, uuid: Uuid, fetch: bool) -> Person {
    let store = state.borrow().store.clone();
    let service_id = ServiceId::Aci(Aci::from(uuid));
    let contact = store.contact_by_id(&service_id).await.ok().flatten();
    let profile_key = match store.profile_key(&service_id).await.ok().flatten() {
        Some(key) => Some(key),
        None => contact.as_ref().and_then(|contact| contact.profile_key.as_slice().try_into().ok().map(ProfileKey::create)),
    };
    let mut profile = match profile_key {
        Some(key) => store.profile(uuid, key).await.ok().flatten(),
        None => None,
    };
    if profile.is_none() && fetch {
        if let (Some(key), Some(mut manager)) = (profile_key, state.borrow().manager.clone()) {
            if state.borrow_mut().fetched_profiles.insert(uuid) {
                profile = manager.retrieve_profile_by_uuid(uuid, key).await.ok();
            }
        }
    }
    let contact_name = contact.as_ref().map(|contact| contact.name.trim().to_owned()).filter(|name| !name.is_empty());
    let profile_name = profile.as_ref().and_then(|profile| profile.name.as_ref()).map(|name| name.to_string().trim().to_owned()).filter(|name| !name.is_empty());
    Person {
        aci: uuid.to_string(),
        name: contact_name.or(profile_name),
        phone_number: contact
            .as_ref()
            .and_then(|contact| contact.phone_number.as_ref())
            .map(|number| number.format().mode(presage::libsignal_service::prelude::phonenumber::Mode::E164).to_string()),
        avatar_ref: profile.as_ref().and_then(|profile| profile.avatar.as_ref()).map(|_| format!("{AVATAR_PREFIX}{uuid}")),
    }
}

async fn master_key(state: &Shared, group: &GroupId) -> Option<[u8; 32]> {
    if let Some(key) = state.borrow().groups.get(group) {
        return Some(*key);
    }
    let store = state.borrow().store.clone();
    let groups = store.groups().await.ok()?;
    let mut found = None;
    let mut known = HashMap::new();
    for (key, _) in groups.flatten() {
        if let Some(id) = group_id_of(&key) {
            if id == *group {
                found = Some(key);
            }
            known.insert(id, key);
        }
    }
    state.borrow_mut().groups.extend(known);
    found
}

enum Target {
    Contact(ServiceId),
    /// Master key and revision.
    Group([u8; 32], u32),
}

async fn resolve(state: &Shared, thread: &str) -> Result<Target, SignalError> {
    match group_of_remote_id(thread) {
        Some(group) => {
            let key = master_key(state, &group).await.ok_or_else(|| SignalError::NotFound("group".into()))?;
            let store = state.borrow().store.clone();
            let revision = store.group(key).await.ok().flatten().map(|group| group.revision).unwrap_or_default();
            Ok(Target::Group(key, revision))
        }
        None => {
            let uuid = Uuid::parse_str(thread).map_err(|_| SignalError::InvalidArgument("conversation".into()))?;
            Ok(Target::Contact(ServiceId::Aci(Aci::from(uuid))))
        }
    }
}

fn group_context(key: &[u8; 32], revision: u32) -> GroupContextV2 {
    GroupContextV2 { master_key: Some(key.to_vec()), revision: Some(revision), ..Default::default() }
}

async fn deliver(state: &Shared, target: Target, body: ContentBody, timestamp: u64) -> Result<(), SignalError> {
    let mut manager = manager_of(state)?;
    match target {
        Target::Contact(service_id) => manager.send_message(service_id, body, timestamp).await.map(|_| ()),
        Target::Group(key, _) => manager.send_message_to_group(&key, body, timestamp).await.map(|_| ()),
    }
    .map_err(SignalError::from_presage)
}

async fn send_data(state: &Shared, thread: &str, mut message: DataMessage, timestamp: u64) -> Result<(), SignalError> {
    let target = resolve(state, thread).await?;
    if let Target::Group(key, revision) = &target {
        message.group_v2 = Some(group_context(key, *revision));
    }
    message.timestamp = Some(timestamp);
    deliver(state, target, ContentBody::DataMessage(message), timestamp).await
}

async fn send(state: &Shared, thread: &str, outgoing: Outgoing, timestamp: u64) -> Result<(), SignalError> {
    let manager = manager_of(state)?;
    let mut attachments = Vec::new();
    if !outgoing.attachments.is_empty() {
        let specs: Vec<_> = outgoing
            .attachments
            .iter()
            .map(|attachment| {
                (
                    AttachmentSpec {
                        content_type: attachment.mime_type.clone(),
                        length: attachment.data.len(),
                        file_name: attachment.file_name.clone(),
                        preview: None,
                        voice_note: Some(attachment.voice),
                        borderless: Some(false),
                        width: attachment.width,
                        height: attachment.height,
                        caption: None,
                        blur_hash: None,
                    },
                    attachment.data.clone(),
                )
            })
            .collect();
        let uploaded = manager.upload_attachments(specs).await.map_err(SignalError::from_presage)?;
        for (result, attachment) in uploaded.into_iter().zip(&outgoing.attachments) {
            let mut pointer = result.map_err(|error| SignalError::Network(error.to_string()))?;
            if attachment.gif {
                pointer.flags = Some(pointer.flags.unwrap_or_default() | presage::libsignal_service::proto::attachment_pointer::Flags::Gif as u32);
            }
            attachments.push(pointer);
        }
    }
    let quote = outgoing.quote.map(|quote| data_message::Quote {
        id: Some(quote.target.sent_at),
        author_aci: Some(quote.target.author),
        text: quote.text,
        r#type: Some(data_message::quote::Type::Normal as i32),
        ..Default::default()
    });
    let message = DataMessage {
        body: outgoing.text.filter(|text| !text.is_empty()),
        attachments,
        quote,
        is_view_once: Some(outgoing.view_once).filter(|once| *once),
        ..Default::default()
    };
    send_data(state, thread, message, timestamp).await
}

async fn mark_read(state: &Shared, thread: &str, targets: Vec<MessageKey>) -> Result<(), SignalError> {
    if targets.is_empty() {
        return Ok(());
    }
    let mut manager = manager_of(state)?;
    let own = Uuid::from(manager.registration_data().service_ids.aci);
    let _ = thread;
    // The account's other devices mark them read too.
    let read = targets
        .iter()
        .map(|target| sync_message::Read {
            sender_aci: Some(target.author.clone()),
            timestamp: Some(target.sent_at),
            ..Default::default()
        })
        .collect();
    let sync = SyncMessage { read, ..SyncMessage::with_padding(&mut rand::rng()) };
    let timestamp = now_ms();
    manager
        .send_message(ServiceId::Aci(Aci::from(own)), ContentBody::SynchronizeMessage(sync), timestamp)
        .await
        .map_err(SignalError::from_presage)?;
    if !manager.settings().read_receipts {
        return Ok(());
    }
    let mut by_author: HashMap<String, Vec<u64>> = HashMap::new();
    for target in targets {
        by_author.entry(target.author).or_default().push(target.sent_at);
    }
    for (author, timestamps) in by_author {
        let Ok(uuid) = Uuid::parse_str(&author) else { continue };
        if uuid == own {
            continue;
        }
        let receipt = ReceiptMessage { r#type: Some(receipt_message::Type::Read as i32), timestamp: timestamps };
        manager
            .send_message(ServiceId::Aci(Aci::from(uuid)), ContentBody::ReceiptMessage(receipt), now_ms())
            .await
            .map_err(SignalError::from_presage)?;
    }
    Ok(())
}

async fn avatar(state: &Shared, reference: &str) -> Result<Vec<u8>, SignalError> {
    let mut manager = manager_of(state)?;
    if let Some(aci) = reference.strip_prefix(AVATAR_PREFIX) {
        let uuid = Uuid::parse_str(aci).map_err(|_| SignalError::InvalidArgument("avatar".into()))?;
        let store = state.borrow().store.clone();
        let key = store
            .profile_key(&ServiceId::Aci(Aci::from(uuid)))
            .await
            .ok()
            .flatten()
            .ok_or_else(|| SignalError::NotFound("profile key".into()))?;
        return manager
            .retrieve_profile_avatar_by_uuid(uuid, key)
            .await
            .map_err(SignalError::from_presage)?
            .ok_or_else(|| SignalError::NotFound("avatar".into()));
    }
    if let Some(group) = reference.strip_prefix(GROUP_AVATAR_PREFIX).and_then(GroupId::parse_hex) {
        let key = master_key(state, &group).await.ok_or_else(|| SignalError::NotFound("group".into()))?;
        return manager
            .retrieve_group_avatar(group_context(&key, 0))
            .await
            .map_err(SignalError::from_presage)?
            .ok_or_else(|| SignalError::NotFound("avatar".into()));
    }
    Err(SignalError::InvalidArgument("avatar".into()))
}

async fn contacts(state: &Shared) -> Result<Vec<Person>, SignalError> {
    let store = state.borrow().store.clone();
    let contacts = store.contacts().await.map_err(|error| SignalError::Other(error.to_string()))?;
    let uuids: Vec<Uuid> = contacts.flatten().map(|contact| contact.uuid).filter(|uuid| !uuid.is_nil()).collect();
    let mut people = Vec::new();
    for uuid in uuids {
        let person = person(state, uuid, false).await;
        if person.name.is_some() || person.phone_number.is_some() {
            people.push(person);
        }
    }
    people.sort_by_key(|person| person.name.clone().unwrap_or_default().to_lowercase());
    Ok(people)
}

