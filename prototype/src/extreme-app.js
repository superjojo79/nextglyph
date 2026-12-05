// Interface du prototype du mode extrême (cadrage §12) : rendu, événements, réglages, session chronométrée.
// Toute la logique est dans extreme-grid.js, measure.js et les modules du prototype normal.

import { describeSources, loadLexiconData } from './datasource.js';
import { Engine } from './engine.js';
import { LayoutFreezer } from './freeze.js';
import { EXTREME_SCHEMA, SCHEMA, defaults, sanitize, sanitizeValue } from './settings.js';
import { createMeasurePanel } from './measure-ui.js';
import {
  APOSTROPHE,
  CONTEXT_SIGNS,
  AccentCycler,
  EscapeState,
  FN_ORDERS,
  GRID_IDS,
  PersonalDictionary,
  ROW_UNITS,
  accentedPrefix,
  apostropheShare,
  buildView,
  colorForContrast,
  composingDisplay,
  computeActive,
  contextSign,
  fnAt,
  defaultLayout,
  hitZone,
  makeGrid,
  neighborFor,
} from './extreme-grid.js';

const STORAGE_KEY = 'nextglyph-extreme-settings';
const GAP_PX = 4;
const LONG_PRESS_MS = 450;
const FULL_SCHEMA = [...SCHEMA, ...EXTREME_SCHEMA];
// Réglages du clavier normal qui gardent un sens ici ; les autres restent à leur défaut.
const USED_BASE = new Set([
  'ui.rowHeight', 'adapt.fastTypingMs', 'decode.lambda', 'decode.sigma', 'autocommit.enabled', 'autocommit.minProb',
  'autocommit.minRatio', 'autocommit.rejectLimit', 'typo.french', 'typo.doubleSpace', 'caps.auto', 'lang.active',
  'lang.preferred', 'lang.lock', 'lang.window',
]);
const FORM_SCHEMA = [...SCHEMA.filter((s) => USED_BASE.has(s.key)), ...EXTREME_SCHEMA];

const OPTION_LABELS = {
  both: 'Les deux', fr: 'Français', en: 'Anglais', auto: 'Automatique',
  strong: 'Calme renforcé', stronger: 'Plus forte', none: 'Aucune',
  voronoi: 'Voronoï pondéré', nearest: 'Plus proche voisin',
  second: '2ᵉ (après ?123)', afterSpace: 'Après l’espace', last: 'Dernière',
  symbols: '✦ / ✧', text: 'Magique / Libre',
  '0.001': '0,1 % (Prudente)', '0.002': '0,2 % (Normale)', '0.005': '0,5 % (Audacieuse)', '0.01': '1 %',
  0: '0 ms', 60: '60 ms', 100: '100 ms', 150: '150 ms',
};

const $ = (id) => document.getElementById(id);
const els = {
  out: $('out'), kb: $('kb'), bar: $('bar'), debug: $('debug'), error: $('error'), dataSource: $('data-source'),
  settings: $('settings'), form: $('settings-form'), zones: $('zones'), measure: $('measure'),
};

function loadSettings() {
  let stored = null;
  try {
    stored = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? 'null');
  } catch {
    stored = null;
  }
  const out = sanitize(stored, FULL_SCHEMA);
  if (!stored || !('extreme.layout' in stored)) {
    // Première visite : AZERTY si la langue active est le français, sinon disposition du mode normal.
    let normal = {};
    try {
      normal = JSON.parse(localStorage.getItem('nextglyph-prototype-settings') ?? 'null') ?? {};
    } catch {
      normal = {};
    }
    out['extreme.layout'] = defaultLayout({ langActive: out['lang.active'], langPreferred: out['lang.preferred'], normalLayout: normal.layout });
  }
  return out;
}

function saveSettings() {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(settings));
  } catch {
    // stockage indisponible : les réglages ne sont simplement pas conservés
  }
}

