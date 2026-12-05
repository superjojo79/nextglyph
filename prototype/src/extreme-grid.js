// Mode extrême (cadrage « mode extrême » §2.5, §3, §12) : logique pure, sans DOM.
//   - grille alphabétique fixe 3 × 9 et rangée de fonctions fixe ;
//   - ensemble des lettres actives (masse 1 − ε, position 1 libre, lettres protégées) ;
//   - zones réelles de frappe : Voronoï pondéré restreint aux actives, avec noyau d'ancrage ;
//   - machine à états de la touche ✦ ;
//   - accents : affichage dominant en composition, cycle e → é → è → ê ;
//   - dictionnaire personnel (en mémoire seulement).

import { LETTERS, normalize, toKey } from './normalize.js';
import { isQuestion } from './questions.js';

export const APOSTROPHE = "'";
export const ROW_UNITS = 10;

/**
 * Dispositions de lettres (3 rangées). `x` : décalage de la rangée en u, `w` : largeur d'une case.
 * Alphabétique : 3 × 9 ; AZERTY / QWERTY compacts : rangées décalées comme au clavier classique
 * (QWERTY : rangée 2 décalée d'une demi-touche, rangée 3 centrée) ; l'apostrophe ferme la rangée 3.
 */
export const LAYOUT_ROWS = {
  alpha: [
    { keys: 'abcdefghi', x: 0, w: ROW_UNITS / 9 },
    { keys: 'jklmnopqr', x: 0, w: ROW_UNITS / 9 },
    { keys: "stuvwxyz'", x: 0, w: ROW_UNITS / 9 },
  ],
  azerty: [
    { keys: 'azertyuiop', x: 0, w: 1 },
    { keys: 'qsdfghjklm', x: 0, w: 1 },
    { keys: "wxcvbn'", x: 1.5, w: 1 },
  ],
  qwerty: [
    { keys: 'qwertyuiop', x: 0, w: 1 },
    { keys: 'asdfghjkl', x: 0.5, w: 1 },
    { keys: "zxcvbnm'", x: 1, w: 1 },
  ],
};
export const LAYOUT_NAMES = Object.keys(LAYOUT_ROWS);
export const GRID_IDS = LAYOUT_ROWS.alpha.map((r) => r.keys).join('').split('');

/**
 * Disposition par défaut du mode extrême : AZERTY si la langue active est le français, sinon celle du
 * mode normal du prototype (`normalLayout`, azerty ou qwerty).
 */
export function defaultLayout({ langActive, langPreferred, normalLayout }) {
  const french = langActive === 'fr' || (langActive === 'both' && langPreferred === 'fr');
  if (french) return 'azerty';
  return normalLayout === 'qwerty' ? 'qwerty' : 'azerty';
}

/** Rangée 4 : largeurs en unités (somme = 10), cadrage §2.5. */
const FN_WIDTH = { sym: 1.3, escape: 1.2, space: 4.5, enter: 1.3, back: 1.7 };
export const FN_ORDERS = {
  second: ['sym', 'escape', 'space', 'enter', 'back'],
  afterSpace: ['sym', 'space', 'escape', 'enter', 'back'],
  last: ['sym', 'space', 'enter', 'back', 'escape'],
};

/** Valeurs d'ε liées à la Prudence de la validation (§3.12). */
export const EPSILON_BY_PRUDENCE = { prudente: 0.001, normale: 0.002, audacieuse: 0.005 };

const MIN_PRIOR = 1e-3;

// ---------- Grille et géométrie (unités u : 10 u = largeur du clavier) ----------

/**
 * @param {{rowPitch: number, rowHeight?: number, fnOrder?: string[], layout?: string}} o
 *   rowPitch : pas vertical entre rangées (hauteur + écart) ; rowHeight : hauteur d'une touche ;
 *   layout : 'alpha' (défaut), 'azerty' ou 'qwerty'.
 */
