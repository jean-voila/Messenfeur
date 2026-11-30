# FAQ

## Accounts

**Does Messenfeur replace the Signal app?**
Not by default. Messenfeur links to your Signal account as a new device, as Signal Desktop and
Molly do: Signal keeps working on your phone, and new messages appear in both. You can instead
register a phone number with Messenfeur as its primary device; Signal then stops working on the
phone that had that number.

**How do I link Signal when it runs on the same phone?**
Signal links a device by scanning its code with the camera; it does not accept a link opened
from another app. In Messenfeur, tap **Share the code**, send it to another screen (a computer,
a tablet), and scan it there with Signal: **Settings → Linked devices → Link a new device**.

**Does my Signal history come with the link?**
Yes, if you choose it. After you scan the code, Signal on your phone asks whether to transfer
your message history; Messenfeur then downloads the encrypted archive the phone prepares and
adds your recent conversations. Photos and files load when you open them.

**Can Instagram restrict my account?**
Using a third-party app is against Meta's terms. Instagram may ask you to confirm it's you, or
restrict the account. Messenfeur signs in the way Instagram's Android app does, shows
Instagram's own checks as they are, and keeps its traffic close to the official app's.

**Do I need an account with Messenfeur?**
No. There is no Messenfeur account and no Messenfeur server.

## Messages

**Which features work on which service?**
The composer and the message menu only offer what the service allows. Signal and Instagram
have replies, reactions, editing, deleting for everyone, media and voice messages; Signal adds
end-to-end encryption, disappearing messages and read receipts both ways. SMS has text and MMS
media.

**Can I call?**
On Signal, yes: one-to-one voice and video calls, with Signal's own calling engine. Group calls
are not there yet. Instagram and SMS calls are not offered.

**Why does Android show a notification while Messenfeur runs in the background?**
Signal and Instagram keep their push channels for their own apps, and Messenfeur has no server
to wake it up. A foreground service keeps the connections open so messages arrive in time;
Android requires a visible notification for it. You can lower it in the system's notification
settings.

## Phones

**Which phones are supported?**
Android 10 or later on ARM64 or x86_64. iOS 26 or later, through AltStore, once released.

**Is there a release?**
Not yet: Messenfeur is in early development and built from source.
