# Architecture

Messenfeur is one messaging app for several services. A shared core written in Rust holds
the conversations of every service; each platform has its own native interface on top of it.

```
┌──────────────────────────────┐   ┌──────────────────────────────┐
│ Android app (Kotlin)         │   │ iOS app (Swift)              │
│ Compose, Material 3          │   │ SwiftUI, Liquid Glass        │
│ Expressive, SMS/MMS module   │   │ Keychain                     │
│ Android Keystore             │   │                              │
└──────────────┬───────────────┘   └──────────────┬───────────────┘
               │ UniFFI (Kotlin + JNA)            │ UniFFI (Swift + XCFramework)
┌──────────────┴──────────────────────────────────┴───────────────┐
│ core/ (Rust)                                                     │
│  model   service-independent accounts, conversations, messages   │
│  store   SQLCipher database, one partition per account           │
│  engine  outgoing attempts, sequenced streams (pure, tested)     │
│  ffi     the interface both apps call                            │
│  instagram  wrapper of instagram-go (mautrix instameow, Go, C API)│
│  signal  presage + libsignal-service, one thread per account     │
│  telegram  TDLib (Telegram's library) through its JSON interface │
└──────────────────────────────────────────────────────────────────┘
```

## Decisions

| Topic | Decision | Why |
| --- | --- | --- |
| Shared code | Rust core with UniFFI bindings; native interfaces | The only reusable Signal client stack is in Rust (`libsignal`, `presage`). Protocols are written and tested once for both platforms. |
| License | AGPL-3.0 | Required by `libsignal` and `presage`. |
| Servers | None, ever | Android keeps its connections open in the foreground; iOS fetches when the app runs or the system grants background time. |
| Signal | Messenfeur links as a new device by default, as Signal Desktop and Molly do; registering a number as primary is offered too | Linking keeps the official app on the phone. Signal accepts a link only from its own camera scanner, so the code can be shared to another screen. |
| Signal stack | presage and libsignal-service, vendored with Messenfeur's additions (`core/vendor/README.md`), with contact discovery (CDSI); its SQLCipher store per account, next to Messenfeur's database | presage's store needs sqlx; both stores link whisperfish's libsqlite3-sys, so `rusqlite` follows its version. CDSI brings BoringSSL, so SQLCipher uses its pure Rust crypto provider instead of OpenSSL; the file format is the same. |
| Calls | RingRTC on Android, its signaling carried by the core as Signal call messages | RingRTC is what Signal and Molly use; it exists for Android and iOS. The core sends and receives the call messages and gives the identity keys and relays; the app runs the engine, the audio and the camera. One-to-one only. |
| Message history | The archive a phone uploads when it links Messenfeur ("transfer message history") is read frame by frame with libsignal's backup types | Messages arrive with their reactions, quotes and polls; attachments stay on Signal's CDN and load on demand like received ones. |
| Instagram | The library of the mautrix-meta bridge (instameow, Go, AGPL-3.0), built from `core/instagram-go` and linked into the core | It reimplements Instagram's Android client: the account center (CAA/Bloks) sign-in with Instagram's own second factors, the inbox, and the real-time stream. mautrix updates it as Instagram changes. Static archive on iOS, shared object on Android (Go has no static archives there). |
| Instagram traffic | Sync like the official app, from the local cache; every request through a limiter in `instagram-go` that persists across restarts and pauses after refusals | Bursts of requests at a fixed rhythm got an account flagged as automated. The cache already holds what was loaded once. |
| Telegram | TDLib, Telegram's official client library (C++, Boost licence), built from its sources at a pinned commit (`scripts/tdlib-android.sh`) as `libtdjson.so`, shipped next to the core and loaded at run time through its JSON interface | TDLib is what Telegram's own apps and most third-party clients use: it implements MTProto, the sign-in, the encrypted local database and the update stream, and Telegram maintains it. Loading it at run time keeps the core buildable and testable without it; a build without it, or without API credentials (`telegram.apiId`, `telegram.apiHash` in `android/local.properties`, from my.telegram.org), simply has no Telegram. Channels and secret chats are left out. |
| SMS/MMS | Android only, as the default SMS app | The system provider stays the source of truth; Messenfeur mirrors it into the core. RCS is not available to third-party apps. |
| Inbox | One inbox, filters per service | The service is always visible: badge on avatars, label under the title, name in the composer. A message never switches service silently. |
| iOS distribution | AltStore | The App Store would not accept an unofficial Instagram client. |

