// Run inside Sketch with sketchtool run-script and context.repository set to the root:
//
//   /Applications/Sketch.app/Contents/MacOS/sketchtool run-script \
//     'eval(String(NSString.stringWithContentsOfFile_encoding_error(context.repository + "/design/build-artwork.js", 4, null)))' \
//     --context='{"repository":"/path/to/Messenfeur"}' --without-activating=YES
//
// Rebuilds, from native layers, the logo renders, the screenshots in docs/assets/img/screens/
// and the palette of design/IDENTITY.md:
//   design/messenfeur-preview.sketch    banner and two mockups -> docs/assets/img/*.png
//   design/messenfeur-instagram.sketch  stories and carousel   -> exported only with context.output
//   design/messenfeur-logo.sketch       logo board (renders of design/build-logo.py, run it first)
// Then run design/embed-font.py on each document.
(() => {
const sketch = require('sketch/dom');
const root = context.repository;
if (!root) throw new Error('Pass the repository path in --context as {"repository":"/path/to/Messenfeur"}');
Mocha.sharedRuntime().loadFrameworkWithName_inDirectory('CoreText', '/System/Library/Frameworks');
CTFontManagerRegisterFontsForURL(NSURL.fileURLWithPath(root + '/android/designsystem/src/main/res/font/google_sans_flex.ttf'), 1, null);

const C = {
  night: '#05061C', surface: '#0D0F33', raised: '#1A1D4A', container: '#14177A', deep: '#080A3A',
  shape: '#2A3290', ultramarine: '#2B2FD6', acid: '#8C96FF', bright: '#C3C8FF', lime: '#D6FF3D',
  text: '#ECEEFB', secondary: '#B7BBDD', outline: '#2C3170', bezel: '#474C86',
};
const R = (x, y, w, h) => new sketch.Rectangle(x, y, w, h);

function newDocument(name) {
  const doc = new sketch.Document();
  doc.colorSpace = sketch.Document.ColorSpace.sRGB;
  doc.pages[0].name = name;
  Object.keys(C).forEach(key => doc.colors.push({name: key, color: C[key]}));
  return doc;
}
function gradient(a, b, from, to) {
  return {fillType: 'Gradient', gradient: {gradientType: 'Linear', from: from || {x: 0, y: 0}, to: to || {x: 1, y: 1},
    stops: [{position: 0, color: a}, {position: 1, color: b}]}};
}
function rectangle(parent, name, x, y, w, h, radius, fill, extra) {
  return new sketch.ShapePath({parent, name, frame: R(x, y, w, h),
    style: Object.assign({fills: [fill], borders: [], corners: {radii: radius}}, extra || {})});
}
// The logo's motif: a round speech bubble whose tail leaves it at `tail` radians.
function bubblePath(size, tail) {
  const r = size * 0.36, c = size / 2, p = (radius, angle) => [c + radius * Math.cos(angle), c + radius * Math.sin(angle)];
  const start = p(r, tail + 0.36), end = p(r, tail - 0.36), tip = p(r * 1.38, tail + 0.04);
  const outer = p(r * 1.04, tail - 0.08), inner = p(r * 1.04, tail + 0.16);
  return 'M' + start + ' A' + r + ' ' + r + ' 0 1 1 ' + end + ' Q' + outer + ' ' + tip + ' Q' + inner + ' ' + start + ' Z';
}
function bubble(parent, name, x, y, size, tail, fill, shadow) {
  const shape = sketch.ShapePath.fromSVGPath(bubblePath(size, tail).replace(/,/g, ' '));
  shape.parent = parent; shape.name = name; shape.frame = R(x, y, size, size);
  shape.style = {fills: [fill], borders: [], shadows: shadow === false ? [] : [{color: '#00000040', blur: 60, x: 0, y: 24}]};
  return shape;
}
function text(parent, name, value, x, y, size, color, weight, width, align, roundness) {
  const layer = new sketch.Text({parent, name, text: value, frame: R(x, y, width || 1000, size * 1.5),
    fixedWidth: Boolean(width), style: {fontFamily: 'Google Sans Flex', fontSize: size, lineHeight: Math.round(size * 1.22),
      textColor: color, alignment: align || 'left', kerning: size >= 60 ? -size * 0.02 : 0}});
  const axes = layer.style.fontAxes;
  if (!axes) throw new Error('Google Sans Flex was not loaded');
  axes.Roundness.value = roundness === undefined ? 100 : roundness;
  axes.Weight.value = weight || 500;
  if (axes['Optical Size']) axes['Optical Size'].value = Math.min(size, 144);
  layer.style.fontAxes = axes;
  if (!width) layer.adjustToFit();
  layer.name = name;
  return layer;
}
// The logo's glow and shadows need SVG filters, which Sketch's SVG import drops: its layers are
// the PNGs that design/build-logo.py renders (run it first).
function logo(parent, x, y, size) {
  return new sketch.Image({parent, name: 'Logo', image: root + '/design/logo.png', frame: R(x, y, size, size)});
}
function board(page, name, w, h, x, y, fill) {
  const b = new sketch.Group({parent: page, name, groupBehavior: sketch.GroupBehavior.Frame, frame: R(x, y, w, h),
    style: {fills: [fill || C.night]}, exportFormats: [{fileFormat: 'png', size: '1x'}, {fileFormat: 'png', size: '2x'}]});
  const mask = rectangle(b, 'Canvas mask', 0, 0, w, h, 0, fill || C.night);
  mask.masksSiblings = true;
  mask.maskMode = sketch.Layer.MaskMode.Outline;
  return b;
}
// A phone, drawn flat: the screenshot keeps its 1080 x 2410 ratio.
function phone(parent, label, file, x, y, screenWidth) {
  const scale = screenWidth / 440, bezel = 12 * scale, h = screenWidth * 2410 / 1080;
  const g = new sketch.Group({parent, name: 'Phone / ' + label, frame: R(x, y, screenWidth + 24 * scale, h + 24 * scale)});
  rectangle(g, 'Frame', 0, 0, screenWidth + 24 * scale, h + 24 * scale, 60 * scale, C.raised, {
    borders: [{color: C.bezel, thickness: 2 * scale, position: 'Inside'}],
    shadows: [{color: '#00000080', blur: 44 * scale, x: 0, y: 26 * scale}]});
  rectangle(g, 'Inner bezel', 4 * scale, 4 * scale, screenWidth + 16 * scale, h + 16 * scale, 56 * scale, '#02030E');
  const clip = rectangle(g, 'Screen mask', bezel, bezel, screenWidth, h, 48 * scale, '#000000');
  clip.masksSiblings = true; clip.maskMode = sketch.Layer.MaskMode.Outline;
  new sketch.Image({parent: g, name: 'Screenshot / ' + file + '.jpg', image: root + '/docs/assets/img/screens/' + file + '.jpg',
    frame: R(bezel, bezel, screenWidth, h)});
  return g;
}
// A label under a phone, as the app's filled buttons look in the dark theme: light periwinkle,
// night blue text, centered on the pill's height.
function pill(parent, label, x, y, w) {
  const h = 64;
  rectangle(parent, 'Label background / ' + label, x, y, w, h, h / 2, C.bright);
  const layer = text(parent, 'Label / ' + label, label, x, y, 30, C.container, 650, w, 'center');
  // One line: its box is the line height, centered on the pill.
  const line = Math.round(30 * 1.22);
  layer.frame = R(x, y + (h - line) / 2, w, line);
}
function backgroundShapes(b, w, h, mirrored) {
  const bg = new sketch.Group({parent: b, name: 'Background / Bubbles'});
  const s = Math.max(w, h);
  bubble(bg, 'Bubble / Large', mirrored ? w - s * 0.42 : -s * 0.16, h - s * 0.36, s * 0.62, mirrored ? Math.PI * 0.27 : Math.PI * 0.73, gradient(C.container, C.deep));
  bubble(bg, 'Bubble / Corner', mirrored ? -s * 0.12 : w - s * 0.3, -s * 0.2, s * 0.46, mirrored ? Math.PI * 0.73 : Math.PI * 0.27, gradient(C.shape, C.deep));
  return bg;
}

// README artwork

const preview = newDocument('README artwork');
const page = preview.pages[0];

const banner = board(page, 'banner', 1280, 640, 0, 0);
backgroundShapes(banner, 1280, 640, false);
rectangle(banner, 'Lime accent', 1150, 520, 120, 36, 18, C.lime).transform.rotation = -24;
logo(banner, 76, 228, 148);
text(banner, 'Name', 'Messenfeur', 262, 212, 92, C.text, 780);
text(banner, 'Description', 'Open-source messaging app for Android and iOS', 266, 336, 27, C.secondary, 500);
text(banner, 'Services', 'Signal · WhatsApp · Telegram · Messenger · Instagram · SMS', 266, 383, 22, C.acid, 550);
phone(banner, 'Inbox', 'inbox', 930, 40, 236);

function mockup(name, files, labels, x, y, mirrored) {
  const b = board(page, name, 2400, 1350, x, y);
  backgroundShapes(b, 2400, 1350, mirrored);
  logo(b, 88, 60, 76);
  text(b, 'Name', 'Messenfeur', 186, 66, 58, C.text, 750);
  const count = files.length, width = 440, gap = 112, total = count * (width + 24 * width / 440) + (count - 1) * gap;
  const left = (2400 - total) / 2;
  files.forEach((file, i) => {
    const px = left + i * (width + 24 + gap), py = (i % 2 === (mirrored ? 1 : 0)) ? 175 : 215;
    phone(b, labels[i], file, px, py, width);
    pill(b, labels[i], px + 62, 1250, 340);
  });
  rectangle(b, 'Lime accent', mirrored ? 60 : 2250, mirrored ? 1230 : 1180, 150, 46, 23, C.lime).transform.rotation = mirrored ? 20 : -20;
  return b;
}
mockup('preview-conversations', ['inbox', 'conversation', 'group', 'details'], ['Inbox', 'Signal', 'Instagram group', 'Details'], 0, 840, false);
mockup('preview-everywhere', ['signal-group', 'new', 'settings'], ['Signal group', 'New message', 'Settings'], 2600, 840, true);
mockup('preview-themes', ['conversation', 'theme-fuji', 'theme-starry', 'theme-lilies'], ['Great Wave', 'Red Fuji', 'Starry Night', 'Water Lilies'], 0, 2390, false);

preview.save(root + '/design/messenfeur-preview.sketch', error => {
  if (error) throw error;
  page.layers.forEach(b => sketch.export(b, {output: root + '/docs/assets/img', formats: 'png', scales: '1', overwriting: true}));
});

// Instagram stories and carousel: the same panels, in story (1080 x 1920) and post (1080 x 1350)
// formats. Plain descriptions and screenshots; no numbering.

const panels = [
  {name: 'intro', title: 'Messenfeur', body: 'An open-source messaging app for Android and iOS.',
    services: true, files: ['inbox', 'conversation']},
  {name: 'inbox', title: 'One inbox', body: 'Conversations from every service in one list, with a filter per service and your own spaces.',
    files: ['inbox']},
  {name: 'conversations', title: 'Conversations', body: 'Replies, reactions, photos, voice messages, polls and groups, on every service that has them.',
    files: ['signal-group', 'group']},
  {name: 'themes', title: 'Themes and wallpapers', body: 'Each conversation can have its own theme, bubble colors or wallpaper.',
    files: ['theme-fuji', 'theme-lilies']},
  {name: 'accounts', title: 'Accounts', body: 'Each service connects from the app. There is no Messenfeur account and no Messenfeur server: messages stay encrypted on the phone.',
    files: ['settings', 'new']},
  {name: 'availability', title: 'Free and open source', body: 'Android: beta, on GitHub. iOS: coming soon. Licensed under the AGPL-3.0.',
    link: 'github.com/jean-voila/Messenfeur', files: []},
];
const SERVICES = 'Instagram · Signal · WhatsApp · Telegram · Messenger · SMS';

function socialPanel(page, panel, i, story, x) {
  const w = 1080, h = story ? 1920 : 1350;
  const b = board(page, (story ? 'story-' : 'post-') + panel.name, w, h, x, 0);
  backgroundShapes(b, w, h, i % 2 === 1);
  // Stories keep their text out of Instagram's top and bottom bars.
  const top = story ? 250 : 88, margin = 80;
  let y = top;
  if (panel.name === 'intro') {
    logo(b, margin, y, story ? 132 : 112);
    y += story ? 172 : 144;
    text(b, 'Name', panel.title, margin - 4, y, story ? 104 : 92, C.text, 780);
    y += story ? 140 : 122;
  } else {
    logo(b, margin, y, 56);
    text(b, 'Brand', 'Messenfeur', margin + 72, y + 8, 32, C.text, 750);
    y += story ? 110 : 92;
    text(b, 'Title', panel.title, margin - 2, y, story ? 76 : 64, C.text, 700, w - 2 * margin);
    y += story ? 104 : 88;
  }
  const body = text(b, 'Description', panel.body, margin, y, story ? 36 : 31, C.secondary, 450, w - 2 * margin, 'left', 0);
  y += body.frame.height + (story ? 28 : 22);
  if (panel.services) {
    text(b, 'Services', SERVICES, margin, y, story ? 30 : 27, C.acid, 600, w - 2 * margin);
    y += story ? 70 : 56;
  }
  if (panel.link) {
    const link = text(b, 'Link', panel.link, margin, y, story ? 34 : 30, C.bright, 600);
    y += link.frame.height + (story ? 40 : 30);
  }
  y += story ? 40 : 30;
  // Phones bleed off the bottom edge: one large, or two staggered. Without one, the logo.
  if (panel.files.length === 0) {
    const size = story ? 440 : 340;
    logo(b, (w - size) / 2, y + ((story ? h - 250 : h) - y - size) / 2 - 20, size);
  } else if (panel.files.length === 1) {
    const width = story ? 560 : 480;
    phone(b, panel.title, panel.files[0], (w - width - 24 * width / 440) / 2, y, width);
  } else {
    const width = story ? 440 : 390, outer = width + 24 * width / 440, gap = story ? 40 : 34;
    const left = (w - 2 * outer - gap) / 2;
    panel.files.forEach((file, k) => phone(b, panel.title + ' ' + (k + 1), file, left + k * (outer + gap), y + (k === 1 ? (story ? 90 : 70) : 0), width));
  }
  // The lime accent, once, beside the header, where nothing else goes.
  const lime = rectangle(b, 'Lime accent', w - 200, top + (panel.name === 'intro' ? 40 : 8), 120, 38, 19, C.lime);
  lime.transform.rotation = -20;
  return b;
}

// The story that opens the beta: the series' header, two phones, and an empty band above
// Instagram's bottom bar for a link sticker to the release.
function betaStory(page, x) {
  const w = 1080, h = 1920, top = 250, margin = 80;
  const b = board(page, 'story-beta', w, h, x, 0);
  backgroundShapes(b, w, h, false);
  logo(b, margin, top, 56);
  text(b, 'Brand', 'Messenfeur', margin + 72, top + 8, 32, C.text, 750);
  let y = top + 110;
  const title = text(b, 'Title', 'The Android beta is open', margin - 2, y, 76, C.text, 700, w - 2 * margin);
  title.adjustToFit();
  y += title.frame.height + 90;
  // Two whole phones, staggered, ending well above the link band (about 1420 to 1670).
  const stagger = 60, bottom = 1380, width = (bottom - stagger - y) / (2410 / 1080 + 24 / 440), gap = 48;
  const left = (w - 2 * (width + 24 * width / 440) - gap) / 2;
  ['inbox', 'theme-starry'].forEach((file, k) =>
    phone(b, 'Beta ' + (k + 1), file, left + k * (width + 24 * width / 440 + gap), y + k * stagger, width));
  const lime = rectangle(b, 'Lime accent', w - 200, top + 8, 120, 38, 19, C.lime);
  lime.transform.rotation = -20;
  return b;
}

// The last story of the series: the name, centred near the top, and the lower part empty for
// a link sticker to the latest release.
function downloadStory(page, x) {
  const w = 1080, h = 1920;
  const b = board(page, 'story-download', w, h, x, 0);
  backgroundShapes(b, w, h, false);
  logo(b, (w - 150) / 2, 300, 150);
  text(b, 'Name', 'Messenfeur', 0, 486, 104, C.text, 780, w, 'center');
  const lime = rectangle(b, 'Lime accent', w - 200, 258, 120, 38, 19, C.lime);
  lime.transform.rotation = -20;
  return b;
}

const social = newDocument('Stories');
const storyPage = social.pages[0];
const postPage = social.pages.length > 1 ? social.pages[1] : new sketch.Page({parent: social, name: 'Carousel'});
panels.forEach((panel, i) => {
  socialPanel(storyPage, panel, i, true, i * 1180);
  socialPanel(postPage, panel, i, false, i * 1180);
});
betaStory(storyPage, panels.length * 1180);
downloadStory(storyPage, (panels.length + 1) * 1180);
social.save(root + '/design/messenfeur-instagram.sketch', error => {
  if (error) throw error;
  if (context.output) {
    [[storyPage, '/Stories'], [postPage, '/Carousel']].forEach(([page, folder]) =>
      page.layers.forEach(b => sketch.export(b, {output: context.output + folder, formats: 'png', scales: '1', overwriting: true})));
  }
});

// Logo board: the renders of design/build-logo.py, side by side, for reference.

const icons = newDocument('Logo');
const iconPage = icons.pages[0];
[
  ['logo', '/design/logo.png', 1024, '#E9E9EE'],
  ['icon-ios', '/ios/Messenfeur/Resources/Assets.xcassets/AppIcon.appiconset/icon-1024.png', 1024, '#E9E9EE'],
  ['icon-ios-dark', '/ios/Messenfeur/Resources/Assets.xcassets/AppIcon.appiconset/icon-1024-dark.png', 1024, '#111114'],
  ['icon-round', '/docs/assets/img/icon.png', 512, C.night],
  ['android-foreground', '/android/app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png', 432, '#FFFFFF'],
].reduce((x, [name, file, size, fill]) => {
  const b = board(iconPage, name, size, size, x, 0, fill);
  new sketch.Image({parent: b, name: 'Render / ' + name, image: root + file, frame: R(0, 0, size, size)});
  return x + size + 100;
}, 0);
const mono = sketch.createLayerFromData(NSData.dataWithContentsOfFile(root + '/design/logo-mono.svg'), 'svg');
const monoBoard = board(iconPage, 'logo-mono', 1024, 1024, 0, 1124, '#FFFFFF');
mono.parent = monoBoard; mono.name = 'Logo / Mono'; mono.frame = R(0, 0, 1024, 1024);
icons.save(root + '/design/messenfeur-logo.sketch', error => {
  if (error) throw error;
  console.log('Saved the three documents and their exports.');
});
})();
