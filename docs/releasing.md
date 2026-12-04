# Releasing

How a version of Messenfeur is published. Nothing here runs in CI: the release key and the
Telegram API credentials stay on the maintainer's machine.

## Before a release

- The checks of [testing.md](testing.md) pass, and the README's status table says what each
  service was tested with. A service is not announced as working before real messages went both
  ways.
- [CHANGELOG.md](../CHANGELOG.md): the "Unreleased" section becomes the version, with its date.
- `android/app/build.gradle.kts`: `versionCode` goes up by one, `versionName` follows the
  changelog. `fastlane/metadata/android/*/changelogs/<versionCode>.txt` gets a short summary in
  English and French (500 characters at most).
- The screenshots of `docs/assets/img/screens/` and the README artwork come from the current
  demo build ([design/README.md](../design/README.md)).

## Android

The release APK is built with Telegram's API credentials (`telegram.apiId`, `telegram.apiHash`
in `android/local.properties`) and TDLib (`scripts/tdlib-android.sh`, once per TDLib update):

```sh
cd android && ./gradlew :app:assembleRelease
```

Gradle leaves `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with the release
key, kept outside the repository, and check the signature:

```sh
apksigner sign --ks <release.jks> --ks-key-alias messenfeur \
  --out Messenfeur-<version>.apk app/build/outputs/apk/release/app-release-unsigned.apk
apksigner verify --print-certs Messenfeur-<version>.apk
```

Every update must be signed with the same key: Android refuses to install an update signed by
another one. Keep a second copy of the key and its passwords somewhere other than the
development disk.

## Publishing

1. Commit the release, tag it `v<version>` and push the tag.
2. Create the GitHub release from the tag, with the changelog section as notes and the signed
   APK attached, with its SHA-256.
3. Update the website's `sitemap.xml` date if the site changed.

iOS releases go through AltStore and need an Apple developer account to sign the app.
