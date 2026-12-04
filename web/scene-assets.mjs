const builtInFonts = {
  inter: new URL('./fonts/inter-latin-variable.woff2', import.meta.url).href,
  montserrat: new URL('./fonts/Montserrat-wght.woff2', import.meta.url).href,
};
const genericFonts = new Set(['serif', 'sans-serif', 'monospace', 'system-ui', 'cursive', 'fantasy']);
let sceneFontId = 0;

const firstFamily = value => value.split(',', 1)[0].trim().replace(/^(['"])(.*)\1$/, '$2');

function campaignFontURL(value) {
  const url = new URL(value);
  if (url.protocol !== 'https:' || url.username || url.password || url.hash || !/\.woff2?$/i.test(url.pathname))
    throw new Error('invalid campaign font URL');
  return url.href;
}

function unicodeBounds(range) {
  const match = /^U\+([\dA-F]{1,6}|[\dA-F]*\?{1,6})(?:-([\dA-F]{1,6}))?$/i.exec(range.trim());
  if (!match || match[1].length > 6 || (match[2] && match[1].includes('?')))
    throw new Error('invalid campaign font unicode range');
  const from = parseInt(match[1].replaceAll('?', '0'), 16);
  const to = parseInt(match[2] ?? match[1].replaceAll('?', 'F'), 16);
  if (to < from || to > 0x10FFFF) throw new Error('invalid campaign font unicode range');
  return [from, to];
}

function checkTextCoverage(descriptors, text) {
  if (descriptors.some(({ unicodeRange }) => !unicodeRange)) return;
  const ranges = descriptors.flatMap(({ unicodeRange }) => unicodeRange.split(',').map(unicodeBounds));
  for (const char of text) {
    if (/\s|\p{Default_Ignorable_Code_Point}/u.test(char)) continue;
    const code = char.codePointAt(0);
    if (!ranges.some(([from, to]) => code >= from && code <= to))
      throw new Error('campaign font does not cover the creative text');
  }
}

function systemFontAvailable(doc, first, spec) {
  const canvas = doc.createElement('canvas').getContext('2d');
  if (!canvas) return false;
  const sample = 'mmmmMMWiiW0123';
  for (const fallback of ['monospace', 'serif', 'sans-serif']) {
    canvas.font = spec + ' ' + JSON.stringify(first) + ', ' + fallback;
    const used = canvas.measureText(sample).width;
    canvas.font = spec + ' ' + fallback;
    if (used !== canvas.measureText(sample).width) return true;
  }
  return false;
}

// Owns the faces created by this scene. Only the browser chooses and loads the
// applicable Unicode subsets, using the creative text locally.
export function sceneFontLoader(doc) {
  const prefix = 'il-scene-font-' + ++sceneFontId;
  const faces = [];
  const jobs = new Map();
  const { FontFace } = doc.defaultView;
  function familyFor(layer, text) {
    const requested = layer.fontFamily?.trim?.() || 'Inter';
    const first = firstFamily(requested);
    const lower = first.toLowerCase();
    const builtIn = Object.hasOwn(builtInFonts, lower) ? builtInFonts[lower] : null;
    const byURL = layer.fontSrc != null, byRange = layer.fontSources != null;
    const custom = byURL || byRange;
    if (!text || (!custom && genericFonts.has(lower))) return requested;
    const builtInAlias = lower === 'inter' ? 'IL Inter' : 'IL Montserrat';
    if (!custom && !doc.fonts?.load) return builtIn ? JSON.stringify(builtInAlias) + ', ' + requested : requested;

    const style = layer.fontStyle === 'italic' ? 'italic' : 'normal';
    const weight = Number.isFinite(Number(layer.fontWeight)) ? String(layer.fontWeight) : '400';
    const key = JSON.stringify([first, style, weight, layer.fontSrc, layer.fontSources]);
    let job = jobs.get(key);
    if (!job) {
      const family = custom || builtIn && FontFace ? prefix + '-' + (jobs.size + 1) : first;
      job = { family, texts: [], load: async () => {
        const sample = job.texts.join('');
        const spec = style + ' ' + weight + ' 16px';
        if (custom || builtIn && FontFace) {
          if (!FontFace || !doc.fonts?.load) throw new Error('campaign fonts unsupported');
          if (byURL && byRange) throw new Error('ambiguous campaign font sources');
          let sources;
          if (byRange) {
            if (!Array.isArray(layer.fontSources) || !layer.fontSources.length)
              throw new Error('missing campaign font sources');
            sources = layer.fontSources.map(({ src, unicodeRange }) => ({
              src: campaignFontURL(src), unicodeRange,
            }));
          } else sources = [{ src: custom ? campaignFontURL(layer.fontSrc) : builtIn }];
          checkTextCoverage(sources, sample);
          const registered = new Set();
          for (const { src, unicodeRange } of sources) {
            const descriptors = custom ? { style, weight } : { style: 'normal', weight: '100 900' };
            if (unicodeRange) descriptors.unicodeRange = unicodeRange;
            const face = new FontFace(family, 'url(' + JSON.stringify(src) + ')', descriptors);
            registered.add(face);
            faces.push(face);
            doc.fonts.add(face);
          }
          const loaded = await doc.fonts.load(spec + ' ' + JSON.stringify(family), sample);
          if (!loaded.length || loaded.some(face => !registered.has(face) || face.status !== 'loaded'))
            throw new Error('campaign font did not load: ' + first);
        } else {
          const named = builtIn ? builtInAlias : first;
          const loaded = await doc.fonts.load(spec + ' ' + JSON.stringify(named), sample);
          if (!loaded.length && !systemFontAvailable(doc, first, spec))
            throw new Error('font unavailable: ' + first);
        }
      } };
      jobs.set(key, job);
    }
    job.texts.push(text);
    if (custom || builtIn && FontFace) return JSON.stringify(job.family);
    return builtIn ? JSON.stringify(builtInAlias) + ', ' + requested : requested;
  }
  return {
    familyFor,
    jobs: () => [...jobs.values()].map(job => job.load),
    dispose() { for (const face of faces) doc.fonts.delete(face); },
  };
}

export function waitForMedia(element, events, ready, signal, failure) {
  if (ready()) return Promise.resolve();
  if (element.error) return Promise.reject(new Error(failure));
  return new Promise((resolve, reject) => {
    function cleanup() {
      for (const event of events) element.removeEventListener(event, check);
      element.removeEventListener('error', fail);
      signal.removeEventListener('abort', abort);
    }
    function check() {
      if (!ready()) return;
      cleanup();
      resolve();
    }
    function fail() {
      cleanup();
      reject(new Error(failure));
    }
    function abort() {
      cleanup();
      reject(new DOMException('Scene preparation cancelled', 'AbortError'));
    }
    for (const event of events) element.addEventListener(event, check);
    element.addEventListener('error', fail);
    signal.addEventListener('abort', abort, { once: true });
    if (signal.aborted) abort();
    else check();
  });
}