const settings = loadSettings();
const escape = new EscapeState();
const accents = new AccentCycler();
const personal = new PersonalDictionary();
const layoutSelect = $('layout-select');
let engine = null;
let editor = null;
let panel = null;
let freezer = null;
let grid = null;
let unitPx = 36;
let state = null; // état logique : { active, probs, free }
let keyEls = new Map();
let timer = null;
let sessionLang = null;
let hintTimer = null;
let lastRedistributed = false; // dernier tap de lettre redistribué (mémoire vive seulement, jamais sérialisé)

const reducedMotion = () => window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
const epsilon = () => Number(settings['extreme.epsilon']);
const effectiveLambda = () => (escape.mode === 'word' ? 0 : settings['decode.lambda']);

function showError(message) {
  els.error.hidden = false;
  els.error.textContent = message;
}

/** Signe actuel de la touche de ponctuation dynamique. */
function currentSign() {
  return contextSign(editor.composing, editor.lexicons, editor.tracker.pi(), {
    elided: editor.elided() !== null,
    text: editor.committed,
    lang: editor.tracker.sentenceLang(),
  });
}

// ---------- Construction ----------

function buildKeyboard() {
  els.kb.querySelectorAll('.xk').forEach((n) => n.remove());
  keyEls = new Map();
  const make = (id, kind) => {
    const key = document.createElement('div');
    key.className = `xk ${kind}`;
    key.dataset.id = id;
    const face = document.createElement('div');
    face.className = 'face';
    const lbl = document.createElement('span');
    lbl.className = 'lbl';
    face.append(lbl);
    key.append(face);
    els.kb.append(key);
    keyEls.set(id, key);
  };
  for (const id of GRID_IDS) make(id, 'letter');
  for (const k of grid.fns) make(k.id, 'fn');
  keyEls.get('escape').setAttribute('aria-label', 'Mode magique');
}

function measure() {
  const rect = els.kb.getBoundingClientRect();
  unitPx = rect.width / ROW_UNITS || 36;
  const rowH = settings['ui.rowHeight'] / unitPx;
  grid = makeGrid({ rowPitch: (settings['ui.rowHeight'] + GAP_PX) / unitPx, rowHeight: rowH, fnOrder: FN_ORDERS[settings['extreme.escapePos']], layout: settings['extreme.layout'] });
}

function parseRgb(css) {
  const m = css.match(/rgba?\(([^)]+)\)/);
  return m ? m[1].split(/[ ,/]+/).slice(0, 3).map(Number) : null;
}

/** Couleur des lettres inactives : contraste choisi (≥ 3:1 par défaut) avec le fond du clavier. */
function applyInactiveColor() {
  const fg = parseRgb(getComputedStyle(document.body).color);
  const bg = parseRgb(getComputedStyle(document.querySelector('.dock')).backgroundColor);
  if (!fg || !bg) return;
  const [r, g, b] = colorForContrast(fg, bg, settings['extreme.inactiveContrast']);
  els.kb.style.setProperty('--inactive-fg', `rgb(${r} ${g} ${b})`);
}

function applyCssSettings() {
  const root = document.documentElement.style;
  root.setProperty('--row-h', `${settings['ui.rowHeight']}px`);
  root.setProperty('--anim', reducedMotion() ? '0ms' : `${settings['extreme.animationMs']}ms`);
  els.kb.classList.toggle('dashed', settings['extreme.dashed']);
  applyInactiveColor();
}

// ---------- État logique et affichage ----------

function computeState() {
  const prefix = editor.composing;
  const dist = editor.typingDistribution();
  const magic = escape.mode === 'magic';
  const apostrophe = magic && prefix !== '' && dist.known ? apostropheShare(prefix, editor.lexicons, editor.tracker.pi()) : 0;
  return computeActive({
    prefix,
    dist,
    apostrophe,
    mode: escape.mode,
    epsilon: epsilon(),
    filterFirst: settings['extreme.filterFirst'],
    protectedLetters: magic ? personal.continuations(prefix) : new Set(),
  });
}

function viewModel(st) {
  return buildView(grid, st, {
    growth: settings['extreme.growth'],
    overflow: settings['extreme.overflow'],
    atWordStart: editor.composing === '',
  });
}

