//! One Signal account: presage's manager on its own thread.
//!
//! presage's futures are not `Send`, so each account runs a single-threaded Tokio runtime
//! with a local task set on a dedicated thread. Callers send it commands and block on the
//! answer; decrypted contents come back as [`Event`]s through a callback, in order.

use crate::ids::{
    AVATAR_PREFIX, GROUP_AVATAR_PREFIX, GroupId, MessageKey, group_id_of, group_of_remote_id, pointer_of_ref,
};
use crate::mapping::{Local, Update, updates_from_content};
use crate::mapping::RequestAnswer;
use crate::{
    AccountInfo, ConversationInfo, Event, EventHandler, GroupChange, GroupDetails, GroupMember, HistoryProgress,
    Outgoing, Person, SignalError, TurnRelay,
};
use futures::channel::oneshot as future_oneshot;
use futures::{StreamExt, future};
use messenfeur_model::AccountId;
use presage::Manager;
use presage::libsignal_service::configuration::SignalServers;
use presage::libsignal_service::content::ContentBody;
use presage::libsignal_service::prelude::{ProfileKey, Uuid};
use presage::libsignal_service::proto::{
    CallMessage, DataMessage, EditMessage, GroupContextV2, ReceiptMessage, SyncMessage, TypingMessage, data_message,
    receipt_message, sync_message, typing_message,
};
use presage::libsignal_service::protocol::{Aci, ServiceId};
use presage::libsignal_service::sender::AttachmentSpec;
use presage::manager::{Confirmation, GroupEdit, Registered, RegistrationOptions};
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
    Send { thread: String, outgoing: Outgoing, timestamp: u64, reply: Reply<Vec<String>> },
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
    Poll { thread: String, question: String, options: Vec<String>, multiple: bool, timestamp: u64, reply: Reply<()> },
    Vote { thread: String, target: MessageKey, options: Vec<u32>, vote_count: u32, reply: Reply<()> },
    EndPoll { thread: String, sent_at: u64, reply: Reply<()> },
    AnswerRequest { thread: String, answer: RequestAnswer, reply: Reply<()> },
    FindByPhone { number: String, reply: Reply<Option<Person>> },
    FindByUsername { username: String, reply: Reply<Option<Person>> },
    CreateGroup { title: String, members: Vec<String>, avatar: Option<Vec<u8>>, timer: u32, reply: Reply<String> },
    EditGroup { thread: String, change: GroupChange, reply: Reply<()> },
    Group { thread: String, reply: Reply<GroupDetails> },
    CallSend { peer: String, device: Option<u32>, message: CallMessage, reply: Reply<()> },
    CallIdentities { peer: String, reply: Reply<(Vec<u8>, Option<Vec<u8>>, u32)> },
    CallRelays(Reply<Vec<TurnRelay>>),
    CallEvent { peer: String, call_id: u64, at_ms: u64, video: bool, incoming: bool, answered: bool },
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
                    tracing::info!("opening the Signal store");
                    let store = match SqliteStore::open_with_passphrase(&url, Some(&passphrase), OnNewIdentity::Trust).await {
                        Ok(store) => {
                            tracing::info!("Signal store opened");
                            store
                        }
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

    /// Sends a message. Returns the references of its uploaded attachments, in order, by which
    /// they can be fetched again like received ones.
    pub fn send(&self, thread: String, outgoing: Outgoing, timestamp: u64) -> Result<Vec<String>, SignalError> {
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

    pub fn poll(&self, thread: String, question: String, options: Vec<String>, multiple: bool, timestamp: u64) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Poll { thread, question, options, multiple, timestamp, reply })
    }

    /// Votes on a poll; `vote_count` grows with each of the account's votes on it.
    pub fn vote(&self, thread: String, target: MessageKey, options: Vec<u32>, vote_count: u32) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Vote { thread, target, options, vote_count, reply })
    }

    /// Closes one of the account's polls.
    pub fn end_poll(&self, thread: String, sent_at: u64) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::EndPoll { thread, sent_at, reply })
    }

    /// Accepts, deletes or blocks a message request, and tells the account's other devices.
    pub fn answer_request(&self, thread: String, answer: RequestAnswer) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::AnswerRequest { thread, answer, reply })
    }

    /// Finds the Signal account of a phone number (E.164), through Signal's private contact
    /// discovery.
    pub fn find_by_phone(&self, number: String) -> Result<Option<Person>, SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::FindByPhone { number, reply })
    }

    /// Finds the Signal account of a username (`name.01`).
    pub fn find_by_username(&self, username: String) -> Result<Option<Person>, SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::FindByUsername { username, reply })
    }

    /// Creates a group; returns its conversation remote id.
    pub fn create_group(&self, title: String, members: Vec<String>, avatar: Option<Vec<u8>>, timer: u32) -> Result<String, SignalError> {
        self.ask(TRANSFER_TIMEOUT, |reply| Command::CreateGroup { title, members, avatar, timer, reply })
    }

    pub fn edit_group(&self, thread: String, change: GroupChange) -> Result<(), SignalError> {
        self.ask(TRANSFER_TIMEOUT, |reply| Command::EditGroup { thread, change, reply })
    }

    pub fn group(&self, thread: String) -> Result<GroupDetails, SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::Group { thread, reply })
    }

    /// Sends call signaling to a person, to one of their devices or all of them.
    pub fn call_send(&self, peer: String, device: Option<u32>, message: CallMessage) -> Result<(), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::CallSend { peer, device, message, reply })
    }

    /// The account's identity key and the person's, which calls are bound to, and this
    /// device's id.
    pub fn call_identities(&self, peer: String) -> Result<(Vec<u8>, Option<Vec<u8>>, u32), SignalError> {
        self.ask(COMMAND_TIMEOUT, |reply| Command::CallIdentities { peer, reply })
    }

    /// Relays for calls.
    pub fn call_relays(&self) -> Result<Vec<TurnRelay>, SignalError> {
        self.ask(COMMAND_TIMEOUT, Command::CallRelays)
    }

    /// Tells the account's other devices how a call ended, for their call history.
    pub fn call_event(&self, peer: String, call_id: u64, at_ms: u64, video: bool, incoming: bool, answered: bool) {
        self.tell(Command::CallEvent { peer, call_id, at_ms, video, incoming, answered });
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
    /// Whether the profiles of the described conversations were fetched in this session.
    profiles_checked: bool,
    /// Master keys by group identifier.
    groups: HashMap<GroupId, [u8; 32]>,
    /// Profiles fetched during this session (one attempt each).
    fetched_profiles: HashSet<Uuid>,
    /// The one-time key of a link that came with the message history, until it is fetched.
    history_key: Option<[u8; 32]>,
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
        profiles_checked: false,
        groups: HashMap::new(),
        fetched_profiles: HashSet::new(),
        history_key: None,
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
    // The name is a nicety: a profile that does not answer must not hold what waits for it.
    match tokio::time::timeout(Duration::from_secs(20), manager.retrieve_profile()).await {
        Ok(Ok(profile)) => {
            info.name = profile.name.map(|name| name.to_string()).filter(|name| !name.trim().is_empty());
        }
        Ok(Err(error)) => tracing::warn!(%error, "own profile not read"),
        Err(_) => tracing::warn!("own profile did not answer in time"),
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
            describe(state, known.clone(), false);
            start_receiving(state);
            sync_contacts_if_missing(state, known);
            let history_key = state.borrow_mut().history_key.take();
            if let Some(key) = history_key {
                fetch_history(state, key);
            }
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
        Command::Poll { thread, question, options, multiple, timestamp, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let message = DataMessage {
                    poll_create: Some(data_message::PollCreate { question: Some(question), allow_multiple: Some(multiple), options }),
                    required_protocol_version: Some(data_message::ProtocolVersion::Polls as u32),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, timestamp).await
            });
        }
        Command::Vote { thread, target, options, vote_count, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let author = Uuid::parse_str(&target.author).map_err(|_| SignalError::InvalidArgument("poll".into()))?;
                let message = DataMessage {
                    poll_vote: Some(data_message::PollVote {
                        target_author_aci_binary: Some(author.as_bytes().to_vec()),
                        target_sent_timestamp: Some(target.sent_at),
                        option_indexes: options,
                        vote_count: Some(vote_count),
                    }),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, now_ms()).await
            });
        }
        Command::EndPoll { thread, sent_at, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let message = DataMessage {
                    poll_terminate: Some(data_message::PollTerminate { target_sent_timestamp: Some(sent_at) }),
                    ..Default::default()
                };
                send_data(&shared, &thread, message, now_ms()).await
            });
        }
        Command::AnswerRequest { thread, answer, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move { answer_request(&shared, &thread, answer).await });
        }
        Command::FindByPhone { number, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let mut manager = manager_of(&shared)?;
                let number = presage::libsignal_service::prelude::phonenumber::parse(None, &number)
                    .map_err(|_| SignalError::InvalidArgument("phone number".into()))?;
                let found = manager.discover_contacts_by_phone_number([number.clone()]).await.map_err(SignalError::from_presage)?;
                let Some(ServiceId::Aci(aci)) = found.into_iter().find_map(|(_, id)| id) else { return Ok(None) };
                let mut person = person(&shared, Uuid::from(aci), true).await;
                person.phone_number.get_or_insert_with(|| {
                    number.format().mode(presage::libsignal_service::prelude::phonenumber::Mode::E164).to_string()
                });
                Ok(Some(person))
            });
        }
        Command::FindByUsername { username, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let mut manager = manager_of(&shared)?;
                let name = username.trim().trim_start_matches('@').to_owned();
                let found = manager.lookup_username(&name).await.map_err(|error| match error {
                    presage::Error::InvalidUsername(_) => SignalError::InvalidArgument("username".into()),
                    other => SignalError::from_presage(other),
                })?;
                Ok(match found {
                    Some(aci) => Some(person(&shared, Uuid::from(aci), true).await),
                    None => None,
                })
            });
        }
        Command::CreateGroup { title, members, avatar, timer, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let mut manager = manager_of(&shared)?;
                let members: Vec<Aci> =
                    members.iter().filter_map(|member| Uuid::parse_str(member).ok()).map(Aci::from).collect();
                let key = manager.create_group(title.trim(), &members, avatar, timer).await.map_err(SignalError::from_presage)?;
                let group = group_id_of(&key).ok_or_else(|| SignalError::Other("group key".into()))?;
                shared.borrow_mut().groups.insert(group, key);
                let remote_id = crate::ids::thread_remote_id(Some(&group), "");
                let infos = describe_now(&shared, std::slice::from_ref(&remote_id), true).await;
                emit(&shared, Event::Conversations(infos));
                Ok(remote_id)
            });
        }
        Command::EditGroup { thread, change, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let group = group_of_remote_id(&thread).ok_or_else(|| SignalError::InvalidArgument("group".into()))?;
                let key = master_key(&shared, &group).await.ok_or_else(|| SignalError::NotFound("group".into()))?;
                let aci = |text: &str| Uuid::parse_str(text).map(Aci::from).map_err(|_| SignalError::InvalidArgument("member".into()));
                let edit = match change {
                    GroupChange::Title(title) => GroupEdit::Title(title),
                    GroupChange::Description(text) => GroupEdit::Description(text),
                    GroupChange::Avatar(bytes) => GroupEdit::Avatar(bytes),
                    GroupChange::Add(members) => GroupEdit::AddMembers(members.iter().map(|member| aci(member)).collect::<Result<_, _>>()?),
                    GroupChange::Remove(member) => GroupEdit::RemoveMember(aci(&member)?),
                    GroupChange::Admin(member, admin) => GroupEdit::SetAdmin(aci(&member)?, admin),
                    GroupChange::Timer(seconds) => GroupEdit::Timer(seconds),
                    GroupChange::Leave => GroupEdit::Leave,
                    GroupChange::AcceptInvitation => GroupEdit::AcceptInvitation,
                    GroupChange::DeclineInvitation => GroupEdit::DeclineInvitation,
                };
                let mut manager = manager_of(&shared)?;
                manager.edit_group(key, edit).await.map_err(SignalError::from_presage)?;
                let infos = describe_now(&shared, std::slice::from_ref(&thread), true).await;
                if !infos.is_empty() {
                    emit(&shared, Event::Conversations(infos));
                }
                Ok(())
            });
        }
        Command::Group { thread, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move { group_details(&shared, &thread).await });
        }
        Command::CallSend { peer, device, mut message, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let uuid = Uuid::parse_str(&peer).map_err(|_| SignalError::InvalidArgument("person".into()))?;
                message.destination_device_id = device;
                let mut manager = manager_of(&shared)?;
                manager
                    .send_message(ServiceId::Aci(Aci::from(uuid)), ContentBody::CallMessage(message), now_ms())
                    .await
                    .map(|_| ())
                    .map_err(SignalError::from_presage)
            });
        }
        Command::CallIdentities { peer, reply } => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let uuid = Uuid::parse_str(&peer).map_err(|_| SignalError::InvalidArgument("person".into()))?;
                let manager = manager_of(&shared)?;
                let own = manager.own_identity_key().await.map_err(SignalError::from_presage)?;
                let theirs = manager.peer_identity_key(Aci::from(uuid)).await.map_err(SignalError::from_presage)?;
                Ok((own, theirs, u32::from(manager.device_id())))
            });
        }
        Command::CallRelays(reply) => {
            let shared = Rc::clone(state);
            spawn_reply(reply, async move {
                let manager = manager_of(&shared)?;
                let relays = manager.calling_relays().await.map_err(SignalError::from_presage)?;
                Ok(relays
                    .into_iter()
                    .map(|relay| {
                        let mut urls = relay.urls_with_ips;
                        urls.extend(relay.urls);
                        TurnRelay { urls, username: relay.username, password: relay.password }
                    })
                    .collect())
            });
        }
        Command::CallEvent { peer, call_id, at_ms, video, incoming, answered } => {
            let shared = Rc::clone(state);
            tokio::task::spawn_local(async move {
                let (Ok(uuid), Ok(mut manager)) = (Uuid::parse_str(&peer), manager_of(&shared)) else { return };
                use sync_message::call_event::{Direction, Event as CallEvent, Type};
                let event = sync_message::CallEvent {
                    conversation_id: Some(uuid.as_bytes().to_vec()),
                    call_id: Some(call_id),
                    timestamp: Some(at_ms),
                    r#type: Some(if video { Type::VideoCall } else { Type::AudioCall } as i32),
                    direction: Some(if incoming { Direction::Incoming } else { Direction::Outgoing } as i32),
                    event: Some(if answered { CallEvent::Accepted } else { CallEvent::NotAccepted } as i32),
                };
                if let Err(error) = manager.send_call_event(event).await {
                    report(&shared, format!("call history not synced: {error}"));
                }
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
                    Ok(mut link) => {
                        // Tells the phone this device can receive the message history, as
                        // Signal Desktop does; the person chooses on the phone.
                        link.query_pairs_mut().append_pair("capabilities", "backup5");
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
                tracing::info!("linked; reading the account's profile");
                let info = account_with_name(&mut manager).await;
                tracing::info!("link complete");
                let history_key = manager.registration_data().ephemeral_backup_key();
                let mut state = shared.borrow_mut();
                state.history_key = history_key;
                state.manager = Some(manager);
                Ok(info)
            }
            Err(error) => {
                tracing::warn!(%error, "link ended");
                Err(SignalError::from_presage(error))
            }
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

/// Waits for the phone to upload the message history (up to an hour), then imports it.
fn fetch_history(state: &Shared, key: [u8; 32]) {
    let shared = Rc::clone(state);
    tokio::task::spawn_local(async move {
        emit(&shared, Event::History(HistoryProgress::Waiting));
        let Ok(manager) = manager_of(&shared) else { return };
        let deadline = std::time::Instant::now() + Duration::from_secs(60 * 60);
        let (cdn, archive_key) = loop {
            match manager.transfer_archive(300).await {
                Ok(presage::manager::TransferArchive::Ready { cdn, key }) => break (cdn, key),
                Ok(presage::manager::TransferArchive::Relink | presage::manager::TransferArchive::NoUpload) => {
                    emit(&shared, Event::History(HistoryProgress::Skipped));
                    return;
                }
                Ok(presage::manager::TransferArchive::Waiting) if std::time::Instant::now() < deadline => {}
                Ok(presage::manager::TransferArchive::Waiting) => {
                    emit(&shared, Event::History(HistoryProgress::Skipped));
                    return;
                }
                Err(error) => {
                    if std::time::Instant::now() >= deadline {
                        emit(&shared, Event::History(HistoryProgress::Failed(error.to_string())));
                        return;
                    }
                    tokio::time::sleep(Duration::from_secs(10)).await;
                }
            }
        };
        emit(&shared, Event::History(HistoryProgress::Downloading));
        let bytes = match manager.download_transfer_archive(cdn, &archive_key).await {
            Ok(bytes) => bytes,
            Err(error) => {
                emit(&shared, Event::History(HistoryProgress::Failed(error.to_string())));
                return;
            }
        };
        let Some(account) = shared.borrow().account.clone() else { return };
        let local = Local { account, aci: account_info(&manager).aci };
        match crate::history::read_archive(&bytes, key, &local).await {
            Ok(history) => {
                let messages = history.messages;
                // Conversations first so messages land in described conversations; in batches.
                let mut updates = history.updates;
                emit(&shared, Event::History(HistoryProgress::Imported { conversations: history.conversations, updates: Vec::new() }));
                while !updates.is_empty() {
                    let rest = updates.split_off(updates.len().min(500));
                    emit(&shared, Event::History(HistoryProgress::Imported { conversations: Vec::new(), updates }));
                    updates = rest;
                }
                emit(&shared, Event::History(HistoryProgress::Done { messages }));
            }
            Err(error) => emit(&shared, Event::History(HistoryProgress::Failed(error.to_string()))),
        }
    });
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

/// A linked device learns its contacts (names, profile keys, hence pictures) from the storage
/// service, right after linking. When the store has none, that sync did not complete: it runs
/// now, and the stored conversations are described again.
fn sync_contacts_if_missing(state: &Shared, threads: Vec<String>) {
    let shared = Rc::clone(state);
    tokio::task::spawn_local(async move {
        let store = shared.borrow().store.clone();
        let known = store.contacts().await.map(|contacts| contacts.count()).unwrap_or_default();
        if known > 0 {
            return;
        }
        let Some(manager) = shared.borrow().manager.clone() else { return };
        tracing::info!("no contacts stored; syncing from the storage service");
        match tokio::time::timeout(Duration::from_secs(120), Box::pin(manager.sync_from_storage_service())).await {
            Ok(Ok(())) => {}
            Ok(Err(error)) => {
                tracing::warn!(%error, "storage service sync failed");
                return;
            }
            Err(_) => {
                tracing::warn!("storage service sync did not finish in time");
                return;
            }
        }
        let contacts = store.contacts().await.map(|contacts| contacts.count()).unwrap_or_default();
        tracing::info!(contacts, "synced from the storage service");
        let infos = describe_now(&shared, &threads, true).await;
        if !infos.is_empty() {
            emit(&shared, Event::Conversations(infos));
        }
    });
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
                                // Profiles not stored yet (names, pictures) are fetched once the
                                // stream is up: a profile request on a websocket the stream then
                                // replaces would never be answered.
                                if !shared.borrow().profiles_checked {
                                    shared.borrow_mut().profiles_checked = true;
                                    let threads: Vec<String> = shared.borrow().described.iter().cloned().collect();
                                    describe(&shared, threads, true);
                                }
                            }
                            Received::Content(content) => {
                                // presage has just synced from the storage service: contacts
                                // (names, profile keys) may be new, so the conversations are
                                // described again.
                                if crate::mapping::is_storage_sync(&content, &local) {
                                    let threads: Vec<String> = shared.borrow().described.iter().cloned().collect();
                                    describe(&shared, threads, true);
                                }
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
    let own = state.borrow().manager.as_ref().map(|manager| Uuid::from(manager.registration_data().service_ids.aci));
    // A contact, or the account itself, is known; anyone else starts with a message request.
    let known = Some(uuid) == own || store.contact_by_id(&ServiceId::Aci(Aci::from(uuid))).await.ok().flatten().is_some();
    Some(ConversationInfo {
        remote_id: thread.to_owned(),
        group: false,
        title: None,
        participants: vec![person],
        expire_secs: expire,
        known,
    })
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
        // An invitation the account has not answered is a request.
        known: own.is_none_or(|own| !stored.pending_members.iter().any(|pending| pending.uuid == own)),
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
        // The manager is cloned out first: a `state.borrow()` in the condition would live through
        // the block, and the `borrow_mut` below would panic and end the description silently.
        let manager = state.borrow().manager.clone();
        if let (Some(key), Some(mut manager)) = (profile_key, manager) {
            if state.borrow_mut().fetched_profiles.insert(uuid) {
                profile = match tokio::time::timeout(Duration::from_secs(20), manager.retrieve_profile_by_uuid(uuid, key)).await {
                    Ok(result) => result.ok(),
                    Err(_) => {
                        tracing::warn!("a profile did not answer in time");
                        // Tried again in a later session.
                        state.borrow_mut().fetched_profiles.remove(&uuid);
                        None
                    }
                };
            }
        }
    }
    let contact_name = contact.as_ref().map(|contact| contact.name.trim().to_owned()).filter(|name| !name.is_empty());
    let profile_name = profile.as_ref().and_then(|profile| profile.name.as_ref()).map(|name| name.to_string().trim().to_owned()).filter(|name| !name.is_empty());
    // What is known of the person, without names or numbers.
    tracing::info!(
        contact = contact.is_some(),
        contact_name = contact_name.is_some(),
        profile_key = profile_key.is_some(),
        profile = profile.is_some(),
        profile_name = profile_name.is_some(),
        fetch,
        "describing a person"
    );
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

async fn send(state: &Shared, thread: &str, outgoing: Outgoing, timestamp: u64) -> Result<Vec<String>, SignalError> {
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
    let references = attachments.iter().map(crate::ids::attachment_ref).collect();
    let message = DataMessage {
        body: outgoing.text.filter(|text| !text.is_empty()),
        attachments,
        quote,
        is_view_once: Some(outgoing.view_once).filter(|once| *once),
        ..Default::default()
    };
    send_data(state, thread, message, timestamp).await?;
    Ok(references)
}

async fn answer_request(state: &Shared, thread: &str, answer: RequestAnswer) -> Result<(), SignalError> {
    let target = resolve(state, thread).await?;
    let mut manager = manager_of(state)?;
    let own = ServiceId::Aci(manager.registration_data().service_ids.aci());
    use sync_message::message_request_response::Type;
    let kind = match answer {
        RequestAnswer::Accept => Type::Accept,
        RequestAnswer::Delete => Type::Delete,
        RequestAnswer::Block => Type::Block,
        RequestAnswer::BlockAndDelete => Type::BlockAndDelete,
    };
    let response = match &target {
        Target::Contact(service_id) => sync_message::MessageRequestResponse {
            thread_aci: Some(service_id.service_id_string()),
            thread_aci_binary: Uuid::parse_str(thread).ok().map(|uuid| uuid.as_bytes().to_vec()),
            r#type: Some(kind as i32),
            ..Default::default()
        },
        Target::Group(key, _) => sync_message::MessageRequestResponse {
            group_id: group_id_of(key).map(|id| id.0.to_vec()),
            r#type: Some(kind as i32),
            ..Default::default()
        },
    };
    let sync = SyncMessage {
        content: Some(sync_message::Content::MessageRequestResponse(response)),
        ..SyncMessage::with_padding(&mut rand::rng())
    };
    manager.send_message(own, ContentBody::SynchronizeMessage(sync), now_ms()).await.map_err(SignalError::from_presage)?;
    match (answer, &target) {
        // Accepting shares the account's profile, so its name and picture show on their side.
        (RequestAnswer::Accept, Target::Contact(service_id)) => {
            let message = DataMessage {
                flags: Some(data_message::Flags::ProfileKeyUpdate as u32),
                ..Default::default()
            };
            manager.send_message(*service_id, ContentBody::DataMessage(message), now_ms()).await.map_err(SignalError::from_presage)?;
        }
        (RequestAnswer::Accept, Target::Group(key, _)) => {
            let edit = GroupEdit::AcceptInvitation;
            if let Err(error) = manager.edit_group(*key, edit).await {
                report(state, format!("group invitation not accepted on the server: {error}"));
            }
        }
        (RequestAnswer::Delete | RequestAnswer::BlockAndDelete, Target::Group(key, _)) => {
            let _ = manager.edit_group(*key, GroupEdit::DeclineInvitation).await;
        }
        _ => {}
    }
    if matches!(answer, RequestAnswer::Block | RequestAnswer::BlockAndDelete) {
        let presage_thread = match target {
            Target::Contact(service_id) => presage::store::Thread::Contact(service_id),
            Target::Group(key, _) => presage::store::Thread::Group(key),
        };
        let mut store = state.borrow().store.clone();
        store.set_blocked(&presage_thread, true).await.map_err(|error| SignalError::Other(error.to_string()))?;
    }
    Ok(())
}

async fn group_details(state: &Shared, thread: &str) -> Result<GroupDetails, SignalError> {
    let group = group_of_remote_id(thread).ok_or_else(|| SignalError::InvalidArgument("group".into()))?;
    let key = master_key(state, &group).await.ok_or_else(|| SignalError::NotFound("group".into()))?;
    let store = state.borrow().store.clone();
    let stored = store.group(key).await.map_err(|error| SignalError::Other(error.to_string()))?.ok_or_else(|| SignalError::NotFound("group".into()))?;
    let own = manager_of(state)?.registration_data().service_ids.aci();
    let own_uuid = Uuid::from(own);
    use presage::libsignal_service::groups_v2::{AccessRequired, Role};
    let own_admin = stored.members.iter().any(|member| member.aci == own && member.role == Role::Administrator);
    let member = stored.is_member(&own);
    let allowed = |required: AccessRequired| match required {
        AccessRequired::Any | AccessRequired::Member => member,
        AccessRequired::Administrator => own_admin,
        _ => false,
    };
    let access = stored.access_control.as_ref();
    let mut members = Vec::new();
    for member in &stored.members {
        members.push(GroupMember {
            person: person(state, Uuid::from(member.aci), stored.members.len() <= 12).await,
            admin: member.role == Role::Administrator,
            pending: false,
        });
    }
    for pending in &stored.pending_members {
        members.push(GroupMember { person: person(state, pending.uuid, false).await, admin: false, pending: true });
    }
    Ok(GroupDetails {
        title: stored.title.clone(),
        description: stored.description.clone().filter(|text| !text.trim().is_empty()),
        members,
        own_admin,
        invited: stored.pending_members.iter().any(|pending| pending.uuid == own_uuid),
        can_edit: access.is_none_or(|access| allowed(access.attributes)),
        can_add: access.is_none_or(|access| allowed(access.members)),
    })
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

