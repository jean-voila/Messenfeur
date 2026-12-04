# Releasing

How a version of Messenfeur is published. A tag builds, signs and publishes the Android APK in
GitHub Actions ([`.github/workflows/release.yml`](../.github/workflows/release.yml)); the
maintainer prepares the version and pushes the tag.

## Versions

- `versionName` in `android/app/build.gradle.kts` follows [Semantic Versioning](https://semver.org):
  `1.0.0` for a release, `1.0.0-beta.1`, `1.0.0-beta.2`… before it. The tag is `v` + `versionName`.
- `versionCode` goes up by one for every published APK, whatever the name.
- Betas are published as full GitHub releases: the latest one is what the README and the website
  link to.

## Release notes

[CHANGELOG.md](../CHANGELOG.md) is the source of every release's notes. Each version has a section:

```markdown
## 1.0.0-beta.2 - 2027-01-15

One or two sentences on what the version is about.

### Added
- A new feature, said from the person's side, one line or two.

### Changed
- A visible change.

### Fixed
- What went wrong, and in which case.

### Known limits
- What is missing or experimental.
```

Rules: the heading is exactly `## <version> - <YYYY-MM-DD>`; only the subsections that have
entries (the first version, which adds everything, has `Services`, `App` and `Known limits`);
plain sentences that describe, no marketing; one entry per user-visible change; no issue numbers
alone. Changes land under `## Unreleased` as they are made, and move to the version's section when
it is released.

[`scripts/release-notes.sh`](../scripts/release-notes.sh) turns a section into the GitHub notes:
the section, a beta notice for pre-release versions, the install steps, and a table with the
SHA-256 of the APK and of the signing certificate. The workflow refuses a tag whose version has no
section.

## Steps

1. Check the version: the checks of [testing.md](testing.md) pass, and the README's status table
   says what each service was tested with. A service is not announced as working before real
   messages went both ways.
2. Move `## Unreleased` to `## <version> - <date>` in CHANGELOG.md, and leave an empty
   `## Unreleased` above it.
3. In `android/app/build.gradle.kts`, set `versionName` and raise `versionCode`. Write
   `fastlane/metadata/android/{en-US,fr-FR}/changelogs/<versionCode>.txt` (500 characters at most).
4. If the interface changed, retake the screenshots from the demo build and rebuild the artwork
   ([design/README.md](../design/README.md)).
5. Commit, then tag and push:

   ```sh
   git tag v<version>
   git push origin main v<version>
   ```

6. The **Release** workflow builds TDLib (cached), the core and the APK for arm64-v8a, signs it,
   checks the signing certificate and that Telegram is included, and creates the GitHub release
   with `Messenfeur-<version>.apk`, its `.sha256` and the notes. Check the release page.
7. Installed apps see the new release within a day, when they open, and show a notification that
   opens its page.

Rulesets on GitHub keep `main` and the `v*` tags from being force-pushed or deleted, and a
published tag from being moved: a broken release is followed by a new version, never retagged.

Running the workflow by hand (**Actions → Release → Run workflow**) builds the same APK as an
artifact without publishing anything.

## Signing key and secrets

Every update must be signed with the same key: Android refuses an update signed by another one.

- The key is a PKCS12 keystore (alias `messenfeur`), kept by the maintainer in two places outside
  the repository, with its password. Its certificate's SHA-256 is pinned in
  `scripts/release-notes.sh` (`CERT_SHA256`); the workflow fails if the APK is signed by another
  key.
- The repository's Actions secrets: `MESSENFEUR_KEYSTORE_BASE64` (the keystore in base64),
  `MESSENFEUR_KEYSTORE_PASSWORD`, `TELEGRAM_API_ID` and `TELEGRAM_API_HASH`.
- A local signed build reads the same settings from `android/local.properties`
  (`release.storeFile`, `release.storePassword`, `release.keyAlias`, `release.keyPassword`) or from
  the environment (`MESSENFEUR_KEYSTORE`, `MESSENFEUR_KEYSTORE_PASSWORD`…):

  ```sh
  cd android && ./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
  ```

## iOS

The iOS app is not released yet. It will need an Apple developer account to sign it.