function renderKeys(view, capNext) {
  const rowH = grid.rowHeight * unitPx;
  for (const c of grid.cells) {
    const v = view.cells.get(c.id);
    const el = keyEls.get(c.id);
    el.classList.toggle('inactive', !v.active);
    el.dataset.active = String(v.active);
    const face = el.firstChild;
    const ov = v.overflow;
    const cellW = c.w * unitPx;
    face.style.left = `${c.x * unitPx + GAP_PX / 2 - ov.l * cellW}px`;
    face.style.top = `${c.y * unitPx - ov.t * rowH}px`;
    face.style.width = `${cellW - GAP_PX + (ov.l + ov.r) * cellW}px`;
    face.style.height = `${rowH + (ov.t + ov.b) * rowH}px`;
    face.style.opacity = String(v.opacity);
    const lbl = face.firstChild;
    lbl.style.setProperty('--ls', String(v.labelScale));
    if (c.id === APOSTROPHE) lbl.textContent = currentSign();
    else lbl.textContent = capNext ? c.id.toUpperCase() : c.id;
  }
  for (const k of grid.fns) {
    const face = keyEls.get(k.id).firstChild;
    face.style.left = `${k.x * unitPx + GAP_PX / 2}px`;
    face.style.top = `${k.y * unitPx}px`;
    face.style.width = `${k.w * unitPx - GAP_PX}px`;
    face.style.height = `${k.h * unitPx}px`;
  }
}

function renderFnLabels(view) {
  const set = (id, text) => (keyEls.get(id).firstChild.firstChild.textContent = text);
  set('sym', '?123');
  set('enter', '↵');
  set('back', '⌫');
  const space = keyEls.get('space').firstChild.firstChild;
  space.replaceChildren(view.space.preview ? `␣ ${view.space.preview}` : '␣');
  const small = document.createElement('small');
  small.textContent = view.space.lang.toUpperCase();
  space.append(small);
  const text = settings['extreme.escapeLabels'] === 'text';
  const labels = {
    magic: [text ? 'Magique' : '✦', 'Mode magique'],
    word: [text ? 'Libre' : '✧', 'Mode libre pour un mot'],
    locked: [text ? 'Libre ▬' : '✧', 'Mode libre verrouillé'],
  }[escape.mode];
  set('escape', labels[0]);
  const el = keyEls.get('escape');
  el.setAttribute('aria-label', labels[1]);
  el.classList.toggle('escape-word', escape.mode === 'word');
  el.classList.toggle('escape-locked', escape.mode === 'locked');
}

function renderText(view) {
  els.out.replaceChildren(view.text);
  if (view.composing) {
    const key = editor.composing;
    const accented = settings['extreme.accentDisplay'] ? accentedPrefix(key, editor.lexicons, view.pi) : key;
    const span = document.createElement('span');
    span.className = 'comp';
    span.textContent = composingDisplay(view.composing, key, { accented, forced: accents.forced });
    els.out.append(span);
  }
  const caret = document.createElement('span');
  caret.className = 'caret';
  els.out.append(caret);
  els.out.scrollTop = els.out.scrollHeight;
}

function renderBar(view) {
  const withAccent = settings['extreme.accentKey'] && view.bar.mode !== 'punct';
  els.bar.className = `bar ${view.bar.mode === 'punct' ? 'punct' : ''} ${withAccent ? 'with-accent' : ''}`;
  els.bar.replaceChildren();
  if (withAccent) {
    const a = document.createElement('button');
    a.type = 'button';
    a.className = 'accent';
    a.dataset.accent = '1';
    a.textContent = '´';
    a.setAttribute('aria-label', 'Accent suivant');
    els.bar.append(a);
  }
  const items = view.bar.mode === 'empty' ? [null, null, null] : view.bar.items;
  for (const item of items) {
    const b = document.createElement('button');
    b.type = 'button';
    if (item) {
      b.textContent = item.text;
      b.dataset.text = item.text;
      if (item.dominant) b.className = 'dominant';
    }
    els.bar.append(b);
  }
}

