# Visual identity

Messenfeur's identity follows the app: Material 3 Expressive on Android, Liquid Glass on iOS,
dark first, an acid night blue, and the rounded Google Sans Flex already shipped in the app
(`android/designsystem/src/main/res/font/google_sans_flex.ttf`). It belongs to the Feur family
with Spotifeur: same typeface, same grammar of depth and shapes; the color and the logo make the
difference. Every visual (logo, banner, mockups, story, website) uses only what is on this page.

## Typography

One family: **Google Sans Flex** (variable, axes `wght`, `wdth`, `opsz`, `ROND`), the same as
Spotifeur's identity. Web fallback: Roboto Flex, then the system sans-serif.

| Role | Setting | Size (at 1x) | Tracking |
| --- | --- | --- | --- |
| Wordmark "Messenfeur" | `wght 750–780`, `ROND 100` | as needed | −2% |
| Display / headlines | `wght 700`, `ROND 100` | 48–76 | −2% |
| Titles | `wght 600`, `ROND 100` | 22–28 | −1% |
| Labels, buttons | `wght 500–650`, `ROND 100` | 14–34 | 0 |
| Body text | `wght 400–450`, `ROND 0` | 16–31 | 0 |
| Code | JetBrains Mono 400 | 14 | 0 |

`ROND 100` (fully rounded terminals) is used for anything that reads as brand or interface; long
body text uses `ROND 0`. The name is always written **Messenfeur**: capital M, nothing else
capitalized, never split. In the app, the typeface can be changed in Settings; Messenfeur UI
is the default.

## Colors: Nuit

Nuit is an **acid night blue**. The night surfaces come from the Feur family's night blue, as
in the last Spotifeur stories (Skibidisong, `design/spotifeur-skibidisong.sketch` in Spotifeur):
`#05061C` background, `#0D0F33` surface, `#1A1D4A` raised, `#14177A` → `#080A3A` shapes,
`#2C3170` hairlines, `#474C86` bezels, `#ECEEFB` and `#B7BBDD` text. On that night, the brand
color is electric: a periwinkle that holds 7.5:1 on the background, an ultramarine for filled
shapes, and an acid lime that appears once.

| Token | Dark | Light | Use |
| --- | --- | --- | --- |
| `background` | `#05061C` | `#F6F6FF` | Page and artboard background |
| `surface` | `#0D0F33` | `#FFFFFF` | Cards, panels, list rows |
| `raised` | `#1A1D4A` | `#E3E4F6` | Raised elements, phone frames |
| `primary` (acid blue) | `#8C96FF` | `#3437E0` | Brand color, main buttons, labels on visuals |
| `primary-strong` (ultramarine) | `#2B2FD6` | `#2B2FD6` | Filled shapes |
| `primary-bright` | `#C3C8FF` | `#DFE1FF` | Highlights |
| `container` | `#14177A` | `#DFE1FF` | Large background shapes (top of their gradient) |
| `deep` | `#080A3A` | `#10137A` | Bottom of shape gradients |
| `accent` (acid lime) | `#D6FF3D` | `#4E6100` on `#D6FF3D` | One accent per composition, never dominant |
| `on-background` | `#ECEEFB` | `#0B0D2E` | Main text |
| `on-surface-variant` | `#B7BBDD` | `#45486A` | Secondary text |
| `outline` | `#2C3170` | `#C5C7E3` | Hairlines, borders |
| `bezel` | `#474C86` | `#75789C` | Phone frame border on visuals |

The app uses a quieter variant of Nuit, for long reading on a phone: in dark mode the surfaces
are a neutral graphite (`#111114` background, containers `#19191D` to `#333338`), not night
blue; the blue is a light periwinkle with dark navy on it in dark mode (`#BCC2FF` on `#0E1477`,
so selected controls stay crisp), `#2A2DC0` with white in light mode, and the account's own
bubbles are a dark ultramarine (`#2125AE` dark). The full Material 3 schemes are in
`android/designsystem/src/main/kotlin/fr/messenfeur/designsystem/Color.kt` (`NuitDark`,
`NuitLight`); iOS uses the `Nuit`, `AccentColor`, `BubbleMine` and `LaunchBackground` assets.
The tokens above are for the icons and the visuals; the logo's own colors are in its section.

Rules:

- Blue carries the brand. The lime accent appears at most once per composition, in a small
  shape (a pill on visuals); the logo has none. Avatars and badges stay blue.
