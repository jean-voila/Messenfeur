# Changelog

Every version of Messenfeur, newest first. Each section is published as the notes of its GitHub
release; its format is described in [docs/releasing.md](docs/releasing.md#release-notes).

## Unreleased

### Fixed
- Over a wallpaper, the shade at the bottom of a conversation no longer darkens the last messages.

## 1.0.0-beta.1 - 2026-12-04

The first public version: one Android app for Signal, WhatsApp, Telegram, Instagram, Messenger
and SMS, with each service's own protocol, no server and no tracking.

### Services

- **Signal**: links as a new device of your account (QR code, shareable to another screen), with
  the message history the phone sends, or registers a number as primary. Texts, photos, videos,
  voice messages, files, stickers, view-once media, replies, reactions, edits, deletion for
  everyone, receipts, typing, disappearing messages, polls, groups (creation and management),
  message requests, finding people by phone number or username, and one-to-one voice and video
  calls (RingRTC). Note to Self is the account's own conversation.
- **WhatsApp**: links as a companion device of your phone (QR code or pairing code), through
  whatsmeow. Texts, photos, videos, GIFs, voice messages, files and stickers both ways, view-once
  media, replies, reactions, edits, deletion for everyone, receipts, typing, disappearing
  messages, polls, the history the phone sends, contacts, mute and pin, and groups.
- **Telegram**: through TDLib, Telegram's own library. Chats and groups, media, voice messages,
  stickers (animated ones play), service messages, contacts, locations and polls; group members,
  roles and administration.
- **Instagram**: direct messages without the feed, signed in the way Instagram's Android app
  does it. Conversations, groups, message requests, replies, reactions, edits, unsending, photos,
  videos, voice messages, stickers, shared posts and reels, typing, seen, mute, and the
  conversation's shared theme. Every request goes through a limiter that keeps traffic close to
  the official app's.
- **Messenger** (experimental): sign in with a Facebook account through Meta's own screens.
  Inbox, history, requests, media, replies, reactions, edits, typing, seen, groups, and the
  encrypted chats through a device Messenfeur registers.
- **SMS and MMS**: as the default SMS app; pictures, videos and files by MMS, shrunk to the
  carrier's limit, and group texts.

### App

- One inbox for every service, with search, filters per service, pins, archive, mute, and your
  own spaces (Work, Family…) to sort conversations.
- Material 3 Expressive throughout, in English and French: swipe to reply, long-press actions,
  predictive back, a full-screen viewer, voice recording with lock and cancel and a waveform.
- Conversation themes: Instagram's themes, Messenfeur's themes, bubble palettes, wallpapers or a
  photo of yours, kept on the device.
- Light and dark themes, the Nuit palette or your wallpaper's colors, and a choice of typeface
  (Messenfeur UI by default).
- Messages and keys in an encrypted database whose key is held by the Android Keystore.
- Messenfeur checks GitHub for a new release once a day and shows a notification that opens it.

### Known limits

- The iOS app is coming soon: its code builds but has not been tested on a device yet.
- Messenger is experimental: it has not exchanged real messages yet.
- Not there yet: group calls, calls outside Signal, sending payments, invitation links. Left out
  on purpose: stories on every service, Telegram channels and secret chats, WhatsApp statuses,
  channels and broadcast lists.
