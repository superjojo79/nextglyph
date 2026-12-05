// Distribution des continuations (SPEC §3, §5.2, §10.4, §10.6) et candidats.
// Mélange des lexiques actifs : P(c | p) = Σ_L π_L·mass_L(p·c) / Σ_L π_L·mass_L(p),
// c'est-à-dire π_FR·P_FR + π_EN·P_EN où chaque π_L est pondéré par la masse
// du préfixe dans L (a posteriori bayésien : un préfixe qui n'existe qu'en
// anglais pousse vers l'anglais).

import { LETTERS } from './normalize.js';

export const EDIT_PENALTY = {
  neighborSubstitution: 0.12,
  transposition: 0.12,
  substitution: 0.02,
  deletion: 0.04,
  insertion: 0.04,
};

const MIN_CORRECTION_LENGTH = 3;
const COMPLETION_CANDIDATES = 6;

/** Élisions françaises sans apostrophe et initiales devant lesquelles elles sont possibles (SPEC §5.5). */
export const ELISIONS = ['c', 'd', 'j', 'l', 'm', 'n', 's', 't', 'qu', 'jusqu', 'lorsqu', 'puisqu', 'quoiqu'];
const ELISION_INITIALS = 'aeiouyh'.split('');
const SEPARATOR_PENALTY = 0.5;
// Les pénalités d'édition du prototype sont environ 12 fois celles du moteur : même rapport pour l'élision.
const CORRECTION_SCALE = 12;

/** Poids d'une élision `e` : 0,5 × f(e') / masse des mots à initiale voyelle ou h ; 0 si le lexique ignore `e'`. */
export function elisionWeight(lex, e) {
  if (lex.lang !== 'fr' || !ELISIONS.includes(e)) return 0;
  const f = lex.forms(e).reduce((a, x) => a + (x.w.toLowerCase() === `${e}'` ? x.f : 0), 0);
  const initials = ELISION_INITIALS.reduce((a, c) => a + lex.childSum(lex.root, c), 0);
  return f > 0 && initials > 0 ? Math.min(1, (SEPARATOR_PENALTY * f) / initials) : 0;
}

/** Lectures « élision + mot » d'un texte tapé : [{elision, rest, weight}] (`rest` peut être vide). */
function elisionReadings(lex, t) {
  const out = [];
  for (const e of ELISIONS) {
    if (!t.startsWith(e)) continue;
    const rest = t.slice(e.length);
    if (rest !== '' && !ELISION_INITIALS.includes(rest[0])) continue;
    const weight = elisionWeight(lex, e);
    if (weight > 0) out.push({ elision: e, rest, weight });
  }
  return out;
}

/**
 * Distribution de la lettre suivante qui compte aussi les élisions non tapées (mode extrême) : après `ces`,
 * le `t` de `c'est` reste possible. Sans élision possible, c'est `letterDistribution`.
 */
export function typingDistribution(prefix, lexicons, pi, options = {}) {
  const base = letterDistribution(prefix, lexicons, pi, options);
  if (prefix === '') return base;
  const ws = weights(lexicons, pi);
  const acc = {};
  for (const c of LETTERS) acc[c] = 0;
  let total = 0;
  let elided = false;
  for (const { lex, w } of ws) {
    const node = lex.find(prefix);
    if (node) {
      total += w * node.sum;
      for (const c of LETTERS) acc[c] += w * lex.childSum(node, c);
    }
    for (const { rest, weight } of elisionReadings(lex, prefix)) {
      const target = lex.find(rest);
      if (!target) continue;
      for (const c of rest === '' ? ELISION_INITIALS : LETTERS) {
        const mass = w * weight * lex.childSum(target, c);
        acc[c] += mass;
        if (rest === '') total += mass;
        if (mass > 0) elided = true;
      }
      if (rest !== '') total += w * weight * target.sum;
    }
  }
  if (!elided) return base;
  const p = {};
  for (const c of LETTERS) p[c] = acc[c] / total;
  const max = Math.max(...LETTERS.map((c) => p[c]));
  const r = {};
  for (const c of LETTERS) r[c] = max > 0 ? p[c] / max : 1;
  return { known: true, corrected: false, p, r, pEnd: base.pEnd };
}

function weights(lexicons, pi) {
  return lexicons.map((lex) => ({ lex, w: (pi[lex.lang] ?? 0) / (lex.total || 1) }));
}

/** Variantes à distance d'édition 1 de `key` : Map(variante -> pénalité). */
export function editVariants(key, isNeighbor = () => false) {
  const out = new Map();
  const put = (v, pen) => {
    if (v !== key && v !== '' && (out.get(v) ?? 0) < pen) out.set(v, pen);
  };
  for (let i = 0; i < key.length; i++) {
    put(key.slice(0, i) + key.slice(i + 1), EDIT_PENALTY.deletion);
    if (i + 1 < key.length && key[i] !== key[i + 1]) {
      put(key.slice(0, i) + key[i + 1] + key[i] + key.slice(i + 2), EDIT_PENALTY.transposition);
    }
    for (const c of LETTERS) {
      if (c === key[i]) continue;
      const pen = isNeighbor(key[i], c) ? EDIT_PENALTY.neighborSubstitution : EDIT_PENALTY.substitution;
      put(key.slice(0, i) + c + key.slice(i + 1), pen);
    }
  }
  for (let i = 0; i <= key.length; i++) {
    for (const c of LETTERS) put(key.slice(0, i) + c + key.slice(i), EDIT_PENALTY.insertion);
  }
  return out;
}

