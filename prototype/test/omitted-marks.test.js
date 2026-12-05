import { describe, it } from 'node:test';
import assert from 'node:assert/strict';

import { candidates, typingDistribution } from '../src/distribution.js';
import { contextSign } from '../src/extreme-grid.js';
import { Lexicon } from '../src/lexicon.js';
import { applySign } from '../src/punctuation.js';

const fr = new Lexicon(
  [
    { w: "c'", f: 400 },
    { w: "j'", f: 500 },
    { w: 'est', f: 900 },
    { w: 'ai', f: 600 },
    { w: 'peut', f: 70 },
    { w: 'peut-être', f: 60 },
    { w: "aujourd'hui", f: 30 },
    { w: 'bonjour', f: 200 },
  ],
  { lang: 'fr' },
);
const pi = { fr: 1 };

describe('HappyPath', () => {
  it('« cest » propose « c\'est »', () => {
    assert.equal(candidates('cest', [fr], pi).list[0].text, "c'est");
  });

  it('le t de « c\'est » reste possible après « ces »', () => {
    assert.ok(typingDistribution('ces', [fr], pi).p.t > 0);
  });

  it('la touche dynamique suit le mot en cours', () => {
    assert.equal(contextSign('j', [fr], pi, { elided: true }), "'");
    assert.equal(contextSign('aujourd', [fr], pi), "'");
    assert.equal(contextSign('peut', [fr], pi), '-');
    assert.equal(contextSign('bonjour', [fr], pi), ',');
  });
});

describe('ErrorCases', () => {
  it('sans français, aucune élision', () => {
    const en = new Lexicon([{ w: "c'", f: 400 }, { w: 'est', f: 900 }], { lang: 'en' });
    assert.ok(!candidates('cest', [en], { en: 1 }).list.some((c) => c.text === "c'est"));
  });
});

describe('BoundaryValues', () => {
  it('sans mot en cours, la touche dynamique propose la virgule', () => {
    assert.equal(contextSign('', [fr], pi), ',');
  });

  it('un trait d\'union ne prend pas d\'espace', () => {
    assert.deepEqual(applySign('peut ', '-', { autoSpace: true, french: true }), { text: 'peut-', autoSpace: false });
  });
});