- Gradients only between neighbouring tokens of one hue (`container` → `deep`,
  `primary-bright` → `primary`), running from the top left, never inside cards.
- Services keep their own colors on their badges (Signal blue, Instagram gradient, SMS teal):
  they name the service, they are not the brand.
- With "Wallpaper" colors, Android's Material You replaces the palette in the app; visuals always
  use Nuit.

## Logo

Two plump speech bubbles face each other on a white tile, in the spirit of the gradient icons
Android's own apps adopted in 2026 (Google Messages, Phone, Contacts): a white ground, deep blues
in front, light falling from the top. The front bubble speaks from the lower left; a lavender glow
(`#D9CCFF`) at its top melts into electric ultramarine (`#4C57FF` → `#2F36E4`). The back bubble,
deep night blue (`#232AC8` → `#10137A`), answers from the upper right and takes the front
bubble's soft shadow. Each outline is a superellipse (exponent 2.7), between a circle and a
squircle, with a tapered tail.

- Master: `logo.svg` and `logo.png` (1024 × 1024, on its white squircle), `logo-glyph.svg`
  (transparent), `logo-mono.svg` (one color, a gap between the bubbles), all generated by
  [`build-logo.py`](build-logo.py) from the geometry (`uv run design/build-logo.py`). Edit the
  script, never the outputs.
- Effects: the glow, a white sheen from the top left, a faint light rim along the top edge, the
  shadow the front bubble casts on the back one, and a soft blue shadow under both on the tile.
  They are SVG filters, so Sketch and Android get the PNG renders of the script.
- Android adaptive icon: a white tile (`ic_launcher_background.xml`), the glyph as a PNG per
  density (`mipmap-*/ic_launcher_foreground.png`), its tail tips 33 dp from the centre, on the
  66 dp safe circle; the monochrome layer (`ic_launcher_monochrome.xml`) is the themed icon of
  Android 13 and later.
- iOS: `AppIcon.appiconset`, full-bleed squares (iOS applies its own corners): light on the white
  tile, dark on transparency (the system draws the dark tile), tinted in grays.
- Website and README: `docs/assets/img/icon.png`, the glyph on a white disc.
- Notification icon: the one-color glyph, white.
- Readable at 48 px; one idea, no text. Not a variant of a service's logo: no Signal outline
  bubble, no Instagram camera, no Messenger lightning bolt, no Google Messages pill.

## Depth

Depth comes from Material 3 Expressive elevation, not realism:

- **Stacked shapes:** large round bubbles (with or without their tail), each a step lighter
  than the one below.
- **Soft shadows:** large blur, low opacity, black, offset downward.
- **Light from the top left:** shape gradients go lighter top left, darker bottom right.
- **Flat cards:** boxes with text have one solid `surface` fill, a 2 px `outline` hairline and a
  soft shadow.
- No glass on visuals (Liquid Glass stays in the iOS app), no chrome, no bevel, no grain, no glow.
  The logo is the exception: its glow and sheen are part of the mark.

## Shapes

- **Bubble**: a circle with a tapered tail, the logo's motif and the main background shape.
- **Pill** and **squircle** (corner radius 28–32 at phone scale).
- The app's own Material 3 Expressive shapes (cookie avatars for groups, wavy progress) appear
  only inside screenshots.

## Writing on visuals

Plain description, no slogans. The banner carries the name, "Open-source messaging app for
Android and iOS", "Signal · WhatsApp · Telegram · Messenger · Instagram · SMS" and an inbox screenshot. Mockup
labels name the screen ("Inbox", "Signal", "Settings"). Story and carousel text is in English.

Screenshots come from the demo build (`./gradlew :app:installDemo`): fictional people, invented
messages and drawn pictures, the interface in English, a neutral status bar ("9:41"). No real
account appears on any visual.

## Sizes

| Asset | Size | Format |
| --- | --- | --- |
| Logo master | 1024 × 1024 | SVG + PNG |
| iOS icon | 1024 × 1024 | PNG, no transparency |
| Website / README icon | 512 × 512, round | PNG |
| GitHub social preview / README banner | 1280 × 640 | PNG |
| Mockups | 2400 × 1350 each | PNG |
| Instagram story | 1080 × 1920 | PNG |
| Instagram carousel | 1080 × 1350 per slide | PNG |