function renderDebug() {
  els.debug.hidden = !settings['extreme.debugZones'];
  els.zones.hidden = !settings['extreme.debugZones'];
  if (!settings['extreme.debugZones'] || !state) return;
  const act = GRID_IDS.filter((id) => state.active.has(id));
  els.debug.textContent =
    `préfixe « ${editor.composing} » · mode ${escape.mode} · ε ${(epsilon() * 100).toFixed(1)} % · |V(p)| = ${act.length}${state.free ? ' (libre)' : ''}\n` +
    `V(p) = ${act.map((id) => `${id}:${(state.probs[id] * 100).toFixed(1)}`).join(' ')} · perso : ${personal.size} mot(s)`;
  drawZones();
}

/** Superposition de débogage : zones réelles de frappe (couleur par lettre), noyaux, cases inactives. */
function drawZones() {
  const dpr = window.devicePixelRatio || 1;
  const w = els.kb.clientWidth;
  const h = grid.gridHeight * unitPx;
  els.zones.width = Math.round(w * dpr);
  els.zones.height = Math.round((grid.totalHeight * unitPx) * dpr);
  const ctx = els.zones.getContext('2d');
  ctx.scale(dpr, dpr);
  const step = 3;
  const params = zoneParams();
  for (let y = 0; y < h; y += step) {
    for (let x = 0; x < w; x += step) {
      const hit = hitZone(grid, { x: (x + step / 2) / unitPx, y: (y + step / 2) / unitPx }, params);
      if (!hit) continue;
      const hue = (GRID_IDS.indexOf(hit.id) * 47) % 360;
      ctx.fillStyle = `hsl(${hue} 70% ${hit.inCore ? 45 : 65}%)`;
      ctx.fillRect(x, y, step, step);
    }
  }
  ctx.lineWidth = 1;
  for (const c of grid.cells) {
    const core = settings['extreme.core'];
    ctx.strokeStyle = state.active.has(c.id) ? '#000' : '#888';
    ctx.setLineDash(state.active.has(c.id) ? [] : [3, 3]);
    ctx.strokeRect(c.cx * unitPx - (c.w * core * unitPx) / 2, c.cy * unitPx - (grid.rowPitch * core * unitPx) / 2, c.w * core * unitPx, grid.rowPitch * core * unitPx);
  }
}

function zoneParams() {
  return {
    active: state.active,
    probs: state.probs,
    lambda: effectiveLambda(),
    sigma: settings['decode.sigma'],
    core: settings['extreme.core'],
    mode: settings['extreme.zones'],
  };
}

function refresh({ forceLayout = false } = {}) {
  const view = editor.view();
  state = computeState();
  freezer.setTarget(viewModel(state));
  renderText(view);
  // Le signe de la touche dynamique suit le mot en cours sans attendre la fin du gel.
  const signLabel = keyEls.get(APOSTROPHE)?.querySelector('.lbl');
  if (signLabel) signLabel.textContent = currentSign();
  renderBar(view);
  renderFnLabels(view);
  renderDebug();
  scheduleApply(forceLayout, view);
}

function scheduleApply(force, view) {
  clearTimeout(timer);
  if (!settings['extreme.freeze']) {
    freezer.displayed = freezer.target;
    freezer.target = null;
    renderKeys(freezer.displayed, view.capNext);
    return;
  }
  if (force && freezer.down.size === 0) freezer.deferred = false;
  const delay = freezer.nextDelay(performance.now());
  if (delay === null) return; // doigt posé : on attend le relâchement (gel, §3.1)
  const run = () => {
    if (freezer.apply(performance.now())) renderKeys(freezer.displayed, editor.view().capNext);
  };
  if (delay <= 0) run();
  else timer = setTimeout(run, delay);
}

// ---------- Pointeurs ----------

function toUnits(ev) {
  const rect = els.kb.getBoundingClientRect();
  return { x: (ev.clientX - rect.left) / unitPx, y: (ev.clientY - rect.top) / unitPx };
}

/** Touche visée : lettre par zone réelle de frappe (état logique), ou touche de fonction. */
function hitAt(point) {
  const fn = fnAt(grid, point);
  if (fn) return { kind: 'fn', id: fn.id };
  const zone = hitZone(grid, point, zoneParams());
  return zone ? { kind: 'letter', ...zone } : null;
}