## State and data flow

- The core is the single source of truth for what the interface shows. The apps read the
  inbox and conversations from it and observe `CoreChange` notifications to refresh.
- An outgoing message is stored first (`Queued`), handed to its transport (`Sending`), then
  moves forward only (`Sent`, `Delivered`, `Read`) or fails visibly with a retry. A command
  without an answer before its deadline becomes `Uncertain` until its echo shows up.
- Incoming data from a platform store (the Android SMS provider) is imported by remote id
  (`sms:<id>`, `mms:<id>`), so re-imports and echoes of our own messages are recognized.
- Signal identifies a message by its author and sent timestamp; Messenfeur stores that pair as the
  remote id (`aci:timestamp`), chosen before sending, so quotes, reactions, receipts, edits and
  deletions find their target. A group's remote id is its public identifier
  (`group:<hex>`), never its master key. presage's futures are not `Send`: each account runs on
  its own thread with a single-threaded runtime, and its events are applied in order by one
  worker, as Instagram's are.
- Telegram names a message by its chat and its id in that chat; the core stores `chat:message`
  as the remote id. An outgoing message gets TDLib's temporary id in the response to
  `sendMessage`, which the core routes into the update stream so it is applied before the
  `updateMessageSendSucceeded` that gives the server's id.
- Disappearing messages count down from when they are read (received) or sent (the account's
  own); a thread in the core deletes them when their time is up.
- A sequenced service stream applies only contiguous changes and commits its cursor with
  them; a gap is fetched before the held changes are applied; an older snapshot generation
  is dropped.

## Local data and secrets

| Platform | Database | Key |
| --- | --- | --- |
| Android | `noBackupFilesDir/messenfeur.db` (SQLCipher) | 32 random bytes, sealed with AES-GCM by a Keystore key (StrongBox when available); backups and device transfer excluded. |
| iOS | `Application Support/Messenfeur/messenfeur.db` (SQLCipher), excluded from backups | 32 random bytes in the Keychain, `AfterFirstUnlockThisDeviceOnly`, not synchronized. |

If the key can no longer be read, the apps offer to delete the local data. Messages stay with
each service and SMS stay in the Android provider.

Media (photos, GIFs, stickers, voice, video) are stored as the service's references, not as
files. Telegram's references (`telegram-file:<account>:<file id>`) are downloaded by TDLib,
read into memory and deleted from its directory at once; TDLib's database is encrypted with a
random key kept in the account's secret. Signal's references hold the attachment pointer and its key (`signal-attachment:`); the
core downloads and decrypts them on demand and hands the bytes to Coil and Media3 in memory. The apps load them on demand and keep them in memory only: there is no unencrypted
disk cache. The core names what each message is (`ContentKind`); the apps put it into words in
the person's language.

## Repository

| Path | Content |
| --- | --- |
| `core/` | Rust workspace: `model`, `store`, `engine`, `instagram`, `signal`, `telegram`, `ffi`, and the `uniffi-bindgen` helper; `instagram-go/` is the Go module wrapping instameow behind a C API |
| `android/` | Gradle project: `app`, `core` (bindings + Keystore), `designsystem`, `sms` |
| `ios/` | `project.yml` for XcodeGen, the `Messenfeur` app sources, the `MessenfeurCore` Swift package |
| `scripts/` | Core builds for Android and iOS, iOS app build |
| `design/` | Identity (`IDENTITY.md`), logo geometry, Sketch sources and their build scripts |
| `docs/` | Website (GitHub Pages), FAQ, privacy, screenshots and README artwork |
