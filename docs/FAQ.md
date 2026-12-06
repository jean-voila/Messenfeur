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
Instagram's own checks as they are, and keeps its traffic close to the official app's. The same
goes for Messenger and WhatsApp, which are Meta's too.

**How do I connect WhatsApp?**
As with WhatsApp Web: Messenfeur shows a code, and you scan it with WhatsApp on your phone
(**Settings → Linked devices → Link a device**), or you type the pairing code Messenfeur shows.
WhatsApp keeps working on your phone, which stays the primary device.

**How do I connect Telegram?**
Type your phone number, then the code Telegram sends to your other devices or by SMS, and your
password if the account has one. Telegram keeps working everywhere else.

**How do I connect Messenger?**
Sign in with the Facebook account, on Meta's own sign-in screens. Encrypted chats come through a
device Messenfeur adds to the account.

**Do I need an account with Messenfeur?**
No. There is no Messenfeur account and no Messenfeur server.

## Messages

**Which features work on which service?**
The composer and the message menu only offer what the service allows. Every service but SMS
has replies, reactions, media and voice messages; editing and deleting for everyone follow each
service's rules. Signal and WhatsApp are end-to-end encrypted, as are Messenger's encrypted
chats. SMS has text and MMS media.

**What is left out?**
Stories, on every service, feeds and reels, Telegram channels and secret chats, WhatsApp
statuses, channels and broadcast lists.

**Can I call?**
On Signal, yes: one-to-one voice and video calls, with Signal's own calling engine. Group calls
are not there yet. Calls on the other services are not offered.

**Why does Android show a notification while Messenfeur runs in the background?**
The services keep their push channels for their own apps, and Messenfeur has no server to wake
it up. A foreground service keeps the connections open so messages arrive in time;
Android requires a visible notification for it. You can lower it in the system's notification
settings.

## Phones

**Which phones are supported?**
Android 10 or later on a 64-bit ARM phone (nearly every phone since 2017). The iOS preview
runs on iPhone and iPad with iOS or iPadOS 26 or later. See [iOS service parity](ios-services.md)
for the experimental account flows and physical-device checks.

**Where do I download it?**
On Android, open the APK from the [latest GitHub release](https://github.com/jean-voila/Messenfeur/releases/latest)
and allow the installation. On iOS, follow the [AltStore Classic guide](https://jean-voila.github.io/Messenfeur/ios/)
to install the preview using a free Apple Account.

**How do I update?**
On Android, Messenfeur checks GitHub once a day when it opens and shows a notification when a new version is
out. Install the new APK over the app: your accounts stay. Each release lists the SHA-256 of its
APK and of the signing certificate.

On iOS, install updates from AltStore Classic over the existing app, and refresh the signature
every seven days. [iOS update and refresh steps](https://jean-voila.github.io/Messenfeur/ios/#keep-title)
