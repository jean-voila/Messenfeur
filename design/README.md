# Design

- [IDENTITY.md](IDENTITY.md): typeface, Nuit palette, logo, depth, shapes and rules for every visual.
- [`build-logo.py`](build-logo.py): the logo's geometry and effects. It writes `logo.svg` and
  `logo.png` (master on its white squircle), `logo-glyph.svg`, `logo-mono.svg`, the Android
  adaptive icon and notification icon, the iOS app icons (light, dark, tinted) and the website's
  `logo.svg` and `icon.png`. Run it with `uv run design/build-logo.py`: uv fetches Pillow and
  resvg-py, which render the SVG filters.
- [`build-artwork.js`](build-artwork.js): rebuilds the three Sketch documents below from native
  layers, the logo and the screenshots, and exports their PNGs.
- [`embed-font.py`](embed-font.py): embeds Google Sans Flex in a `.sketch` file, so the text
  renders with the right font on a Mac without the font installed.
- [`build-demo-pictures.js`](build-demo-pictures.js): draws the pictures of the demo build
  (`android/app/src/demo/assets/demo/`), saved as `messenfeur-demo-pictures.sketch`.

The Sketch documents are source files tracked in Git. They embed their screenshot layers and the
logo render. Keep the fonts, the palette, the phone frames and the frame sizes when replacing a
screenshot or a text.

## Screenshots

`docs/assets/img/screens/` holds the app's screens, also used by the website: `inbox`,
`conversation` (a Signal conversation), `group` (an Instagram group), `signal-group`, `details`,
`new` (new message) and `settings`. They come from the **demo build**, which has its own
application id (`fr.messenfeur.demo`), fills its own database with fictional conversations and
never connects to a service:

```sh
cd android && ./gradlew :app:installDemo
adb shell cmd locale set-app-locales fr.messenfeur.demo --locales en-US
adb shell am start -n fr.messenfeur.demo/fr.messenfeur.app.MainActivity
adb exec-out screencap -p > inbox.png
```

The status bar is then repainted in the app background with a neutral "9:41", so nothing of the
phone it was taken on remains. Check every capture for notifications before using it.

## README artwork

[`messenfeur-preview.sketch`](messenfeur-preview.sketch) contains three exportable frames:

| Frame | Size | Export |
| --- | --- | --- |
| `banner` | 1280 × 640 | [banner.png](../docs/assets/img/banner.png), also the GitHub social preview |
| `preview-conversations`: inbox, Signal conversation, Instagram group, details | 2400 × 1350 | [preview-conversations.png](../docs/assets/img/preview-conversations.png) |
| `preview-everywhere`: Signal group, new message, settings | 2400 × 1350 | [preview-everywhere.png](../docs/assets/img/preview-everywhere.png) |
| `preview-themes`: Great Wave, Red Fuji, Starry Night, Water Lilies | 2400 × 1350 | [preview-themes.png](../docs/assets/img/preview-themes.png) |

## Instagram artwork

[`messenfeur-instagram.sketch`](messenfeur-instagram.sketch) holds the same six panels in two
formats: `Stories` (1080 × 1920, text kept out of Instagram's top and bottom bars) and `Carousel`
(1080 × 1350 posts). The panels present the app, then the inbox, conversations, themes and
wallpapers, accounts, and availability: a plain description each, screenshots in phone frames
that bleed off the bottom edge, no numbering. `Stories` also has `story-beta`, which announces the
Android beta and leaves a band empty above Instagram's bottom bar for a link sticker, and `story-download`, the last story of the series: the logo and the name centred near the top, the lower part empty for a link sticker to the latest release. Social exports go outside the repository, with
`--context.output` (in `Stories/` and `Carousel/`).

## Store artwork

[`messenfeur-store.sketch`](messenfeur-store.sketch), built by [`build-store.js`](build-store.js)
(run like `build-artwork.js`, with `build-store.js` in the command), holds what F-Droid and
IzzyOnDroid show, in two pages, `en-US` and `fr-FR`: six phone screenshots (1080 × 1920, a title
and one sentence above the phones, Instagram direct messages first) and the `featureGraphic`
(1024 × 500). They are exported straight to `fastlane/metadata/android/<locale>/images/`. The
screens come from `docs/assets/img/screens/`, including `save`, `viewer` and `support`.

## Logo board

[`messenfeur-logo.sketch`](messenfeur-logo.sketch) lays out the renders of `build-logo.py` side
by side (master, iOS light and dark, round icon, Android foreground, one-color version). The
renders themselves come from the script: Sketch's SVG import drops the glow and the shadows.

## Rebuilding

From Sketch 2025.3 or later, with the repository path:

```sh
uv run design/build-logo.py
/Applications/Sketch.app/Contents/MacOS/sketchtool run-script \
  'eval(String(NSString.stringWithContentsOfFile_encoding_error(context.repository + "/design/build-artwork.js", 4, null)))' \
  --context='{"repository":"/path/to/Messenfeur","output":"/path/to/exports"}' \
  --without-activating=YES
python3 design/embed-font.py design/messenfeur-preview.sketch design/messenfeur-instagram.sketch
```

For direct edits, open the tracked Sketch source, duplicate a frame, replace its screenshot
layer or live text, and save it back here. To keep a direct edit when rebuilding, apply the same
change in the script.
