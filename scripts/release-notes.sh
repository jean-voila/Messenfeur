#!/usr/bin/env bash
# Prints the GitHub release notes of a version: its section of CHANGELOG.md, then how to install
# and how to verify the APK. The release workflow publishes them as they are.
# Usage: scripts/release-notes.sh <version> [signed APK]
#   Without the APK, only checks that CHANGELOG.md has a section for the version.
set -euo pipefail

# SHA-256 of the release signing certificate (docs/releasing.md). Every release is signed by it.
CERT_SHA256=98088bcb27743f417ffd34cfbb203b26d129a5d7093bed675716395cb3b98cbe

version="${1:?usage: scripts/release-notes.sh <version> [signed APK]}"
apk="${2:-}"
root="$(cd "$(dirname "$0")/.." && pwd)"

# The section starts at "## <version> - <date>" and ends at the next "## " heading.
section="$(awk -v v="$version" '/^## / { if (found) exit; if ($2 == v) { found = 1; next } } found' "$root/CHANGELOG.md")"
if [[ -z "${section//[[:space:]]/}" ]]; then
    echo "CHANGELOG.md has no section \"## $version - <date>\"" >&2
    exit 1
fi
[[ -z "$apk" ]] && exit 0

name="Messenfeur-$version.apk"
sha="$( (command -v sha256sum >/dev/null && sha256sum "$apk" || shasum -a 256 "$apk") | cut -d' ' -f1)"

printf '%s\n' "$section" | sed -e '/./,$!d'
if [[ "$version" == *-* ]]; then
    cat <<NOTE

> [!NOTE]
> This is a beta. Report what goes wrong in the [issues](https://github.com/jean-voila/Messenfeur/issues).
NOTE
fi
cat <<NOTES

## Install

1. On an Android 10 or later phone, download **$name** below.
2. Open it and allow the installation when Android asks.
3. Later versions install over it, keeping your accounts. Messenfeur checks for them once a day,
   offers them in the app, downloads them in the background and opens Android's installer.

For iPhone and iPad, see the [iOS interface preview](https://jean-voila.github.io/Messenfeur/ios/).

## Verify

| File | SHA-256 |
| --- | --- |
| \`$name\` | \`$sha\` |
| Signing certificate | \`$CERT_SHA256\` |

\`apksigner verify --print-certs $name\` shows the certificate's digest.
NOTES
