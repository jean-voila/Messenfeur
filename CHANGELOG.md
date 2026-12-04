# Changelog

## Unreleased

- New logo: two plump speech bubbles facing each other on a white tile, the front one lit by a
  lavender glow over electric blue, the back one in deep night blue. It is the launcher icon
  (with a themed version on Android 13 and later), the iOS icon in light, dark and tinted
  versions, the notification icon, and the website's and README's icon.
- Website, README, FAQ and privacy page cover all six services; store descriptions for Android
  (`fastlane/metadata`), a release guide (`docs/releasing.md`), and the CI installs protoc and
  Go and runs the Go library's tests.
- Conversation themes: a conversation's own Appearance page (from its ⋮ menu or its details)
  with a live preview and rails of Instagram's themes, Messenfeur's themes, bubble palettes and
  wallpapers (public-domain prints and paintings, gradients, or a photo kept encrypted on the
  device). Every choice stays on this device, for any service. Instagram conversations also get
  the shared rail: the theme everyone in the conversation sees, read from Instagram when the
  conversation opens and when it changes, and set from Messenfeur. The account's bubbles follow
  the theme's gradient down the screen, as on Instagram; over a wallpaper the bars give way to
  floating controls with a shadow, and the camera takes the theme's accent. Wallpapers show as
  the theme gives them; a switch dims them. One look is selected at a time: a theme chosen on this
  device replaces the shared one until it is chosen again, and "None" hides it.
- Spaces: sort conversations into your own spaces (Work, Family…) with an emoji or an icon and a
  color; the inbox shows one space or all of them, and the long-press menu moves a
  conversation.
- Messenfeur UI, the new default typeface, for the interface and the messages.
- A photo taken with the camera waits in the composer, like those from the gallery, until the
  send button; a waiting photo or video opens full screen when tapped.
- The message field says "Message", whatever the service, and is taller.
- The camera button steps aside from the first character typed, and the message field grows into
  its place.
- A photo chosen as a wallpaper is framed first: move and zoom it under a frame with the
  screen's proportions, and only that part is kept. The Photo choice comes right after "None".
- A long press lights exactly the pressed message (its quote, media and bubble, each with its own
  shape) instead of a wider rectangle around it.
- Media display is sturdier: pictures fall back to their preview, then offer to retry; videos,
  voice messages and stickers retry on a tap; a slow picture shows a loading indicator; received
  files open in another app; Telegram's animated stickers play (Lottie), and media Telegram had
  forgotten since an earlier session are fetched again from their message. Instagram's shared
  posts and reels show progress while their picture loads and drop it if it fails.
- Shared Instagram stories stay links, without their picture, as stories are not shown.
- Instagram notices stored before this version lose their trailing "Customize chat" too, and
  notices no longer get a "You:" prefix in the inbox.
- Fixed: a voice recording could keep running after the button was released; a long press in
  the inbox showed the row's corner twice behind the lifted row; on Instagram, a like on one of
  your messages counted as unread and its badge came back after the conversation was read.
- Conversations have a light smoke at the top, under the floating bar.
- Material 3 Expressive throughout: icon buttons (back, ⋮, inbox actions, banners, the viewer's
  close) sit in filled circles; dialogs confirm with a filled button, in the error colors when the
  action deletes, leaves or blocks; the new-message button is lighter, with a dark pencil.
- Instagram notices no longer end with "Customize chat". The Media and Links tabs of a
  conversation's details are a pager: both are loaded, and the next page follows the finger.
  Fixed: the service badge was cut off on the details' picture; a long press in the inbox
  vibrated twice and drew mismatched corners; the recording time was dark on a dark field; the
  inbox's header buttons had different sizes; icon buttons changed shape when pressed.
- Dark theme: the accent is a light periwinkle with dark navy on it, so selected buttons, the
  camera and filled controls keep a strong contrast.
- Messenger: sign in with a Facebook account through Meta's own screens (Messenger Lite for
  Android, in the mautrix-meta library that Instagram uses). Inbox, history, requests, texts,
  photos, videos, voice messages, files, stickers, replies, reactions, edits, unsending, typing,
  seen, mute and groups; encrypted chats through a device Messenfeur registers, with their media
  loaded on demand. Offline tests only so far.
- SMS: pictures, videos and files are sent by MMS, shrunk to the carrier's limit, and a text to
  several people goes as a group MMS.
- Settings: theme (system, light, dark) with Material 3 Expressive connected buttons, and a
  switch to hide profile photos everywhere.
- Typing is sent and shown on Instagram; every service's tests now include typing and seen.
- Photos being sent show blurred with a loading indicator until they are uploaded; Instagram
  retries a refused upload once and falls back to its other upload path.
