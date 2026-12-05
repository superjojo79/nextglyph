// Modèle de saisie : texte, mot en cours, espace automatique, annulation
// (SPEC §5.4 à §5.7). Aucune dépendance au DOM.

import { candidates, elisionWeight, letterDistribution, typingDistribution } from './distribution.js';
import { capitalizeFirst, toKey } from './normalize.js';
import {
  PUNCT_BAR,
  applyDoubleSpace,
  applySign,
  isSentenceEnd,
  shouldCapitalize,
} from './punctuation.js';
import { nextWordFix } from './questions.js';
import { languageHits, validateWord } from './validation.js';

export class Editor {
  /**
   * @param {{lexicons: object[], tracker: object, settings: object, isNeighbor?: Function}} deps
   *   `settings` est lu à chaque appel (modifiable en direct).
   */
  constructor({ lexicons, tracker, settings, isNeighbor }) {
    if (!Array.isArray(lexicons) || lexicons.length === 0) {
      throw new RangeError('Au moins un lexique est requis.');
    }
    this.lexicons = lexicons;
    this.tracker = tracker;
    this.settings = settings;
    this.isNeighbor = isNeighbor;
    this.reset();
  }

  reset() {
    this.committed = '';
    this.composing = '';
    this.capAtStart = false;
    this.noAuto = false;
    this.autoSpace = false;
    this.lastAction = '';
    this.lastCommit = null;
    this.rejections = new Map();
  }

  /** Signes de la touche dynamique, les plus tapés d'abord (compteurs par signe, en mémoire). */
  contextSigns(signs) {
    const count = (s) => this.signCounts?.get(s) ?? 0;
    return [...signs].sort((a, b) => count(b) - count(a));
  }

  /** `sil vous` → `s'il vous` : correction du mot précédent que le mot en cours révèle, ou null. */
  #previousFix(next) {
    // Le mot ambigu (`dun`, aussi anglais) ne doit pas bloquer la correction : la langue préférée compte aussi.
    if (!this.params.enabled || (this.tracker.sentenceLang() !== 'fr' && this.tracker.preferred !== 'fr')) return null;
    if (!this.lexicons.some((l) => l.lang === 'fr' && l.forms(toKey(next)).length > 0)) return null;
    const m = this.committed.match(/(^|[^\p{L}\p{N}'’-])(\p{L}+) $/u);
    if (!m) return null;
    const fixed = nextWordFix(m[2], next);
    if (fixed === null || this.rejectedSet().has(`${m[2]} ${next}>${fixed} ${next}`)) return null;
    return { previous: m[2], fixed };
  }

  get params() {
    const s = this.settings;
    return {
      enabled: s['autocommit.enabled'],
      minProb: s['autocommit.minProb'],
      minRatio: s['autocommit.minRatio'],
    };
  }

  #ctx(extra = {}) {
    return {
      lexicons: this.lexicons,
      pi: this.tracker.pi(),
      params: this.params,
      rejected: this.rejectedSet(),
      isNeighbor: this.isNeighbor,
      ...extra,
    };
  }

  rejectedSet() {
    const limit = this.settings['autocommit.rejectLimit'];
    return new Set([...this.rejections].filter(([, n]) => n >= limit).map(([k]) => k));
  }

  /** La prochaine lettre sera-t-elle une majuscule ? */
  capNext() {
    if (this.composing !== '') return false;
    return !!this.settings['caps.auto'] && shouldCapitalize(this.committed);
  }

  #cap(text) {
    return this.capAtStart ? capitalizeFirst(text) : text;
  }

  typeLetter(c) {
    if (this.composing === '') {
      this.capAtStart = !!this.settings['caps.auto'] && shouldCapitalize(this.committed);
      this.autoSpace = false;
      this.noAuto = false;
    }
    this.composing += c;
    this.lastCommit = null;
    this.lastAction = 'letter';
  }

