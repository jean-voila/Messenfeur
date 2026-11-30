//! Problems the core cannot hand to the apps, written to the platform log for whoever
//! debugs the app. Only kinds of errors and positions: never message contents, names or
//! tokens.

pub(crate) fn report(text: &str) {
    platform::write(platform::WARN, text);
}

/// Sends the libraries' own logs (presage, libsignal-service) to the platform log, from the
/// info level up: identifiers and error kinds, never contents. Only debug builds turn it on.
#[uniffi::export]
pub fn enable_library_log() {
    let _ = tracing::subscriber::set_global_default(LibraryLog);
}

struct LibraryLog;

impl tracing::Subscriber for LibraryLog {
    fn enabled(&self, metadata: &tracing::Metadata<'_>) -> bool {
        // Levels compare by verbosity: INFO and below are INFO, WARN and ERROR.
        *metadata.level() <= tracing::Level::INFO
    }

    fn new_span(&self, _: &tracing::span::Attributes<'_>) -> tracing::span::Id {
        tracing::span::Id::from_u64(1)
    }

    fn record(&self, _: &tracing::span::Id, _: &tracing::span::Record<'_>) {}

    fn record_follows_from(&self, _: &tracing::span::Id, _: &tracing::span::Id) {}

    fn event(&self, event: &tracing::Event<'_>) {
        struct Fields(String);
        impl tracing::field::Visit for Fields {
            fn record_debug(&mut self, field: &tracing::field::Field, value: &dyn std::fmt::Debug) {
                use std::fmt::Write;
                if field.name() == "message" {
                    let _ = write!(self.0, "{value:?}");
                } else {
                    let _ = write!(self.0, " {}={value:?}", field.name());
                }
            }
        }
        let metadata = event.metadata();
        let mut fields = Fields(format!("{}: ", metadata.target()));
        event.record(&mut fields);
        let priority = match *metadata.level() {
            tracing::Level::ERROR => platform::ERROR,
            tracing::Level::WARN => platform::WARN,
            _ => platform::INFO,
        };
        platform::write(priority, &fields.0);
    }

    fn enter(&self, _: &tracing::span::Id) {}

    fn exit(&self, _: &tracing::span::Id) {}
}

#[cfg(target_os = "android")]
mod platform {
    use std::ffi::{CString, c_char, c_int};

    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    pub(super) const INFO: c_int = 4;
    pub(super) const WARN: c_int = 5;
    pub(super) const ERROR: c_int = 6;

    pub(super) fn write(priority: c_int, text: &str) {
        let Ok(text) = CString::new(text.replace('\0', " ")) else { return };
        // SAFETY: both pointers are valid NUL-terminated strings for the duration of the call.
        unsafe { __android_log_write(priority, c"MessenfeurCore".as_ptr(), text.as_ptr()) };
    }
}

#[cfg(not(target_os = "android"))]
mod platform {
    pub(super) const INFO: i32 = 4;
    pub(super) const WARN: i32 = 5;
    pub(super) const ERROR: i32 = 6;

    pub(super) fn write(_priority: i32, text: &str) {
        eprintln!("messenfeur-core: {text}");
    }
}
