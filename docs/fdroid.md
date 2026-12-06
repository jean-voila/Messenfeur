# F-Droid

How Messenfeur gets into F-Droid clients, and what is ready in this repository.

## What is ready

| Item | Where |
| --- | --- |
| Store texts in English and French (title, summary, description), Instagram direct messages first | [`fastlane/metadata/android/`](../fastlane/metadata/android/) |
| Icon, feature graphic and six phone screenshots, in English and French | `fastlane/metadata/android/{en-US,fr-FR}/images/`, built by [`design/build-store.js`](../design/build-store.js) |
| A changelog per `versionCode` (500 characters at most) | `fastlane/metadata/android/{en-US,fr-FR}/changelogs/<versionCode>.txt` |
| A build with Signal messaging and updates managed by F-Droid | `-Pmessenfeur.fdroid=true` ([`android/app/build.gradle.kts`](../android/app/build.gradle.kts)) |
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
ship the APK signed with Messenfeur's key. The `-Pmessenfeur.fdroid=true` build leaves out
RingRTC, Signal calls and the GitHub updater. It keeps Signal messaging. The F-Droid recipe skips
TDLib and does not provide Telegram API credentials, so Telegram is hidden.

1. Fork [fdroiddata](https://gitlab.com/fdroid/fdroiddata) on GitLab and add
   `metadata/fr.messenfeur.yml` from [the draft](fdroid/fr.messenfeur.yml), with the commit of
   the release tag.
2. Run `fdroid lint fr.messenfeur`, then `fdroid build -v -l fr.messenfeur` with
   [fdroidserver](https://f-droid.org/docs/Installing_the_Server_and_Repo_Tools/) (or let the
   merge request's CI do it), and fix what it reports.
3. Open the merge request with the "App inclusion" template, and answer the reviewers.
4. After the merge, the app appears in F-Droid within a few days. New tags are picked up by
   `UpdateCheckMode`.

F-Droid lists the app with the NonFreeNet anti-feature for Instagram, Messenger and WhatsApp.
