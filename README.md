# Messenfeur

<p align="center"><img src="docs/assets/img/banner.png" alt="Messenfeur — open-source messaging app for Android and iOS, with Signal, WhatsApp, Telegram, Messenger, Instagram and SMS in one inbox" width="1200"></p>

[Download for Android](https://github.com/jean-voila/Messenfeur/releases/latest) · [Install the iOS preview](https://jean-voila.github.io/Messenfeur/ios/) · [Website](https://jean-voila.github.io/Messenfeur/) · [FAQ](docs/FAQ.md) · [Privacy](docs/PRIVACY.md) · [Build from source](#build-and-contribute) · [Architecture](docs/architecture.md) · [Design](design/)

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-3437e0)](LICENSE)
[![Latest release](https://img.shields.io/github/v/release/jean-voila/Messenfeur?label=release&color=3437e0)](https://github.com/jean-voila/Messenfeur/releases/latest)
[![Android 10+](https://img.shields.io/badge/Android-10%2B-3437e0)](#install)
[![iOS 26+ preview](https://img.shields.io/badge/iOS%2026%2B-preview-8a8fb0)](#ios)
[![Status: beta](https://img.shields.io/badge/status-beta-d6ff3d?labelColor=05061c)](#status)
[![Build](https://github.com/jean-voila/Messenfeur/actions/workflows/build.yml/badge.svg)](https://github.com/jean-voila/Messenfeur/actions/workflows/build.yml)

<p align="center">
  <a href="https://github.com/jean-voila/Messenfeur"><img alt="Star Messenfeur on GitHub" src="https://img.shields.io/github/stars/jean-voila/Messenfeur?style=for-the-badge&logo=github&label=Star&color=3437e0"></a>
  <a href="https://buymeacoffee.com/jean_voila"><img alt="Buy Me A Coffee" src="https://img.shields.io/badge/Buy%20Me%20A%20Coffee-Support%20the%20project-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=black"></a>
</p>

Messenfeur is an open-source **messaging app for Android and iOS** that brings your
conversations from **Instagram**, **Signal**, **WhatsApp**, **Telegram**, **Messenger** and, on
Android, **SMS/MMS** into one inbox. It speaks each service's own protocol from your phone: there
is no Messenfeur server, no account to create and no tracking. The interface follows each
platform: Material 3 Expressive on Android, Liquid Glass with SwiftUI on iOS, in English and
French. The listed messaging features are available on Android. The [iOS preview](#ios) shows the native interface and local spaces.

## What it looks like

![Messenfeur inbox with spaces and Signal, Instagram, Telegram and WhatsApp conversations, a Signal conversation over a wave wallpaper with a photo, a reply, a voice message and reactions, an Instagram group, and conversation details, in illustrated phone frames](docs/assets/img/preview-conversations.png)

![Four Messenfeur conversations, each with its own theme: Great Wave, Red Fuji, Starry Night and Water Lilies, in illustrated phone frames](docs/assets/img/preview-themes.png)

![Messenfeur Signal group with a poll, new message picker with a tab per service, and settings with the six accounts, in illustrated phone frames](docs/assets/img/preview-everywhere.png)

These are screenshots of the app's demo build: the people, messages and pictures are fictional.
The phone frames are illustrations. Editable artwork is in [`design/`](design/).

## Features

- **One inbox.** Conversations from every service side by side, sorted by activity, with
  filters per service and your own spaces. The service is always visible: a badge on each avatar, its name under the
  conversation title and in the composer. A message never switches service silently.
- **Signal, natively.** Messenfeur links to your Signal account as a new device, as Signal
  Desktop and Molly do, or registers a phone number as its primary device. It speaks Signal's
  protocol (libsignal, through presage): end-to-end encryption, sealed sender, groups.
- **Instagram direct messages, without the feed.** Conversations, groups and message requests,
  through the library of the mautrix-meta bridge.
- **Messenger** (experimental), with a Facebook account, through the same library:
  conversations, groups, requests and the encrypted chats.
- **WhatsApp**, linked as a companion device of your phone, like WhatsApp Web, through
  [whatsmeow](https://github.com/tulir/whatsmeow), the library of the mautrix-whatsapp bridge.
- **Telegram**, through [TDLib](https://github.com/tdlib/td), Telegram's own client library:
  chats, groups, media and stickers.
- **SMS and MMS on Android**, as the default SMS app, with the system's message store as the
  source of truth.
- **Everything a conversation needs.** Replies, reactions, editing and deleting for everyone,
  photos, videos, GIFs, voice messages with their waveform and playback speed, typing
  indicators, read receipts and disappearing messages, wherever the service offers them. Photos,
  videos and files save to the phone's gallery or downloads in one tap.
- **Signal calls, polls and groups.** One-to-one voice and video calls with Signal's own
  calling engine, polls, groups you create and manage, and message requests.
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
- **Signal groups, polls and requests.** Create groups, rename them, describe them, change
  their picture and timer, add and remove people, choose admins, accept invitations, leave.
  Polls with one or several answers. Message requests from people you don't know, to accept,
  delete or block. Find people by phone number, privately through Signal's contact discovery, or by
  username. Payment notes and requests are shown; the amounts stay in Signal's wallet.
- **Instagram.** Sign-in the way Instagram's Android app does it, with Instagram's own second
  factors and checks; groups (create, rename, add and remove people, leave), stickers, shared
  posts and reels, mute, block. A persistent request limiter keeps traffic close to the
  official app's.
- **SMS/MMS.** Default SMS app role, sending and receiving, delivery reports, contact names.
- **Appearance.** Light and dark themes, the night-blue Nuit palette or your wallpaper's colors
  (Material You), a choice of typeface and weight for the interface and the messages.
- **Conversation themes.** Instagram's themes, synced with Instagram in Instagram conversations
  and usable on this device in any other; Messenfeur's own themes, bubble palettes and
  wallpapers, or a photo of yours.
- **Spaces.** Your own spaces (Work, Family…), each with an emoji or an icon and a color, to sort
  conversations from every service.
- **Background.** On Android, a foreground service keeps the services connected when the app is
  closed, since there is no server to wake it up.

</details>

### Compared with the official apps

| | The official apps | Messenfeur |
| --- | --- | --- |
| Signal, WhatsApp, Telegram, Messenger, Instagram | One app each | One app, each with its own protocol |
| SMS and MMS | The phone's messaging app | Yes, on Android |
| All of them in one inbox | No | Yes |
| Stories, feed, reels, channels, ads | Yes | No |
| Voice and video calls | Yes | One-to-one Signal calls |
| A server between you and the service | No | No |

## Install

Messenfeur is in beta. On an Android 10 or later phone:

1. Download the APK of the [latest release](https://github.com/jean-voila/Messenfeur/releases/latest).
2. Open it and allow the installation when Android asks.
3. Open Messenfeur and add your accounts in **Settings → Accounts**.

Updates install over the app and keep your accounts. Once a day, Messenfeur checks GitHub for a
new release and offers it in a dialog (**Settings → About → Updates** checks at any time). The
APK downloads in the background with a progress notification; Messenfeur checks its SHA-256 and
signing key, then Android's installer opens. Each release lists the SHA-256 of its APK and of the
signing certificate:
`98088bcb27743f417ffd34cfbb203b26d129a5d7093bed675716395cb3b98cbe`.

To connect Signal, open **Settings → Accounts → Link Signal** and scan the code with Signal on
your phone (**Settings → Linked devices → Link a new device**). If Signal runs on the same
phone, share the code to another screen and scan it there. Signal on the phone then offers to
transfer your message history.

### iOS

Install the iOS interface preview on an iPhone or iPad running iOS or iPadOS 26 or later using
AltStore Classic and a free Apple Account. The signature needs to be refreshed every seven days.
[Installation guide](https://jean-voila.github.io/Messenfeur/ios/) · [Guide en français](https://jean-voila.github.io/Messenfeur/ios/fr/)

This build includes local spaces and experimental account setup for Signal, Instagram, Messenger,
and WhatsApp. Telegram requires a configured build. See [iOS service parity](docs/ios-services.md)
for physical-device checks and platform limitations. [Report an issue](https://github.com/jean-voila/Messenfeur/issues)

## Status

Messenfeur is in beta: it is used every day, and some parts are still young.

| Service | Status | Evidence |
| --- | --- | --- |
| Signal | Tested | In daily use with a real account, linked as a device: messages both ways. Registration as a primary device is untested. |
| WhatsApp | Tested | Linked as a companion device with a pairing code: messages both ways, group history, a group created and a message sent in it, voice messages checked after a round trip through WhatsApp's servers. |
| Telegram | Tested | In daily use with a real account: messages both ways. |
| Instagram | Tested | Real exchanges: text both ways, groups, replies, reactions, edits, unsend, photos, notifications. |
| SMS and MMS | Tested | In daily use as the default SMS app; on a dual-SIM phone, texts both ways between the two SIMs, each sent from the SIM of its conversation. |
| Messenger | Experimental | Offline tests of the Go library and of the core's handling; no real messages exchanged yet. |
| iOS app | Interface preview | Built and run on an iPhone 18 Pro simulator. AltStore signing and installation on a physical device are pending. |

The shared core and the Go library have unit tests for storage, delivery states, every
service's mappings, disappearing messages, polls, calls and requests; the CI runs them on every
change ([docs/testing.md](docs/testing.md)).

Not supported yet: group calls and call links, calls outside Signal, sending payments
(Messenfeur has no wallet), editing who may change a group, invitation links, and full Android feature coverage on iOS.
Left out on purpose: stories on every service, Telegram channels and secret
chats, WhatsApp statuses, channels and broadcast lists.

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
- **Instagram and Messenger** go through the library of the
  [mautrix-meta](https://github.com/mautrix/meta) bridge, which reimplements their Android
  clients, built from Go and linked into the core. Messenger's encrypted chats use a
  WhatsApp-protocol device of their own.
- **WhatsApp** goes through [whatsmeow](https://github.com/tulir/whatsmeow), in the same Go
  library, as a companion device with its own encrypted store.
- **Telegram** goes through [TDLib](https://github.com/tdlib/td), loaded at run time and driven
  through its JSON interface. A build needs its own Telegram API credentials
  ([my.telegram.org](https://my.telegram.org)); without them, Telegram is hidden.
- **SMS/MMS** stays in the Android system provider; Messenfeur mirrors it.

See [docs/architecture.md](docs/architecture.md) for the decisions and the data flow.

</details>

<details>
<summary><b>Privacy</b></summary>

- There is no Messenfeur server, no analytics and no tracking. The app talks to each service's
  servers directly, and to the phone's SMS provider.
- Messages, keys and sessions are stored in an encrypted database. Its key is sealed by the
  Android Keystore (StrongBox when available) or kept in the iOS Keychain, on this device only,
  and excluded from backups.
- Passwords are never stored. Tokens and message contents never reach the logs.
- Second factors, captchas, safety numbers and registration locks are shown as the services
  present them; Messenfeur never works around them.
- Using Instagram, Messenger or WhatsApp from a third-party app is against Meta's terms: the
  service may ask the account to confirm its identity, or restrict it. Messenfeur is not made by,
  nor affiliated with, Signal, Meta, WhatsApp, Instagram, Telegram or Google.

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
protoc, XcodeGen, Xcode) and the working rules are listed in [AGENTS.md](AGENTS.md) and
[CONTRIBUTING.md](CONTRIBUTING.md); how a version is published is in
[docs/releasing.md](docs/releasing.md). The repository is written in English; the apps ship
English and French.

## Support

Messenfeur is free and has no ads, no tracking and no paid tier. If it is useful to you,
[star the repository](https://github.com/jean-voila/Messenfeur) or
[buy me a coffee](https://buymeacoffee.com/jean_voila). Both are also in the app, under
**Settings → Support**.

## License

[GNU Affero General Public License v3.0](LICENSE), as required by libsignal, presage,
RingRTC and mautrix-meta. whatsmeow is under the Mozilla Public License 2.0 and TDLib under the
Boost Software License 1.0.

## Credits

Messenfeur stands on [libsignal](https://github.com/signalapp/libsignal) by Signal,
[presage](https://github.com/whisperfish/presage) and
[libsignal-service-rs](https://github.com/whisperfish/libsignal-service-rs) by Whisperfish,
[mautrix-meta](https://github.com/mautrix/meta) by mautrix,
[whatsmeow](https://github.com/tulir/whatsmeow) by Tulir Asokan,
[TDLib](https://github.com/tdlib/td) by Telegram,
[RingRTC](https://github.com/signalapp/ringrtc) by Signal, and
[Molly](https://molly.im), whose behavior it follows for Signal. Typefaces:
[Google Sans Flex](https://fonts.google.com/specimen/Google+Sans+Flex),
[Bricolage Grotesque](https://fonts.google.com/specimen/Bricolage+Grotesque) and
[Outfit](https://fonts.google.com/specimen/Outfit).
