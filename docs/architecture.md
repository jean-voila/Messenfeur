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
│  instagram  wrapper of instagram-go (mautrix-meta, Go, C API):   │
│             Instagram and Messenger                              │
│  signal  presage + libsignal-service, one thread per account     │
│  telegram  TDLib (Telegram's library) through its JSON interface │
│  whatsapp  whatsmeow (Go), in the same Go library as Instagram    │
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
| Messenger | The same mautrix-meta library, signing in as Messenger Lite for Android (Meta's own screens, step by step) and syncing the lightspeed inbox; encrypted chats through a WhatsApp-protocol device it registers, with its store next to the database | One Go client serves Instagram and Messenger: the core applies the same events to both, and the request limiter covers both. Encrypted history from before the sign-in is not loaded. |
| Instagram traffic | Sync like the official app, from the local cache; every request through a limiter in `instagram-go` that persists across restarts and pauses after refusals | Bursts of requests at a fixed rhythm got an account flagged as automated. The cache already holds what was loaded once. |
| Telegram | TDLib, Telegram's official client library (C++, Boost licence), built from its sources at a pinned commit (`scripts/tdlib-android.sh`) as `libtdjson.so`, shipped next to the core and loaded at run time through its JSON interface | TDLib is what Telegram's own apps and most third-party clients use: it implements MTProto, the sign-in, the encrypted local database and the update stream, and Telegram maintains it. Loading it at run time keeps the core buildable and testable without it; a build without it, or without API credentials (`telegram.apiId`, `telegram.apiHash` in `android/local.properties`, from my.telegram.org), simply has no Telegram. Channels and secret chats are left out. |
| WhatsApp | Messenfeur links as a companion device, like WhatsApp Web: a QR code scanned with the phone, or a pairing code typed in WhatsApp. The protocol is whatsmeow's (Go, MPL-2.0), the library of the mautrix-whatsapp bridge, in `core/instagram-go/whatsapp` | A process can hold only one Go runtime, so WhatsApp lives in Instagram's Go library. whatsmeow's store (keys, sessions, contacts) is SQLite through github.com/ncruces/go-sqlite3 (SQLite translated to pure Go, no second C SQLite next to SQLCipher), encrypted page by page with its Adiantum VFS under a random key kept in the account's secret. Calls are not available: whatsmeow has no media engine. |
| SMS/MMS | Android only, as the default SMS app | The system provider stays the source of truth; Messenfeur mirrors it into the core. RCS is not available to third-party apps. |
| Inbox | One inbox, filters per service | The service is always visible: badge on avatars, label under the title, name in the composer. A message never switches service silently. |
| Conversation themes | The core holds the catalogs (Instagram's themes as Instagram gives them, Messenfeur's themes, palettes and wallpapers) and works out each conversation's look in both appearances; the apps draw it | One definition for both apps. A look has three parts (theme, bubbles, wallpaper); each comes from this device's choice, then the theme chosen on this device, then the service's shared theme. Only a shared theme reaches the service. |
| Instagram themes | Read and set through Instagram's app API with the account's app session: the catalog (`direct_v2/selectable_themes/`), a thread's theme (`direct_v2/threads/<id>/`, read when the conversation opens, at most every six hours, and after an admin message), `set_theme` to change it; through the limiter | The web inbox Messenfeur syncs carries no theme. Theme backgrounds are downloaded once and kept encrypted in the database, like the person's own wallpaper photos. The catalog comes in the light appearance; each theme's alternative is its dark variant. |
| Spaces | Local to the device, in the core's database; a conversation is in at most one space | Spaces sort conversations of every service; no service knows them. |
| iOS distribution | An IPA that each user signs in AltStore Classic with a free Apple Account | The iOS preview has experimental account setup. See [the iOS service status](ios-services.md) for verification and platform limits. |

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
- WhatsApp names a message by its id, chosen by the sender: the core picks it before sending
  (`3EB0…`, as WhatsApp's own clients do), so echoes, receipts, reactions, edits and deletions
  find it. People are named by their phone number's address when WhatsApp gives it, not by
  their "LID", so a conversation keeps one id. Media are stored as `whatsapp-media:` references
  (path and keys), downloaded and decrypted by the core on demand; the small JPEG WhatsApp sends
  with a photo or sticker travels in a `whatsapp-thumb:` reference.
- Events (someone joined, members added, a group renamed) are stored with their kind, the names
  of the people concerned and a value; the apps put them into words in the person's language.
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
random key kept in the account's secret. TDLib forgets the ids of files it no longer holds: a load it refuses reads the
message again, and the stored reference takes the new id. Animated stickers (TGS) are gzipped
Lottie, drawn by Lottie on Android. Signal's references hold the attachment pointer and its key (`signal-attachment:`); the
core downloads and decrypts them on demand and hands the bytes to Coil and Media3 in memory. The apps load them on demand and keep them in memory only: there is no unencrypted
disk cache. The core names what each message is (`ContentKind`); the apps put it into words in
the person's language.

## Repository

| Path | Content |
| --- | --- |
| `core/` | Rust workspace: `model`, `store`, `engine`, `instagram`, `signal`, `telegram`, `whatsapp`, `ffi`, and the `uniffi-bindgen` helper; `instagram-go/` is the Go module wrapping instameow and, in `whatsapp/`, whatsmeow, behind a C API (`mf_ig_*`, `mf_wa_*`) |
| `android/` | Gradle project: `app`, `core` (bindings + Keystore), `designsystem`, `sms` |
| `ios/` | `project.yml` for XcodeGen, the `Messenfeur` app sources, the `MessenfeurCore` Swift package |
| `scripts/` | Core builds for Android and iOS, iOS app build |
| `design/` | Identity (`IDENTITY.md`), logo geometry, Sketch sources and their build scripts; `wallpapers/`, the public-domain wallpapers both apps bundle (`CREDITS.md`) |
| `docs/` | Website (GitHub Pages), FAQ, privacy, screenshots and README artwork |
