import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { MeasureStore, Tally, TimedSession, levenshtein, makePhrases, modeTotals, normalizeForCompare, sanitizeRecord, speedGain } from '../src/measure.js';
import { loadSample } from '../testkit/fixtures.js';

const memStorage = () => {
  const m = new Map();
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v), removeItem: (k) => m.delete(k), raw: m };
};

describe('HappyPath', () => {
  it('distance d’édition', () => {
    assert.equal(levenshtein('chat', 'chats'), 1);
    assert.equal(levenshtein('école', 'ecole'), 1);
    assert.equal(levenshtein('abc', 'abc'), 0);
  });

  it('phrases déterministes tirées de l’exemple', () => {
    const e = loadSample('fr');
    const a = makePhrases(e, { count: 5, seed: 3 });
    assert.deepEqual(a, makePhrases(e, { count: 5, seed: 3 }));
    assert.equal(a.length, 5);
    assert.ok(a.every((p) => p.split(' ').length === 6));
  });

  it('session : mots/min, erreurs, compteurs', () => {
    const s = new TimedSession({ mode: 'extreme', lang: 'fr', durationMs: 60000, phrases: ['bonjour tout'] });
    s.start(0);
    s.touch(1000);
    s.tally.tap('letter', { free: false, redistributed: true, inCore: false, activeCount: 3 });
    s.tally.tap('back');
    s.tally.escape('one');
    s.tally.word(true);
    const r = s.finishPhrase('Bonjour toux\n', 7000);
    assert.equal(r.errors, 1);
    const rec = s.record();
    assert.equal(rec.phrases, 1);
    assert.equal(rec.activeMs, 6000);
    assert.equal(rec.chars, 12);
    assert.ok(Math.abs(rec.wpm - 12 / 5 / 0.1) < 1e-9);
    assert.equal(rec.redistributedErased, 1);
    assert.equal(rec.activeHist[3], 1);
    assert.equal(rec.escapeOne, 1);
    assert.equal(rec.freeWords, 1);
  });

  it('stockage : agrégats numériques seulement, aller-retour et gain', () => {
    const st = memStorage();
    const store = new MeasureStore(st);
    store.add('normal', { chars: 100, activeMs: 60000, taps: 10, backspaces: 1 });
    store.add('extreme', { chars: 110, activeMs: 60000, taps: 10, backspaces: 1, texte: 'secret' });
    const again = new MeasureStore(st);
    assert.equal(again.totals('normal').sessions, 1);
    assert.ok(Math.abs(again.gain() - 0.1) < 1e-9);
    assert.ok(!st.raw.get('nextglyph-measures').includes('secret'));
  });
});

describe('ErrorCases', () => {
  it('lexique invalide ou trop petit', () => {
    assert.throws(() => makePhrases(null), TypeError);
    assert.throws(() => makePhrases([{ w: 'a', f: 1 }]), RangeError);
  });

  it('session sans phrase ni durée valide', () => {
    assert.throws(() => new TimedSession({ mode: 'normal', lang: 'fr', durationMs: 1, phrases: [] }), RangeError);
    assert.throws(() => new TimedSession({ mode: 'normal', lang: 'fr', durationMs: 0, phrases: ['a'] }), RangeError);
  });

  it('↵ sans tap préalable : rien n’est compté', () => {
    const s = new TimedSession({ mode: 'normal', lang: 'fr', durationMs: 1000, phrases: ['a b'] });
    s.start(0);
    assert.equal(s.finishPhrase('x', 10).counted, false);
    assert.equal(s.record().phrases, 0);
  });

  it('stockage corrompu, indisponible ou enregistrement invalide', () => {
    const st = memStorage();
    st.setItem('nextglyph-measures', '{pas du json');
    assert.equal(new MeasureStore(st).totals('normal').sessions, 0);
    const store = new MeasureStore(null);
    assert.throws(() => store.add('autre', {}), RangeError);
    assert.throws(() => store.add('normal', null), TypeError);
    assert.equal(sanitizeRecord('x'), null);
    assert.equal(sanitizeRecord({ wpm: -5, taps: 'a' }).wpm, 0);
  });

  it('gain sans référence : null', () => {
    assert.equal(speedGain(modeTotals([]), modeTotals([])), null);
  });
});

describe('BoundaryValues', () => {
  it('la session se termine à la première phrase finie après la durée', () => {
    const s = new TimedSession({ mode: 'normal', lang: 'fr', durationMs: 1000, phrases: ['a', 'b'] });
    s.start(0);
    s.touch(100);
    assert.equal(s.finishPhrase('a', 999).finished, false);
    s.touch(1000);
    assert.equal(s.finishPhrase('b', 1000).finished, true);
    assert.equal(s.remainingMs(2000), 0);
  });

  it('comparaison insensible à la casse et aux espaces fines', () => {
    assert.equal(normalizeForCompare('  Bonjour  toi\n'), 'bonjour toi');
  });

  it('au plus 50 sessions par mode ; histogramme borné', () => {
    const store = new MeasureStore(null);
    for (let i = 0; i < 60; i++) store.add('normal', { chars: i });
    assert.equal(store.data.normal.length, 50);
    const t = new Tally();
    t.tap('letter', { activeCount: 28 });
    t.tap('letter', { activeCount: 27 });
    assert.equal(t.activeHist[27], 1);
    assert.equal(t.activeHist.reduce((a, b) => a + b, 0), 1);
  });

  it('⌫ après autre chose qu’un tap redistribué n’est pas compté comme effacé', () => {
    const t = new Tally();
    t.tap('letter', { redistributed: true });
    t.tap('space');
    t.tap('back');
    assert.equal(t.redistributedErased, 0);
  });
});
