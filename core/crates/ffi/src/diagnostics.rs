//! Problems the core cannot hand to the apps, written to the platform log for whoever
//! debugs the app. Only kinds of errors and positions: never message contents, names or
//! tokens.

pub(crate) fn report(text: &str) {
    platform::write(text);
}

#[cfg(target_os = "android")]
mod platform {
    use std::ffi::{CString, c_char, c_int};

    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(priority: c_int, tag: *const c_char, text: *const c_char) -> c_int;
    }

    const WARN: c_int = 5;

    pub(super) fn write(text: &str) {
        let Ok(text) = CString::new(text.replace('\0', " ")) else { return };
        // SAFETY: both pointers are valid NUL-terminated strings for the duration of the call.
        unsafe { __android_log_write(WARN, c"MessenfeurCore".as_ptr(), text.as_ptr()) };
    }
}

#[cfg(not(target_os = "android"))]
mod platform {
    pub(super) fn write(text: &str) {
        eprintln!("messenfeur-core: {text}");
    }
}
