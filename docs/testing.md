# Testing

How to test a change in Messenfeur, and how to test a whole service, exhaustively, on any
platform. [AGENTS.md](../AGENTS.md) holds the rules that keep accounts safe during tests; this
guide holds the procedures, the feature matrix and the evidence so far.

## Three kinds of evidence

Keep them apart in tests, in notes and in claims:

1. **Offline**: unit tests of a mapping or a state machine, with synthetic vectors (`cargo test`,
   `go test`, JVM tests).
2. **Doubles**: a fake transport or a recorded event sequence played into the core.
3. **Live**: a real exchange with the service, on a device.

A service integration is not "working" before real messages have gone both ways. An interface
check in the demo build is interface evidence only. An iOS build is build evidence only.

## Before every change

| Change touches | Run |
| --- | --- |
| `core/` (Rust) | `cd core && cargo test --workspace` |
| `core/instagram-go` | `cd core/instagram-go && go test ./...` |
| Android code | `cd android && ./gradlew :app:testDebugUnitTest :sms:testDebugUnitTest` and the lint line from AGENTS.md |
| Strings | Both `values/` and `values-fr/` on Android; `Localizable.xcstrings` on iOS |
| iOS | `scripts/ios.sh` |
| A service's transport | The offline tests above, then the live exchange of that service (below) |

## Testing a service, feature by feature

Every service is tested against the same matrix. A new service is not done before each row
is marked: tested live (L), tested offline only (O), not offered by the service (—), or left out
by design (×). Record the result in the evidence table at the end of this file.

| Feature | What to check, both ways where it applies |
| --- | --- |
| Sign-in or link | The service's own steps (second factor, QR, pairing code) shown as they are; the session survives a restart; signing out deletes the local data |
| Inbox sync | First page on connect, previews only for changed conversations, older ones when the list ends, requests when opened; titles, pictures, unread counts |
| History | Opening a conversation shows its latest page; scrolling up loads older pages; nothing duplicates |
| Text | Sent from Messenfeur reaches the other side; received arrives in the open conversation and in the background, with a notification |
| **Typing** | The other side's typing shows in Messenfeur and stops; typing in Messenfeur shows on the other side and stops when the text is cleared or sent |
| **Seen** | A sent message turns Delivered then Read (the "Seen" mark) when the other side reads it; reading in Messenfeur marks it read on the other side; reading on another device of the account clears the unread count here |
| Replies | Quoting a message both ways; the quote opens the original when loaded |
| Reactions | Add, change and remove, both ways |
| Edits | Own message edited from Messenfeur, and from the other side |
| Deletion | Unsend for everyone, both ways; delete-for-me where the service has it |
| Photos | Sent (blurred with a loading indicator while it uploads) and received; full screen |
| Videos | Sent and received, with a preview frame |
| Voice | Recorded (hold, lock, cancel), sent, received, played; Opus for Telegram and WhatsApp, AAC for Signal, Instagram and Messenger |
| Files, stickers, GIFs | Where the service has them |
| Groups | Create, rename, add and remove people, leave; messages and events in the group |
| Requests | Message requests listed, accepted, declined |
| Mute, pin, archive | Synced with the service where it keeps them |
| Unsupported content | Shown as a short placeholder, never as a crash or raw data |
| Connection | Losing and regaining the network reconnects; an ended session puts the account in "needs attention" and nothing retries on its own |

Typing and Seen are part of every service's matrix: a service that has them is not done before
both directions are checked live.

## Service notes

### Instagram

- Only the dedicated test account. Its credentials live in the maintainer's keychain, never in
  the repository. The official Instagram app gets no automated control.
