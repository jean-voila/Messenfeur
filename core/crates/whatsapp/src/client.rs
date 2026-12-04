use serde::de::DeserializeOwned;
use std::ffi::{CStr, CString, c_char};
use std::sync::Arc;

// The Go library is built and linked by `messenfeur-instagram`.
#[allow(unused_imports)]
use messenfeur_instagram as _;

type EventCallback = extern "C" fn(context: usize, json: *const c_char);

unsafe extern "C" {
    fn mf_wa_client_new(config: *const c_char, callback: EventCallback, context: usize, failure: *mut *mut c_char) -> usize;
    fn mf_wa_call(handle: usize, method: *const c_char, params: *const c_char) -> *mut c_char;
    fn mf_wa_call_data(handle: usize, method: *const c_char, params: *const c_char, data: *const u8, length: usize) -> *mut c_char;
    fn mf_wa_client_free(handle: usize);
    fn mf_wa_free(text: *mut c_char);
}

#[derive(Debug, Clone, thiserror::Error)]
pub enum WhatsAppError {
    /// The phone unlinked this device, or it was never linked.
    #[error("WhatsApp ended the session: {0}")]
    SessionEnded(String),
    #[error("network error: {0}")]
    Network(String),
    #[error("{0}")]
    Invalid(String),
    #[error("{0}")]
    Service(String),
}

impl WhatsAppError {
    fn from_json(value: &serde_json::Value) -> WhatsAppError {
        let message = value["message"].as_str().unwrap_or_default().to_owned();
        match value["kind"].as_str().unwrap_or_default() {
            "session_ended" => Self::SessionEnded(message),
            "network" => Self::Network(message),
            "invalid" => Self::Invalid(message),
            _ => Self::Service(message),
        }
    }
}

/// Receives the client's events as JSON, from Go's threads. It must not block.
pub type EventHandler = dyn Fn(&str) + Send + Sync;

/// One WhatsApp account of the Go library. Calls block: run them on a worker thread.
pub struct WhatsAppClient {
    handle: usize,
    handler: *const Arc<EventHandler>,
}

// The Go client is safe to call from several threads; the handler is Send + Sync.
unsafe impl Send for WhatsAppClient {}
unsafe impl Sync for WhatsAppClient {}

extern "C" fn on_event(context: usize, json: *const c_char) {
    if context == 0 || json.is_null() {
        return;
    }
    let handler = unsafe { &*(context as *const Arc<EventHandler>) };
    if let Ok(text) = unsafe { CStr::from_ptr(json) }.to_str() {
        let handler = Arc::clone(handler);
        let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| handler(text)));
    }
}

impl WhatsAppClient {
    /// Opens the store at `store` with a 32-byte `key`. It does not connect.
    pub fn open(store: &str, key: &[u8; 32], handler: Arc<EventHandler>) -> Result<WhatsAppClient, WhatsAppError> {
        let mut hex_key = hex::encode(key);
        let config = serde_json::json!({ "store": store, "key": hex_key }).to_string();
        zeroize(&mut hex_key);
        let mut config = CString::new(config).map_err(|error| WhatsAppError::Invalid(error.to_string()))?;
        let handler = Box::into_raw(Box::new(handler)) as *const Arc<EventHandler>;
        let mut failure: *mut c_char = std::ptr::null_mut();
        let handle = unsafe { mf_wa_client_new(config.as_ptr(), on_event, handler as usize, &mut failure) };
        // The key was in the configuration.
        let mut bytes = std::mem::take(&mut config).into_bytes_with_nul();
        bytes.iter_mut().for_each(|byte| *byte = 0);
        if handle == 0 {
            drop(unsafe { Box::from_raw(handler as *mut Arc<EventHandler>) });
            let error = if failure.is_null() {
                WhatsAppError::Service("the WhatsApp store did not open".into())
            } else {
                let text = unsafe { CStr::from_ptr(failure) }.to_string_lossy().into_owned();
                unsafe { mf_wa_free(failure) };
                serde_json::from_str(&text).map(|value| WhatsAppError::from_json(&value)).unwrap_or(WhatsAppError::Service(text))
            };
            return Err(error);
        }
        Ok(WhatsAppClient { handle, handler })
    }

    pub fn call<T: DeserializeOwned>(&self, method: &str, params: &serde_json::Value) -> Result<T, WhatsAppError> {
        let method = CString::new(method).expect("method names have no NUL byte");
        let params = CString::new(params.to_string()).map_err(|error| WhatsAppError::Invalid(error.to_string()))?;
        Self::decode(unsafe { mf_wa_call(self.handle, method.as_ptr(), params.as_ptr()) })
    }

    pub fn call_data<T: DeserializeOwned>(&self, method: &str, params: &serde_json::Value, data: &[u8]) -> Result<T, WhatsAppError> {
        let method = CString::new(method).expect("method names have no NUL byte");
        let params = CString::new(params.to_string()).map_err(|error| WhatsAppError::Invalid(error.to_string()))?;
        Self::decode(unsafe { mf_wa_call_data(self.handle, method.as_ptr(), params.as_ptr(), data.as_ptr(), data.len()) })
    }

    fn decode<T: DeserializeOwned>(raw: *mut c_char) -> Result<T, WhatsAppError> {
        let text = unsafe { CStr::from_ptr(raw) }.to_string_lossy().into_owned();
        unsafe { mf_wa_free(raw) };
        let mut response: serde_json::Value = serde_json::from_str(&text).map_err(|error| WhatsAppError::Service(error.to_string()))?;
        if let Some(error) = response.get("error") {
            return Err(WhatsAppError::from_json(error));
        }
        serde_json::from_value(response.get_mut("ok").map(serde_json::Value::take).unwrap_or_default())
            .map_err(|error| WhatsAppError::Service(format!("unexpected response: {error}")))
    }
}

fn zeroize(text: &mut String) {
    // SAFETY: zero bytes are valid UTF-8.
    unsafe { text.as_bytes_mut() }.iter_mut().for_each(|byte| *byte = 0);
}

impl Drop for WhatsAppClient {
    fn drop(&mut self) {
        unsafe { mf_wa_client_free(self.handle) };
        drop(unsafe { Box::from_raw(self.handler as *mut Arc<EventHandler>) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opens_an_encrypted_store_across_the_go_boundary() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("wa.db");
        let key = [7u8; 32];
        let client = WhatsAppClient::open(path.to_str().unwrap(), &key, Arc::new(|_: &str| {})).unwrap();
        // Nothing is linked yet.
        let error = client.call::<serde_json::Value>("connect", &serde_json::json!({})).unwrap_err();
        assert!(matches!(error, WhatsAppError::SessionEnded(_)), "{error:?}");
        let error = client.call::<serde_json::Value>("no_such_method", &serde_json::json!({})).unwrap_err();
        assert!(matches!(error, WhatsAppError::Invalid(_)));
        drop(client);
        let bytes = std::fs::read(&path).unwrap();
        assert!(!bytes.windows(6).any(|window| window == b"SQLite"));
        assert!(WhatsAppClient::open(path.to_str().unwrap(), &[8u8; 32], Arc::new(|_: &str| {})).is_err());
    }
}