  /** Valide le mot en cours (sans insérer d'espace) ; retourne la validation. */
  #commitComposing() {
    const key = this.composing;
    const v = validateWord(key, this.#ctx({ noAuto: this.noAuto }));
    const inserted = this.#cap(v.text);
    const fix = this.#previousFix(v.text);
    if (fix) this.committed = this.committed.slice(0, -(fix.previous.length + 1)) + `${fix.fixed} `;
    const before = this.committed;
    this.committed += inserted;
    this.composing = '';
    this.tracker.addWord(languageHits(v.text, this.lexicons));
    this.lastCommit = {
      before,
      typed: key,
      inserted,
      changed: v.changed,
      auto: v.kind === 'auto',
      word: v.text,
      cap: this.capAtStart,
    };
    if (fix) {
      // ⌫ rétablit les deux mots tapés.
      Object.assign(this.lastCommit, { changed: true, auto: true, fix: { ...fix, next: v.text } });
    }
    this.noAuto = false;
    return v;
  }

  space() {
    if (this.composing !== '') {
      const v = this.#commitComposing();
      // Élision ou trait d'union final : le mot suivant commence sans espace (§5.8).
      const joined = /['’-]$/.test(v.text);
      if (!joined) this.committed += ' ';
      this.autoSpace = !joined;
      this.lastAction = 'commit';
    } else if (this.autoSpace && this.lastAction === 'commit' && this.settings['typo.doubleSpace']) {
      this.committed = applyDoubleSpace(this.committed);
      this.autoSpace = false;
      this.lastCommit = null;
      this.tracker.endSentence();
      this.lastAction = 'dspace';
    } else if (this.autoSpace && this.lastAction === 'sign') {
      // l'espace automatique est déjà là : rien à ajouter
    } else {
      this.committed += ' ';
      this.autoSpace = false;
      this.lastCommit = null;
      this.lastAction = 'space';
    }
  }

  /** Tap sur une suggestion : valide ce mot, espace automatique. */
  tapSuggestion(text) {
    const before = this.committed;
    const typed = this.composing;
    const inserted = this.#cap(text);
    const joined = /['’-]$/.test(inserted);
    this.committed += joined ? inserted : `${inserted} `;
    this.composing = '';
    this.tracker.addWord(languageHits(text, this.lexicons));
    this.lastCommit = { before, typed, inserted, changed: false, auto: false, word: text, cap: this.capAtStart };
    this.autoSpace = !joined;
    this.lastAction = 'commit';
    this.noAuto = false;
  }

  tapSign(sign) {
    this.signCounts ??= new Map();
    this.signCounts.set(sign, (this.signCounts.get(sign) ?? 0) + 1);
    if (this.composing !== '') {
      this.#commitComposing();
      this.committed += ' ';
      this.autoSpace = true;
    }
    const french = !!this.settings['typo.french'] && this.tracker.sentenceLang() === 'fr';
    const r = applySign(this.committed, sign, { autoSpace: this.autoSpace, french });
    this.committed = r.text;
    this.autoSpace = r.autoSpace;
    if (isSentenceEnd(sign)) this.tracker.endSentence();
    this.lastCommit = null;
    this.lastAction = 'sign';
  }

  enter() {
    if (this.composing !== '') this.#commitComposing();
    this.committed += '\n';
    this.autoSpace = false;
    this.lastCommit = null;
    this.lastAction = 'enter';
  }

  /** ⌫ ; retourne 'undo' si une insertion automatique a été annulée. */
  backspace() {
    if (this.composing !== '') {
      this.composing = this.composing.slice(0, -1);
      if (this.composing === '') this.noAuto = false;
      this.lastCommit = null;
      this.lastAction = 'back';
      return 'delete';
    }
    const lc = this.lastCommit;
    if (
      lc &&
      lc.changed &&
      this.lastAction === 'commit' &&
      this.committed === lc.before + lc.inserted + ' '
    ) {
      if (lc.auto) {
        const k = lc.fix
          ? `${lc.fix.previous} ${lc.fix.next}>${lc.fix.fixed} ${lc.fix.next}`
          : `${lc.typed}>${lc.word}`;
        this.rejections.set(k, (this.rejections.get(k) ?? 0) + 1);
      }
      this.committed = lc.fix ? `${lc.before.slice(0, -(lc.fix.fixed.length + 1))}${lc.fix.previous} ` : lc.before;
      this.composing = lc.typed;
      this.capAtStart = lc.cap;
      this.noAuto = true;
      this.autoSpace = false;
      this.lastCommit = null;
      this.lastAction = 'undo';
      return 'undo';
    }
    if (this.committed === '') return 'none';
    this.committed = this.committed.slice(0, -1);
    this.autoSpace = false;
    this.lastCommit = null;
    this.lastAction = 'back';
    const m = this.committed.match(/\p{L}+$/u);
    if (m) {
      this.committed = this.committed.slice(0, -m[0].length);
      this.composing = toKey(m[0]);
      this.capAtStart = m[0][0] !== m[0][0].toLowerCase();
      this.noAuto = true;
      if (this.composing === '') this.committed += m[0];
    }
    return 'delete';
  }

  /** Distribution de la prochaine lettre pour l'état courant. */
  distribution() {
    return letterDistribution(this.composing, this.lexicons, this.tracker.pi(), {
      isNeighbor: this.isNeighbor,
    });
  }

  /** Distribution du mode extrême : les élisions non tapées comptent aussi. */
  typingDistribution() {
    return typingDistribution(this.composing, this.lexicons, this.tracker.pi(), { isNeighbor: this.isNeighbor });
  }

  /** Forme élidée (`j'`) du mot en cours, ou null. */
  elided() {
    return this.lexicons.some((l) => elisionWeight(l, this.composing) > 0) ? `${this.composing}'` : null;
  }

  /** Contenu de la barre de suggestions et de l'espace (§5.4, §5.5). */
  view() {
    const pi = this.tracker.pi();
    const lang = this.tracker.dominant();
    let bar;
    let preview = null;
    if (this.composing !== '') {
      const ctx = this.#ctx({ noAuto: this.noAuto });
      const v = validateWord(this.composing, ctx);
      if (v.kind === 'auto') preview = this.#cap(v.text);
      const fix = this.#previousFix(v.text);
      if (fix) preview = `${fix.fixed} ${this.#cap(v.text)}`;
      const list = candidates(this.composing, this.lexicons, pi, { isNeighbor: this.isNeighbor }).list;
      const ranked = [...list.filter((c) => c.kind === 'exact'), ...list.filter((c) => c.kind !== 'exact')];
      let best = ranked.map((c) => c.text);
      if (v.kind === 'auto') best = [v.text, ...best.filter((t) => t !== v.text)];
      const elided = this.elided();
      if (elided) {
        best = best.filter((t) => t !== elided);
        best.splice(v.kind === 'raw' ? 0 : 1, 0, elided);
      }
      if (best.length === 0) best = [this.composing];
      // Deux formes qui ne diffèrent que par la casse (bon / Bon) s'affichent pareil après la majuscule initiale : une seule.
      const seen = new Set();
      best = best.filter((t) => !seen.has(this.#cap(t)) && seen.add(this.#cap(t)));
      const [first, second, third] = best;
      const slot = (t) => (t === undefined ? null : { text: this.#cap(t), dominant: v.kind === 'auto' && t === v.text });
      bar = { mode: 'words', items: [slot(second), slot(first), slot(third)] };
    } else if (this.autoSpace && this.lastAction === 'commit') {
      bar = { mode: 'punct', items: PUNCT_BAR.map((text) => ({ text, dominant: false })) };
    } else {
      bar = { mode: 'empty', items: [] };
    }
    return {
      text: this.committed,
      composing: this.composing === '' ? '' : this.#cap(this.composing),
      bar,
      space: { lang, preview },
      capNext: this.capNext(),
      pi,
    };
  }
}
