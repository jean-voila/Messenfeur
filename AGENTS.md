# AGENTS.md

Instructions for coding agents working on Messenfeur. Humans: see [CONTRIBUTING.md](CONTRIBUTING.md).

## Project

Messenfeur is one messaging app for Instagram, Messenger, Signal, Telegram, WhatsApp and SMS. A
Rust core (`core/`) holds every conversation; the Android app (`android/`, Kotlin, Compose,
Material 3 Expressive) and the iOS app (`ios/`, SwiftUI) render it. Read
[docs/architecture.md](docs/architecture.md) before changing how the core, the apps or a service
fit together, and [docs/testing.md](docs/testing.md) before testing.

| Path | What |
| --- | --- |
| `core/crates/model`, `store`, `engine` | Service-independent model, encrypted store, outgoing attempts |
| `core/crates/ffi` | The UniFFI interface both apps call; applies each service's events |
| `core/instagram-go` | Go library (C API `mf_ig_*`, `mf_wa_*`): Instagram and Messenger (mautrix-meta), WhatsApp (whatsmeow) |
| `core/crates/instagram`, `signal`, `telegram`, `whatsapp` | Rust side of each service |
| `android/app`, `core`, `sms`, `designsystem` | Android app, bindings, SMS/MMS transport, design system |
| `ios/` | iOS app (`project.yml` for XcodeGen) |
| `design/` | Identity: palette, type, logo |
| `docs/` | Architecture, testing, website |

## Setup

Tools: JDK 21, Android SDK (platform 37.2, NDK 30), Rust with the Android and iOS targets,
cargo-ndk, Go 1.27, protoc, XcodeGen, Xcode 27. The maintainer's machine-specific notes, when
present, are in the untracked `CLAUDE.local.md`.

## Commands

```sh
cd core && cargo test --workspace                   # core tests
cd core/instagram-go && go test ./...               # Go library tests
cd android && ./gradlew :app:assembleDebug          # also builds the core and the Go library
cd android && ./gradlew :app:testDebugUnitTest :sms:testDebugUnitTest
cd android && ./gradlew :app:lintDebug :core:lintDebug :sms:lintDebug :designsystem:lintDebug
cd android && ./gradlew :app:installDemo            # demo build, fictional conversations
scripts/tdlib-android.sh                             # TDLib for Android (long; once per TDLib update)
scripts/ios.sh                                      # core for iOS, Xcode project, simulator build
```

For iOS runs and CoreSimulator startup failures, use [docs/ios-simulator.md](docs/ios-simulator.md).

## Rules

### Repository

- Work on the current branch. Create no branch or worktree unless asked. Commit or push only
  when asked.
- Everything in the repository is in English. The apps ship English (default) and French: every
  new string goes into `values/` and `values-fr/` on Android, and `Localizable.xcstrings` on iOS.
- Generated code is never committed: Kotlin bindings (`android/core/build/`), Swift bindings and
  XCFramework (`scripts/core-ios.sh`), the Xcode project (`xcodegen`).
- Keep [CHANGELOG.md](CHANGELOG.md) under "Unreleased" for every user-visible change.

### Architecture

- The core owns what the person sees: accounts, conversations, messages, delivery states. The
  apps render it and keep no copy. A transport that only exists on a platform (SMS on Android)
  registers a `PlatformTransport` and imports its data into the core.
- Instagram and Messenger share the Go client of `core/instagram-go` and the core's
  `instagram.rs`; Messenger's session carries `"platform":"messenger"`. Go event handlers never
  take the client's main lock (the library calls them while connecting). Sign-in calls use their
  own long-lived context. On Android the library is built with `-tags netcgo`.
- Messenger's encrypted chats go through a WhatsApp-protocol device whose store is
  `messenger-<id>.db` next to `messenfeur.db` (SQLite in Go, Adiantum, key in the account's
  secret); their media references start with `messenger-media:` and load on demand.
- Signal: `core/crates/signal` runs presage (vendored in `core/vendor`, changes in its README) on
  one thread per account, with a single-threaded Tokio runtime and a local task set. One presage
  store per account, `messenfeur-signal-<id>.db`, with a random passphrase in the account's
  secret. `rusqlite` stays on the `libsqlite3-sys` version presage uses (patched in
  `core/Cargo.toml`); `SQLX_OFFLINE=true` is set in `core/.cargo/config.toml`. SQLCipher uses its
  pure Rust crypto provider. Calls use RingRTC on Android; the core carries their signaling.
- Telegram: TDLib loaded at run time, driven through its JSON interface, built by
  `scripts/tdlib-android.sh`. API credentials (`telegram.apiId`, `telegram.apiHash` in
  `android/local.properties`, or `TELEGRAM_API_ID`, `TELEGRAM_API_HASH`) are never committed;
  without them or the library, Telegram is hidden. TDLib's log stays off. Channels and secret
  chats are left out.
