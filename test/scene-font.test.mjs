import test from 'node:test';
import assert from 'node:assert/strict';
import { sceneFontFamily } from '../web/scene.mjs';

// The same cases as the Android unit test (OverlayFontsTest.asksForMontserrat).
test('a font stack that asks for Montserrat or Inter first gets its SDK font first', () => {
  const face = "'IL Montserrat', ";
  for (const value of ['Montserrat', 'montserrat, Inter, system-ui, sans-serif', "'Montserrat', sans-serif", ' "Montserrat" '])
    assert.equal(sceneFontFamily(value), face + value);
  assert.equal(sceneFontFamily('Inter, Montserrat'), "'IL Inter', Inter, Montserrat");
  for (const value of ['Montserrat Alternates', '', 'Georgia, serif'])
    assert.equal(sceneFontFamily(value), value);
  assert.equal(sceneFontFamily(null), '');
  assert.equal(sceneFontFamily(undefined), '');
  assert.equal(sceneFontFamily(12), '');
});
