# Working in this repository

- Work on the current branch. Do not create branches or worktrees unless asked.
- Everything in the repository is written in English. The apps ship English (default) and French strings: every new string goes into both `values/` and `values-fr/` on Android, and into `Localizable.xcstrings` on iOS.
- Read `docs/architecture.md` before changing how the core, the apps or a service fit together.
- The Rust core (`core/`) owns the state shown to the user: accounts, conversations, messages, delivery states. The apps render it and never keep their own copy. A service whose transport only exists on a platform (SMS on Android) registers a `PlatformTransport` and imports its data into the core.
- Generated code is never committed: the Kotlin bindings are generated into `android/core/build/`, the Swift bindings and XCFramework by `scripts/core-ios.sh`, the Xcode project by `xcodegen`.
- Secrets never touch the disk unprotected and never reach logs: the database key is wrapped by the Android Keystore or kept in the iOS Keychain (this device only), passwords are never stored, tokens and message contents are never logged.
- Never bypass a service's own security: second factors, checkpoints, safety numbers, registration locks are shown to the person as they are.
- Instagram goes through `core/instagram-go`, a Go module wrapping the mautrix-meta library (instameow) behind a small C API (`mf_ig_*`, JSON in and out). Event handlers in Go must never take the client's main lock: instameow calls them synchronously while connecting. Sign-in calls use their own long-lived context. On Android the library is built with `-tags netcgo` (bionic resolver).
- Signal goes through `core/crates/signal`, which runs presage (vendored in `core/vendor`, changes listed in its README) on one thread per account with a single-threaded Tokio runtime and a local task set: presage's futures are not `Send`. Each account has its own presage store, `messenfeur-signal-<id>.db` next to `messenfeur.db`, opened with a random passphrase kept in the account's secret. `rusqlite` must stay on the `libsqlite3-sys` version presage's store uses (patched to whisperfish's fork in `core/Cargo.toml`); building needs `SQLX_OFFLINE=true` (set in `core/.cargo/config.toml`). SQLCipher uses its pure Rust crypto provider because contact discovery links BoringSSL. Calls use RingRTC from Signal's Maven repository on Android; the core carries their signaling.
- Messenfeur shows no stories, on any service: incoming stories, replies and reactions to them are left out, nothing posts one, and story links stay plain links.
- Instagram's protocol reference is the private Direct-Docs repository (`/Volumes/DEV/repos/Direct-Docs` on the maintainer's machine). Do not copy its fixtures or extracts here; write independent test vectors.
- Keep three things apart in tests and in claims: state machines tested offline, doubles of a transport, and successes against the real services. Do not call a service integration working before it has exchanged real messages both ways.
- Visuals follow `design/IDENTITY.md` (Nuit palette, Google Sans Flex, the logo from `design/build-logo.py`). Screenshots for the README, the site and the Sketch files come from the demo build (`./gradlew :app:installDemo`, application id `fr.messenfeur.demo`), whose conversations are fictional; never use captures of real accounts, and check each capture for notifications.
- Include motion in new or changed Android UI. Use Material 3 motion and native gesture progress for panels, navigation, and state changes. Check both entry and exit, reversals and cancellation where applicable, and respect the system's reduced-motion setting. Verify the movement on a device when it is part of the requested behavior.

## Commands

```sh
cd core && cargo test --workspace                  # core unit tests
cd core/instagram-go && go test ./...              # Go wrapper tests
cd android && ./gradlew :app:assembleDebug         # builds the Rust core for Android too
cd android && ./gradlew :app:testDebugUnitTest      # Android JVM tests
cd android && ./gradlew :app:lintDebug :core:lintDebug :sms:lintDebug :designsystem:lintDebug
scripts/ios.sh                                     # core for iOS, Xcode project, simulator build
```

Tools live on the external `/Volumes/DEV` disk (see its README): JDK 21, Android SDK with platform 37.2 and NDK 30, Rust with the Android and iOS targets, cargo-ndk, Go 1.27, XcodeGen, Xcode 27.

## Android tests on the Pixel

The usual device is the maintainer's Pixel 10 Pro connected over USB. Run the following from
the repository root. If several devices are attached, select the intended serial with
`adb -s <serial>` for each command.