- A second client signed in to the same account checks both directions of synchronization (a
  message from Messenfeur shows as sent there; one sent there arrives in Messenfeur as the
  account's own message from another device).
  Typing and Seen need a second account: a counterpart the maintainer names for the session,
  acted on by hand.
- Every request goes through the limiter (`core/instagram-go/ratelimit.go`). Space out live
  tests, restart Messenfeur as rarely as possible, and keep exchanges to a few uniquely marked
  messages (`MF-TEST-IG-<n>`).
- Shared themes: changing one is visible to everyone in the conversation (Instagram posts it in
  the thread), so it is tested only with a counterpart the maintainer names. Reading needs no
  counterpart: open a conversation and check its shared theme in Appearance.

### Messenger

- Sign-in uses a Facebook account the maintainer chooses, entered by the maintainer on the
  phone. Messenger shares Instagram's client and limiter: the same traffic rules apply.
- Encrypted chats (the default for one-to-one conversations) go through a WhatsApp-protocol
  device registered by Messenfeur; check that a new encrypted chat shows its messages, media and
  reactions, and that the device appears in the account's Messenger devices.
- Messenger has no conversation with oneself: exchanges need a counterpart the maintainer names.
- Encrypted history before the sign-in is not loaded (Meta's secure storage is not supported).

### Signal

- Messenfeur links as a device of the maintainer's account; the maintainer scans the code with
  the phone's own scanner. Never register the maintainer's number as primary.
- Live tests use Note to Self, unless the maintainer names a counterpart. Signal Desktop on the
  Mac is another linked device of the same account and shows those notes.
- Typing and Seen need a counterpart: Note to Self has neither.

### Telegram

- Needs API credentials in `android/local.properties` and a TDLib build
  (`scripts/tdlib-android.sh`). The maintainer enters the number and the code.
- Saved Messages is Note to Self. The official Telegram app is driven by the maintainer only.

### WhatsApp

- Linking is the person's act: the QR code or pairing code is shown, the maintainer scans or
  types it on the phone. Never automate WhatsApp on the phone.
- Exchanges need a counterpart the maintainer names; the chat with oneself works for one-sided
  checks.

### SMS and MMS

- Messenfeur must be the default SMS app to send; changing the role affects Google Messages RCS
  on that phone, so arrange it with the maintainer first and give the role back afterwards.
- MMS (pictures, group texts) needs mobile data. Check a picture shrunk to the carrier's limit
  and a group text to two numbers the maintainer names.

## On the Pixel

The usual device is the maintainer's Pixel connected over USB. Select it with
`adb -s <serial>` when several are attached.

```sh
adb devices -l
./android/gradlew -p android :app:assembleDebug
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n fr.messenfeur.debug/fr.messenfeur.app.MainActivity
```

- Install with `-r` to keep the local data and the signed-in sessions.
- Interface checks that need no account run in the demo build
  (`./gradlew :app:installDemo`, `fr.messenfeur.demo`), whose conversations are fictional.
- Before every input, check that the intended app is the focused window and that no
  notification covers the screen. A heads-up notification lies over the top of the app (on the
  Pixel, `ShadeTouchableRegionManager` in
  `dumpsys activity service com.android.systemui/.SystemUIService` reaches below y=210 while one
  is shown); a tap there opens the app that posted it.
- Taps: `adb shell input tap`. Press and hold: a stationary `adb shell input swipe`.
  `adb shell input draganddrop` holds briefly before dragging (voice locking and cancelling).
- Use current UI bounds (`uiautomator dump`) or a current screenshot for coordinates.
- Predictive back: start the swipe at the system edge; check commit and cancellation.
- Motion: record a short `adb shell screenrecord` of the surface and check intermediate frames in
  both directions, with and without the system's reduced-motion setting.
- Use synthetic text, photos and audio. Keep dumps, captures, logs and recordings that show real
  accounts out of the repository.

### Interface checks

| Area | Checks |
| --- | --- |
| Inbox and archive | Search, service labels, unread indicators, the requests list and its badge; archive from the long-press menu, find it in the archive, unarchive |
| Conversation | Opening transition, predictive back, swipe to reply, jump to a quoted message, jump to latest, long-press actions, the ⋮ menu opened then closed with back |
| Details | Profile photo enlarged; group members; Media and Links swiped both ways (only the tab content moves) |
| Gallery and voice | System photo picker from the composer; hold the mic and release into a draft; swipe left to cancel; swipe up to lock, then Stop |
| Settings | Theme (system, light, dark), color source, profile photos off and on, font family and weight surviving a restart; restore the original preferences afterwards |
| Appearance | Each rail (shared Instagram themes, Instagram themes, themes, bubbles, wallpapers, a photo); the preview; reset; the conversation over a wallpaper (transparent bars, the bubble gradient while scrolling) in light and dark |
| Spaces | Create from the inbox and from the move sheet, move a conversation, show one space, edit, reorder, delete (its conversations stay in the inbox) |
| New message | Each service's tab: search, contacts, group creation |
| Sign-in screens | Each service's screens, cancelled without signing in |

## Recording evidence

For each live check, note the date, the account (by role: "test account", "maintainer's
account", never a handle), the direction, the build, and what was seen. Never note passwords,
codes, tokens, private message content or phone numbers. Use marked synthetic messages
(`MF-TEST-<service>-<n>`).

## Evidence so far

| Scope | Evidence |
| --- | --- |
| Offline | Android JVM arrival tests (history, backfilled pages, new messages, delivery states); the Rust workspace; the Go wrapper (Instagram, Messenger, WhatsApp). |
| Instagram, live | Before 2026-12-01, with an earlier account (no longer used): direct text both ways, history pagination, foreground and background arrival with a notification, a read receipt, group creation and a group message, replies and reactions both ways, edit and unsend, a sent photo, a received sticker and GIF. 2026-12-01, with the test account: history of an existing thread; `MF-TEST-IG-1` sent from Messenfeur shown as sent in the second client; `FS-TEST-IG-2` from the second client arrived in Messenfeur in the background. Pending: voice and video sent, invitations accepted or deleted, server-side mute, blocking and membership changes, typing both ways. |
| Messenger | Offline (2026-12-03): Go tests of the inbox page, live updates (messages, reactions, edits, deletions, typing, seen), encrypted group ids, attachments and shares, encrypted messages; the core's handling of a Messenger session, inbox, typing and seen. Nothing exchanged live yet: sign-in needs the maintainer. |
| Signal | Offline: mappings in `core/crates/signal` and the core's handling in `core/crates/ffi/src/tests.rs`. 2026-11-30, linked to the maintainer's account: Note to Self both ways (text, reactions, edits, deletions both ways, a sent photo surviving a restart, a disappearing timer). Pending: received photo or voice, Signal Desktop, another person (typing, seen), calls, groups, discovery, history transfer, registration as primary. |
| Telegram | Offline: mappings and an update sequence. 2026-12-01, maintainer's account: chat lists, Saved Messages with a photo, `MF-TEST-TG-1` sent, `TG-TEST-2` received in the open conversation. Pending: media sent, background arrival, groups, another person (typing, seen). |
| WhatsApp | Offline: the Go wrapper's store and normalization, the mappings, the core's handling, a group message and history page with null lists. Live: see 2026-12-06 below. |
| Android interface | Redesign checks on the Pixel: search, themes, predictive back, reply and reaction controls, gallery, voice drafts, profile, group details, tabs, invitations, archive, group picker, fonts. 2026-12-03, demo build: the ⋮ menu closed with the back key and the back gesture (the conversation stays open); the gallery's search bar dark in the dark theme; picked photos waiting in the composer, removed, added again, then sent with a text in order; the Messenger and Instagram marks. |
| SMS (2026-12-06) | Pixel with two SIMs, the debug build as default SMS app for the test, the role given back afterwards. `MF-TEST-SMS-1` sent from SIM 1 to the secondary test number (delivered, received on SIM 2); `MF-TEST-SMS-2` answered from that conversation, sent from SIM 2 and received on SIM 1. MMS sending is offline-tested (PDU encoder) only. |
| WhatsApp (2026-12-06) | Linked with a pairing code typed in WhatsApp (stages logged: `primary_hello`, then success). History: direct chats and, after the null-list fix, group messages. Two voice messages to the secondary test number: the second (with the upload reference kept) plays in Messenfeur, and the copy saved from WhatsApp's servers is a valid Ogg Opus (48 kHz, mono, decoded by ffmpeg). Group `MF-TEST groupe` created with the secondary number, `MF-TEST-WA-GROUP-1` sent. Pending: a reply in the group, playback on the phone's WhatsApp. |
| Instagram (2026-12-06) | Test account: three ephemeral photos from the maintainer's account (view once, replay, kept) arrive in their conversation, not in an empty one; the kept one opens. A shared post and a shared reel open centred above their caption, and save to Pictures and Movies. |
| Saving and updates (2026-12-06) | Demo build: photo saved from the viewer and from a long press (Pictures/Messenfeur); wallpaper framing dragged and double-tapped without a crash. Release-signed build labelled 1.0.0-beta.0: the dialog offered v1.0.0-beta.1, the APK downloaded with its notification, passed the SHA-256 and signing checks, and installed after Android's permission; Messenfeur became its own installer. |
| iOS interface preview (2026-12-06) | Offline: iPhone 18 Pro simulator on iOS 27.0, with fictional conversations. Verified inbox filters, spaces surviving relaunch, the centered deletion alert and cancellation, the conversation contact pill and details, a composer draft and the photo picker, wallpaper cropping within the appearance preview, Signal threads and polls, message actions and an Instagram photo fixture. Both TDLib framework slices built, and 32 Rust FFI tests passed. The physical-device AltStore checks and [live service checks](ios-services.md) are pending. |
| iOS installation guide (2026-12-05) | Offline: English and French in WebKit and Chromium from 320 to 1366 px. The catalog populates the IPA links, the manual source address copies in Chromium, both QR codes decode to the matching guide, and GitHub links work as a fallback with JavaScript disabled. The handoff to AltStore and the hosted download remain to be tested on a device after deployment. |
