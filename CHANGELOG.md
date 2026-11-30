# Changelog

## Unreleased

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