export function makeGrid({ rowPitch, rowHeight = rowPitch, fnOrder = FN_ORDERS.second, layout = 'alpha' }) {
  if (!(rowPitch > 0)) throw new RangeError('Le pas de rangée doit être strictement positif.');
  if (!(rowHeight > 0) || rowHeight > rowPitch + 1e-9) {
    throw new RangeError('La hauteur d’une touche doit être comprise entre 0 et le pas de rangée.');
  }
  const def = LAYOUT_ROWS[layout];
  if (!def) throw new RangeError(`Disposition inconnue : ${layout}`);
  const cells = [];
  const rows = def.map((r, row) =>
    [...r.keys].map((id, col) => {
      const x = r.x + col * r.w;
      const y = row * rowPitch;
      const c = { id, col, row, x, y, w: r.w, h: rowHeight, cx: x + r.w / 2, cy: y + rowHeight / 2 };
      cells.push(c);
      return c;
    }),
  );
  let x = 0;
  const fns = fnOrder.map((id) => {
    const w = FN_WIDTH[id];
    if (w === undefined) throw new RangeError(`Touche de fonction inconnue : ${id}`);
    const k = { id, x, y: 3 * rowPitch, w, h: rowHeight };
    x += w;
    return k;
  });
  return { layout, rowPitch, rowHeight, cells, rows, byId: new Map(cells.map((c) => [c.id, c])), fns, gridHeight: 3 * rowPitch, totalHeight: 4 * rowPitch };
}

/** Case de la rangée sous le point en x ; dans les marges d'une rangée décalée, la case la plus proche. */
function cellInRow(grid, row, x) {
  const cells = grid.rows[row];
  return cells.find((c) => x >= c.x && x < c.x + c.w) ?? (x < cells[0].x ? cells[0] : cells[cells.length - 1]);
}

/** Case de la grille sous le point (marges des rangées décalées : case la plus proche) ; null hors grille. */
export function cellAt(grid, point) {
  if (point.y < 0 || point.y >= grid.gridHeight || point.x < 0 || point.x > ROW_UNITS) return null;
  return cellInRow(grid, Math.min(2, Math.floor(point.y / grid.rowPitch)), point.x);
}

/** Voisines visuelles d'une case : gauche, droite, et cases des rangées voisines qui contiennent son centre. */
export function neighborsOf(grid, cell) {
  const row = grid.rows[cell.row];
  const over = (r) => grid.rows[r].find((c) => cell.cx >= c.x && cell.cx < c.x + c.w) ?? null;
  return {
    left: row[cell.col - 1] ?? null,
    right: row[cell.col + 1] ?? null,
    up: cell.row > 0 ? over(cell.row - 1) : null,
    down: cell.row < 2 ? over(cell.row + 1) : null,
  };
}

/** Touche de la rangée de fonctions sous le point, ou null. */
export function fnAt(grid, point) {
  if (point.y < grid.gridHeight || point.y >= grid.totalHeight || point.x < 0 || point.x > ROW_UNITS) return null;
  return grid.fns.find((k) => point.x >= k.x && point.x < k.x + k.w) ?? grid.fns[grid.fns.length - 1];
}

/** Fonction « touches voisines » d'une grille (cases adjacentes, diagonales comprises), §3.10. */
export function makeNeighbor(grid) {
  return (a, b) => {
    const ca = grid.byId.get(a);
    const cb = grid.byId.get(b);
    if (!ca || !cb || a === b) return false;
    return Math.abs(ca.row - cb.row) <= 1 && Math.abs(ca.cx - cb.cx) <= 1.2 * Math.max(ca.w, cb.w);
  };
}

const neighborCache = new Map();

/** Adjacence d'une disposition (mémorisée). */
export function neighborFor(layout = 'alpha') {
  if (!neighborCache.has(layout)) neighborCache.set(layout, makeNeighbor(makeGrid({ rowPitch: 1.2, layout })));
  return neighborCache.get(layout);
}

/** Adjacence sur la grille alphabétique. */
export const gridNeighbor = (a, b) => neighborFor('alpha')(a, b);

// ---------- Ensemble actif (§3.12) ----------

/**
 * Part de masse du préfixe dont la forme d'affichage continue par une apostrophe (l', qu', aujourd'hui…).
 * Approximation : les meilleures formes du sous-arbre de chaque lexique.
 */
export function apostropheShare(prefix, lexicons, pi) {
  let mass = 0;
  let total = 0;
  for (const lex of lexicons) {
    const node = lex.find(prefix);
    if (!node) continue;
    const w = (pi[lex.lang] ?? 0) / (lex.total || 1);
    total += w * node.sum;
    for (const form of lex.top(node, 40)) {
      if (normalize(form.w).startsWith(`${prefix}'`)) mass += w * form.f;
    }
  }
  return total > 0 ? Math.min(1, mass / total) : 0;
}