- WhatsApp: whatsmeow as a companion device in the same Go library (`mf_wa_*`), store
  `whatsapp-<id>.db` encrypted like Messenger's. Statuses, channels and broadcast lists are left
  out.
- Voice messages: Opus (Ogg) for Telegram and WhatsApp, AAC for Signal, Instagram and Messenger.
- No stories, on any service: incoming stories and replies or reactions to them are left out,
  nothing posts one, story links stay plain links.
- Instagram's protocol notes are private and stay outside the repository. Copy none of their
  fixtures or extracts; write independent test vectors.

### Security and private data

- Secrets never touch the disk unprotected and never reach logs: the database key is wrapped by
  the Android Keystore or kept in the iOS Keychain, passwords are never stored, tokens and message
  contents are never logged.
- Never bypass a service's own security: second factors, checkpoints, captchas, safety numbers,
  registration locks are shown to the person as they are.
- No real account data in the repository or its history: no handle, name, phone number, email,
  token or message of a real account, including the test accounts. Test credentials live only in
  the maintainer's keychain. Refer to accounts by role ("the test account"). The pre-commit hook in
  `scripts/hooks` refuses known private terms (enable it with
  `git config core.hooksPath scripts/hooks`; list extra terms, one per line, in the untracked
  `.git/info/private-terms`).
- Test vectors are synthetic: invented ids, `example.invalid` addresses, fictional names.

### Interface and text

- Visuals follow [design/IDENTITY.md](design/IDENTITY.md) (Nuit palette, Google Sans Flex, the
  logo from `design/build-logo.py`).
- In-app text is short, descriptive and functional: a label, a status, one sentence at most. No
  explanations or reassurance in the interface; details belong in the docs.
- New or changed Android UI has motion: Material 3 motion and native gesture progress for panels,
  navigation and state changes. Check entry and exit, reversal and cancellation, and the system's
  reduced-motion setting; verify on a device when the motion is part of the request.
- Screenshots for the README, the site and the design files come from the demo build only
  (`fr.messenfeur.demo`), checked for notifications.

## Testing

Follow [docs/testing.md](docs/testing.md): the three kinds of evidence (offline, doubles, live)
are kept apart, every service goes through the same feature matrix (Typing and Seen included),
and a service is not called working before real messages went both ways.

### On devices

The maintainer allows automated use of their Pixel for tests, within these rules:

- Before every input, check that the intended app is focused and that no heads-up notification
  covers the top of the screen; a tap there opens the app that posted it.
- Conversations with real people may be opened to check the interface; send nothing in them
  unless the maintainer names that counterpart for the session.
- Install the debug build with `adb install -r` to keep sessions. Restart or reinstall a signed-in
  Messenfeur as rarely as possible.
- Keep captures, dumps, logs and recordings that show real accounts out of the repository.

### Instagram and Messenger

Instagram flags accounts whose sessions restart often or whose official app is driven by
automation. Therefore:

- Instagram tests use only a dedicated test account. Its credentials stay in the maintainer's
  keychain, read only inside the local process that types them, and out of chat, logs,
  arguments, files and screenshots.
- The official Instagram app gets no automated control at all; `CLAUDE.local.md` names the only
  Instagram build that may be driven. Follow no account-switch or single-sign-on prompt.
- Every Instagram and Messenger request goes through the limiter
  (`core/instagram-go/ratelimit.go`). Never call around it, raise its limits or clear a pause it
  set.
- Sync like the official apps: the inbox's first page and the real-time stream on connect,
  previews only for changed conversations, older conversations at the end of the list, requests
  when opened.
- An account that needs attention is never reconnected automatically: sign in again
  deliberately, once, and stop for the maintainer at any challenge or code.
- Messenger sign-in uses the Facebook account the maintainer chooses, typed by the maintainer.
- Keep live exchanges short and spaced: a few marked synthetic messages, never loops.

### Signal, Telegram, WhatsApp, SMS

- Signal: Messenfeur links as a device of the maintainer's account. Signal refuses a link opened
  from another app on the same phone; share the code to another screen for the maintainer to scan,
  and inject nothing into the scanner. While the code waits, the connection service keeps
  Messenfeur alive; Signal ends an unscanned code after about 90 seconds. Never register the
  maintainer's number as primary. Message only Note to Self unless the maintainer names a
  counterpart. The Signal app may be driven over ADB only inside Note to Self.
- Telegram: the maintainer enters the number and the code, and acts in the official app; it is not
  driven over ADB.
- WhatsApp: linking is the maintainer's act (QR code or pairing code on the phone); never automate
  WhatsApp on the phone.
- SMS: taking the default SMS role affects Google Messages RCS on that phone; arrange it with the
  maintainer first, and give the role back to the previous app afterwards.
- A secondary test number, on the test phone's second SIM, is the counterpart for WhatsApp
  (one-to-one and groups) and SMS tests. Like the test account, it lives only in the maintainer's
  keychain (`CLAUDE.local.md` names the item) and never in the repository, GitHub or screenshots.
