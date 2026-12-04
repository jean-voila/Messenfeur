use serde::de::DeserializeOwned;
use std::ffi::{CStr, CString, c_char};
use std::sync::Arc;

type EventCallback = extern "C" fn(context: usize, json: *const c_char);

unsafe extern "C" {
    fn mf_ig_client_new(config: *const c_char, callback: EventCallback, context: usize) -> usize;
    fn mf_ig_call(handle: usize, method: *const c_char, params: *const c_char) -> *mut c_char;
    fn mf_ig_call_data(handle: usize, method: *const c_char, params: *const c_char, data: *const u8, length: usize) -> *mut c_char;
    fn mf_ig_client_free(handle: usize);
    fn mf_ig_free(text: *mut c_char);
}

#[derive(Debug, Clone, thiserror::Error)]
pub enum InstagramError {
    /// Signed out elsewhere, password changed, or expired.
    #[error("Instagram ended the session: {0}")]
    SessionEnded(String),
    /// Instagram wants a confirmation in its own app or website.
    #[error("Instagram needs a confirmation: {message}")]
    Checkpoint { message: String, url: Option<String> },
    #[error("Instagram is limiting this account: {0}")]
    Limited(String),
    #[error("Instagram suspended this account: {0}")]
    Suspended(String),
    /// A sign-in step failed; the message comes from Instagram or the login flow.
    #[error("{0}")]
    Login(String),
    #[error("network error: {0}")]
    Network(String),
    /// Messenfeur's own limit on requests held this one back; nothing reached Instagram.
    #[error("{0}")]
    Throttled(String),
    #[error("{0}")]
    Other(String),
}

impl InstagramError {
    pub fn needs_attention(&self) -> bool {
        matches!(self, Self::SessionEnded(_) | Self::Checkpoint { .. } | Self::Suspended(_))
    }

    pub(crate) fn from_json(value: &serde_json::Value) -> InstagramError {
        let kind = value.get("kind").and_then(|kind| kind.as_str()).unwrap_or("internal");
        let message = value.get("message").and_then(|message| message.as_str()).unwrap_or_default().to_owned();
        match kind {
            "session_ended" => Self::SessionEnded(message),
            "checkpoint" => Self::Checkpoint { message, url: value.get("url").and_then(|url| url.as_str()).map(str::to_owned) },
            "limited" => Self::Limited(message),
            "suspended" => Self::Suspended(message),
            "login" => Self::Login(message),
            "network" => Self::Network(message),
            "throttled" => Self::Throttled(message),
            _ => Self::Other(message),
        }
    }
}

/// Which of Meta's services a client talks to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Platform {
    Instagram,
    Messenger,
}

impl Platform {
    pub fn code(self) -> &'static str {
        match self {
            Platform::Instagram => "instagram",
            Platform::Messenger => "messenger",
        }
    }

    /// The platform a saved session belongs to.
    pub fn of_session(session: &serde_json::Value) -> Platform {
        if session.get("platform").and_then(|value| value.as_str()) == Some("messenger") {
            Platform::Messenger
        } else {
            Platform::Instagram
        }
    }
}

/// Receives the client's events as JSON, from Go's threads.
pub type EventHandler = dyn Fn(&str) + Send + Sync;

/// One Instagram client of the Go library. Calls block: run them on a worker thread.
pub struct GoClient {
    handle: usize,
    // Kept alive as long as Go may call back with it.
    handler: *const Arc<EventHandler>,
}

// The Go client is safe to call from several threads; the handler is Send + Sync.
unsafe impl Send for GoClient {}
unsafe impl Sync for GoClient {}

extern "C" fn on_event(context: usize, json: *const c_char) {
    if context == 0 || json.is_null() {
        return;
    }
    let handler = unsafe { &*(context as *const Arc<EventHandler>) };
    if let Ok(text) = unsafe { CStr::from_ptr(json) }.to_str() {
        let handler = Arc::clone(handler);
        // An event handler must never unwind into Go.
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| handler(text)));
    }
}

impl GoClient {
    /// `session` is what a previous `session` event published, or `None` before sign-in.
    pub fn new(session: Option<&serde_json::Value>, locale: &str, handler: Arc<EventHandler>) -> GoClient {
        Self::for_platform(session, locale, Platform::Instagram, "", handler)
    }