```sh
adb devices -l
./android/gradlew -p android :app:assembleDebug
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n fr.messenfeur.debug/fr.messenfeur.app.MainActivity
```

Use the debug build and install it with `-r` to preserve the existing local data and signed-in
session. Verify the active Instagram handle in Messenfeur and the selected account in the
official Instagram app before an exchange. If the session needs to be set up again, the
maintainer enters credentials and completes any challenge through the service UI.

Use `adb shell input tap` for taps and a stationary `adb shell input swipe` for a press-and-hold
in Messenfeur only. On the Pixel, `adb shell input draganddrop` holds briefly before dragging and can exercise
voice locking and cancellation. Use current UI bounds or a current screenshot for coordinates.
To test predictive back, start the swipe at the system edge and check both commit and cancellation.
For animation checks, observe intermediate frames in both directions, for example with a short
ADB screen recording of the test surface. Use synthetic text, photos and audio for reproducible
evidence. Keep raw UI dumps, captures, logs and recordings containing real account data out of
the repository.

### Instagram traffic and account safety

On 2026-11-29 Instagram flagged `the main account` for suspicious automated activity and ended its
sessions, after a test session that restarted Messenfeur about seven times in 45 minutes (each
start then reloaded the whole inbox at a fixed rhythm) and drove the official Instagram app with
ADB, including `input text`. Since then:

- Never drive the official Instagram app (`com.instagram.android`) with ADB input, scripts or UI
  automation, and never type into it with `input text`. Actions in the official app, on any
  account, are done by the maintainer by hand. Screenshots of it are fine.
- Every request to Instagram goes through the limiter in `core/instagram-go/ratelimit.go`. Do not
  call instameow around it, do not raise its limits to make a test pass, and do not clear a pause
  it set: a pause means Instagram already refused something.
- Messenfeur syncs like the official app: on connect, the inbox's first page and the real-time
  stream; previews only for conversations that changed since the local cache; older
  conversations when the list is scrolled to its end; message requests when they are opened.
  Keep it that way.
- Restart or reinstall Messenfeur as rarely as possible while it is signed in, and space out live
  tests. Prefer offline tests, doubles of the transport, and interface checks on the stored data.
- An account that needs attention (ended session, checkpoint) is never reconnected
  automatically; the maintainer signs in again.
- A live exchange needs the maintainer's go-ahead for that session, and the maintainer performs
  the counterpart's side by hand.

### Signal on the Pixel

- Messenfeur links as a new device of the maintainer's Signal account. Signal on the same phone
  refuses a `sgnl://linkdevice` address opened from another app: it asks to rescan the code with
  its camera. Do not work around it (no injected camera image, no automation of the scanner).
  Share the code to another screen and let the maintainer scan it with the phone.
- While the link code waits, Messenfeur runs its connection service: the code is shown on another
  screen and scanned with the phone, so Messenfeur is in the background, and Android freezes a
  cached app within seconds, which closed the link's connection on 2026-11-30 (the scan reached
  Signal, the device never appeared). Signal also ends an unscanned link after about 90 seconds;
  the app then shows a new code, which must be shared again.
- Do not register the maintainer's number as primary: it would sign out the Signal app on that
  phone. Registration needs a separate test number and the maintainer at hand (captcha, code).
- Message only the account's own "Note to Self" for live tests, unless the maintainer names a
  counterpart for that session. The maintainer allowed (2026-11-30) driving the Signal app over
  ADB to check Note to Self; stay in that conversation, never open others, and never touch
  its scanner or settings. Signal Desktop on the Mac is another linked device of the same
  account and shows those notes.

### Instagram test accounts

| Handle | Role |
| --- | --- |
| `the main account` | Messenfeur account used in the original Pixel tests. Verify it is the active account before using it. |
| `the counterpart account` | Main direct-message counterpart, displayed as **Bob Example**. The maintainer switches the official Instagram app to this account, by hand, to verify delivery or send a reply. |
| `the second counterpart account` | Second group participant, displayed as **Ada Example**. The existing test group also includes **Bob Example** and was displayed as **Ada Example, Bob Example** after creation. Find it by participants if its title changes. |

