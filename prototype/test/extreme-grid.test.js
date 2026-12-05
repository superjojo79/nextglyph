import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import { Lexicon } from '../src/lexicon.js';
import { letterDistribution } from '../src/distribution.js';
import {
  AccentCycler, EscapeState, GRID_IDS, PersonalDictionary, accentVariants, accentedPrefix, apostropheShare, buildView, cellAt,
  colorForContrast, composingDisplay, computeActive, contrastRatio, defaultLayout, fnAt, gridNeighbor, hitZone, makeGrid, mergeAccents,
  neighborFor, LAYOUT_NAMES,
} from '../src/extreme-grid.js';
import { MINI_FR } from '../testkit/fixtures.js';

const grid = makeGrid({ rowPitch: 1.2, rowHeight: 1.1 });
const lex = new Lexicon(MINI_FR, { lang: 'fr' });
const PI = { fr: 1 };
const dist = (prefix) => letterDistribution(prefix, [lex], PI);
const center = (id) => {
  const c = grid.byId.get(id);
  return { x: c.cx, y: c.cy };
};
const azerty = makeGrid({ rowPitch: 1.2, rowHeight: 1.1, layout: 'azerty' });
const qwerty = makeGrid({ rowPitch: 1.2, rowHeight: 1.1, layout: 'qwerty' });
const centerIn = (g, id) => {
  const c = g.byId.get(id);
  return { x: c.cx, y: c.cy };
};
const zone = (point, active, extra = {}) => hitZone(grid, point, { active: new Set(active), probs: {}, ...extra });

