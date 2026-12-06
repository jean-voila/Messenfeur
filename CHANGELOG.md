# Changelog

Every version of Messenfeur, newest first. Each section is published as the notes of its GitHub
release; its format is described in [docs/releasing.md](docs/releasing.md#release-notes).

## Unreleased

### Added
- Experimental account setup on iOS for Instagram, Messenger, Signal and WhatsApp, with Telegram in builds configured with TDLib.
- An iPhone and iPad interface preview with local spaces and a guide to installing it with AltStore Classic.
- On iOS, conversations have a Liquid Glass contact header and actions menu, a media picker, a camera shortcut, stickers and voice drafts where services support them.
- An F-Droid build with Signal messaging and store-managed updates. Signal calls and Telegram are available in the GitHub edition.

### Fixed
- On iOS, the inbox and settings have more readable secondary text, and the local-data deletion alert has an explicit Cancel button.
- On iOS, the space editor wraps color and icon choices on narrow screens and improves contrast in the selection and space icons.
- On iOS, wallpaper images stay within their frame so the appearance preview’s message bubbles stay visible, and the photo picker is visible at the start of the wallpaper options.

## 1.0.0-beta.2 - 2026-12-06

Save what people send you, update from the app, and fixes for Instagram, WhatsApp, SMS and
wallpapers.

### Added
- A download button in the full-screen viewer and a Save action on long press: photos go to
  Pictures/Messenfeur, videos to Movies/Messenfeur and other files to Download/Messenfeur. Shared
  Instagram posts and reels can be saved from their viewer too. View-once media is never saved.
- Updates from the app: once a day Messenfeur looks for a new release and offers it in a dialog,
  downloads it in the background with a progress notification, checks its SHA-256 and signing
  key, and opens Android's installer. **Settings → About → Updates** checks at any time.
- **Settings → Support**: star the project on GitHub or buy me a coffee.
- A message that could not be sent shows why, under it.

### Fixed
- Shared Instagram reels and posts opened lower than the screen's middle, under their caption.
- Ephemeral Instagram photos and videos landed in an empty conversation of their own instead of
  the one they were sent in.
- WhatsApp group messages never appeared, in history or as they arrived, and brought no
  notification: every group message was dropped on its way to the inbox.
- WhatsApp voice messages recorded on some phones (Samsung among them) could not be played by
  the recipient: Messenfeur now writes the Ogg Opus file itself. Voice messages, photos and
  files sent from Messenfeur can be played, opened and saved again afterwards.
- With WhatsApp as the only account, Messenfeur now stays connected in the background and
  notifies new messages.
- A WhatsApp group can be created with a single other person, as WhatsApp allows.
- Linking WhatsApp with a phone number: the copied code included a dash that WhatsApp refuses,
  a new code is shown when WhatsApp asks for one, and an expired code says so.
- SMS could fail every time on dual-SIM phones set to ask for a SIM: Messenfeur sends from the
  SIM the conversation uses, or the default one.
- Moving or zooming a photo while framing a conversation wallpaper could close the app.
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
