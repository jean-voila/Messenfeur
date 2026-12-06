# Releasing

Android tags build, sign and publish the APK in GitHub Actions
([`.github/workflows/release.yml`](../.github/workflows/release.yml)). The iOS preview is built on
a Mac and published independently. [iOS release steps](#ios)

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
7. Installed apps see the new release within a day, when they open, and offer it in a dialog.
   The updater (`android/app/src/main/kotlin/fr/messenfeur/app/update/`) downloads
   `Messenfeur-<version>.apk` from the release, checks it against `Messenfeur-<version>.apk.sha256`
   and the installed app's signing key, then hands it to Android's installer: keep both file names.
   Builds for F-Droid set `-Pmessenfeur.selfUpdate=false` and have no updater (see
   [fdroid.md](fdroid.md)).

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

The iOS interface preview uses an unsigned IPA. Each user signs with their own Apple Account
through [AltStore Classic](https://developer.altstore.io/). The publisher needs no signing account.
The public [English](ios/index.html) and [French](ios/fr/index.html) guides point to a catalog
on GitHub Pages. The catalog points to a versioned IPA asset in GitHub Releases. The website and
AltStore read the same catalog metadata.

### Stage locally

1. Set `MARKETING_VERSION` and increment `CURRENT_PROJECT_VERSION` in
   [`ios/project.yml`](../ios/project.yml). Keep the bundle identifier `fr.messenfeur` for updates.
   Update [`ios/release-notes.md`](../ios/release-notes.md) and add user-visible changes under
   Unreleased in the changelog.
2. With Xcode 27, XcodeGen, Rust’s iOS targets, Go, protoc and Python 3 installed on the Mac, run:

   ```sh
   scripts/ios-release.py
   ```

   The command builds the device Release configuration without Apple signing and checks the IPA's
   platform, architecture, bundle metadata and contents. It stages the IPA, SHA-256 file, GitHub
   notes and updated catalog under `ios/build/release/ios-v<version>/`. Use `--date YYYY-MM-DD` to
   set the planned release date. Keep the toolchains, caches and workspace on the external volume
   when building from an external disk. The script writes the Xcode outputs into `ios/build/`.
   To include Telegram, follow [the TDLib build instructions](ios-services.md#telegram-build).
3. Use a test iPhone or iPad with AltStore Classic and a free Apple Account to import the staged
   IPA from Files. Check that the app opens in light and dark appearance, that a local space can
   be created and survives relaunch, and that **My Apps → Refresh All** keeps the app and that
   space. Test an update over the first install when a second build is available. Record what you
   tested in [testing.md](testing.md). The simulator is useful for interface checks. The signing,
   refresh and update path requires real hardware.
4. Copy the staged `altstore.json` over `docs/ios/altstore.json`. Check the guide in both
   languages and verify that the catalog matches the candidate IPA. Keep the IPA and its checksum
   next to the notes in the staging directory for the publication step.

### Publish after approval

The following example uses `0.1.0`. Run it from the candidate's committed revision, after the
device check. Start from the maintained `main` branch. Pushing a tag before publishing the web
guide lets GitHub serve the IPA before Pages points to it. The `ios-v*` tag does not trigger the
Android release workflow, and the prerelease does not replace Android's **Latest** release.

```sh
version=0.1.0
tag="ios-v$version"
stage="ios/build/release/$tag"
ipa="Messenfeur-iOS-$version.ipa"

scripts/ios-release.py --verify "$version" &&
  git diff --exit-code HEAD -- docs ios scripts/ios.sh scripts/ios-release.py &&
  git tag "$tag" &&
  git push origin "refs/tags/$tag" &&
  gh release create "$tag" "$stage/$ipa" "$stage/$ipa.sha256" \
    --verify-tag --prerelease --latest=false --title "Messenfeur iOS $version preview" \
    --notes-file "$stage/notes.md" &&
  git push origin main
```

If the tag push succeeds and the release upload fails, inspect the existing draft in GitHub.
Finish uploading its assets and publish it before pushing `main`. Keep the original tag and
candidate files. If only the `main` push failed, check the published assets and retry the push.
For an already public release with a broken binary, publish a new version and
build number so AltStore can distinguish the update.

Once Pages has deployed from `main/docs`, open the English and French guides, add the source in
AltStore Classic, and verify that the current version and installation button appear. Download
the IPA from the feed URL to cross-check its checksum. Confirm that GitHub's Latest release still
points to the Android APK.
