import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

const inter = readFileSync(new URL('../../web/fonts/inter-latin-variable.woff2', import.meta.url));
const origin = 'https://scene-assets.example';
const svg = '<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"><rect width="16" height="16" fill="orange"/></svg>';

export function sceneReadinessChecks() {
  test('real campaign font and image decode gate the complete creative before its first frame', async ({ page, browserName }) => {
    const seen = [];
    let finishImage, finishLatin;
    const imageCanFinish = new Promise(resolve => { finishImage = resolve; });
    const latinCanFinish = new Promise(resolve => { finishLatin = resolve; });
    await page.route(origin + '/**', async route => {
      const path = new URL(route.request().url()).pathname;
      seen.push(path);
      if (path === '/art.svg') {
        await imageCanFinish;
        return route.fulfill({ contentType: 'image/svg+xml', body: svg });
      }
      if (path === '/latin.woff2') {
        await latinCanFinish;
        return route.fulfill({
          contentType: 'font/woff2', headers: { 'access-control-allow-origin': '*' }, body: inter,
        });
      }
      return route.fulfill({ status: 404 });
    });
    await page.goto('/test/browser/fonts.html');
    await page.evaluate(async base => {
      const { sceneRenderer, normalizeScene } = await import('/web/scene.mjs');
      const stage = document.createElement('div');
      stage.id = 'scene-test-stage';
      stage.style.cssText = 'position:relative;width:960px;height:540px';
      document.body.replaceChildren(stage);
      const renderer = sceneRenderer(stage, { retire() {} }, {
        clock: () => 1500, moving: () => false,
      });
      const baseLayer = { x: 0, y: 0, width: 150, height: 50 };
      const scene = normalizeScene({
        format: 'super', width: 200, height: 90, durationMs: 4000,
        layers: [
          { ...baseLayer, id: 'art', type: 'image', src: base + '/art.svg' },
          { ...baseLayer, id: 'default', type: 'text', text: 'Interno', fontWeight: 700 },
          { ...baseLayer, id: 'campaign', type: 'text', text: 'Oferta É', fontFamily: 'Campaign',
            fontWeight: 700, fontSources: [
              { src: base + '/nonlatin.woff2', unicodeRange: 'U+0400-04FF' },
              { src: base + '/latin.woff2', unicodeRange: 'U+0000-00FF' },
            ] },
          { ...baseLayer, id: 'fade', type: 'rect', fill: '#123456', opacity: 0,
            keyframes: [{ timeMs: 1000, opacity: 1 }] },
        ],
      }, 'super');
      window.sceneHarness = { renderer, ready: renderer.show({ scene, products: [], start: 1000 }, 1000, () => true,
        { hidden: true }) };
    }, origin);

    try {
      const root = page.locator('#scene-test-stage .il-scene');
      await expect.poll(() => seen).toEqual(expect.arrayContaining(['/latin.woff2', '/art.svg']));
      await expect(root).toHaveCSS('opacity', '0');
      expect(await page.evaluate(() => window.sceneHarness.renderer.reveal(1500))).toBe(false);
      finishLatin();
      await expect.poll(() => page.evaluate(() => [...document.fonts].some(face =>
        face.family.startsWith('il-scene-font-') && /^U\+0+-0*FF$/i.test(face.unicodeRange) &&
        face.status === 'loaded'))).toBe(true);
      await expect(root).toHaveCSS('opacity', '0');
      finishImage();
      await page.evaluate(() => window.sceneHarness.ready);
      expect(seen).not.toContain('/nonlatin.woff2');
      await expect(root).toHaveCSS('opacity', '0');
      expect(await root.locator('img').evaluate(image => image.complete && image.naturalWidth === 16)).toBe(true);
      expect(await page.evaluate(() => window.sceneHarness.renderer.reveal(1500))).toBe(true);
      await expect(root).toHaveCSS('opacity', '1');
      await expect(root.locator('[data-layer-id="fade"]')).toHaveCSS('opacity', '0.5');
      if (browserName === 'chromium') {
        const client = await page.context().newCDPSession(page);
        await client.send('DOM.enable');
        await client.send('CSS.enable');
        const { root: doc } = await client.send('DOM.getDocument');
        for (const id of ['default', 'campaign']) {
          const { nodeId } = await client.send('DOM.querySelector', {
            nodeId: doc.nodeId, selector: `[data-layer-id="${id}"] > div`,
          });
          const { fonts } = await client.send('CSS.getPlatformFontsForNode', { nodeId });
          expect(fonts.map(font => [font.familyName.startsWith('Inter'), font.isCustomFont])).toEqual([[true, true]]);
        }
      }
      await page.evaluate(() => window.sceneHarness.renderer.hide());
      expect(await page.evaluate(() => [...document.fonts].filter(face => face.family.startsWith('il-scene-font-')))).toEqual([]);
    } finally {
      finishLatin();
      finishImage();
    }
  });
}