describe('HappyPath', () => {
  it('AZERTY : 27 cases (26 lettres et l’apostrophe), rangées 1 et 2 de 10, rangée 3 décalée', () => {
    assert.equal(azerty.cells.length, 27);
    assert.deepEqual(azerty.rows.map((r) => r.length), [10, 10, 7]);
    assert.equal(azerty.rows[0][0].id, 'a');
    assert.equal(azerty.rows[2][0].x, 1.5);
    assert.deepEqual([...azerty.cells.map((c) => c.id)].sort(), [...GRID_IDS].sort());
  });

  it('QWERTY : rangée 2 décalée d’une demi-touche', () => {
    assert.deepEqual(qwerty.rows.map((r) => r.length), [10, 9, 8]);
    assert.equal(qwerty.rows[1][0].x, 0.5);
    assert.equal(qwerty.rows[0][0].id, 'q');
  });

  it('AZERTY : un tap au centre d’une case active donne sa lettre', () => {
    const probs = { z: 0.0011, e: 0.99 };
    for (const lambda of [0, 0.6, 2]) {
      const hit = hitZone(azerty, centerIn(azerty, 'z'), { active: new Set(['z', 'e']), probs, lambda });
      assert.equal(hit.id, 'z');
      assert.equal(hit.inCore, true);
    }
  });

  it('AZERTY : un tap sur une case inactive va à une lettre active voisine', () => {
    const hit = hitZone(azerty, centerIn(azerty, 'r'), { active: new Set(['e', 'o']), probs: {}, lambda: 0 });
    assert.equal(hit.id, 'e');
    assert.equal(hit.redistributed, true);
  });

  it('AZERTY : après « bonjo », une seule lettre active reçoit toute la zone, marges de la rangée 3 comprises', () => {
    const { active } = computeActive({ prefix: 'bonjo', dist: dist('bonjo') });
    assert.deepEqual([...active], ['u', "'"]);
    for (const p of [{ x: 0.1, y: 2.6 }, { x: 9.9, y: 2.6 }, { x: 0.2, y: 0.1 }, { x: 5, y: 1.4 }]) {
      assert.equal(hitZone(azerty, p, { active, probs: {}, lambda: 0.6 }).id, 'u');
    }
  });

  it('AZERTY : débordement visuel vers la case voisine inactive, sans déplacement', () => {
    const st = computeActive({ prefix: 'bonjo', dist: dist('bonjo') });
    const before = azerty.byId.get('u').x;
    const v = buildView(azerty, st, { growth: 'strong', overflow: 0.15 });
    assert.ok(v.cells.get('u').overflow.l > 0 && v.cells.get('u').overflow.r > 0);
    assert.equal(azerty.byId.get('u').x, before);
  });

  it('adjacence propre à la disposition (AZERTY : a voisine de z, pas de b)', () => {
    assert.equal(neighborFor('azerty')('a', 'z'), true);
    assert.equal(neighborFor('azerty')('a', 'q'), true);
    assert.equal(neighborFor('azerty')('a', 'b'), false);
    assert.equal(neighborFor('alpha')('a', 'b'), true);
    assert.equal(neighborFor('qwerty')('q', 'a'), true);
  });

  it('disposition par défaut : AZERTY en français, sinon celle du mode normal', () => {
    assert.equal(defaultLayout({ langActive: 'fr', langPreferred: 'en', normalLayout: 'qwerty' }), 'azerty');
    assert.equal(defaultLayout({ langActive: 'both', langPreferred: 'fr', normalLayout: 'qwerty' }), 'azerty');
    assert.equal(defaultLayout({ langActive: 'en', langPreferred: 'en', normalLayout: 'qwerty' }), 'qwerty');
    assert.equal(defaultLayout({ langActive: 'en', langPreferred: 'en', normalLayout: 'azerty' }), 'azerty');
  });

  it('la grille a 27 cases fixes et une rangée de fonctions de 10 u', () => {
    assert.equal(grid.cells.length, 27);
    assert.equal(GRID_IDS.join(''), "abcdefghijklmnopqrstuvwxyz'");
    assert.ok(Math.abs(grid.fns.reduce((a, k) => a + k.w, 0) - 10) < 1e-9);
    assert.deepEqual(grid.fns.map((k) => k.id), ['sym', 'escape', 'space', 'enter', 'back']);
  });

  it('ensemble actif : plus petit ensemble atteignant la masse 1 − ε', () => {
    const { active, free } = computeActive({ prefix: 'bonjo', dist: dist('bonjo'), epsilon: 0.002 });
    assert.deepEqual([...active], ['u', "'"]);
    assert.equal(free, false);
  });

  it('un tap au centre d’une case active donne toujours cette lettre, même face à une voisine très probable', () => {
    const probs = { a: 0.0011, b: 0.99 };
    for (const lambda of [0, 0.6, 2]) {
      const hit = zone(center('a'), ['a', 'b'], { probs, lambda });
      assert.equal(hit.id, 'a');
      assert.equal(hit.inCore, true);
    }
  });

  it('un tap dans une case inactive donne la lettre active la plus proche (Voronoï)', () => {
    const hit = zone(center('c'), ['b', 'i'], { lambda: 0 });
    assert.equal(hit.id, 'b');
    assert.equal(hit.redistributed, true);
  });

  it('une seule lettre active : toute la grille donne cette lettre', () => {
    for (const c of grid.cells) assert.equal(zone(center(c.id), ['z']).id, 'z');
    assert.equal(zone({ x: 9.9, y: 0.01 }, ['z']).id, 'z');
  });

  it('le poids de probabilité déplace la frontière vers la lettre la moins probable', () => {
    const p = { x: (center('a').x + center('c').x) / 2 - 0.05, y: center('a').y };
    const probs = { a: 0.01, c: 0.99 };
    assert.equal(zone(p, ['a', 'c'], { probs, core: 0.3, lambda: 0 }).id, 'a');
    assert.equal(zone(p, ['a', 'c'], { probs, core: 0.3, lambda: 1, sigma: 0.2 }).id, 'c');
  });

  it('modèle d’affichage : actives estompées selon r, inactives sans croissance, débordement limité', () => {
    const st = computeActive({ prefix: 'bonjo', dist: dist('bonjo') });
    const v = buildView(grid, st, { growth: 'strong', overflow: 0.15 });
    assert.equal(v.cells.get('u').active, true);
    assert.ok(v.cells.get('u').overflow.l > 0 && v.cells.get('u').overflow.l <= 0.15);
    assert.equal(v.cells.get('a').active, false);
    assert.equal(v.cells.get('a').overflow.l, 0);
  });

  it('modèle d’affichage : les actives grossissent quand l’ensemble est restreint', () => {
    const st = computeActive({ prefix: 'bon', dist: dist('bon'), epsilon: 0.2 });
    const v = buildView(grid, st, { growth: 'strong' });
    const top = [...st.active].map((id) => v.cells.get(id).labelScale);
    assert.ok(Math.max(...top) > 1);
  });

  it('machine à états ✦ : un mot, verrou par double appui, retour par appui', () => {
    const e = new EscapeState({ doubleTapMs: 300 });
    assert.equal(e.press(0), 'one');
    assert.equal(e.mode, 'word');
    assert.equal(e.press(100), 'lock');
    assert.equal(e.mode, 'locked');
    e.endWord();
    assert.equal(e.mode, 'locked');
    assert.equal(e.press(1000), 'magic');
    e.press(2000);
    e.endWord();
    assert.equal(e.mode, 'magic');
  });

  it('accent cyclique : é → è → ê → ë → e et application au mot inséré', () => {
    const c = new AccentCycler();
    const seen = [1, 2, 3, 4, 5].map(() => c.press('cafe', [lex], PI));
    assert.deepEqual(seen, ['é', 'è', 'ê', 'ë', 'e']);
    c.press('cafe', [lex], PI);
    assert.equal(c.apply('Cafe'), 'Café');
  });

  it('affichage accentué dominant en composition', () => {
    const l = new Lexicon([{ w: 'école', f: 100 }], { lang: 'fr' });
    assert.equal(accentedPrefix('ecol', [l], PI), 'écol');
    assert.equal(composingDisplay('Ecol', 'ecol', { accented: 'écol' }), 'Écol');
  });

  it('dictionnaire personnel : lettres protégées, adoption après proposition', () => {
    const d = new PersonalDictionary();
    d.propose('Zorglub');
    assert.equal(d.confirm().key, 'zorglub');
    assert.deepEqual([...d.continuations('zo')], ['r']);
    const st = computeActive({ prefix: 'bonjo', dist: dist('bonjo'), protectedLetters: d.continuations('') });
    assert.ok(st.active.has('z') && st.active.has('u'));
  });

  it('le contraste choisi est atteint', () => {
    const c = colorForContrast([0, 0, 0], [227, 229, 234], 3);
    assert.ok(contrastRatio(c, [227, 229, 234]) >= 3);
    assert.ok(contrastRatio(c, [227, 229, 234]) < 3.3);
  });

  it('adjacence sur la grille alphabétique et rangée de fonctions', () => {
    assert.equal(gridNeighbor('a', 'b'), true);
    assert.equal(gridNeighbor('a', 'k'), true);
    assert.equal(gridNeighbor('a', 'c'), false);
    assert.equal(fnAt(grid, { x: 5, y: 3.7 }).id, 'space');
  });

  it('part d’apostrophe après une élision', () => {
    const l = new Lexicon([{ w: "l'école", f: 100 }, { w: 'lac', f: 1 }], { lang: 'fr' });
    assert.ok(apostropheShare('l', [l], PI) > 0.9);
  });
});