function neutral() {
  const p = {};
  const r = {};
  for (const c of LETTERS) {
    p[c] = 1 / 26;
    r[c] = 1;
  }
  return { known: false, corrected: false, p, r, pEnd: 0 };
}

function fromMasses(prefixNodes, lexicons, pi) {
  // prefixNodes : Array<{ weight, nodes: Array<node|null> }> (un nœud par lexique)
  const ws = weights(lexicons, pi);
  const acc = {};
  for (const c of LETTERS) acc[c] = 0;
  let total = 0;
  let end = 0;
  for (const { weight, nodes } of prefixNodes) {
    nodes.forEach((node, i) => {
      if (!node) return;
      const w = ws[i].w * weight;
      total += w * node.sum;
      end += w * node.endSum;
      for (const c of LETTERS) acc[c] += w * ws[i].lex.childSum(node, c);
    });
  }
  return { acc, total, end };
}

/**
 * Distribution de la prochaine lettre pour un préfixe (clé normalisée).
 * Préfixe inconnu : correction à distance 1, sinon état neutre (§5.2).
 */
export function letterDistribution(prefix, lexicons, pi, { isNeighbor } = {}) {
  const direct = fromMasses(
    [{ weight: 1, nodes: lexicons.map((l) => l.find(prefix)) }],
    lexicons,
    pi,
  );
  let acc = direct.acc;
  let total = direct.total;
  let end = direct.end;
  let corrected = false;
  if (total <= 0) {
    if (prefix.length < 2) return neutral();
    const groups = [];
    for (const [variant, weight] of editVariants(prefix, isNeighbor)) {
      const nodes = lexicons.map((l) => l.find(variant));
      if (nodes.some(Boolean)) groups.push({ weight, nodes });
    }
    const mixed = fromMasses(groups, lexicons, pi);
    if (mixed.total <= 0) return neutral();
    ({ acc, total, end } = mixed);
    corrected = true;
  }
  const p = {};
  const r = {};
  let max = 0;
  for (const c of LETTERS) {
    p[c] = acc[c] / total;
    if (p[c] > max) max = p[c];
  }
  for (const c of LETTERS) r[c] = max > 0 ? p[c] / max : 1; // aucune continuation : touches au repos, seul l'espace réagit
  return { known: true, corrected, p, r, pEnd: Math.min(1, end / total) };
}

/**
 * Candidats pour un mot en cours `t` (clé normalisée) : formes exactes,
 * complétions et corrections à distance 1 sur le mot complet.
 * `p` est la part du candidat dans la masse totale (utilisée au §5.5).
 * @returns {{list: Array<{text: string, p: number, score: number, kind: string}>, total: number}}
 */
export function candidates(t, lexicons, pi, { isNeighbor } = {}) {
  const ws = weights(lexicons, pi);
  const map = new Map();
  let total = 0;
  const add = (text, score, kind) => {
    const cur = map.get(text);
    if (cur) {
      cur.score += score;
      if (kind === 'exact') cur.kind = 'exact';
    } else {
      map.set(text, { text, score, kind });
    }
  };
  ws.forEach(({ lex, w }) => {
    if (w <= 0) return;
    const node = lex.find(t);
    if (node) {
      for (const form of node.forms ?? []) add(form.w, w * form.f, 'exact');
      total += w * node.sum;
      for (const form of lex.top(node, COMPLETION_CANDIDATES, { includeOwn: false })) {
        add(form.w, w * form.f, 'completion');
      }
    }
    // Élision non tapée : `cest` → `c'est` ; si le reste est un mot, lui seul est candidat.
    for (const { elision, rest, weight } of elisionReadings(lex, t)) {
      const target = rest === '' ? null : lex.find(rest);
      if (!target) continue;
      const own = (target.forms ?? []).filter((x) => x.plain);
      const forms = own.length ? own : lex.top(target, COMPLETION_CANDIDATES).filter((x) => x.plain);
      for (const form of forms) {
        add(`${elision}'${form.w}`, w * weight * CORRECTION_SCALE * form.f, 'correction');
        total += w * weight * CORRECTION_SCALE * form.f;
      }
    }
    if (t.length >= MIN_CORRECTION_LENGTH) {
      for (const [variant, pen] of editVariants(t, isNeighbor)) {
        const vnode = lex.find(variant);
        for (const form of vnode?.forms ?? []) {
          add(form.w, w * form.f * pen, 'correction');
          total += w * form.f * pen;
        }
      }
    }
  });
  const list = [...map.values()]
    .map((c) => ({ ...c, p: total > 0 ? Math.min(1, c.score / total) : 0 }))
    .sort((a, b) => b.score - a.score);
  return { list, total };
}
