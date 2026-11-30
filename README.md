# Messenfeur

<p align="center"><img src="docs/assets/img/banner.png" alt="Messenfeur — open-source messaging app for Android and iOS, with Signal, Instagram and SMS in one inbox" width="1200"></p>

[Website](docs/index.html) · [FAQ](docs/FAQ.md) · [Privacy](docs/PRIVACY.md) · [Build from source](#build-and-contribute) · [Architecture](docs/architecture.md) · [Design](design/)

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-3437e0)](LICENSE)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3437e0)](#install)
[![iOS 26+](https://img.shields.io/badge/iOS-26%2B-3437e0)](#install)
[![Status: early development](https://img.shields.io/badge/status-early%20development-d6ff3d?labelColor=05061c)](#status)

Messenfeur is an open-source **messaging app for Android and iOS** that brings your
conversations from **Signal**, **Instagram** and, on Android, **SMS/MMS** into one inbox. It
speaks each service's own protocol from your phone: there is no Messenfeur server, no account to
create and no tracking. The interface follows each platform: Material 3 Expressive on Android,
Liquid Glass with SwiftUI on iOS, in English and French.

## What it looks like

![Messenfeur inbox with Signal, Instagram and SMS conversations, a Signal conversation with a photo, a reply, a voice message with its waveform and reactions, an Instagram group, and conversation details, in illustrated phone frames](docs/assets/img/preview-conversations.png)

![Messenfeur Signal group with a poll, new message picker with Signal contacts, and settings with the three accounts, in illustrated phone frames](docs/assets/img/preview-everywhere.png)

These are screenshots of the app's demo build: the people, messages and pictures are fictional.
The phone frames are illustrations. Editable artwork is in [`design/`](design/).

## Features

- **One inbox.** Signal, Instagram and SMS conversations side by side, sorted by activity, with
  filters per service. The service is always visible: a badge on each avatar, its name under the
  conversation title and in the composer. A message never switches service silently.
- **Signal, natively.** Messenfeur links to your Signal account as a new device, as Signal
  Desktop and Molly do, or registers a phone number as its primary device. It speaks Signal's
  protocol (libsignal, through presage): end-to-end encryption, sealed sender, groups.
- **Instagram direct messages, without the feed.** Conversations, groups and message requests,
  through the library of the mautrix-meta bridge.
- **SMS and MMS on Android**, as the default SMS app, with the system's message store as the
  source of truth.
- **Everything a conversation needs.** Replies, reactions, editing and deleting for everyone,
  photos, videos, GIFs, voice messages with their waveform and playback speed, typing
  indicators, read receipts and disappearing messages, wherever the service offers them.
- **Signal calls, polls and stories.** One-to-one voice and video calls with Signal's own
  calling engine, polls, stories, groups you create and manage, and message requests.
- **Private by design.** Messages and keys stay on the phone, in an encrypted database whose key
  is held by the Android Keystore or the iOS Keychain. Pictures from encrypted services are
  decrypted in memory and never written to disk.

<details>
<summary><b>All features</b></summary>

- **Inbox.** Search across services, pinned conversations, archive, mute, unread counts, swipe
  and long-press actions, message requests (Instagram).
- **Conversation.** Swipe to reply, quoted replies that jump to the original, animated
  long-press actions, emoji reactions, edit and unsend, jump to the latest message, predictive
  back.
- **Media.** The system photo picker inside the composer, voice recording with lock and cancel
  gestures and a playable draft, a full-screen viewer for photos and videos, view-once media
  where the service has it.
- **Signal.** Link with a QR code (shareable to another screen when Signal runs on the same
  phone), bringing your recent message history from the phone if you choose to, or register a
  number with Signal's captcha page and verification code. Contacts and groups synced from the
  account, names and profile pictures, replies, reactions, edits, deletion for everyone, read
  and delivery receipts both ways, reads on your other devices, typing indicators both ways,
  stickers and view-once media received, link previews, a disappearing-message timer per
  conversation, blocking.
- **Signal calls.** One-to-one voice and video calls through RingRTC, Signal's calling engine:
  over the lock screen when they ring, speaker, mute, camera switch, and every call in the
  conversation and on your other devices.
- **Signal groups, polls, stories and requests.** Create groups, rename them, describe them,
  change their picture and timer, add and remove people, choose admins, accept invitations,
  leave. Polls with one or several answers. Stories from your contacts, with replies, and your
  own text or photo stories. Message requests from people you don't know, to accept, delete or
  block. Find people by phone number, privately through Signal's contact discovery, or by
  username. Payment notes and requests are shown; the amounts stay in Signal's wallet.
- **Instagram.** Sign-in the way Instagram's Android app does it, with Instagram's own second
  factors and checks; groups (create, rename, add and remove people, leave), stickers, shared
  posts and reels, mute, block. A persistent request limiter keeps traffic close to the
  official app's.
- **SMS/MMS.** Default SMS app role, sending and receiving, delivery reports, contact names.
- **Appearance.** Light and dark themes, the app's own palette or your wallpaper's colors (Material
  You), a choice of typeface and weight.
- **Background.** On Android, a foreground service keeps the services connected when the app is
  closed, since there is no server to wake it up.

</details>

### Compared with the official apps

| | Signal app | Instagram app | Messenfeur |
| --- | --- | --- | --- |
| Signal conversations, end-to-end encrypted | Yes | No | Yes, with Signal's protocol |
| Instagram direct messages | No | Yes | Yes |
| SMS and MMS | No | No | Yes, on Android |
| All of them in one inbox | No | No | Yes |
| Feed, reels, Instagram stories, ads | No | Yes | No |
| Voice and video calls | Yes | Yes | One-to-one Signal calls |
| Stories | Yes | Yes | Signal stories |
| A server between you and the service | No | No | No |

## Install

There is no release yet. Messenfeur is built from source for now (see below). Releases will
come as an APK for Android 10 and later, and for iOS 26 and later through AltStore.

To connect Signal, open **Settings → Accounts → Link Signal** and scan the code with Signal on
your phone (**Settings → Linked devices → Link a new device**). If Signal runs on the same
phone, share the code to another screen and scan it there. Signal on the phone then offers to
transfer your message history.

## Status

Messenfeur is in early development. What is verified, and how:

| Area | Evidence |
| --- | --- |
| Shared core | Rust unit tests: storage, outgoing states, sequenced streams, Signal and Instagram mapping, disappearing messages, polls, stories, calls, requests, the history archive reader |
| Instagram | Real exchanges on a Pixel: text both ways, groups, replies, reactions, edits, unsend, photos, notifications |
| Signal | Offline tests of the protocol mapping and of the core's handling; linking reaches Signal's provisioning service and shows its code on a Pixel. Messages, calls, groups, polls, stories, discovery and the history transfer are implemented and still have to be exercised with a linked account. Registration as a primary device is implemented and untested. |
| SMS | Interface checks; a live SMS test waits for a separate test phone |
| iOS | Builds; the Signal interface is not on iOS yet |

Not supported yet: group calls and call links, sending payments (Messenfeur has no wallet),
editing who may change a group, invitation links, and the Signal interface on iOS.

## Technical details

<details>
<summary><b>How it works</b></summary>

A shared core written in Rust holds the conversations of every service; each platform has its
own native interface on top of it, through UniFFI bindings.

- **Signal** goes through [presage](https://github.com/whisperfish/presage) and
  [libsignal-service-rs](https://github.com/whisperfish/libsignal-service-rs), on top of
  Signal's [libsignal](https://github.com/signalapp/libsignal). Each Signal account has its own
  encrypted store (SQLCipher) for its keys, sessions, contacts and groups. Calls go through
  [RingRTC](https://github.com/signalapp/ringrtc), Signal's calling library.
- **Instagram** goes through the library of the
  [mautrix-meta](https://github.com/mautrix/meta) bridge, which reimplements Instagram's Android
  client, built from Go and linked into the core.
- **SMS/MMS** stays in the Android system provider; Messenfeur mirrors it.

See [docs/architecture.md](docs/architecture.md) for the decisions and the data flow.

</details>

<details>
<summary><b>Privacy</b></summary>

- There is no Messenfeur server, no analytics and no tracking. The app talks to Signal's and
  Instagram's servers directly, and to the phone's SMS provider.
- Messages, keys and sessions are stored in an encrypted database. Its key is sealed by the
  Android Keystore (StrongBox when available) or kept in the iOS Keychain, on this device only,
  and excluded from backups.
- Passwords are never stored. Tokens and message contents never reach the logs.
- Second factors, captchas, safety numbers and registration locks are shown as the services
  present them; Messenfeur never works around them.
- Using Instagram from a third-party app is against Meta's terms: Instagram may ask the account
  to confirm its identity, or restrict it. Messenfeur is not made by Signal, Meta or Instagram.

See [docs/PRIVACY.md](docs/PRIVACY.md).

</details>

## Build and contribute

```sh
cd core && cargo test --workspace                   # core unit tests
cd android && ./gradlew :app:assembleDebug          # Android app, with the Rust core
cd android && ./gradlew :app:installDemo            # demo build with fictional conversations
scripts/ios.sh                                      # core for iOS, Xcode project, simulator build
```

The tools (JDK 21, Android SDK and NDK, Rust with the Android and iOS targets, cargo-ndk, Go,
XcodeGen, Xcode) and the working rules are listed in [AGENTS.md](AGENTS.md). The repository is
written in English; the apps ship English and French.

## License

[GNU Affero General Public License v3.0](LICENSE), as required by libsignal, presage,
RingRTC and mautrix-meta.

## Credits

Messenfeur stands on [libsignal](https://github.com/signalapp/libsignal) by Signal,
[presage](https://github.com/whisperfish/presage) and
[libsignal-service-rs](https://github.com/whisperfish/libsignal-service-rs) by Whisperfish,
[mautrix-meta](https://github.com/mautrix/meta) by mautrix,
[RingRTC](https://github.com/signalapp/ringrtc) by Signal, and
[Molly](https://molly.im), whose behavior it follows for Signal. Typefaces:
[Google Sans Flex](https://fonts.google.com/specimen/Google+Sans+Flex) for the interface and
[Inter](https://rsms.me/inter/) for messages.
