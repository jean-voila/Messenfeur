# Privacy

Messenfeur has no server, no analytics and no tracking.

## What the app talks to

- **Signal's servers**, with Signal's protocol (libsignal), when a Signal account is linked or
  registered.
- **Instagram's and Messenger's servers**, the way their Android apps do, when an account is
  signed in.
- **WhatsApp's servers**, with WhatsApp's protocol, as a linked device, when a WhatsApp account
  is linked.
- **Telegram's servers**, through TDLib, Telegram's own library, when a Telegram account is
  signed in.
- **The phone's SMS and MMS provider**, on Android, when Messenfeur is the default SMS app.
- **Signal's captcha page**, only while registering a number, when Signal asks for it.
- **GitHub**, on Android, once a day when the app opens, to read the list of Messenfeur's releases
  (`api.github.com`). Nothing about you or your accounts is sent; when a newer version is out,
  a notification links to its page.

## Installing the iOS preview

The installation guide and catalog are hosted on GitHub Pages and the IPA is hosted on GitHub
Releases. The Apple Account used to sign the IPA is entered in the installer. The Messenfeur
site and app do not collect it. See [AltStore’s privacy policy](https://altstore.io/privacy).

## What stays on the phone

- Messages, contacts, keys and sessions, in an encrypted database (SQLCipher). Its key is 32
  random bytes, sealed by the Android Keystore (StrongBox when available) or kept in the iOS
  Keychain for this device only. The database is excluded from backups and device transfers.
- Each Signal account keeps its keys, sessions, contacts and groups in its own encrypted
  database, opened with a random passphrase stored in the main database. WhatsApp and Messenger's
  encrypted chats keep theirs in databases encrypted with Adiantum, under random keys stored the
  same way; Telegram's database is TDLib's, encrypted with a random key stored the same way.
- Pictures and files from Signal are downloaded and decrypted in memory when shown; they are not
  written to disk.

## What is never kept or sent

- Passwords are never stored. The Instagram password goes encrypted to Instagram at sign-in;
  Telegram's password, if the account has one, goes to Telegram through TDLib.
- Tokens, keys and message contents never reach the logs.
- Nothing is sent to the developers of Messenfeur.

## Deleting your data

Settings → Sign out removes an account and everything Messenfeur kept for it; for a linked
Signal device, it also unlinks the device from the account. Settings → Delete local data removes
the database and its key. Messages stay with each service, and SMS stay in the Android provider.
