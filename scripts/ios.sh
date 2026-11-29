#!/usr/bin/env bash
# Builds the Rust core for iOS, regenerates the Xcode project and builds the app.
# Usage: scripts/ios.sh [simulator|device]   (default: simulator; no signing)
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
destination="generic/platform=iOS Simulator"
[[ "${1:-simulator}" == "device" ]] && destination="generic/platform=iOS"

"$root/scripts/core-ios.sh"
cd "$root/ios"
xcodegen generate --quiet
xcodebuild -project Messenfeur.xcodeproj -scheme Messenfeur -configuration Debug \
    -destination "$destination" CODE_SIGNING_ALLOWED=NO build
