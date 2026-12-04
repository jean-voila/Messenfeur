//! One TDLib instance per account, and the single thread that reads every instance's
//! responses and updates.

use crate::tdjson::{TdJson, library};
use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::mpsc::{self, Receiver, Sender, SyncSender};
use std::sync::{Mutex, OnceLock};
use std::time::Duration;

#[derive(Debug, Clone, thiserror::Error)]
pub enum TelegramError {
    #[error("Telegram is not available on this device")]
    Unavailable,
    /// TDLib's error, with its code (400 bad request, 401 unauthorized, 429 flood wait…).
    #[error("{message}")]
    Service { code: i64, message: String },
    #[error("Telegram did not answer in time")]
    Timeout,
}

impl TelegramError {
    pub(crate) fn from_error(value: &Value) -> TelegramError {
        TelegramError::Service {
            code: value["code"].as_i64().unwrap_or_default(),
            message: value["message"].as_str().unwrap_or("Telegram error").to_owned(),
        }
    }
}

/// What reaches the account's worker, in TDLib's order.
#[derive(Debug, Clone)]
pub enum Event {
    Update(Value),
    /// The answer to a request sent with [`TelegramClient::post`], tagged by the caller.
    Response { tag: String, value: Value },
}

/// Every client's events, with the client's id.
pub type Updates = Receiver<(i32, Event)>;

struct Router {
    waiting: Mutex<HashMap<u64, SyncSender<Value>>>,
    events: Sender<(i32, Event)>,
}

static ROUTER: OnceLock<Router> = OnceLock::new();
static RECEIVER: Mutex<Option<Updates>> = Mutex::new(None);
static NEXT: AtomicU64 = AtomicU64::new(1);

fn lock<T>(mutex: &Mutex<T>) -> std::sync::MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

fn router() -> &'static Router {
    ROUTER.get_or_init(|| {
        let (events, receiver) = mpsc::channel();
        *lock(&RECEIVER) = Some(receiver);
        if let Some(td) = library() {
            std::thread::Builder::new()
                .name("telegram-receive".into())
                .spawn(move || receive_loop(td))
                .expect("cannot start Telegram's receive thread");
        }
        Router { waiting: Mutex::new(HashMap::new()), events }
    })
}

/// The events of every client. Only the first call gets them: the core's worker.
pub fn take_updates() -> Option<Updates> {
    router();
    lock(&RECEIVER).take()
}

fn receive_loop(td: &'static TdJson) {
    loop {
        let Some(text) = td.receive(10.0) else { continue };
        let Ok(mut value) = serde_json::from_str::<Value>(&text) else { continue };
        let client = value["@client_id"].as_i64().unwrap_or_default() as i32;
        let router = router();
        match value.get("@extra").cloned() {
            Some(Value::Number(number)) => {
                if let Some(waiting) = number.as_u64().and_then(|id| lock(&router.waiting).remove(&id)) {
                    let _ = waiting.send(value);
                }
            }
            Some(Value::String(tag)) => {
                if let Some(object) = value.as_object_mut() {
                    object.remove("@extra");
                }
                let _ = router.events.send((client, Event::Response { tag, value }));
            }
            _ => {
                let _ = router.events.send((client, Event::Update(value)));
            }
        }
    }
}

/// Where an account's sign-in stands, from TDLib's `authorizationState`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AuthState {
    /// TDLib waits for its parameters: the client sets them itself.
    WaitParameters,
    WaitPhoneNumber,
    /// A code was sent, to the Telegram apps of the account or by SMS.
    WaitCode { in_app: bool, length: u32 },
    /// The account has a cloud password (two-step verification).
    WaitPassword { hint: String },
    /// A step Messenfeur does not show: registration, an email address to set up.
    Unsupported { step: String },
    Ready,
    LoggingOut,
    Closed,
}

impl AuthState {
    pub fn from_json(state: &Value) -> AuthState {
        match state["@type"].as_str().unwrap_or_default() {
            "authorizationStateWaitTdlibParameters" => AuthState::WaitParameters,
            "authorizationStateWaitPhoneNumber" => AuthState::WaitPhoneNumber,
            "authorizationStateWaitCode" => {
                let info = &state["code_info"];
                let kind = info["type"]["@type"].as_str().unwrap_or_default();
                AuthState::WaitCode {
                    in_app: kind == "authenticationCodeTypeTelegramMessage",
                    length: info["type"]["length"].as_u64().unwrap_or_default() as u32,
                }
            }
            "authorizationStateWaitPassword" => {
                AuthState::WaitPassword { hint: state["password_hint"].as_str().unwrap_or_default().to_owned() }
            }
            "authorizationStateReady" => AuthState::Ready,
            "authorizationStateLoggingOut" => AuthState::LoggingOut,
            "authorizationStateClosing" | "authorizationStateClosed" => AuthState::Closed,
            other => AuthState::Unsupported { step: other.trim_start_matches("authorizationState").to_owned() },
        }
    }
}