/** Signes de l'appui long sur la touche de ponctuation dynamique, les plus fréquents d'abord. */
export const CONTEXT_SIGNS = ["'", ',', '.', '-', '?', '!', ':', '…'];
const SIGN_SHARE = 0.2;

/** Signe proposé par la touche dynamique : `'` après une élision ou `aujourd`, `-` après `peut`, `,` sinon. */
export function contextSign(prefix, lexicons, pi, { elided = false, text = '', lang = '' } = {}) {
  const complete = prefix === '' || lexicons.some((l) => l.forms(prefix).length > 0);
  const fallback = complete && isQuestion(`${text}${prefix}`, lang) ? '?' : ',';
  if (prefix === '') return fallback;
  if (elided) return APOSTROPHE;
  const share = (mark) => {
    let mass = 0;
    let total = 0;
    for (const lex of lexicons) {
      const node = lex.find(prefix);
      if (!node) continue;
      const w = (pi[lex.lang] ?? 0) / (lex.total || 1);
      total += w * node.sum;
      for (const form of lex.top(node, 40)) {
        if (normalize(form.w).startsWith(`${prefix}${mark}`)) mass += w * form.f;
      }
    }
    return total > 0 ? mass / total : 0;
  };
  if (share(APOSTROPHE) >= SIGN_SHARE) return APOSTROPHE;
  return share('-') >= SIGN_SHARE ? '-' : fallback;
}

/**
 * @param {object} o
 * @param {string} o.prefix  mot en cours (clé)
 * @param {{known: boolean, p: Record<string, number>}} o.dist  P(c | p) mélangée
 * @param {number} [o.apostrophe]  part d'apostrophe (apostropheShare)
 * @param {'magic'|'word'|'locked'} [o.mode]
 * @param {number} [o.epsilon]
 * @param {boolean} [o.filterFirst]  filtrer aussi la position 1
 * @param {Set<string>} [o.protectedLetters]  lettres menant à un mot du dictionnaire personnel
 * @returns {{active: Set<string>, probs: Record<string, number>, free: boolean}}
 *   free : aucune restriction (mode libre, position 1, préfixe inconnu ou ensemble vide)
 */
export function computeActive({ prefix, dist, apostrophe = 0, mode = 'magic', epsilon = 0.002, filterFirst = false, protectedLetters = new Set() }) {
  if (!(epsilon >= 0 && epsilon < 1)) throw new RangeError('ε doit être dans [0 ; 1[.');
  const probs = {};
  for (const c of LETTERS) probs[c] = dist?.p?.[c] ?? 0;
  probs[APOSTROPHE] = apostrophe;
  const all = () => ({ active: new Set(GRID_IDS), probs, free: true });
  if (mode !== 'magic') return all();
  if (!dist || !dist.known) return all();
  if (prefix === '' && !filterFirst) return all();
  const ranked = LETTERS.filter((c) => probs[c] > 0).sort((a, b) => probs[b] - probs[a] || (a < b ? -1 : 1));
  const mass = ranked.reduce((a, c) => a + probs[c], 0);
  if (mass <= 0) return all();
  const active = new Set();
  let cum = 0;
  for (const c of ranked) {
    if (cum >= (1 - epsilon) * mass - 1e-15) break;
    active.add(c);
    cum += probs[c];
  }
  // La touche de ponctuation dynamique (case de l'apostrophe) n'est jamais désactivée.
  active.add(APOSTROPHE);
  for (const c of protectedLetters) if (GRID_IDS.includes(c)) active.add(c);
  if (active.size === 1) return all();
  return { active, probs, free: false };
}

// ---------- Zones de frappe (§2.5) ----------

/**
 * Lettre produite par un tap dans la grille.
 *  1. noyau d'ancrage : moitié centrale (par défaut) d'une case active → cette lettre ;
 *  2. sinon : active maximisant N(point ; centre, σ) · max(p, minPrior)^λ (Voronoï pondéré,
 *     frontières droites) ou simple plus proche voisin parmi les actives.
 * @returns {{id: string, cell: object, inCore: boolean, redistributed: boolean}|null}
 */