const downs = new Map();

els.kb.addEventListener('pointerdown', (ev) => {
  if (!engine) return;
  ev.preventDefault();
  try {
    els.kb.setPointerCapture(ev.pointerId);
  } catch {
    // pointeur déjà terminé : sans conséquence
  }
  clearTimeout(timer);
  freezer.pointerDown(ev.pointerId, performance.now());
  const hit = hitAt(toUnits(ev));
  const entry = { id: hit?.id ?? null, longPress: false, timer: null };
  if (hit) keyEls.get(hit.id)?.classList.add('pressed');
  if (hit?.id === 'escape') {
    entry.timer = setTimeout(() => {
      entry.longPress = true;
      escape.lock();
      panel.tap('other');
      panel.escape('lock');
      refresh();
    }, LONG_PRESS_MS);
  }
  if (hit?.id === APOSTROPHE) {
    entry.timer = setTimeout(() => {
      entry.longPress = true;
      openSigns();
    }, LONG_PRESS_MS);
  }
  downs.set(ev.pointerId, entry);
});

function release(ev, cancelled) {
  const entry = downs.get(ev.pointerId);
  if (!entry) return;
  downs.delete(ev.pointerId);
  clearTimeout(entry.timer);
  if (entry.id) keyEls.get(entry.id)?.classList.remove('pressed');
  const now = performance.now();
  if (!cancelled && !entry.longPress) handleTap(toUnits(ev), now);
  freezer.pointerUp(ev.pointerId, now);
  refresh();
}

els.kb.addEventListener('pointerup', (ev) => release(ev, false));
els.kb.addEventListener('pointercancel', (ev) => release(ev, true));

/** Tape un signe de la touche dynamique ; après `'` ou `-`, le mot en cours n'est pas corrigé. */
function typeSign(sign) {
  const joins = sign === APOSTROPHE || sign === '-';
  if (joins && editor.composing !== '') editor.noAuto = true;
  commitAction(() => editor.tapSign(sign), { ends: !joins, count: !joins });
}

function closeSigns() {
  document.querySelector('.signs')?.remove();
}

/** Menu de l'appui long sur la touche dynamique. */
function openSigns() {
  closeSigns();
  const menu = document.createElement('div');
  menu.className = 'signs';
  for (const sign of editor.contextSigns(CONTEXT_SIGNS)) {
    const b = document.createElement('button');
    b.type = 'button';
    b.textContent = sign;
    b.addEventListener('click', () => {
      closeSigns();
      adoptPending();
      panel.tap('other');
      typeSign(sign);
      refresh({ forceLayout: true });
    });
    menu.append(b);
  }
  els.bar.after(menu);
}

function flash(id) {
  const el = keyEls.get(id);
  if (!el) return;
  el.classList.add('flash');
  setTimeout(() => el.classList.remove('flash'), 140);
}

function hint() {
  if (!settings['extreme.blockedHint']) return;
  const el = keyEls.get('escape');
  el.classList.remove('hint');
  void el.offsetWidth;
  el.classList.add('hint');
  clearTimeout(hintTimer);
  hintTimer = setTimeout(() => el.classList.remove('hint'), 2200);
}

/** Dictionnaire personnel : le mot libre précédent est adopté (en mémoire) sauf annulation par ⌫. */
function adoptPending() {
  const p = personal.confirm();
  if (!p) return;
  const lang = engine.tracker.dominant();
  const lex = engine.all.find((l) => l.lang === lang) ?? engine.all[0];
  lex.add(p.text, Math.max(1, lex.total * 1e-5));
}

/**
 * Action de l'éditeur qui valide le mot en cours (espace, signe, ↵, apostrophe) : accents forcés,
 * compteur de mots, mot libre proposé à l'adoption, fin du mode « un mot ».
 */