/// What TDLib needs to open an account's database.
#[derive(Clone)]
pub struct Parameters {
    pub database_directory: String,
    /// Key of TDLib's encrypted database, kept in the account's secret.
    pub database_key: Vec<u8>,
    pub api_id: i32,
    pub api_hash: String,
    pub language: String,
    pub device_model: String,
    pub application_version: String,
}

/// One TDLib instance: one account, or a sign-in in progress.
pub struct TelegramClient {
    id: i32,
    td: Option<&'static TdJson>,
}

const CALL_TIMEOUT: Duration = Duration::from_secs(30);

impl TelegramClient {
    /// Creates a TDLib instance. Its updates arrive through [`take_updates`], with
    /// [`Self::id`], once [`Self::start`] is called: register the id first.
    pub fn new() -> Result<TelegramClient, TelegramError> {
        let td = library().ok_or(TelegramError::Unavailable)?;
        router();
        Ok(TelegramClient { id: td.create_client(), td: Some(td) })
    }

    /// A client without a TDLib instance, whose requests all fail: for tests that feed
    /// updates to the core directly.
    pub fn detached() -> TelegramClient {
        TelegramClient { id: -1, td: None }
    }

    fn send_raw(&self, query: &Value) -> bool {
        match self.td {
            Some(td) => {
                td.send(self.id, &query.to_string());
                true
            }
            None => false,
        }
    }

    /// An instance starts on its first request.
    pub fn start(&self) {
        self.post(json!({ "@type": "getOption", "name": "version" }), "start");
    }

    pub fn id(&self) -> i32 {
        self.id
    }

    /// Sends a request and waits for its answer. Never call it from the thread that reads
    /// [`take_updates`] for a request whose answer that thread must see first.
    pub fn call(&self, query: Value) -> Result<Value, TelegramError> {
        self.call_within(query, CALL_TIMEOUT)
    }

    pub fn call_within(&self, mut query: Value, timeout: Duration) -> Result<Value, TelegramError> {
        let id = NEXT.fetch_add(1, Ordering::Relaxed);
        let (sender, receiver) = mpsc::sync_channel(1);
        lock(&router().waiting).insert(id, sender);
        query["@extra"] = json!(id);
        if !self.send_raw(&query) {
            lock(&router().waiting).remove(&id);
            return Err(TelegramError::Unavailable);
        }
        match receiver.recv_timeout(timeout) {
            Ok(value) if value["@type"] == "error" => Err(TelegramError::from_error(&value)),
            Ok(value) => Ok(value),
            Err(_) => {
                lock(&router().waiting).remove(&id);
                Err(TelegramError::Timeout)
            }
        }
    }

    /// Sends a request whose answer comes back as [`Event::Response`], in order with the
    /// updates: an outgoing message's temporary id arrives before its "sent" update.
    pub fn post(&self, mut query: Value, tag: &str) {
        query["@extra"] = json!(tag);
        self.send_raw(&query);
    }

    pub fn set_parameters(&self, parameters: &Parameters) -> Result<(), TelegramError> {
        use base64::Engine;
        let files = format!("{}/files", parameters.database_directory);
        self.call(json!({
            "@type": "setTdlibParameters",
            "use_test_dc": false,
            "database_directory": parameters.database_directory,
            "files_directory": files,
            "database_encryption_key": base64::engine::general_purpose::STANDARD.encode(&parameters.database_key),
            "use_file_database": true,
            "use_chat_info_database": true,
            "use_message_database": true,
            "use_secret_chats": false,
            "api_id": parameters.api_id,
            "api_hash": parameters.api_hash,
            "system_language_code": parameters.language,
            "device_model": parameters.device_model,
            "system_version": "",
            "application_version": parameters.application_version,
        }))
        .map(|_| ())
    }

    pub fn auth_state(&self) -> Result<AuthState, TelegramError> {
        self.call(json!({ "@type": "getAuthorizationState" })).map(|state| AuthState::from_json(&state))
    }