export function hitZone(grid, point, { active, probs, lambda = 0.6, sigma = 0.3, core = 0.5, mode = 'voronoi' }) {
  const cell = cellAt(grid, point);
  if (!cell) return null;
  if (!(sigma > 0)) throw new RangeError('σ doit être strictement positif.');
  let candidates = active && active.size > 0 ? GRID_IDS.filter((id) => active.has(id)) : GRID_IDS;
  // La touche de ponctuation dynamique ne reçoit que les taps de sa propre case, jamais ceux d'une voisine ou d'une marge.
  const onSign = cell.id === APOSTROPHE && point.x >= cell.x && point.x < cell.x + cell.w;
  if (!onSign && candidates.length > 1) candidates = candidates.filter((id) => id !== APOSTROPHE);
  const inCore =
    Math.abs(point.x - cell.cx) <= (cell.w * core) / 2 + 1e-12 && Math.abs(point.y - cell.cy) <= (grid.rowPitch * core) / 2 + 1e-12;
  if (inCore && candidates.includes(cell.id)) return { id: cell.id, cell, inCore: true, redistributed: false };
  let best = null;
  let bestScore = -Infinity;
  for (const id of candidates) {
    const c = grid.byId.get(id);
    const d2 = (point.x - c.cx) ** 2 + (point.y - c.cy) ** 2;
    const prior = mode === 'voronoi' ? lambda * Math.log(Math.max(probs?.[id] ?? 0, MIN_PRIOR)) : 0;
    const score = (mode === 'voronoi' ? -d2 / (2 * sigma * sigma) : -d2) + prior;
    if (score > bestScore) {
      bestScore = score;
      best = id;
    }
  }
  return { id: best, cell, inCore: false, redistributed: best !== cell.id };
}

// ---------- Modèle d'affichage (croissance visuelle, §2.5, §3.1) ----------

export const GROWTH = {
  strong: { opacity: 0.8, label: 0.4 }, // intensités de Calme renforcé
  stronger: { opacity: 1, label: 0.7 },
  none: { opacity: 0, label: 0 },
};

/**
 * Modèle visuel d'une frappe : pour chaque case, active ou non, opacité, échelle du libellé
 * et débordement (en fraction de case) dans les voisines inactives. Rien ne se déplace.
 */
export function buildView(grid, { active, probs, free }, { growth = 'strong', overflow = 0.15, atWordStart = false } = {}) {
  const preset = GROWTH[growth];
  if (!preset) throw new RangeError(`Croissance inconnue : ${growth}`);
  const iota = atWordStart ? 0.5 : 1;
  const maxP = Math.max(...GRID_IDS.filter((id) => active.has(id)).map((id) => probs[id] ?? 0), 0);
  const cells = new Map();
  for (const c of grid.cells) {
    const isActive = active.has(c.id);
    if (c.id === APOSTROPHE && isActive) {
      cells.set(c.id, { id: c.id, active: true, r: 1, opacity: 1, labelScale: 1, overflow: { l: 0, r: 0, t: 0, b: 0 } });
      continue;
    }
    if (!isActive) {
      cells.set(c.id, { id: c.id, active: false, r: 0, opacity: 1, labelScale: 0.9, overflow: { l: 0, r: 0, t: 0, b: 0 } });
      continue;
    }
    const r = free || maxP <= 0 ? 1 : Math.min(1, (probs[c.id] ?? 0) / maxP);
    const s = Math.sqrt(r);
    const modulate = !free && preset.opacity > 0;
    const opBase = 0.55 + 0.45 * s;
    const opacity = modulate ? 1 - preset.opacity * iota * (1 - opBase) : 1;
    const labelScale = modulate ? 1 + preset.label * iota * (0.3 + 0.4 * s) : 1;
    const ov = modulate ? overflow * iota * (0.4 + 0.6 * s) : 0;
    const { left, right, up, down } = neighborsOf(grid, c);
    const free_ = (n) => (n && !active.has(n.id) ? ov : 0);
    cells.set(c.id, {
      id: c.id,
      active: true,
      r,
      opacity,
      labelScale,
      overflow: { l: free_(left), r: free_(right), t: free_(up), b: free_(down) },
    });
  }
  return { cells, activeCount: active.size, free };
}

// ---------- Contraste des lettres inactives (§2.5 : ≥ 3:1) ----------