Reuse the existing direct thread and group for UI checks. For an authorized real-service test,
use uniquely identifiable synthetic text or a synthetic image. The maintainer verifies an outgoing
message in the official Instagram app on the counterpart account and sends a separate test
message in the other direction; check that it arrives in Messenfeur. Check foreground and background
arrival separately when the change affects notifications or the connection. Record which account,
direction and behavior were exercised. Keep passwords, tokens, codes, private message content
and contact numbers out of test notes.

### What to exercise

| Area | Device checks |
| --- | --- |
| Inbox and archive | Search for the test thread, check service labels and unread indicators, open the invitation list and check the full badge contour. Archive via the thread's long-press menu, retrieve it from the toolbar archive, then unarchive and confirm it is back in the inbox. |
| Conversation | Open the direct thread and test group. Check the opening transition, predictive back, swipe-to-reply, quoted-reply navigation when the original is loaded, jump to latest, and the animated long-press actions. The header title opens the profile and the overflow opens a separate menu. |
| Details | Enlarge the profile photo in a direct thread, check the member list in the test group, and swipe between Media and Links in both directions. |
| Gallery and voice | Open the system photo grid from the composer, scroll it, and check animated opening and dismissal. Hold the mic and release into a playable draft. Hold and swipe left to cancel. Hold and swipe up to lock, lift the finger, then tap Stop to reach the draft. Play and discard the draft during an interface-only check. |
| Settings and appearance | Check light and dark modes when changing colors or surfaces. Change the font family and weight, confirm the choice survives a restart, and restore the original preferences after the check. |
| New message | Find the test accounts from the Instagram recipient picker. Enter group creation and verify member selection with both test handles. Create a group only when testing that operation. |

### Prior evidence and open checks

| Scope | Evidence |
| --- | --- |
| Offline checks | The Android JVM arrival tests cover initial history, backfilled pages, new messages, and changes to delivery state. Run the Rust workspace and Go wrapper tests for changes to storage, synchronization or the service wrapper. |
| Real Instagram exchange on the Pixel | The original session verified direct text both ways with `the counterpart account`, thread history pagination, foreground and background arrival with a notification, and a read receipt. It also verified group creation with both test counterparts and a sent group message, replies and reactions in both directions, editing and unsending visible in Instagram, a sent synthetic photo, and a received sticker and GIF. |
| Android interface on the Pixel | The redesign checks exercised search, light and dark themes, predictive-back blur, reply and reaction controls, gallery scrolling and transitions, voice locking, cancellation and local draft playback, profile enlargement, group details and tab swipes, invitation navigation and badge, archive and unarchive, group picker navigation, and persistent font settings. These are interface checks. |
| Pending live-service checks | Re-run the affected exchange when changing the transport. Sending a voice message or video, accepting or deleting invitations, and server-side mute, blocking or group membership changes still need live coverage. Camera capture and view-once sending are outside the current Android UI. |
| Signal | Offline: the mapping tests in `core/crates/signal` (texts, media, stickers, view-once, previews, quotes, reactions, edits, deletions, receipts, reads elsewhere, typing, timers, polls, payments, stories left out, call messages and call history, request answers, the history archive reader) and the core's handling of them in `core/crates/ffi/src/tests.rs`. Calls, groups, discovery and the history transfer have no live evidence yet. On the Pixel (2026-11-30): the code shown on the Mac and scanned with the phone linked the maintainer's account; Messenfeur then connected and uploaded its pre-keys. The first attempt hung after registering because `signal_conversations` locked the database twice in one statement; its message history archive key was lost with that process, so the history transfer is untested. A note to self went both ways the same evening: MF-TEST-A typed in Signal on the phone arrived in Messenfeur, and MF-TEST-B sent from Messenfeur showed in Signal's Note to Self (confirmed by the maintainer). Then, in Note to Self, both ways and checked on both sides: reactions, edits (including a reaction to an edited message), deletions (from Messenfeur by unsending, from the phone as Signal's delete-for-me sync), a synthetic photo sent from Messenfeur and still shown after a restart, and a 5-minute disappearing timer set from Messenfeur, expiring on both sides, then turned off from the phone. Pending: a photo or voice message received from the phone, a check in Signal Desktop, and exchanges with another person. Registration as primary is untested. |
| SMS and iOS | The original Pixel tests left the default SMS role with the user's existing app. Arrange a separate SMS test before changing the role, since doing so affects Google Messages RCS on that phone. Confirm Android and iOS behavior independently. An iOS build is build evidence. |
