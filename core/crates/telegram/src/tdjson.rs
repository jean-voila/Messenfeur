//! TDLib's JSON interface, loaded from the shared library the app ships.

use libloading::Library;
use std::ffi::{CStr, CString, c_char, c_double, c_int};
use std::sync::OnceLock;

type CreateClientId = unsafe extern "C" fn() -> c_int;
type Send = unsafe extern "C" fn(c_int, *const c_char);
type Receive = unsafe extern "C" fn(c_double) -> *const c_char;
type Execute = unsafe extern "C" fn(*const c_char) -> *const c_char;

pub(crate) struct TdJson {
    create_client_id: CreateClientId,
    send: Send,
    receive: Receive,
    execute: Execute,
    _library: Library,
}

#[cfg(target_os = "ios")]
const NAMES: &[&str] = &[
    "@executable_path/Frameworks/tdjson.framework/tdjson",
    "tdjson.framework/tdjson",
    "libtdjson.dylib",
];
#[cfg(target_os = "macos")]
const NAMES: &[&str] = &["libtdjson.dylib"];
#[cfg(not(any(target_os = "ios", target_os = "macos")))]
const NAMES: &[&str] = &["libtdjson.so"];

static TDJSON: OnceLock<Option<TdJson>> = OnceLock::new();

/// Whether TDLib could be loaded in this process.
pub fn available() -> bool {
    library().is_some()
}

pub(crate) fn library() -> Option<&'static TdJson> {
    TDJSON.get_or_init(load).as_ref()
}

fn load() -> Option<TdJson> {
    for name in NAMES {
        // SAFETY: loading TDLib runs no initialization beyond its static constructors.
        let Ok(library) = (unsafe { Library::new(name) }) else { continue };
        // SAFETY: the signatures are those of td_json_client.h.
        let loaded = unsafe {
            (|| -> Result<TdJson, libloading::Error> {
                Ok(TdJson {
                    create_client_id: *library.get::<CreateClientId>(b"td_create_client_id\0")?,
                    send: *library.get::<Send>(b"td_send\0")?,
                    receive: *library.get::<Receive>(b"td_receive\0")?,
                    execute: *library.get::<Execute>(b"td_execute\0")?,
                    _library: library,
                })
            })()
        };
        if let Ok(td) = loaded {
            // TDLib's log may hold message contents: only fatal errors, and nothing on disk.
            td.execute(r#"{"@type":"setLogVerbosityLevel","new_verbosity_level":0}"#);
            td.execute(r#"{"@type":"setLogStream","log_stream":{"@type":"logStreamEmpty"}}"#);
            return Some(td);
        }
    }
    None
}

impl TdJson {
    pub(crate) fn create_client(&self) -> i32 {
        // SAFETY: no arguments; returns a new client identifier.
        unsafe { (self.create_client_id)() }
    }

    pub(crate) fn send(&self, client: i32, request: &str) {
        let Ok(request) = CString::new(request) else { return };
        // SAFETY: TDLib copies the request before returning.
        unsafe { (self.send)(client, request.as_ptr()) }
    }

    /// The next response or update of any client, or `None` after `timeout` seconds.
    /// Called from a single thread only, as TDLib requires.
    pub(crate) fn receive(&self, timeout: f64) -> Option<String> {
        // SAFETY: the returned string stays valid until the next call to td_receive, and is
        // copied before that.
        unsafe {
            let result = (self.receive)(timeout);
            (!result.is_null()).then(|| CStr::from_ptr(result).to_string_lossy().into_owned())
        }
    }

    pub(crate) fn execute(&self, request: &str) -> Option<String> {
        let request = CString::new(request).ok()?;
        // SAFETY: as for receive; execute is synchronous and may be called from any thread.
        unsafe {
            let result = (self.execute)(request.as_ptr());
            (!result.is_null()).then(|| CStr::from_ptr(result).to_string_lossy().into_owned())
        }
    }
}