function channel(v) {
  const c = v / 255;
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

export function luminance([r, g, b]) {
  return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
}

/** Rapport de contraste WCAG entre deux couleurs [r, g, b]. */
export function contrastRatio(a, b) {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

/**
 * Couleur la plus proche du fond qui atteint le rapport `ratio` avec lui, sur le segment fond → texte.
 * Si même le texte plein n'atteint pas le rapport, renvoie le texte.
 */
export function colorForContrast(fg, bg, ratio) {
  if (!(ratio >= 1)) throw new RangeError('Le rapport de contraste doit être ≥ 1.');
  const mix = (t) => fg.map((v, i) => Math.round(bg[i] + (v - bg[i]) * t));
  if (contrastRatio(mix(1), bg) < ratio) return mix(1);
  let lo = 0;
  let hi = 1;
  for (let i = 0; i < 24; i++) {
    const mid = (lo + hi) / 2;
    if (contrastRatio(mix(mid), bg) >= ratio) hi = mid;
    else lo = mid;
  }
  return mix(hi);
}

// ---------- Touche ✦ (§3.6) ----------

/**
 * magic (✦) → un appui : word (✧, un mot) → double appui : locked (✧ barré).
 * Le verrou (et le mode un mot) tombe à chaque nouveau champ ou nouvelle phrase.
 */
export class EscapeState {
  constructor({ doubleTapMs = 300 } = {}) {
    this.doubleTapMs = doubleTapMs;
    this.mode = 'magic';
    this.lastPress = -Infinity;
  }

  /** Appui sur ✦. Retourne 'one', 'lock' ou 'magic' (transition effectuée). */
  press(now) {
    if (this.mode === 'locked') {
      this.mode = 'magic';
      this.lastPress = -Infinity;
      return 'magic';
    }
    if (this.mode === 'word') {
      if (now - this.lastPress <= this.doubleTapMs) {
        this.mode = 'locked';
        this.lastPress = -Infinity;
        return 'lock';
      }
      this.mode = 'magic';
      this.lastPress = -Infinity;
      return 'magic';
    }
    this.mode = 'word';
    this.lastPress = now;
    return 'one';
  }

  /** Appui long : verrouille directement. */
  lock() {
    this.mode = 'locked';
    this.lastPress = -Infinity;
  }

  /** Fin du mot (espace, ponctuation, suggestion, ↵) : seul le mode un mot retombe. */
  endWord() {
    if (this.mode === 'word') this.mode = 'magic';
  }

  /** Nouveau champ ou nouvelle phrase : retour au mode magique. */
  reset() {
    this.mode = 'magic';
    this.lastPress = -Infinity;
  }
}

// ---------- Dictionnaire personnel (en mémoire, jamais écrit) ----------

export class PersonalDictionary {
  constructor() {
    this.words = new Map(); // clé -> forme d'affichage
    this.pending = null;
  }

  has(key) {
    return this.words.has(key);
  }

  get size() {
    return this.words.size;
  }

  /** Lettres qui prolongent un mot personnel à partir de `prefix` (lettres protégées, §3.7). */
  continuations(prefix) {
    const out = new Set();
    for (const key of this.words.keys()) {
      if (key.length > prefix.length && key.startsWith(prefix)) out.add(key[prefix.length]);
    }
    return out;
  }

  /** Mot libre validé : il sera adopté si l'action suivante n'est pas une annulation. */
  propose(text) {
    const key = toKey(text);
    this.pending = key === '' || /[^\p{L}'’-]/u.test(text) ? null : { key, text };
  }

  /** Adopte le mot en attente ; retourne ce mot (pour l'ajouter au lexique) ou null. */
  confirm() {
    const p = this.pending;
    this.pending = null;
    if (!p || this.words.has(p.key)) return null;
    this.words.set(p.key, p.text);
    return p;
  }

  cancel() {
    this.pending = null;
  }
}

// ---------- Accents (§3.4) ----------

export const ACCENTS = {
  a: ['à', 'â', 'ä'],
  c: ['ç'],
  e: ['é', 'è', 'ê', 'ë'],
  i: ['î', 'ï'],
  o: ['ô', 'ö'],
  u: ['ù', 'û', 'ü'],
  y: ['ÿ'],
};

/**
 * Affichage accentué dominant d'un préfixe en composition (règle des 95 %) : `écol` plutôt que `ecol`
 * quand une seule orthographe accentuée est probable (sur les meilleures formes du sous-arbre).
 */
export function accentedPrefix(key, lexicons, pi, share = 0.95) {
  if (key === '') return key;
  const masses = new Map();
  let total = 0;
  for (const lex of lexicons) {
    const node = lex.find(key);
    if (!node) continue;
    const w = (pi[lex.lang] ?? 0) / (lex.total || 1);
    for (const form of lex.top(node, 40)) {
      if (!form.plain) continue;
      const spelled = form.w.toLowerCase().slice(0, key.length);
      if (spelled.length !== key.length || toKey(spelled) !== key) continue;
      masses.set(spelled, (masses.get(spelled) ?? 0) + w * form.f);
      total += w * form.f;
    }
  }
  if (total <= 0) return key;
  const [[best, mass]] = [...masses].sort((a, b) => b[1] - a[1]);
  return mass / total >= share ? best : key;
}

/** Remplace les lettres de `text` par leur forme accentuée (en conservant la casse), lettre par lettre. */
export function mergeAccents(text, accented) {
  if (accented.length !== text.length) return text;
  return [...text]
    .map((ch, i) => {
      const a = accented[i];
      if (a === ch.toLowerCase() || toKey(a) !== toKey(ch)) return ch;
      return ch === ch.toLowerCase() ? a : a.toLocaleUpperCase();
    })
    .join('');
}

/**
 * Variantes accentuées de la dernière lettre de `key`, la plus probable d'après le dictionnaire d'abord,
 * puis les autres dans l'ordre fixe de ACCENTS.
 */
export function accentVariants(key, lexicons, pi) {
  const letter = key[key.length - 1];
  const fixed = ACCENTS[letter] ?? [];
  if (fixed.length === 0) return [];
  const scores = new Map();
  const node = lexicons.map((lex) => ({ lex, node: lex.find(key) })).filter((x) => x.node);
  for (const { lex, node: n } of node) {
    const w = (pi[lex.lang] ?? 0) / (lex.total || 1);
    for (const form of lex.top(n, 60)) {
      if (!form.plain || form.w.length < key.length) continue;
      const ch = form.w.toLowerCase()[key.length - 1];
      if (fixed.includes(ch) && toKey(form.w.slice(0, key.length)) === key) {
        scores.set(ch, (scores.get(ch) ?? 0) + w * form.f);
      }
    }
  }
  const ranked = [...scores].sort((a, b) => b[1] - a[1]).map(([ch]) => ch);
  return [...ranked, ...fixed.filter((ch) => !ranked.includes(ch))];
}

/**
 * Cycle de la touche accent : e → é → è → ê → ë → e. L'état se réinitialise dès que le mot change.
 */
export class AccentCycler {
  constructor() {
    this.forced = new Map(); // position -> lettre accentuée forcée
    this.state = null;
  }

  reset() {
    this.forced.clear();
    this.state = null;
  }

  /** Une lettre est tapée ou effacée : le cycle repart de zéro ; les accents forcés au-delà du mot tombent. */
  touch(length) {
    this.state = null;
    for (const pos of [...this.forced.keys()]) if (pos >= length) this.forced.delete(pos);
  }

  /** Appui : retourne la lettre affichée à la dernière position (accentuée ou simple), ou null si aucune variante. */
  press(key, lexicons, pi) {
    if (key === '') return null;
    const pos = key.length - 1;
    if (!this.state || this.state.key !== key) {
      const variants = accentVariants(key, lexicons, pi);
      if (variants.length === 0) return null;
      this.state = { key, variants, index: -1 };
    }
    const st = this.state;
    st.index = (st.index + 1) % (st.variants.length + 1);
    if (st.index === st.variants.length) {
      this.forced.delete(pos);
      return key[pos];
    }
    this.forced.set(pos, st.variants[st.index]);
    return st.variants[st.index];
  }

  /** Applique les accents forcés à un mot inséré (casse conservée) ; inchangé si l'indexation ne correspond pas. */
  apply(text) {
    if (this.forced.size === 0) return text;
    const chars = [...text];
    for (const [pos, a] of this.forced) {
      if (pos >= chars.length || toKey(a) !== toKey(chars[pos])) continue;
      chars[pos] = chars[pos] === chars[pos].toLowerCase() ? a : a.toLocaleUpperCase();
    }
    return chars.join('');
  }
}

/** Affiche un mot en composition avec les lettres forcées (touche accent) et l'affichage accentué dominant. */
export function composingDisplay(shown, key, { accented = key, forced = new Map() } = {}) {
  let out = shown;
  if (accented !== key) out = mergeAccents(out, accented);
  if (forced.size > 0) {
    const chars = [...out];
    for (const [pos, a] of forced) {
      if (pos < chars.length) chars[pos] = chars[pos] === chars[pos].toLowerCase() ? a : a.toLocaleUpperCase();
    }
    out = chars.join('');
  }
  return out;
}