function commitAction(run, { ends = true, count = true } = {}) {
  const key = editor.composing;
  const free = escape.mode === 'word' && key !== '';
  const before = editor.committed;
  run();
  if (key !== '') {
    const added = editor.committed.slice(before.length);
    const m = added.match(/^\p{L}+/u);
    if (m && accents.forced.size > 0 && m[0].length === key.length && m[0].toLowerCase().normalize('NFD').replace(/\p{M}/gu, '') === key) {
      const patched = accents.apply(m[0]);
      editor.committed = before + patched + added.slice(m[0].length);
      if (editor.lastCommit?.inserted === m[0]) editor.lastCommit.inserted = patched;
    }
    if (count) panel.word(free);
    const known = editor.lexicons.some((l) => l.forms(key).length > 0);
    if (free && !known && count) personal.propose(key);
  }
  accents.reset();
  if (ends) escape.endWord();
}

function handleTap(point, now) {
  const hit = hitAt(point);
  if (!hit) return;
  closeSigns();
  const prevRedistributed = lastRedistributed;
  lastRedistributed = false;
  if (hit.id !== 'back') adoptPending();
  if (hit.kind === 'letter') {
    const free = escape.mode !== 'magic';
    panel.tap('letter', { free, redistributed: hit.redistributed, inCore: hit.inCore, activeCount: state.active.size });
    flash(hit.id);
    lastRedistributed = hit.redistributed;
    if (hit.id === APOSTROPHE) {
      typeSign(currentSign());
    } else {
      editor.typeLetter(hit.id);
      accents.touch(editor.composing.length);
      if (escape.mode === 'word') editor.noAuto = true; // saisie littérale : aucune correction
    }
    return;
  }
  switch (hit.id) {
    case 'space':
      panel.tap('space');
      commitAction(() => editor.space());
      break;
    case 'enter':
      panel.tap('enter');
      commitAction(() => editor.enter());
      panel.enter(editor.committed);
      break;
    case 'back': {
      panel.tap('back');
      const r = editor.backspace();
      if (r === 'undo') personal.cancel();
      else adoptPending();
      accents.touch(editor.composing.length);
      if (prevRedistributed) hint();
      break;
    }
    case 'escape': {
      panel.tap('other');
      const r = escape.press(now);
      if (r === 'one' || r === 'lock') panel.escape(r);
      if (editor.composing !== '' && escape.mode === 'word') editor.noAuto = true;
      break;
    }
    default:
      panel.tap('other'); // ?123 : pas de couche symboles dans le prototype
  }
}

els.bar.addEventListener('click', (ev) => {
  const b = ev.target.closest('button');
  if (!b || !engine) return;
  if (b.dataset.accent) {
    panel.tap('other');
    accents.press(editor.composing, editor.lexicons, editor.tracker.pi());
    refresh({ forceLayout: true });
    return;
  }
  if (!b.dataset.text) return;
  adoptPending();
  panel.tap('other');
  const mode = editor.view().bar.mode;
  if (mode === 'words') {
    const free = escape.mode === 'word' && editor.composing !== '';
    if (editor.composing !== '') panel.word(free);
    editor.tapSuggestion(b.dataset.text);
    accents.reset();
    escape.endWord();
  } else if (mode === 'punct') {
    commitAction(() => editor.tapSign(b.dataset.text));
  }
  refresh({ forceLayout: true });
});

// ---------- Réglages ----------