    pub fn set_phone_number(&self, phone: &str) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "setAuthenticationPhoneNumber", "phone_number": phone })).map(|_| ())
    }

    pub fn check_code(&self, code: &str) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "checkAuthenticationCode", "code": code })).map(|_| ())
    }

    pub fn check_password(&self, password: &str) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "checkAuthenticationPassword", "password": password })).map(|_| ())
    }

    pub fn resend_code(&self) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "resendAuthenticationCode" })).map(|_| ())
    }

    /// Ends the session on Telegram's side; TDLib then deletes its database.
    pub fn log_out(&self) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "logOut" })).map(|_| ())
    }

    /// Closes the instance and keeps its database.
    pub fn close(&self) {
        self.post(json!({ "@type": "close" }), "close");
    }

    /// Closes the instance and deletes its database and files, without signing out.
    pub fn destroy(&self) {
        self.post(json!({ "@type": "destroy" }), "destroy");
    }

    pub fn me(&self) -> Result<Value, TelegramError> {
        self.call(json!({ "@type": "getMe" }))
    }

    /// Asks TDLib for more chats of a list; they arrive as updates. Returns `false` once the
    /// list is complete.
    pub fn load_chats(&self, archive: bool, limit: u32) -> Result<bool, TelegramError> {
        let list = if archive { "chatListArchive" } else { "chatListMain" };
        match self.call(json!({ "@type": "loadChats", "chat_list": { "@type": list }, "limit": limit })) {
            Ok(_) => Ok(true),
            Err(TelegramError::Service { code: 404, .. }) => Ok(false),
            Err(error) => Err(error),
        }
    }

    pub fn chat(&self, chat_id: i64) -> Result<Value, TelegramError> {
        self.call(json!({ "@type": "getChat", "chat_id": chat_id }))
    }

    pub fn user(&self, user_id: i64) -> Result<Value, TelegramError> {
        self.call(json!({ "@type": "getUser", "user_id": user_id }))
    }

    /// Up to `limit` messages older than `from_message_id` (0: the newest), newest first.
    pub fn history(&self, chat_id: i64, from_message_id: i64, limit: u32) -> Result<Vec<Value>, TelegramError> {
        let page = self.call(json!({
            "@type": "getChatHistory",
            "chat_id": chat_id,
            "from_message_id": from_message_id,
            "offset": 0,
            "limit": limit,
            "only_local": false,
        }))?;
        Ok(page["messages"].as_array().cloned().unwrap_or_default().into_iter().filter(|m| !m.is_null()).collect())
    }

    pub fn open_chat(&self, chat_id: i64, open: bool) {
        let kind = if open { "openChat" } else { "closeChat" };
        self.post(json!({ "@type": kind, "chat_id": chat_id }), "chat");
    }

    pub fn view_messages(&self, chat_id: i64, message_ids: &[i64]) {
        self.post(
            json!({ "@type": "viewMessages", "chat_id": chat_id, "message_ids": message_ids, "force_read": true }),
            "view",
        );
    }

    /// Sends a message; its temporary form comes back tagged `tag`.
    pub fn send_message(&self, chat_id: i64, reply_to: Option<i64>, content: Value, tag: &str) {
        let mut query = json!({ "@type": "sendMessage", "chat_id": chat_id, "input_message_content": content });
        if let Some(message_id) = reply_to {
            query["reply_to"] = json!({ "@type": "inputMessageReplyToMessage", "message_id": message_id });
        }
        self.post(query, tag);
    }

    pub fn edit_text(&self, chat_id: i64, message_id: i64, text: &str) -> Result<(), TelegramError> {
        self.call(json!({
            "@type": "editMessageText",
            "chat_id": chat_id,
            "message_id": message_id,
            "input_message_content": text_content(text),
        }))
        .map(|_| ())
    }

    pub fn delete(&self, chat_id: i64, message_ids: &[i64], for_everyone: bool) -> Result<(), TelegramError> {
        self.call(json!({ "@type": "deleteMessages", "chat_id": chat_id, "message_ids": message_ids, "revoke": for_everyone }))
            .map(|_| ())
    }

    pub fn react(&self, chat_id: i64, message_id: i64, emoji: &str, remove: bool) -> Result<(), TelegramError> {
        let reaction = json!({ "@type": "reactionTypeEmoji", "emoji": emoji });
        let query = if remove {
            json!({ "@type": "removeMessageReaction", "chat_id": chat_id, "message_id": message_id, "reaction_type": reaction })
        } else {
            json!({
                "@type": "addMessageReaction",
                "chat_id": chat_id,
                "message_id": message_id,
                "reaction_type": reaction,
                "is_big": false,
                "update_recent_reactions": true,
            })
        };
        self.call(query).map(|_| ())
    }

    pub fn typing(&self, chat_id: i64, typing: bool) {
        let action = if typing { "chatActionTyping" } else { "chatActionCancel" };
        self.post(json!({ "@type": "sendChatAction", "chat_id": chat_id, "action": { "@type": action } }), "typing");
    }

    pub fn set_muted(&self, chat_id: i64, muted: bool) -> Result<(), TelegramError> {
        self.call(json!({
            "@type": "setChatNotificationSettings",
            "chat_id": chat_id,
            "notification_settings": {
                "@type": "chatNotificationSettings",
                "use_default_mute_for": !muted,
                "mute_for": if muted { i32::MAX } else { 0 },
                "use_default_sound": true,
                "use_default_show_preview": true,
                "use_default_mute_stories": true,
                "use_default_disable_pinned_message_notifications": true,
                "use_default_disable_mention_notifications": true,
            },
        }))
        .map(|_| ())
    }

    /// Downloads a file and returns its bytes; the copy TDLib wrote is deleted at once, so
    /// nothing stays on disk unencrypted. Blocks on the network.
    pub fn file_bytes(&self, file_id: i64) -> Result<Vec<u8>, TelegramError> {
        let file = self.call_within(
            json!({ "@type": "downloadFile", "file_id": file_id, "priority": 16, "offset": 0, "limit": 0, "synchronous": true }),
            Duration::from_secs(120),
        )?;
        let path = file["local"]["path"].as_str().unwrap_or_default().to_owned();
        let bytes = std::fs::read(&path).map_err(|error| TelegramError::Service { code: 0, message: error.to_string() });
        self.post(json!({ "@type": "deleteFile", "file_id": file_id }), "delete-file");
        bytes
    }

    /// The account's contacts, as private chats (created locally, without telling anyone).
    pub fn contacts(&self, limit: usize) -> Result<Vec<i64>, TelegramError> {
        let contacts = self.call(json!({ "@type": "getContacts" }))?;
        let mut found = Vec::new();
        for user in contacts["user_ids"].as_array().into_iter().flatten().filter_map(Value::as_i64).take(limit) {
            if let Ok(chat) = self.call(json!({ "@type": "createPrivateChat", "user_id": user, "force": false })) {
                if let Some(id) = chat["id"].as_i64() {
                    found.push(id);
                }
            }
        }
        Ok(found)
    }

    /// Creates a basic group with these people. Returns the new chat's id.
    pub fn create_group(&self, title: &str, user_ids: &[i64]) -> Result<i64, TelegramError> {
        let created = self.call(json!({
            "@type": "createNewBasicGroupChat",
            "user_ids": user_ids,
            "title": title,
            "message_auto_delete_time": 0,
        }))?;
        // TDLib answers with `createdBasicGroupChat` (newer) or the `chat` itself (older).
        created["chat_id"]
            .as_i64()
            .or_else(|| created["id"].as_i64())
            .ok_or_else(|| TelegramError::Service { code: 0, message: "Telegram did not return the new group".into() })
    }

    /// Finds a person by username, phone number of a contact, or name among the chats.
    pub fn search(&self, query: &str) -> Result<Vec<i64>, TelegramError> {
        let mut found = Vec::new();
        let username = query.trim().trim_start_matches('@');
        if !username.is_empty() && !username.contains(' ') {
            if let Ok(chat) = self.call(json!({ "@type": "searchPublicChat", "username": username })) {
                if let Some(id) = chat["id"].as_i64() {
                    found.push(id);
                }
            }
        }
        if let Ok(chats) = self.call(json!({ "@type": "searchChatsOnServer", "query": query, "limit": 20 })) {
            found.extend(chats["chat_ids"].as_array().into_iter().flatten().filter_map(Value::as_i64));
        }
        if let Ok(chats) = self.call(json!({ "@type": "searchContacts", "query": query, "limit": 20 })) {
            for user in chats["user_ids"].as_array().into_iter().flatten().filter_map(Value::as_i64) {
                if let Ok(chat) = self.call(json!({ "@type": "createPrivateChat", "user_id": user, "force": false })) {
                    if let Some(id) = chat["id"].as_i64() {
                        found.push(id);
                    }
                }
            }
        }
        found.dedup();
        Ok(found)
    }
}

pub fn text_content(text: &str) -> Value {
    json!({
        "@type": "inputMessageText",
        "text": { "@type": "formattedText", "text": text, "entities": [] },
        "clear_draft": true,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_sign_in_states() {
        let code = json!({
            "@type": "authorizationStateWaitCode",
            "code_info": { "phone_number": "+330000000", "type": { "@type": "authenticationCodeTypeTelegramMessage", "length": 5 } }
        });
        assert_eq!(AuthState::from_json(&code), AuthState::WaitCode { in_app: true, length: 5 });
        let password = json!({ "@type": "authorizationStateWaitPassword", "password_hint": "cat" });
        assert_eq!(AuthState::from_json(&password), AuthState::WaitPassword { hint: "cat".into() });
        let email = json!({ "@type": "authorizationStateWaitEmailAddress" });
        assert_eq!(AuthState::from_json(&email), AuthState::Unsupported { step: "WaitEmailAddress".into() });
        assert_eq!(AuthState::from_json(&json!({ "@type": "authorizationStateReady" })), AuthState::Ready);
    }
}
