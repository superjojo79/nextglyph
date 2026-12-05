// Session chronométrée à phrases imposées (cadrage mode extrême §11.1, §11.3, §12.2) : logique pure.
// Confidentialité (§8) : seuls des agrégats numériques sont conservés. Jamais de texte, de séquence
// de frappes ni d'horodatage ; le texte tapé n'existe que le temps d'une phrase, en mémoire.

import { toKey } from './normalize.js';

export const MEASURE_STORAGE_KEY = 'nextglyph-measures';
export const MEASURE_SCHEMA = 'nextglyph-measures-1';
export const MAX_SESSIONS_PER_MODE = 50;
export const HIST_LENGTH = 28; // nombre de lettres actives de 0 à 27

/** Distance d'édition minimale (Levenshtein) entre deux chaînes. */
export function levenshtein(a, b) {
  const x = [...a];
  const y = [...b];
  let prev = Array.from({ length: y.length + 1 }, (_, j) => j);
  for (let i = 1; i <= x.length; i++) {
    const cur = [i];
    for (let j = 1; j <= y.length; j++) {
      cur[j] = Math.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (x[i - 1] === y[j - 1] ? 0 : 1));
    }
    prev = cur;
  }
  return prev[y.length];
}

/** Forme comparée à la phrase imposée : minuscules, espaces (fines, insécables, sauts de ligne) réduits. */
export function normalizeForCompare(s) {
  return s.toLowerCase().replace(/[\s  ]+/g, ' ').trim();
}