describe('ErrorCases', () => {
  it('disposition inconnue refusée', () => {
    assert.throws(() => makeGrid({ rowPitch: 1.2, layout: 'dvorak' }), RangeError);
  });

  it('AZERTY : une lettre inactive n’est jamais produite, y compris dans les marges décalées', () => {
    const active = new Set(['e', 'o', 'n']);
    for (let x = 0; x <= 10; x += 0.25) {
      for (let y = 0; y < 3.5; y += 0.1) {
        const h = hitZone(azerty, { x, y }, { active, probs: { e: 0.5, o: 0.3, n: 0.2 } });
        if (h) assert.ok(active.has(h.id), `${x},${y} -> ${h.id}`);
      }
    }
  });

  it('AZERTY : hors grille (rangée de fonctions) aucune lettre', () => {
    assert.equal(hitZone(azerty, { x: 5, y: 3.8 }, { active: new Set(['a']), probs: {} }), null);
    assert.equal(neighborFor('azerty')('a', '?'), false);
  });

  it('grille invalide : erreur', () => {
    assert.throws(() => makeGrid({ rowPitch: 0 }), RangeError);
    assert.throws(() => makeGrid({ rowPitch: 1, rowHeight: 2 }), RangeError);
    assert.throws(() => makeGrid({ rowPitch: 1, fnOrder: ['x'] }), RangeError);
  });

  it('ε hors de [0 ; 1[ est refusé', () => {
    assert.throws(() => computeActive({ prefix: 'a', dist: dist('b'), epsilon: 1 }), RangeError);
  });

  it('σ nul refusé et croissance inconnue refusée', () => {
    assert.throws(() => zone(center('a'), ['a'], { sigma: 0 }), RangeError);
    assert.throws(() => buildView(grid, computeActive({ prefix: '', dist: dist('') }), { growth: 'x' }), RangeError);
  });

  it('préfixe inconnu, ensemble vide ou mode libre : toutes les cases actives', () => {
    assert.equal(computeActive({ prefix: 'qzx', dist: dist('qzx') }).active.size, 27);
    assert.equal(computeActive({ prefix: 'bonjour', dist: dist('bonjour') }).active.size, 27);
    assert.equal(computeActive({ prefix: 'bonjo', dist: dist('bonjo'), mode: 'word' }).active.size, 27);
    assert.equal(computeActive({ prefix: 'bonjo', dist: dist('bonjo'), mode: 'locked' }).free, true);
  });

  it('point hors grille : aucune lettre ; touche inconnue sans voisine', () => {
    assert.equal(zone({ x: 5, y: 3.8 }, ['a']), null);
    assert.equal(cellAt(grid, { x: -1, y: 0 }), null);
    assert.equal(fnAt(grid, { x: 5, y: 0.2 }), null);
    assert.equal(gridNeighbor('a', '?'), false);
  });

  it('une lettre inactive n’est jamais produite par un tap', () => {
    const active = new Set(['b', 'n', 'o']);
    for (let x = 0; x < 10; x += 0.25) {
      for (let y = 0; y < 3.5; y += 0.1) {
        const h = hitZone(grid, { x, y }, { active, probs: { b: 0.1, n: 0.7, o: 0.2 } });
        if (h) assert.ok(active.has(h.id), `${x},${y} -> ${h.id}`);
      }
    }
  });

  it('accent cyclique : lettre sans variante, mot vide, mot personnel invalide ou annulé', () => {
    const c = new AccentCycler();
    assert.equal(c.press('bn', [lex], PI), null);
    assert.equal(c.press('', [lex], PI), null);
    assert.equal(new PersonalDictionary().confirm(), null);
    const d = new PersonalDictionary();
    d.propose('a1b');
    assert.equal(d.confirm(), null);
    d.propose('zorglub');
    d.cancel();
    assert.equal(d.confirm(), null);
    assert.equal(d.size, 0);
  });

  it('contraste < 1 refusé', () => {
    assert.throws(() => colorForContrast([0, 0, 0], [255, 255, 255], 0.5), RangeError);
  });
});