function buildSettingsForm() {
  els.form.replaceChildren();
  const groups = new Map();
  for (const spec of FORM_SCHEMA) {
    if (!groups.has(spec.group)) {
      const fs = document.createElement('fieldset');
      const lg = document.createElement('legend');
      lg.textContent = spec.group;
      fs.append(lg);
      els.form.append(fs);
      groups.set(spec.group, fs);
    }
    const label = document.createElement('label');
    const name = document.createElement('span');
    name.textContent = spec.label;
    name.title = spec.key;
    label.append(name);
    let input;
    if (spec.type === 'boolean') {
      label.className = 'bool';
      input = document.createElement('input');
      input.type = 'checkbox';
      input.checked = settings[spec.key];
    } else if (spec.type === 'enum') {
      input = document.createElement('select');
      for (const o of spec.options) {
        const opt = document.createElement('option');
        opt.value = o;
        opt.textContent = OPTION_LABELS[o] ?? o;
        input.append(opt);
      }
      input.value = settings[spec.key];
    } else {
      input = document.createElement('input');
      input.type = 'range';
      input.min = spec.min;
      input.max = spec.max;
      input.step = spec.step;
      input.value = settings[spec.key];
    }
    label.append(input);
    let out = null;
    if (spec.type === 'number') {
      out = document.createElement('output');
      out.textContent = String(settings[spec.key]);
      label.append(out);
    }
    input.addEventListener('input', () => {
      const raw = spec.type === 'boolean' ? input.checked : spec.type === 'number' ? Number(input.value) : input.value;
      settings[spec.key] = sanitizeValue(spec.key, raw);
      if (out) out.textContent = String(settings[spec.key]);
      saveSettings();
      onSettingChanged();
    });
    groups.get(spec.group).append(label);
  }
}

function onSettingChanged() {
  engine.applySettings();
  engine.customNeighbor = neighborFor(settings['extreme.layout']);
  layoutSelect.value = settings['extreme.layout'];
  freezer.fastTypingMs = settings['adapt.fastTypingMs'];
  applyCssSettings();
  measure();
  buildKeyboard();
  state = computeState();
  freezer.displayed = viewModel(state);
  freezer.target = null;
  renderKeys(freezer.displayed, editor.view().capNext);
  refresh({ forceLayout: true });
}

$('btn-settings').addEventListener('click', () => {
  const open = els.settings.hidden;
  els.settings.hidden = !open;
  $('btn-settings').setAttribute('aria-expanded', String(open));
});

/** Nouveau champ (ou nouvelle phrase) : texte vidé, verrou ✦ levé, langue estimée remise à zéro. */
function resetField() {
  editor.reset();
  engine.tracker.words = [];
  engine.tracker.sentence = 0;
  if (sessionLang) engine.tracker.preferred = sessionLang;
  personal.cancel();
  escape.reset();
  accents.reset();
  if (freezer) refresh({ forceLayout: true });
}

$('btn-clear').addEventListener('click', resetField);

layoutSelect.addEventListener('change', () => {
  settings['extreme.layout'] = sanitizeValue('extreme.layout', layoutSelect.value);
  saveSettings();
  buildSettingsForm();
  onSettingChanged();
});

$('btn-reset').addEventListener('click', () => {
  Object.assign(settings, defaults(FULL_SCHEMA));
  saveSettings();
  buildSettingsForm();
  onSettingChanged();
});

window.addEventListener('resize', () => {
  if (!engine) return;
  measure();
  renderKeys(freezer.displayed, editor.view().capNext);
  renderDebug();
});

window.matchMedia?.('(prefers-color-scheme: dark)').addEventListener?.('change', applyInactiveColor);

// ---------- Démarrage ----------

async function start() {
  try {
    const [fr, en] = await Promise.all(['fr', 'en'].map((lang) => loadLexiconData(fetch, lang)));
    els.dataSource.textContent = describeSources({ fr, en });
    engine = new Engine({ fr: fr.entries, en: en.entries }, settings, { isNeighbor: neighborFor(settings['extreme.layout']) });
    editor = engine.editor;
  } catch (err) {
    showError(
      `Impossible de charger les lexiques (${err.message}). Servez le dossier prototype/ en HTTP ` +
        '(ex. « python -m http.server »), l’ouverture directe du fichier ne fonctionne pas.',
    );
    return;
  }
  freezer = new LayoutFreezer({ fastTypingMs: settings['adapt.fastTypingMs'] });
  panel = createMeasurePanel({
    root: els.measure,
    mode: 'extreme',
    resetField,
    onLang: (lang) => {
      sessionLang = lang;
    },
  });
  applyCssSettings();
  measure();
  buildKeyboard();
  buildSettingsForm();
  layoutSelect.value = settings['extreme.layout'];
  state = computeState();
  freezer.displayed = viewModel(state);
  renderKeys(freezer.displayed, editor.view().capNext);
  refresh();
}

start();