    /// A client of one of Meta's services. `directory` is where Messenger keeps the store of
    /// its encrypted chats.
    pub fn for_platform(
        session: Option<&serde_json::Value>,
        locale: &str,
        platform: Platform,
        directory: &str,
        handler: Arc<EventHandler>,
    ) -> GoClient {
        let config = serde_json::json!({
            "session": session,
            "locale": locale,
            "platform": platform.code(),
            "directory": directory,
        })
        .to_string();
        let config = CString::new(config).expect("JSON has no NUL byte");
        let handler = Box::into_raw(Box::new(handler)) as *const Arc<EventHandler>;
        let handle = unsafe { mf_ig_client_new(config.as_ptr(), on_event, handler as usize) };
        GoClient { handle, handler }
    }

    /// Calls a method of the Go client and decodes its result.
    pub fn call<T: DeserializeOwned>(&self, method: &str, params: &serde_json::Value) -> Result<T, InstagramError> {
        let method = CString::new(method).expect("method names have no NUL byte");
        let params = CString::new(params.to_string()).map_err(|error| InstagramError::Other(error.to_string()))?;
        let raw = unsafe { mf_ig_call(self.handle, method.as_ptr(), params.as_ptr()) };
        Self::decode(raw)
    }

    /// Calls a method that carries bytes as well (media to send). Go copies them.
    pub fn call_data<T: DeserializeOwned>(&self, method: &str, params: &serde_json::Value, data: &[u8]) -> Result<T, InstagramError> {
        let method = CString::new(method).expect("method names have no NUL byte");
        let params = CString::new(params.to_string()).map_err(|error| InstagramError::Other(error.to_string()))?;
        let raw = unsafe { mf_ig_call_data(self.handle, method.as_ptr(), params.as_ptr(), data.as_ptr(), data.len()) };
        Self::decode(raw)
    }

    fn decode<T: DeserializeOwned>(raw: *mut c_char) -> Result<T, InstagramError> {
        let text = unsafe { CStr::from_ptr(raw) }.to_string_lossy().into_owned();
        unsafe { mf_ig_free(raw) };
        let mut response: serde_json::Value =
            serde_json::from_str(&text).map_err(|error| InstagramError::Other(error.to_string()))?;
        if let Some(error) = response.get("error") {
            return Err(InstagramError::from_json(error));
        }
        serde_json::from_value(response.get_mut("ok").map(serde_json::Value::take).unwrap_or_default())
            .map_err(|error| InstagramError::Other(format!("unexpected response: {error}")))
    }
}

impl Drop for GoClient {
    fn drop(&mut self) {
        unsafe { mf_ig_client_free(self.handle) };
        // Go no longer calls back once the client is freed.
        drop(unsafe { Box::from_raw(self.handler as *mut Arc<EventHandler>) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::LoginProgress;

    #[test]
    fn calls_cross_the_go_boundary() {
        let events = Arc::new(std::sync::Mutex::new(Vec::<String>::new()));
        let sink = Arc::clone(&events);
        let client = GoClient::new(None, "fr_FR", Arc::new(move |event: &str| sink.lock().unwrap().push(event.to_owned())));

        // Without credentials, the first step asks for them, offline.
        let progress: LoginProgress = client.call("login.submit", &serde_json::json!({})).unwrap();
        let step = progress.step.expect("a credentials step");
        assert_eq!(step.id, "credentials");
        assert_eq!(step.fields.iter().map(|field| field.id.as_str()).collect::<Vec<_>>(), ["username", "password"]);
        assert_eq!(step.fields[1].autofill_domain, "instagram.com");

        // Errors come back typed.
        let error = client.call::<serde_json::Value>("connect", &serde_json::json!({})).unwrap_err();
        assert!(matches!(error, InstagramError::SessionEnded(_)), "{error:?}");
        let error = client.call::<serde_json::Value>("no_such_method", &serde_json::json!({})).unwrap_err();
        assert!(matches!(error, InstagramError::Other(_)));
        drop(client);
        assert!(events.lock().unwrap().is_empty());
    }
}
