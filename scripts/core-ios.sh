#!/usr/bin/env bash
# Builds the Rust core for iOS (device and Apple silicon simulator) and generates its Swift
# bindings into the MessenfeurCore Swift package.
# Usage: scripts/core-ios.sh
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
package="$root/ios/MessenfeurCore"
export PATH="${CARGO_HOME:-$HOME/.cargo}/bin:$PATH"
export IPHONEOS_DEPLOYMENT_TARGET=26.0

cd "$root/core"
for target in aarch64-apple-ios aarch64-apple-ios-sim; do
    cargo build --release -p messenfeur-ffi --target "$target"
done

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cargo run --quiet -p uniffi-bindgen -- generate \
    --library target/aarch64-apple-ios/release/libmessenfeur_ffi.a \
    --language swift --no-format --out-dir "$work"

mkdir -p "$work/headers"
cp "$work/MessenfeurCoreFFIRaw.h" "$work/headers/"
cp "$work/MessenfeurCoreFFIRaw.modulemap" "$work/headers/module.modulemap"

rm -rf "$package/Frameworks/MessenfeurCoreFFIRaw.xcframework"
mkdir -p "$package/Frameworks" "$package/Sources/MessenfeurCore/Generated"
xcodebuild -create-xcframework \
    -library target/aarch64-apple-ios/release/libmessenfeur_ffi.a -headers "$work/headers" \
    -library target/aarch64-apple-ios-sim/release/libmessenfeur_ffi.a -headers "$work/headers" \
    -output "$package/Frameworks/MessenfeurCoreFFIRaw.xcframework" >/dev/null
cp "$work/MessenfeurCoreFFI.swift" "$package/Sources/MessenfeurCore/Generated/"
echo "MessenfeurCore package updated."
