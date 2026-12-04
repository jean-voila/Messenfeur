#!/usr/bin/env bash
# Builds the Rust core for Android (with the Instagram Go library) and generates its Kotlin
# bindings.
# Usage: scripts/core-android.sh <jniLibs output dir> <Kotlin output dir>
# Needs cargo, cargo-ndk, Go and an NDK (ANDROID_NDK_HOME). ANDROID_ABIS narrows the ABIs
# (default: "arm64-v8a x86_64").
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
jni_out="$1"
kotlin_out="$2"
export PATH="${CARGO_HOME:-$HOME/.cargo}/bin:$PATH"
[[ -d /Volumes/DEV/toolchains/go/bin ]] && export PATH="/Volumes/DEV/toolchains/go/bin:$PATH"

# BoringSSL (libsignal-net, for Signal's phone number discovery) generates its bindings with
# clang, which needs the API level in the target triple. bindgen reads the variable named with
# the exact triple before the one cargo-ndk sets (underscores), so the sysroot goes in it too.
sysroot="$(echo "$ANDROID_NDK_HOME"/toolchains/llvm/prebuilt/*/sysroot)"
bindgen_args=()
for triple in aarch64-linux-android x86_64-linux-android; do
    bindgen_args+=("BINDGEN_EXTRA_CLANG_ARGS_$triple=--target=${triple}29 --sysroot=$sysroot -isystem $sysroot/usr/include/$triple")
done

read -r -a abis <<< "${ANDROID_ABIS:-arm64-v8a x86_64}"
targets=()
for abi in "${abis[@]}"; do targets+=(-t "$abi"); done

cd "$root/core"
env "${bindgen_args[@]}" cargo ndk "${targets[@]}" --platform 29 -o "$jni_out" build --release -p messenfeur-ffi
# The Instagram library is a shared object of its own on Android (Go has no static archives
# there); ship it next to the core.
# BoringSSL is C++ built against the NDK's shared C++ runtime: ship it too.
for abi in "${abis[@]}"; do
    case "$abi" in
        arm64-v8a) triple=aarch64-linux-android ;;
        x86_64) triple=x86_64-linux-android ;;
        *) echo "unsupported ABI: $abi" >&2; exit 1 ;;
    esac
    cp "target/$triple/release/libmessenfeur_instagram_go.so" "$jni_out/$abi/"
    cp "$sysroot/usr/lib/$triple/libc++_shared.so" "$jni_out/$abi/"
    # TDLib for Telegram, built by scripts/tdlib-android.sh. Without it, Telegram is unavailable.
    tdjson="${TDLIB_ANDROID_DIR:-$root/core/target/tdlib/android}/$abi/libtdjson.so"
    if [[ -f "$tdjson" ]]; then
        cp "$tdjson" "$jni_out/$abi/"
    else
        rm -f "$jni_out/$abi/libtdjson.so"
        echo "warning: $tdjson is missing; run scripts/tdlib-android.sh for Telegram" >&2
    fi
done
rm -rf "$kotlin_out"
cargo run --quiet -p uniffi-bindgen -- generate \
    --library target/aarch64-linux-android/release/libmessenfeur_ffi.so \
    --language kotlin --no-format --out-dir "$kotlin_out"
