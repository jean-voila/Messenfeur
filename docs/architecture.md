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
│  (next)  signal (libsignal + presage)                            │
└──────────────────────────────────────────────────────────────────┘
```

## Decisions

| Topic | Decision | Why |
| --- | --- | --- |
| Shared code | Rust core with UniFFI bindings; native interfaces | The only reusable Signal client stack is in Rust (`libsignal`, `presage`). Protocols are written and tested once for both platforms. |
| License | AGPL-3.0 | Required by `libsignal` and `presage`. |
| Servers | None, ever | Android keeps its connections open in the foreground; iOS fetches when the app runs or the system grants background time. |
| Signal | Messenfeur registers as the primary device | It replaces the official Signal app on that number. |
| Instagram | The library of the mautrix-meta bridge (instameow, Go, AGPL-3.0), built from `core/instagram-go` and linked into the core | It reimplements Instagram's Android client: the account center (CAA/Bloks) sign-in with Instagram's own second factors, the inbox, and the real-time stream. mautrix updates it as Instagram changes. Static archive on iOS, shared object on Android (Go has no static archives there). |
| Instagram traffic | Sync like the official app, from the local cache; every request through a limiter in `instagram-go` that persists across restarts and pauses after refusals | Bursts of requests at a fixed rhythm got an account flagged as automated. The cache already holds what was loaded once. |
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
files. The apps load them on demand and keep them in memory only: there is no unencrypted
disk cache. The core names what each message is (`ContentKind`); the apps put it into words in
the person's language.

## Repository

| Path | Content |
| --- | --- |
| `core/` | Rust workspace: `model`, `store`, `engine`, `instagram`, `ffi`, and the `uniffi-bindgen` helper; `instagram-go/` is the Go module wrapping instameow behind a C API |
| `android/` | Gradle project: `app`, `core` (bindings + Keystore), `designsystem`, `sms` |
| `ios/` | `project.yml` for XcodeGen, the `Messenfeur` app sources, the `MessenfeurCore` Swift package |
| `scripts/` | Core builds for Android and iOS, iOS app build |
| `design/` | Identity and design system sources (to come) |
