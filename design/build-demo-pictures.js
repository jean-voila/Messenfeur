// Run inside Sketch with sketchtool run-script and context.repository set to the root.
// Draws the synthetic pictures of the demo build (android/app/src/demo/assets/demo/): no
// photo of a real person or place is used in the screenshots.
(() => {
const sketch = require('sketch/dom');
const root = context.repository;
const out = root + '/android/app/src/demo/assets/demo';
const doc = new sketch.Document();
const page = doc.pages[0];
const R = (x, y, w, h) => new sketch.Rectangle(x, y, w, h);
function lin(stops, from, to) {
  return {fillType: 'Gradient', gradient: {gradientType: 'Linear', from: from || {x: 0.5, y: 0}, to: to || {x: 0.5, y: 1},
    stops: stops.map((c, i) => ({position: i / (stops.length - 1), color: c}))}};
}
function rect(parent, x, y, w, h, fill, radius) {
  return new sketch.ShapePath({parent, frame: R(x, y, w, h), style: {fills: [fill], borders: [], corners: {radii: radius || 0}}});
}
function oval(parent, x, y, w, h, fill) {
  return new sketch.ShapePath({parent, shapeType: sketch.ShapePath.ShapeType.Oval, frame: R(x, y, w, h), style: {fills: [fill], borders: []}});
}
function path(parent, d, fill) {
  const shape = sketch.ShapePath.fromSVGPath(d);
  shape.parent = parent;
  shape.style = {fills: [fill], borders: []};
  return shape;
}
function board(name, w, h, x) {
  return new sketch.Artboard({parent: page, name, frame: R(x, 0, w, h)});
}

// Sunset over the sea.
const sunset = board('sunset', 1200, 1500, 0);
rect(sunset, 0, 0, 1200, 1500, lin(['#2B1B5A', '#9C3D7A', '#F0745A', '#FFC46B']));
oval(sunset, 420, 700, 360, 360, lin(['#FFF1C2', '#FFB347']));
rect(sunset, 0, 940, 1200, 560, lin(['#3B2A6E', '#140F33']));
[0, 1, 2, 3, 4, 5].forEach(i => rect(sunset, 300 + i * 14, 990 + i * 70, 600 - i * 28, 10, '#FFC46B' + ['CC', 'AA', '88', '66', '44', '22'][i], 5));
path(sunset, 'M0 940 L210 860 L330 900 L470 820 L560 940 Z', '#1E1546');

// Mountains at dawn.
const mountains = board('mountains', 1500, 1100, 1400);
rect(mountains, 0, 0, 1500, 1100, lin(['#BFD9F2', '#F6E6D8']));
oval(mountains, 1040, 180, 200, 200, '#FFF7E8');
path(mountains, 'M0 760 L360 330 L640 640 L900 380 L1500 900 L1500 1100 L0 1100 Z', lin(['#6E8FB8', '#2F4A73']));
path(mountains, 'M0 900 L420 560 L760 860 L1080 600 L1500 980 L1500 1100 L0 1100 Z', lin(['#3D5F88', '#16294A']));
path(mountains, 'M360 330 L430 410 L395 400 L360 440 L320 395 L290 410 Z', '#F4F7FB');
path(mountains, 'M900 380 L970 445 L935 440 L905 470 L870 440 L845 445 Z', '#F4F7FB');

// A studio poster.
const poster = board('poster', 1200, 1500, 3100);
rect(poster, 0, 0, 1200, 1500, '#F3ECDF');
oval(poster, 180, 220, 640, 640, '#E2553D');
rect(poster, 520, 520, 520, 520, '#1F3FAE', 40);
path(poster, 'M180 1180 C380 1060 560 1300 760 1180 S1060 1100 1100 1180', '#00000000');
rect(poster, 180, 1160, 840, 18, '#1B1B1B', 9);
rect(poster, 180, 1220, 560, 18, '#1B1B1B', 9);

doc.save(root + '/design/messenfeur-demo-pictures.sketch', err => {
  if (err) throw err;
  page.layers.forEach(b => sketch.export(b, {output: out, formats: 'jpg', scales: '1', overwriting: true}));
});
})();
