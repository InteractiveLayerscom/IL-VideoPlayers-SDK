import test from 'node:test';
import assert from 'node:assert/strict';
import { JSDOM } from 'jsdom';
import { normalizeScene, sceneRenderer } from '../web/scene.mjs';

const defer = () => {
  let resolve, reject;
  const promise = new Promise((ok, fail) => { resolve = ok; reject = fail; });
  return { promise, resolve, reject };
};
const settle = () => new Promise(resolve => setImmediate(resolve));
const layer = (id, type, details) => ({ id, type, x: 0, y: 0, width: 80, height: 30, ...details });

function fixture(layers, options = {}) {
  const { window } = new JSDOM('<main></main>');
  const stage = window.document.querySelector('main');
  const cue = {
    scene: normalizeScene({ format: 'super', width: 100, height: 100, durationMs: 5000, layers }, 'super'),
    products: [], start: 1000,
  };
  let now = 1000;
  const renderer = sceneRenderer(stage, { retire() {} }, {
    squeeze: () => true, clock: () => now, moving: () => true, allowVideo: true, ...options,
  });
  return {
    window, stage, cue, renderer, now(value) { now = value; },
    root: () => stage.querySelector('.il-scene'),
    close() { renderer.hide(); window.close(); },
  };
}

test('all scene layers wait for their actual image element to decode and use the current cue time', async () => {
  const f = fixture([
    layer('image', 'image', { src: 'https://assets.example/logo.png' }),
    layer('shape', 'rect', { fill: '#135', opacity: 0, keyframes: [{ timeMs: 1000, opacity: 1 }] }),
  ]);
  const image = defer();
  let decoded;
  f.window.HTMLImageElement.prototype.decode = function () { decoded = this; return image.promise; };
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true);
    assert.equal(f.root().style.opacity, '0');
    assert.equal(f.renderer.visible(), false);
    await settle();
    assert.equal(decoded, f.root().querySelector('img'));
    f.now(1500);
    image.resolve();
    await ready;
    assert.notEqual(f.root().style.opacity, '0');
    assert.equal(f.root().querySelector('[data-layer-id="shape"]').style.opacity, '0.5');
  } finally { f.close(); }
});

test('explicit reveal keeps a ready scene offscreen and a hidden stale scene is aborted', async () => {
  const f = fixture([layer('image', 'image', { src: 'https://assets.example/logo.png' })]);
  const image = defer();
  f.window.HTMLImageElement.prototype.decode = () => image.promise;
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true, { hidden: true });
    assert.equal(f.renderer.reveal(1000), false);
    image.resolve();
    await ready;
    assert.equal(f.root().style.opacity, '0');
    assert.equal(f.renderer.reveal(1000), true);
    assert.notEqual(f.root().style.opacity, '0');

    f.window.HTMLImageElement.prototype.decode = () => new Promise(() => {});
    const stale = f.renderer.show(f.cue, 1000, () => true);
    f.renderer.hide();
    await assert.rejects(stale, { name: 'AbortError' });
    assert.equal(f.root(), null);
  } finally { f.close(); }
});

