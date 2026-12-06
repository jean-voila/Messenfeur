// Run inside Sketch with sketchtool run-script, like build-artwork.js:
//
//   /Applications/Sketch.app/Contents/MacOS/sketchtool run-script \
//     'eval(String(NSString.stringWithContentsOfFile_encoding_error(context.repository + "/design/build-store.js", 4, null)))' \
//     --context='{"repository":"/path/to/Messenfeur"}' --without-activating=YES
//
// Builds design/messenfeur-store.sketch: the phone screenshots of the app stores (F-Droid,
// IzzyOnDroid, fastlane), 1080 x 1920, from the demo screens in docs/assets/img/screens/, and
// exports them to fastlane/metadata/android/<locale>/images/phoneScreenshots/<n>.png. Same
// identity as the README and Instagram artwork: plain descriptions, screenshots first, no
// numbering. The helpers are those of build-artwork.js. Then run design/embed-font.py on it.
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

// Store screenshots: a title and one sentence at the top, the phones below, bleeding off the
// bottom edge. Instagram direct messages come first.
const W = 1080, H = 1920, MARGIN = 84, TOP = 150, PHONE_TOP = 740;
const shots = [
  {name: 'instagram', files: ['group'], labels: ['Instagram group'],
    en: ['Instagram DMs, without the feed', 'Chats, groups and requests. The posts and reels people send you open in the conversation.'],
    fr: ['Vos DM Instagram, sans le fil', 'Discussions, groupes et invitations. Les publications et reels reçus s’ouvrent dans la conversation.']},
  {name: 'inbox', files: ['inbox'], services: true,
    en: ['One inbox for every service', 'Instagram, WhatsApp, Signal, Telegram, Messenger and SMS, sorted by activity, with your own spaces.'],
    fr: ['Une boîte pour tous les services', 'Instagram, WhatsApp, Signal, Telegram, Messenger et SMS, triés par activité, avec vos propres espaces.']},
  {name: 'conversation', files: ['conversation'],
    en: ['Everything a conversation needs', 'Replies, reactions, photos, voice messages and polls, wherever the service has them.'],
    fr: ['Tout pour discuter', 'Réponses, réactions, photos, messages vocaux et sondages, partout où le service les propose.']},
  {name: 'save', files: ['save', 'viewer'],
    en: ['Save what people send you', 'Photos, videos and files go to your gallery or downloads in one tap.'],
    fr: ['Gardez ce qu’on vous envoie', 'Photos, vidéos et fichiers vont dans la galerie ou les téléchargements, en un geste.']},
  {name: 'themes', files: ['theme-fuji', 'theme-lilies'],
    en: ['A look for each conversation', 'Themes, bubble colors and wallpapers, chosen per conversation.'],
    fr: ['Un style par conversation', 'Thèmes, couleurs des bulles et fonds d’écran, choisis pour chaque conversation.']},
  {name: 'private', files: ['settings', 'support'],
    en: ['No server, no tracking', 'Each service connects from the phone. Messages and keys stay encrypted there. Free and open source.'],
    fr: ['Ni serveur, ni pistage', 'Chaque service se connecte depuis le téléphone. Messages et clés y restent chiffrés. Libre et open source.']},
];

function storeShot(page, shot, i, locale, x) {
  const b = board(page, locale + '-' + (i + 1) + '-' + shot.name, W, H, x, 0);
  backgroundShapes(b, W, H, i % 2 === 1);
  logo(b, MARGIN, TOP, 64);
  text(b, 'Brand', 'Messenfeur', MARGIN + 82, TOP + 10, 36, C.text, 750);
  let y = TOP + 130;
  const [title, description] = shot[locale];
  const titleLayer = text(b, 'Title', title, MARGIN - 3, y, 76, C.text, 720, W - 2 * MARGIN);
  titleLayer.adjustToFit();
  y += titleLayer.frame.height + 24;
  const body = text(b, 'Description', description, MARGIN, y, 36, C.secondary, 450, W - 2 * MARGIN, 'left', 0);
  body.adjustToFit();
  if (y + body.frame.height + 50 > PHONE_TOP) throw new Error('Text too long for ' + shot.name + ' (' + locale + ')');
  // Every shot puts its phones at the same height.
  y = PHONE_TOP;
  // The phones run past the bottom edge: one large, or two staggered.
  if (shot.files.length === 1) {
    const width = 640;
    phone(b, shot.name, shot.files[0], (W - width - 24 * width / 440) / 2, y, width);
  } else {
    const width = 468, outer = width + 24 * width / 440, gap = 32, left = (W - 2 * outer - gap) / 2;
    shot.files.forEach((file, k) => phone(b, shot.name + ' ' + (k + 1), file, left + k * (outer + gap), y + (k === 1 ? 110 : 0), width));
  }
  // The lime accent, once, beside the brand.
  const lime = rectangle(b, 'Lime accent', W - 210, TOP + 12, 120, 38, 19, C.lime);
  lime.transform.rotation = -20;
  return b;
}

const store = newDocument('en-US');
const pages = {'en-US': store.pages[0], 'fr-FR': new sketch.Page({parent: store, name: 'fr-FR'})};
Object.keys(pages).forEach(locale => {
  const key = locale.slice(0, 2);
  shots.forEach((shot, i) => {
    const b = storeShot(pages[locale], shot, i, key, i * (W + 100));
    b.name = String(i + 1);
  });
  // Exported straight where F-Droid and IzzyOnDroid read them.
  const output = context.output ? context.output + '/' + locale : root + '/fastlane/metadata/android/' + locale + '/images/phoneScreenshots';
  pages[locale].layers.forEach(b => sketch.export(b, {output, formats: 'png', scales: '1', overwriting: true}));
});
// The feature graphic (1024 x 500): the logo, the name, Instagram direct messages first, and the
// inbox in a phone that runs off the right edge.
const FEATURE = {
  'en-US': ['Instagram DMs without the feed, and all your chats in one inbox', 'Instagram · WhatsApp · Signal · Telegram · Messenger · SMS'],
  'fr-FR': ['Vos DM Instagram sans le fil, et toutes vos discussions au même endroit', 'Instagram · WhatsApp · Signal · Telegram · Messenger · SMS'],
};
Object.keys(FEATURE).forEach((locale, k) => {
  const page = pages[locale];
  const b = board(page, 'featureGraphic', 1024, 500, 0, 2100);
  backgroundShapes(b, 1024, 500, false);
  logo(b, 56, 150, 128);
  text(b, 'Name', 'Messenfeur', 206, 136, 84, C.text, 780);
  const line = text(b, 'Description', FEATURE[locale][0], 210, 250, 26, C.secondary, 480, 480, 'left', 0);
  line.adjustToFit();
  text(b, 'Services', FEATURE[locale][1], 210, 262 + line.frame.height, 17, C.acid, 600, 500);
  phone(b, 'Inbox', 'inbox', 744, 24, 196);
  const lime = rectangle(b, 'Lime accent', 560, 70, 110, 34, 17, C.lime);
  lime.transform.rotation = -20;
  const output = context.output ? context.output + '/' + locale + '-feature' : root + '/fastlane/metadata/android/' + locale + '/images';
  sketch.export(b, {output, formats: 'png', scales: '1', overwriting: true});
});

store.save(root + '/design/messenfeur-store.sketch', error => {
  if (error) throw error;
  console.log('Saved the store screenshots and their exports.');
});
})();
