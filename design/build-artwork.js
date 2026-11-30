// Run inside Sketch with sketchtool run-script and context.repository set to the root:
//
//   /Applications/Sketch.app/Contents/MacOS/sketchtool run-script \
//     'eval(String(NSString.stringWithContentsOfFile_encoding_error(context.repository + "/design/build-artwork.js", 4, null)))' \
//     --context='{"repository":"/path/to/Messenfeur"}' --without-activating=YES
//
// Rebuilds, from native layers, the logo master, the screenshots in docs/assets/img/screens/
// and the palette of design/IDENTITY.md:
//   design/messenfeur-preview.sketch    banner and two mockups -> docs/assets/img/*.png
//   design/messenfeur-instagram.sketch  story and carousel     -> exported only with context.output
//   design/messenfeur-logo.sketch       icon exports           -> design/logo.png, iOS icon, site icon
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
function logo(parent, x, y, size) {
  const vector = sketch.createLayerFromData(NSData.dataWithContentsOfFile(root + '/design/logo.svg'), 'svg');
  vector.parent = parent; vector.name = 'Logo / Vector'; vector.frame = R(x, y, size, size);
  return vector;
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
function pill(parent, label, x, y, w) {
  rectangle(parent, 'Label background / ' + label, x, y, w, 64, 32, C.acid);
  text(parent, 'Label / ' + label, label, x, y + 9, 32, C.night, 650, w, 'center');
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
text(banner, 'Services', 'Signal · Instagram · SMS, in one inbox', 266, 381, 25, C.acid, 550);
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

preview.save(root + '/design/messenfeur-preview.sketch', error => {
  if (error) throw error;
  page.layers.forEach(b => sketch.export(b, {output: root + '/docs/assets/img', formats: 'png', scales: '1', overwriting: true}));
});

// Instagram story and carousel

const social = newDocument('Instagram');
const socialPage = social.pages[0];
const story = board(socialPage, 'story', 1080, 1920, 0, 0);
backgroundShapes(story, 1080, 1920, false);
logo(story, 80, 150, 120);
text(story, 'Name', 'Messenfeur', 222, 162, 76, C.text, 780);
text(story, 'Description', 'Signal, Instagram and SMS\nin one open-source app', 80, 330, 64, C.text, 700, 920);
text(story, 'Platforms', 'Android · iOS · no server, no tracking', 80, 510, 34, C.acid, 550, 920);
phone(story, 'Inbox', 'inbox', 108, 650, 400);
phone(story, 'Signal', 'conversation', 560, 760, 400);
rectangle(story, 'Lime accent', 860, 1760, 160, 48, 24, C.lime).transform.rotation = -18;

const slides = [
  ['One inbox', 'Signal, Instagram and SMS side by side. Each conversation shows its service.', ['inbox']],
  ['Signal, natively', 'Messenfeur links to your account like Signal Desktop, with Signal’s own protocol. Replies, reactions, edits, voice and disappearing messages.', ['conversation']],
  ['Instagram, without the feed', 'Direct messages and groups, nothing else.', ['group']],
  ['Yours', 'Encrypted on the phone, no server, no analytics. Open source under AGPL-3.0.', ['settings']],
];
slides.forEach(([title, body, files], i) => {
  const b = board(socialPage, 'carousel-0' + (i + 1), 1080, 1350, 1200 + i * 1180, 0, gradient(C.container, C.night, {x: 0, y: 0}, {x: 1, y: 1}));
  text(b, 'Title', title, 74, 96, 74, C.text, 720, 932);
  text(b, 'Body', body, 74, 210, 31, C.secondary, 450, 900, 'left', 0);
  phone(b, title, files[0], 351, 380, 360);
  text(b, 'Page', (i + 1) + ' / ' + slides.length, 74, 1262, 26, C.acid, 600);
  text(b, 'Repository', 'Messenfeur', 790, 1262, 26, C.secondary, 600, 216, 'right');
});
social.save(root + '/design/messenfeur-instagram.sketch', error => {
  if (error) throw error;
  if (context.output) socialPage.layers.forEach(b => sketch.export(b, {output: context.output, formats: 'png', scales: '1', overwriting: true}));
});

// Logo exports

const icons = newDocument('Logo');
const iconPage = icons.pages[0];
const master = new sketch.Artboard({parent: iconPage, name: 'logo', frame: R(0, 0, 1024, 1024)});
logo(master, 0, 0, 1024);
// iOS draws its own corners: the icon is the full square, without transparency.
const ios = new sketch.Artboard({parent: iconPage, name: 'icon-1024', frame: R(1100, 0, 1024, 1024)});
rectangle(ios, 'Background', 0, 0, 1024, 1024, 0, gradient(C.container, C.deep));
const glyph = sketch.createLayerFromData(NSData.dataWithContentsOfFile(root + '/design/logo-glyph.svg'), 'svg');
glyph.parent = ios; glyph.frame = R(72, 72, 880, 880);
const round = new sketch.Artboard({parent: iconPage, name: 'icon', frame: R(2200, 0, 512, 512)});
const disc = rectangle(round, 'Disc', 0, 0, 512, 512, 256, gradient(C.container, C.deep));
const roundGlyph = sketch.createLayerFromData(NSData.dataWithContentsOfFile(root + '/design/logo-glyph.svg'), 'svg');
roundGlyph.parent = round; roundGlyph.frame = R(46, 46, 420, 420);
icons.save(root + '/design/messenfeur-logo.sketch', error => {
  if (error) throw error;
  sketch.export(master, {output: root + '/design', formats: 'png', scales: '1', overwriting: true});
  sketch.export(ios, {output: root + '/ios/Messenfeur/Resources/Assets.xcassets/AppIcon.appiconset', formats: 'png', scales: '1', overwriting: true});
  sketch.export(round, {output: root + '/docs/assets/img', formats: 'png', scales: '1', overwriting: true});
  console.log('Saved the three documents and their exports.');
});
})();
