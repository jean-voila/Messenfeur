#!/usr/bin/env bash
# Builds the Rust core for iOS, regenerates the Xcode project and builds the app.
# Usage: scripts/ios.sh [simulator|device] [Debug|Release] (defaults: simulator, Debug)
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
case "${1:-simulator}" in
    simulator) sdk=iphonesimulator; destination="generic/platform=iOS Simulator" ;;
    device) sdk=iphoneos; destination="generic/platform=iOS" ;;
    *) echo "Usage: $0 [simulator|device] [Debug|Release]" >&2; exit 2 ;;
esac
configuration="${2:-Debug}"
case "$configuration" in
    Debug|Release) ;;
    *) echo "Expected Debug or Release, got $configuration" >&2; exit 2 ;;
esac

"$root/scripts/core-ios.sh"
cd "$root/ios"
xcodegen generate --quiet
xcodebuild -project Messenfeur.xcodeproj -scheme Messenfeur -configuration "$configuration" \
    -sdk "$sdk" -destination "$destination" -derivedDataPath "$root/ios/build/DerivedData" \
    -clonedSourcePackagesDirPath "$root/ios/build/SourcePackages" CODE_SIGNING_ALLOWED=NO build

app="$root/ios/build/DerivedData/Build/Products/$configuration-$sdk/Messenfeur.app"
tdlib="${TDLIB_IOS_DIR:-$root/core/target/tdlib/ios}/$sdk/tdjson.framework"
if [[ -f "$tdlib/tdjson" ]]; then
    mkdir -p "$app/Frameworks"
    ditto "$tdlib" "$app/Frameworks/tdjson.framework"
    if [[ $sdk == iphonesimulator ]]; then
        codesign --force --sign - "$app/Frameworks/tdjson.framework"
    fi
else
    rm -rf "$app/Frameworks/tdjson.framework"
fi
if [[ -n ${TELEGRAM_API_ID:-}${TELEGRAM_API_HASH:-} ]]; then
    if [[ ! -f "$tdlib/tdjson" ]]; then
        echo 'Build TDLib for iOS before configuring Telegram (scripts/tdlib-ios.sh).' >&2
        exit 1
    fi
    umask 077
    python3 - "$app/TelegramConfig.plist" <<'PY'
import os
import plistlib
import sys

api_id = os.environ.get("TELEGRAM_API_ID", "")
api_hash = os.environ.get("TELEGRAM_API_HASH", "")
if not api_id.isdecimal() or not 1 <= int(api_id) <= 2_147_483_647 or not api_hash:
    sys.exit("Set TELEGRAM_API_ID and TELEGRAM_API_HASH together.")
with open(sys.argv[1], "wb") as stream:
    plistlib.dump({"apiId": int(api_id), "apiHash": api_hash}, stream)
PY
else
    rm -f "$app/TelegramConfig.plist"
fi
if [[ $sdk == iphonesimulator ]]; then
    codesign --force --sign - "$app"
fi