test('registered campaign subsets use one isolated family and keep the scene hidden until the text loads', async () => {
  const f = fixture([layer('title', 'text', {
    text: 'Hola \u041f', fontFamily: 'Campaign', fontWeight: 700, fontStyle: 'italic',
    fontSources: [
      { src: 'https://fonts.example/cyrillic.woff2', unicodeRange: 'U+0400-04FF' },
      { src: 'https://fonts.example/latin.woff2', unicodeRange: 'U+0000-00FF' },
    ],
  })]);
  const loading = defer();
  const faces = new Set();
  const calls = [];
  f.window.FontFace = class {
    constructor(family, source, descriptors) { Object.assign(this, { family, source, descriptors }); }
  };
  Object.defineProperty(f.window.document, 'fonts', { value: {
    add: face => faces.add(face), delete: face => faces.delete(face),
    load(spec, text) { calls.push({ spec, text }); return loading.promise; },
  } });
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true);
    await settle();
    assert.equal(f.root().style.opacity, '0');
    assert.equal(faces.size, 2);
    assert.equal(new Set([...faces].map(face => face.family)).size, 1);
    assert.deepEqual([...faces].map(face => face.descriptors.unicodeRange), ['U+0400-04FF', 'U+0000-00FF']);
    assert.match(calls[0].spec, /^italic 700 16px /);
    assert.equal(calls[0].text, 'Hola \u041f');
    const [face] = faces;
    assert.notEqual(face.family, 'Campaign');
    assert.equal(f.root().querySelector('[data-layer-id="title"] > div').style.fontFamily, JSON.stringify(face.family));
    faces.forEach(font => { font.status = 'loaded'; });
    loading.resolve([...faces]);
    await ready;
    f.renderer.hide();
    assert.equal(faces.size, 0);
  } finally { f.close(); }
});

test('an image decode failure cannot reveal a partial scene', async () => {
  const f = fixture([layer('image', 'image', { src: 'https://assets.example/broken.png' })]);
  f.window.HTMLImageElement.prototype.decode = () => Promise.reject(new Error('undecodable'));
  try {
    await assert.rejects(f.renderer.show(f.cue, 1000, () => true), /undecodable/);
    assert.equal(f.root(), null);
  } finally { f.close(); }
});

test('a failed configured video does not reveal its poster or the rest of the scene by default', async () => {
  const f = fixture([layer('feature', 'video', {
    src: 'https://assets.example/video.mp4', poster: 'https://assets.example/poster.png',
  })]);
  f.window.HTMLImageElement.prototype.decode = async () => {};
  f.window.HTMLMediaElement.prototype.pause = () => {};
  f.window.HTMLMediaElement.prototype.load = () => {};
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true);
    await settle();
    assert.equal(f.root().style.opacity, '0');
    f.root().querySelector('video').dispatchEvent(new f.window.Event('error'));
    await assert.rejects(ready, /video failed/);
    assert.equal(f.root(), null);
  } finally { f.close(); }
});

test('a prepared video stays paused through readiness and plays only when revealed', async () => {
  const f = fixture([layer('feature', 'video', { src: 'https://assets.example/video.mp4' })]);
  let plays = 0, readyState = 0;
  f.window.HTMLMediaElement.prototype.pause = () => {};
  f.window.HTMLMediaElement.prototype.load = () => {};
  f.window.HTMLMediaElement.prototype.play = async () => { plays++; };
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true, { hidden: true });
    const video = f.root().querySelector('video');
    Object.defineProperty(video, 'readyState', { get: () => readyState });
    readyState = 2;
    video.dispatchEvent(new f.window.Event('loadeddata'));
    await settle();
    assert.equal(f.renderer.reveal(1000), false);
    readyState = 4;
    video.dispatchEvent(new f.window.Event('canplaythrough'));
    await ready;
    assert.equal(plays, 0);
    assert.equal(f.renderer.reveal(1000), true);
    assert.equal(plays, 1);
  } finally { f.close(); }
});

test('a platform without video waits for the declared poster and can report offscreen program visibility', async () => {
  const f = fixture([layer('feature', 'video', {
    src: 'https://assets.example/video.mp4', poster: 'https://assets.example/poster.png',
  })], { allowVideo: false, hidden: () => false });
  const poster = defer();
  f.window.HTMLImageElement.prototype.decode = () => poster.promise;
  try {
    const ready = f.renderer.show(f.cue, 1000, () => true);
    assert.equal(f.root().querySelector('video'), null);
    assert.equal(f.renderer.visible(), false);
    poster.resolve();
    await ready;
    f.root().getBoundingClientRect = () => ({ width: 100, height: 100, left: 0, right: 100, top: 0, bottom: 100 });
    assert.equal(f.renderer.visible(), true);
  } finally { f.close(); }
});
