# F-Droid

How Messenfeur gets into F-Droid clients, and what is ready in this repository.

## What is ready

| Item | Where |
| --- | --- |
| Store texts in English and French (title, summary, description), Instagram direct messages first | [`fastlane/metadata/android/`](../fastlane/metadata/android/) |
| Icon, feature graphic and six phone screenshots, in English and French | `fastlane/metadata/android/{en-US,fr-FR}/images/`, built by [`design/build-store.js`](../design/build-store.js) |
| A changelog per `versionCode` (500 characters at most) | `fastlane/metadata/android/{en-US,fr-FR}/changelogs/<versionCode>.txt` |
| A build without the GitHub updater and without the install permission | `-Pmessenfeur.selfUpdate=false` ([`android/app/build.gradle.kts`](../android/app/build.gradle.kts)) |
| A draft of F-Droid's metadata file | [`docs/fdroid/fr.messenfeur.yml`](fdroid/fr.messenfeur.yml) |

F-Droid reads the fastlane folder from the tagged commit: texts and screenshots are updated by
committing them, not in F-Droid.

## Two ways in

### IzzyOnDroid (the GitHub APK, quickest)

[IzzyOnDroid](https://apt.izzysoft.de/fdroid/) is an F-Droid repository that ships the APK
published on GitHub, signed with Messenfeur's own key. Its users add the repository in their
F-Droid client (or use Neo Store, Droid-ify, Obtainium). Because the APK is the same as the
GitHub one, the app's own updater and IzzyOnDroid's updates agree on the signature.

1. Check the [inclusion criteria](https://apt.izzysoft.de/fdroid/index/info): free license,
   APK attached to GitHub releases, fastlane metadata in the repository, no proprietary
   libraries or trackers. The APK is over 100 MB: say so in the request, IzzyOnDroid asks
   about large APKs.
2. Open a request at [IzzyOnDroid's repository](https://gitlab.com/IzzyOnDroid/repo/-/issues)
   with the template "Request for Packaging", giving the GitHub repository, the release page,
   the package name `fr.messenfeur`, and the anti-feature NonFreeNet (Meta's services and
   Telegram).
3. Answer the review (IzzyOnDroid scans the APK for libraries and permissions). Once
   accepted, each GitHub release is picked up automatically.

### F-Droid's main repository (built by F-Droid from source)

F-Droid builds the app itself from the tagged source and signs it with its own key, unless the
build is [reproducible](https://f-droid.org/docs/Reproducible_Builds/), in which case it can
ship the APK signed with Messenfeur's key. An F-Droid build has no GitHub updater
(`messenfeur.selfUpdate=false`): F-Droid updates it.

1. Fork [fdroiddata](https://gitlab.com/fdroid/fdroiddata) on GitLab and add
   `metadata/fr.messenfeur.yml` from [the draft](fdroid/fr.messenfeur.yml), with the commit of
   the release tag.
2. Run `fdroid lint fr.messenfeur`, then `fdroid build -v -l fr.messenfeur` with
   [fdroidserver](https://f-droid.org/docs/Installing_the_Server_and_Repo_Tools/) (or let the
   merge request's CI do it), and fix what it reports.
3. Open the merge request with the "App inclusion" template, and answer the reviewers.
4. After the merge, the app appears in F-Droid within a few days. New tags are picked up by
   `UpdateCheckMode`.

Before step 1, three points need a decision, because F-Droid builds everything from source
and accepts no secrets:

- **Signal calls (RingRTC).** `org.signal:ringrtc-android` is a prebuilt library from
  Signal's own Maven repository, which F-Droid does not use. Either the recipe builds RingRTC
  and its WebRTC from source (very large, and long for F-Droid's build servers), or the F-Droid
  build leaves calls out.
- **Telegram.** The build needs Telegram API credentials. F-Droid cannot hold secrets: either
  they are written in the public recipe, as other open-source Telegram clients do, or the
  F-Droid build has no Telegram. The project's rule today keeps them out of public files.
- **Build time.** TDLib, the Rust core and the Go library are built from source in the same
  job; TDLib alone takes most of it.

F-Droid also lists the app with the NonFreeNet anti-feature (Instagram, Messenger, WhatsApp,
Telegram), shown to its users before they install.