function mulberry32(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

/**
 * Phrases imposées tirées d'un lexique d'exemple (data/sample-<langue>.json) : mots courants pondérés par
 * leur fréquence, sans trait d'union, séquence déterminée par `seed` (mêmes phrases pour les deux modes).
 * @param {Array<{w: string, f: number}>} entries
 */
export function makePhrases(entries, { count = 30, seed = 1, words = 6, pool = 400 } = {}) {
  if (!Array.isArray(entries)) throw new TypeError('Le lexique d’exemple doit être un tableau.');
  const usable = entries
    .filter((e) => typeof e?.w === 'string' && Number.isFinite(e.f) && e.f > 0 && /^[\p{L}']+$/u.test(e.w) && e.w.length >= 2 && toKey(e.w) !== '')
    .sort((a, b) => b.f - a.f)
    .slice(0, pool);
  if (usable.length < 2) throw new RangeError('Pas assez de mots pour composer des phrases.');
  const total = usable.reduce((a, e) => a + e.f, 0);
  const rand = mulberry32(seed);
  const pick = () => {
    let r = rand() * total;
    for (const e of usable) {
      r -= e.f;
      if (r <= 0) return e.w;
    }
    return usable[usable.length - 1].w;
  };
  const out = [];
  for (let i = 0; i < count; i++) {
    const phrase = [];
    while (phrase.length < words) {
      const w = pick();
      if (w !== phrase[phrase.length - 1]) phrase.push(w);
    }
    out.push(phrase.join(' '));
  }
  return out;
}

/** Compteurs commutatifs d'une session. Seul `lastRedistributed` est un état fugace, jamais exporté. */
export class Tally {
  constructor() {
    this.taps = 0;
    this.letters = 0;
    this.lettersMagic = 0;
    this.lettersFree = 0;
    this.backspaces = 0;
    this.redistributed = 0;
    this.redistributedErased = 0;
    this.coreTaps = 0;
    this.offCoreTaps = 0;
    this.escapeOne = 0;
    this.escapeLock = 0;
    this.words = 0;
    this.freeWords = 0;
    this.activeHist = new Array(HIST_LENGTH).fill(0);
    this.lastRedistributed = false;
  }

  /**
   * @param {'letter'|'back'|'space'|'enter'|'other'} kind
   * @param {{free?: boolean, redistributed?: boolean, inCore?: boolean, activeCount?: number}} [info]  (mode extrême)
   */
  tap(kind, info = {}) {
    this.taps++;
    if (kind === 'letter') {
      this.letters++;
      if (info.free) this.lettersFree++;
      else if (info.activeCount !== undefined) this.lettersMagic++;
      if (info.redistributed) this.redistributed++;
      if (info.inCore === true) this.coreTaps++;
      else if (info.inCore === false) this.offCoreTaps++;
      if (Number.isInteger(info.activeCount) && info.activeCount >= 0 && info.activeCount < HIST_LENGTH) {
        this.activeHist[info.activeCount]++;
      }
      this.lastRedistributed = !!info.redistributed;
      return;
    }
    if (kind === 'back') {
      this.backspaces++;
      if (this.lastRedistributed) this.redistributedErased++;
    }
    this.lastRedistributed = false;
  }

  escape(kind) {
    if (kind === 'one') this.escapeOne++;
    else if (kind === 'lock') this.escapeLock++;
    this.lastRedistributed = false;
  }

  /** Un mot est terminé ; `free` : il l'a été en mode libre pour un mot. */
  word(free) {
    this.words++;
    if (free) this.freeWords++;
  }

  toJSON() {
    const { lastRedistributed, ...rest } = this;
    return { ...rest, activeHist: [...this.activeHist] };
  }
}

/**
 * Session chronométrée. Le temps actif d'une phrase court du premier tap jusqu'à ↵ ;
 * la session se termine à la fin de la phrase en cours une fois la durée écoulée.
 */
export class TimedSession {
  constructor({ mode, lang, durationMs, phrases }) {
    if (!Array.isArray(phrases) || phrases.length === 0) throw new RangeError('Au moins une phrase est requise.');
    if (!(durationMs > 0)) throw new RangeError('La durée doit être strictement positive.');
    this.mode = mode;
    this.lang = lang;
    this.durationMs = durationMs;
    this.phrases = phrases;
    this.state = 'idle';
    this.index = 0;
    this.startedAt = null;
    this.phraseStart = null;
    this.done = 0;
    this.chars = 0;
    this.activeMs = 0;
    this.editDistance = 0;
    this.targetChars = 0;
    this.tally = new Tally();
  }

  get target() {
    return this.state === 'running' ? this.phrases[this.index % this.phrases.length] : null;
  }

  start(now) {
    this.state = 'running';
    this.startedAt = now;
    this.phraseStart = null;
  }

  remainingMs(now) {
    return this.state === 'running' ? Math.max(0, this.durationMs - (now - this.startedAt)) : 0;
  }

  /** Premier tap de la phrase : lance son chronomètre. */
  touch(now) {
    if (this.state === 'running' && this.phraseStart === null) this.phraseStart = now;
  }

  /**
   * ↵ : termine la phrase. Sans aucun tap avant, rien n'est compté.
   * @returns {{counted: boolean, finished: boolean, errors: number}}
   */
  finishPhrase(finalText, now) {
    if (this.state !== 'running' || this.phraseStart === null) return { counted: false, finished: this.state === 'done', errors: 0 };
    const typed = normalizeForCompare(finalText);
    const target = normalizeForCompare(this.target);
    const errors = levenshtein(typed, target);
    this.done++;
    this.chars += typed.length;
    this.targetChars += target.length;
    this.activeMs += now - this.phraseStart;
    this.editDistance += errors;
    this.index++;
    this.phraseStart = null;
    if (now - this.startedAt >= this.durationMs) this.state = 'done';
    return { counted: true, finished: this.state === 'done', errors };
  }

  /** Arrêt manuel : la phrase en cours n'est pas comptée. */
  stop() {
    this.state = 'done';
  }

  /** Agrégat numérique de la session (aucun texte). */
  record() {
    const minutes = this.activeMs / 60000;
    const t = this.tally.toJSON();
    return {
      phrases: this.done,
      chars: this.chars,
      targetChars: this.targetChars,
      activeMs: Math.round(this.activeMs),
      wpm: minutes > 0 ? this.chars / 5 / minutes : 0,
      editDistance: this.editDistance,
      ...t,
    };
  }
}

const NUMERIC_KEYS = [
  'phrases', 'chars', 'targetChars', 'activeMs', 'wpm', 'editDistance', 'taps', 'letters', 'lettersMagic', 'lettersFree', 'backspaces',
  'redistributed', 'redistributedErased', 'coreTaps', 'offCoreTaps', 'escapeOne', 'escapeLock', 'words', 'freeWords',
];

/** Ne conserve que les champs numériques connus (garantie « aucun texte dans le stockage »). */
export function sanitizeRecord(rec) {
  if (!rec || typeof rec !== 'object') return null;
  const out = {};
  for (const k of NUMERIC_KEYS) out[k] = Number.isFinite(rec[k]) && rec[k] >= 0 ? rec[k] : 0;
  const hist = Array.isArray(rec.activeHist) ? rec.activeHist : [];
  out.activeHist = Array.from({ length: HIST_LENGTH }, (_, i) => (Number.isFinite(hist[i]) && hist[i] >= 0 ? hist[i] : 0));
  return out;
}

const MODES = ['normal', 'extreme'];

/** Totaux et ratios d'une liste d'enregistrements (mots/min global, erreurs par caractère, part de ⌫…). */
export function modeTotals(sessions) {
  const sum = (k) => sessions.reduce((a, s) => a + (s[k] ?? 0), 0);
  const minutes = sum('activeMs') / 60000;
  const ratio = (a, b) => (b > 0 ? a / b : null);
  return {
    sessions: sessions.length,
    wpm: minutes > 0 ? sum('chars') / 5 / minutes : null,
    errorsPerChar: ratio(sum('editDistance'), sum('targetChars')),
    backspaceShare: ratio(sum('backspaces'), sum('taps')),
    redistributedShare: ratio(sum('redistributed'), sum('letters')),
    redistributedErasedShare: ratio(sum('redistributedErased'), sum('redistributed')),
    freeWordShare: ratio(sum('freeWords'), sum('words')),
    escapeUses: sum('escapeOne') + sum('escapeLock'),
  };
}

/** Gain relatif de vitesse (extrême − normal) / normal, ou null si une référence manque. */
export function speedGain(normal, extreme) {
  if (!normal || !extreme || !(normal.wpm > 0) || extreme.wpm === null) return null;
  return (extreme.wpm - normal.wpm) / normal.wpm;
}

/** Agrégats conservés dans le stockage (localStorage), par mode. */
export class MeasureStore {
  /** @param {{getItem: Function, setItem: Function, removeItem: Function}|null} storage */
  constructor(storage, key = MEASURE_STORAGE_KEY) {
    this.storage = storage;
    this.key = key;
    this.data = { normal: [], extreme: [] };
    this.#load();
  }

  #load() {
    try {
      const parsed = JSON.parse(this.storage?.getItem(this.key) ?? 'null');
      for (const m of MODES) {
        const list = Array.isArray(parsed?.modes?.[m]) ? parsed.modes[m] : [];
        this.data[m] = list.map(sanitizeRecord).filter(Boolean).slice(-MAX_SESSIONS_PER_MODE);
      }
    } catch {
      this.data = { normal: [], extreme: [] };
    }
  }

  #save() {
    try {
      this.storage?.setItem(this.key, JSON.stringify(this.toJSON()));
    } catch {
      // stockage indisponible ou plein : les agrégats restent en mémoire pour la page
    }
  }

  add(mode, record) {
    if (!MODES.includes(mode)) throw new RangeError(`Mode de mesure inconnu : ${mode}`);
    const clean = sanitizeRecord(record);
    if (!clean) throw new TypeError('Enregistrement de session invalide.');
    this.data[mode] = [...this.data[mode], clean].slice(-MAX_SESSIONS_PER_MODE);
    this.#save();
  }

  clear() {
    this.data = { normal: [], extreme: [] };
    try {
      this.storage?.removeItem(this.key);
    } catch {
      // sans conséquence
    }
  }

  totals(mode) {
    return modeTotals(this.data[mode]);
  }

  gain() {
    return speedGain(this.totals('normal'), this.totals('extreme'));
  }

  /** Contenu exporté à la demande : agrégats par session (rang = ordre de passage), jamais de texte. */
  toJSON() {
    return { schema: MEASURE_SCHEMA, modes: { normal: this.data.normal, extreme: this.data.extreme } };
  }
}
