//! Generates the Kotlin and Swift bindings from the compiled `messenfeur-ffi` library.

fn main() {
    uniffi::uniffi_bindgen_main()
}
