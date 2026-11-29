# Working in this repository

- Work on the current branch. Do not create branches or worktrees unless asked.
- Everything in the repository is written in English. The apps ship English (default) and French strings: every new string goes into both `values/` and `values-fr/` on Android, and into `Localizable.xcstrings` on iOS.
- Read `docs/architecture.md` before changing how the core, the apps or a service fit together.
- The Rust core (`core/`) owns the state shown to the user: accounts, conversations, messages, delivery states. The apps render it and never keep their own copy. A service whose transport only exists on a platform (SMS on Android) registers a `PlatformTransport` and imports its data into the core.
- Generated code is never committed: the Kotlin bindings are generated into `android/core/build/`, the Swift bindings and XCFramework by `scripts/core-ios.sh`, the Xcode project by `xcodegen`.
- Secrets never touch the disk unprotected and never reach logs: the database key is wrapped by the Android Keystore or kept in the iOS Keychain (this device only), passwords are never stored, tokens and message contents are never logged.
- Never bypass a service's own security: second factors, checkpoints, safety numbers, registration locks are shown to the person as they are.
- Instagram goes through `core/instagram-go`, a Go module wrapping the mautrix-meta library (instameow) behind a small C API (`mf_ig_*`, JSON in and out). Event handlers in Go must never take the client's main lock: instameow calls them synchronously while connecting. Sign-in calls use their own long-lived context. On Android the library is built with `-tags netcgo` (bionic resolver).
- Instagram's protocol reference is the private Direct-Docs repository (`/Volumes/DEV/repos/Direct-Docs` on the maintainer's machine). Do not copy its fixtures or extracts here; write independent test vectors.
- Keep three things apart in tests and in claims: state machines tested offline, doubles of a transport, and successes against the real services. Do not call a service integration working before it has exchanged real messages both ways.

- Include motion in new or changed Android UI. Use Material 3 motion and native gesture progress for panels, navigation, and state changes. Check both entry and exit, reversals and cancellation where applicable, and respect the system's reduced-motion setting. Verify the movement on a device when it is part of the requested behavior.

## Commands

```sh
cd core && cargo test --workspace                  # core unit tests
cd android && ./gradlew :app:assembleDebug         # builds the Rust core for Android too
cd android && ./gradlew :app:lintDebug :core:lintDebug :sms:lintDebug :designsystem:lintDebug
scripts/ios.sh                                     # core for iOS, Xcode project, simulator build
```

Tools live on the external `/Volumes/DEV` disk (see its README): JDK 21, Android SDK with platform 37.2 and NDK 30, Rust with the Android and iOS targets, cargo-ndk, Go 1.27, XcodeGen, Xcode 27.
