//! Builds the Go library in `core/instagram-go` as a static archive for the Rust target, and
//! links it. Needs Go on the PATH; for Android, the NDK clang cargo-ndk exports; for iOS,
//! Xcode.

use std::env;
use std::path::PathBuf;
use std::process::Command;

fn main() {
    let manifest = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
    let go_dir = manifest.join("../../instagram-go").canonicalize().expect("core/instagram-go is missing");
    let out = PathBuf::from(env::var("OUT_DIR").unwrap());
    let target = env::var("TARGET").unwrap();
    for entry in std::fs::read_dir(&go_dir).unwrap().flatten() {
        println!("cargo:rerun-if-changed={}", entry.path().display());
    }
    println!("cargo:rerun-if-env-changed=ANDROID_NDK_HOME");

    let (goos, goarch) = match target.as_str() {
        "aarch64-linux-android" => ("android", "arm64"),
        "x86_64-linux-android" => ("android", "amd64"),
        "aarch64-apple-ios" | "aarch64-apple-ios-sim" => ("ios", "arm64"),
        "aarch64-apple-darwin" => ("darwin", "arm64"),
        "x86_64-apple-darwin" => ("darwin", "amd64"),
        "x86_64-unknown-linux-gnu" => ("linux", "amd64"),
        "aarch64-unknown-linux-gnu" => ("linux", "arm64"),
        other => panic!("no Go target for {other}"),
    };

    // Go cannot make static archives for Android: there the library is a shared object the
    // app ships next to the core, and that the core loads by name.
    let android = target.ends_with("-linux-android");
    let (mode, file, ldflags) = if android {
        (
            "-buildmode=c-shared",
            "libmessenfeur_instagram_go.so",
            "-ldflags=-s -w -extldflags=-Wl,-soname,libmessenfeur_instagram_go.so",
        )
    } else {
        ("-buildmode=c-archive", "libmessenfeur_instagram_go.a", "-ldflags=-s -w")
    };
    let library = out.join(file);
    let mut command = Command::new(env::var("GO").unwrap_or_else(|_| "go".into()));
    command
        .current_dir(&go_dir)
        .args(["build", mode, "-trimpath", ldflags, "-o"])
        .arg(&library)
        .arg(".")
        .env("CGO_ENABLED", "1")
        .env("GOOS", goos)
        .env("GOARCH", goarch)
        .env("GOFLAGS", "-mod=mod");

    match target.as_str() {
        t if t.ends_with("-linux-android") => {
            // The NDK's per-API clang wrappers carry the target and the sysroot.
            let ndk = env::var("ANDROID_NDK_HOME")
                .or_else(|_| env::var("ANDROID_NDK_ROOT"))
                .expect("ANDROID_NDK_HOME is needed to build for Android");
            let triple = if goarch == "arm64" { "aarch64-linux-android" } else { "x86_64-linux-android" };
            let host = if cfg!(target_os = "macos") { "darwin-x86_64" } else { "linux-x86_64" };
            command.env("CC", format!("{ndk}/toolchains/llvm/prebuilt/{host}/bin/{triple}29-clang"));
            // Android has no /etc/resolv.conf: resolve names through bionic, which asks the
            // system resolver (private DNS, VPN and per-network settings included).
            command.env("GOFLAGS", "-mod=mod -tags=netcgo");
        }
        "aarch64-apple-ios" | "aarch64-apple-ios-sim" => {
            let simulator = target.ends_with("-sim");
            let sdk = if simulator { "iphonesimulator" } else { "iphoneos" };
            let sysroot = String::from_utf8(
                Command::new("xcrun").args(["--sdk", sdk, "--show-sdk-path"]).output().unwrap().stdout,
            )
            .unwrap();
            let clang = String::from_utf8(Command::new("xcrun").args(["--sdk", sdk, "--find", "clang"]).output().unwrap().stdout)
                .unwrap();
            let triple = if simulator { "arm64-apple-ios26.0-simulator" } else { "arm64-apple-ios26.0" };
            let flags = format!("-target {triple} -isysroot {} -fembed-bitcode=off", sysroot.trim());
            command.env("CC", clang.trim()).env("CGO_CFLAGS", &flags).env("CGO_LDFLAGS", &flags);
            if simulator {
                command.env("GOFLAGS", "-mod=mod -tags=ios");
            }
        }
        _ => {}
    }

    let status = command.status().expect("Go is needed to build the Instagram library");
    assert!(status.success(), "the Instagram Go library failed to build");

    println!("cargo:rustc-link-search=native={}", out.display());
    if android {
        println!("cargo:rustc-link-lib=dylib=messenfeur_instagram_go");
        // Next to the core library, where the Android build picks it up (target/<triple>/<profile>/).
        if let Some(profile_dir) = out.ancestors().find(|dir| dir.file_name().is_some_and(|name| name == "build")).and_then(|dir| dir.parent()) {
            std::fs::copy(&library, profile_dir.join(file)).expect("copy the Go library next to the core");
        }
    } else {
        println!("cargo:rustc-link-lib=static=messenfeur_instagram_go");
    }
    if target.contains("apple") {
        println!("cargo:rustc-link-lib=framework=CoreFoundation");
        println!("cargo:rustc-link-lib=framework=Security");
        println!("cargo:rustc-link-lib=resolv");
    }
}
