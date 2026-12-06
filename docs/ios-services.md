# iOS service parity

The iOS build uses the same Rust core and statically linked Meta and WhatsApp Go library
as Android. The SwiftUI account screens call the existing service APIs. Only a synthetic
simulator fixture can be used as evidence for the UI until live checks have been recorded.

| Service | iOS path | Evidence still needed |
| --- | --- | --- |
| Instagram | Service-driven sign-in, foreground sync, shared posts, contact search and first messages | Real sign-in, challenges, delivery in both directions, typing and seen, shared themes and requests |
| Messenger | Service-driven sign-in and the shared encrypted transport | Real sign-in, encrypted chat and media in both directions, reconnect, typing and seen |
| Signal | Link a device by QR, contact search, foreground messages, local poll composer | Real linking and history transfer, all directions and receipts, primary-device registration, voice and video calls |
| WhatsApp | Link by QR or phone number, contact search and foreground messages | Pairing, history, delivery in both directions and receipts, Opus voice recording |
| Telegram | TDLib framework and optional app credentials, phone/code/password flow, foreground messages | The device and simulator slices build for iOS 26.0. Real sign-in, media, receipts and Opus voice recording remain open. |
| SMS and MMS | The native Messages composer can send a carrier message on supported hardware | A unified carrier inbox requires Apple's Default Carrier Messaging App entitlement and applicable EU eligibility. The personal-signing IPA has no such entitlement. |

## Telegram build

Build the two `tdjson.framework` slices with `scripts/tdlib-ios.sh`. The default output is
under `core/target/tdlib/ios`. Pass a different external work directory to that script
and set `TDLIB_IOS_DIR` to its `ios` subdirectory when building the app if needed.
The script needs CMake, Ninja, gperf, Perl, Python 3 and Xcode.
Use `TDLIB_IOS_SDKS=iphoneos` or `TDLIB_IOS_SDKS=iphonesimulator` to build one slice.

Set `TELEGRAM_API_ID` and `TELEGRAM_API_HASH` in the build environment for an authorized
Telegram app, then use `scripts/ios.sh`. The app takes these values from a generated build
resource. Never commit the generated resource or private test credentials. An IPA exposes
its embedded Telegram application credentials to anyone who can inspect the archive. Without
both values and a loadable TDLib framework, Telegram is hidden in Settings.

## iOS constraints

Account sync and typing can use the live connections while the app runs. iOS controls when
suspended apps get execution time. Android's permanent foreground service cannot be ported
as-is. A push strategy, a compatible signing configuration and physical device evidence are
needed to claim dependable background delivery.

[Apple background execution](https://developer.apple.com/documentation/backgroundtasks/choosing-background-strategies-for-your-app) · [Apple carrier messaging entitlement](https://developer.apple.com/documentation/bundleresources/entitlements/com.apple.developer.carrier-messaging-app)