- Fixed: the app closed when the message menu was dismissed with back; WhatsApp's pairing code
  was shown garbled (now in groups of four); videos sent on WhatsApp had no preview; the
  Instagram chip was squeezed in New message; Telegram's New message had no contacts and no group
  creation; some Signal contacts had no picture (the phone's contact photo is used); WhatsApp
  business messages (buttons, lists, templates) showed as unsupported; swiping between Media and
  Links moved the whole details page.
- The "not the default SMS app" banner can be dismissed.
- Photos and videos picked from the gallery wait in the composer, on a panel above the field, and
  leave with the send button together with the text; each can be removed, and a tile adds more.
  The gallery's search bar follows the app's theme.
- Service marks: Messenger's blue bubble on white, and Instagram's current gradient.
- Project: a testing guide with the feature matrix every service goes through
  ([docs/testing.md](docs/testing.md)), issue and pull request templates, a shorter AGENTS.md, and
  Git hooks that refuse private account terms in commits.

- WhatsApp: Messenfeur links as a companion device of the phone (QR code, shareable to another
  screen, or a pairing code typed in WhatsApp), through whatsmeow built into the same Go library
  as Instagram. Its store is an SQLite database encrypted with Adiantum under a key kept in the
  account's secret. Texts, photos, videos, GIFs, voice messages (Opus), files and stickers both
  ways (stickers sent again from the recent ones), view-once media, replies, reactions, edits,
  deletion for everyone (others' messages for group admins), receipts, reads elsewhere, typing,
  disappearing messages, polls, the history the phone sends, contacts, mute and pin synced, and
  groups (members, admins, title, description, picture, creation, leaving). Offline tests only:
  nothing was exchanged with WhatsApp yet.
- Telegram: service messages (someone joined Telegram, members added or removed, title and
  photo changes, pins, timers, video chats, gifts) are shown as events in the person's language
  instead of "cannot show this message yet"; contacts, locations, dice, games, checklists and
  expired media are shown too. Photos, videos, GIFs, voice messages, audio and files are sent with
  the input types of the TDLib version Messenfeur builds (they were refused), voice messages are
  recorded in Opus as Telegram requires, and stickers can be sent from the installed and recent
  sets. Groups show their members and roles; admins can rename, describe, change the picture, add
  and remove people, make admins, delete others' messages, and the owner can hand the group over.
- Groups on Signal, WhatsApp and Telegram share one details screen: roles (owner, admin), the
  changes the account may make, and leaving. Signal gift badges and shared contacts are shown.
- The inbox's long-press menu lifts the conversation above the screen with its actions next to
  it, like a message's reactions, with predictive back; it can also mark a conversation read.
  GIFs play in place, silently; animated stickers show their still picture; events are pills.

- Signal: one-to-one voice and video calls (RingRTC), polls, group creation and management,
  message requests, finding people by phone number (contact discovery) or username, payment
  notes, and the message history the phone sends when Messenfeur is linked. These still have to
  be exercised with a linked account.
- Voice messages show their waveform. The app uses a deeper Nuit blue. Message text follows the
  typeface chosen in Settings, a step bolder (Google Sans Flex rounded by default). The launcher
  icon shows the logo again. Messenfeur shows no stories.
- Signal linking survives leaving Messenfeur to scan the code (the connection service keeps it
  running), shows a new code when Signal ends an unscanned one, and its errors name Signal, not
  Instagram. Connecting a linked account no longer waits forever on the database, which froze
  the end of the link and every start with a Signal account.
- Signal: the account's own conversation is Note to Self, with a note for avatar and no call
  buttons. Deletions made for the account on its other devices apply here, an edited message
  keeps answering to the ids of its revisions (reactions, deletions), and sent photos are
  fetched again from Signal after a restart instead of relying on the picker's temporary
  address.
- Signal: a conversation whose person's profile had to be fetched showed the raw Signal id,
  without a name or picture (the description task panicked on a state borrow). Profiles are
  fetched once the message stream is up and are bounded in time, contacts are synced from the
  storage service when none are stored, and conversations are described again when the phone
  asks for a storage service sync.

- Signal: link Messenfeur as a new device of a Signal account (QR code, shareable to another
  screen) or register a number as primary; texts, media, voice, stickers and view-once media
  received, replies, reactions, edits, deletion for everyone, delivery and read receipts, reads
  on other devices, typing indicators and disappearing messages; contacts and groups from the
  account. Live exchanges are still to be verified.
- New identity: the Nuit palette (acid night blue) for the logo, the launcher icon, the website
  and the README artwork, and a demo build for screenshots. The app keeps its own colors.
- Instagram: sharing sheets, stickers and a persistent request limiter.
- Android: the messaging experience rebuilt with Material 3 Expressive.