describe('BoundaryValues', () => {
  it('AZERTY : position 1 jamais filtrée (27 actives), filtrage seulement sur demande', () => {
    assert.equal(computeActive({ prefix: '', dist: dist('') }).active.size, 27);
    assert.ok(computeActive({ prefix: '', dist: dist(''), filterFirst: true, epsilon: 0.5 }).active.size < 27);
  });

  it('chaque disposition : tout point de la zone des lettres reçoit une lettre, noyaux d’abord', () => {
    for (const name of LAYOUT_NAMES) {
      const g = makeGrid({ rowPitch: 1.2, rowHeight: 1.1, layout: name });
      const active = new Set(['e', 'n']);
      for (let x = 0; x <= 10; x += 0.5) {
        for (let y = 0; y < 3.6; y += 0.3) {
          const h = hitZone(g, { x, y }, { active, probs: { e: 0.7, n: 0.3 } });
          assert.ok(h && active.has(h.id), `${name} ${x},${y}`);
        }
      }
      assert.equal(hitZone(g, centerIn(g, 'e'), { active, probs: { e: 0.01, n: 0.99 }, lambda: 2 }).id, 'e');
    }
  });

  it('la marge gauche de la rangée 3 appartient à la case la plus proche (bord du noyau exclu)', () => {
    const c = azerty.rows[2][0];
    const h = hitZone(azerty, { x: 0.05, y: c.cy }, { active: new Set(['w', 'a']), probs: {}, lambda: 0 });
    assert.equal(h.inCore, false);
    assert.ok(['w', 'a'].includes(h.id));
  });

  it('position 1 : toutes actives sauf filtrage demandé', () => {
    assert.equal(computeActive({ prefix: '', dist: dist('') }).active.size, 27);
    assert.ok(computeActive({ prefix: '', dist: dist(''), filterFirst: true, epsilon: 0.5 }).active.size < 27);
  });

  it('ε plus grand : ensemble plus petit ou égal', () => {
    const n = (eps) => computeActive({ prefix: 'bon', dist: dist('bon'), epsilon: eps }).active.size;
    assert.ok(n(0.005) <= n(0.001));
    assert.ok(n(0.5) <= n(0.005));
  });

  it('noyau : le bord du noyau reste dans la lettre, juste au-delà la redistribution est possible', () => {
    const c = grid.byId.get('a');
    const probs = { a: 0.001, b: 0.999 };
    const edge = { x: c.cx + (c.w * 0.5) / 2, y: c.cy };
    assert.equal(zone(edge, ['a', 'b'], { probs, lambda: 2, sigma: 0.15 }).id, 'a');
    const out = { x: c.cx + (c.w * 0.5) / 2 + 0.3, y: c.cy };
    assert.equal(zone(out, ['a', 'b'], { probs, lambda: 2, sigma: 0.15 }).id, 'b');
  });

  it('début de mot : modulation atténuée de moitié ; croissance « aucune » : aucun effet', () => {
    const st = computeActive({ prefix: 'bon', dist: dist('bon') });
    const plein = buildView(grid, st, { growth: 'strong' }).cells.get('j');
    const demi = buildView(grid, st, { growth: 'strong', atWordStart: true }).cells.get('j');
    assert.ok(demi.opacity >= plein.opacity);
    const none = buildView(grid, st, { growth: 'none' }).cells.get('j');
    assert.equal(none.labelScale, 1);
    assert.equal(none.overflow.r, 0);
  });

  it('double appui juste dans / hors du délai', () => {
    const e = new EscapeState({ doubleTapMs: 300 });
    e.press(0);
    assert.equal(e.press(300), 'lock');
    const f = new EscapeState({ doubleTapMs: 300 });
    f.press(0);
    assert.equal(f.press(301), 'magic');
    f.lock();
    assert.equal(f.mode, 'locked');
    f.reset();
    assert.equal(f.mode, 'magic');
  });

  it('mergeAccents : longueurs différentes ignorées ; accents forcés hors mot ignorés', () => {
    assert.equal(mergeAccents('ecol', 'école'), 'ecol');
    assert.equal(mergeAccents('Ecol', 'écol'), 'Écol');
    const c = new AccentCycler();
    c.forced.set(9, 'é');
    assert.equal(c.apply('abc'), 'abc');
    c.touch(2);
    assert.equal(c.forced.size, 0);
  });

  it('variantes : ordre selon le dictionnaire puis ordre fixe', () => {
    const l = new Lexicon([{ w: 'pêche', f: 10 }, { w: 'péché', f: 1 }], { lang: 'fr' });
    assert.deepEqual(accentVariants('pe', [l], PI).slice(0, 2), ['ê', 'é']);
    assert.deepEqual(accentVariants('x', [l], PI), []);
  });
});
