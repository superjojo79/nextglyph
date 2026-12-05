// Panneau de session chronométrée partagé par index.html (mode normal) et extreme.html (mode extrême).
// Le DOM n'affiche la phrase imposée et les résultats qu'à l'écran ; seuls des agrégats numériques
// sont écrits dans localStorage (voir measure.js).

import { MeasureStore, TimedSession, makePhrases } from './measure.js';

const DURATIONS = [1, 2, 5, 10];
const pct = (v) => (v === null ? '—' : `${(v * 100).toFixed(1)} %`);
const num = (v, d = 1) => (v === null ? '—' : v.toFixed(d));

function formatTime(ms) {
  const s = Math.ceil(ms / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

/**
 * @param {object} o
 * @param {HTMLElement} o.root  élément <details> qui reçoit le panneau
 * @param {'normal'|'extreme'} o.mode
 * @param {() => void} o.resetField  vide le champ de saisie (nouvelle phrase = nouveau champ)
 * @param {(lang: string) => void} [o.onLang]  langue choisie au démarrage de la session
 * @param {(text: string) => void} [o.onTarget]  phrase imposée affichée
 */
export function createMeasurePanel({ root, mode, resetField, onLang = () => {}, storage = globalThis.localStorage, now = () => performance.now() }) {
  const store = new MeasureStore(storage ?? null);
  let session = null;
  let timer = null;

  root.innerHTML = `
    <summary>Session chronométrée (${mode === 'extreme' ? 'mode extrême' : 'mode normal, référence'})</summary>
    <div class="m-body">
      <div class="m-controls">
        <label>Langue <select class="m-lang"><option value="fr">Français</option><option value="en">Anglais</option></select></label>
        <label>Durée <select class="m-dur">${DURATIONS.map((d) => `<option value="${d}"${d === 2 ? ' selected' : ''}>${d} min</option>`).join('')}</select></label>
        <button type="button" class="m-start">Démarrer</button>
        <button type="button" class="m-stop" hidden>Arrêter</button>
      </div>
      <div class="m-status muted"></div>
      <pre class="m-results muted"></pre>
      <div class="m-actions">
        <button type="button" class="m-export">Exporter les agrégats (JSON)</button>
        <button type="button" class="m-clear">Effacer les agrégats</button>
      </div>
      <p class="muted">Seuls des agrégats numériques (jamais de texte, de séquence ni d’horodatage) sont conservés dans le navigateur ; l’export est manuel. Taper la phrase affichée en haut de page, puis ↵.</p>
    </div>`;
  const q = (s) => root.querySelector(s);
  const targetEl = document.getElementById('target');
  const els = { status: q('.m-status'), results: q('.m-results'), start: q('.m-start'), stop: q('.m-stop'), lang: q('.m-lang'), dur: q('.m-dur') };

  function setTarget(text) {
    if (!targetEl) return;
    targetEl.hidden = text === null;
    targetEl.textContent = text ?? '';
  }

  function renderResults() {
    const n = store.totals('normal');
    const x = store.totals('extreme');
    const line = (name, t) =>
      `${name} : ${t.sessions} session(s) · ${num(t.wpm)} mots/min · erreurs ${num(t.errorsPerChar === null ? null : t.errorsPerChar * 100)} /100 car. · ⌫ ${pct(t.backspaceShare)}` +
      (name === 'Extrême' ? ` · redistribués ${pct(t.redistributedShare)} (effacés ${pct(t.redistributedErasedShare)}) · mots libres ${pct(t.freeWordShare)} · ✦ ${t.escapeUses}` : '');
    const g = store.gain();
    els.results.textContent = `${line('Normal', n)}\n${line('Extrême', x)}\nGain de vitesse extrême / normal : ${g === null ? '—' : `${g >= 0 ? '+' : ''}${(g * 100).toFixed(1)} %`}`;
  }

  function renderStatus() {
    if (session?.state !== 'running') return;
    const rem = session.remainingMs(now());
    els.status.textContent = `Phrase ${session.done + 1} · temps restant ${formatTime(rem)}${rem === 0 ? ' · terminez la phrase (↵)' : ''}`;
    setTarget(session.target);
  }

  function finish() {
    clearInterval(timer);
    if (session) {
      if (session.done > 0) store.add(mode, session.record());
      els.status.textContent =
        session.done > 0 ? `Session terminée : ${session.done} phrase(s), ${num(session.record().wpm)} mots/min.` : 'Session arrêtée sans phrase terminée.';
    }
    session = null;
    setTarget(null);
    els.start.hidden = false;
    els.stop.hidden = true;
    renderResults();
    resetField();
  }

  els.start.addEventListener('click', async () => {
    const lang = els.lang.value;
    let entries;
    try {
      const res = await fetch(`data/sample-${lang}.json`);
      entries = await res.json();
    } catch {
      els.status.textContent = `Impossible de charger data/sample-${lang}.json.`;
      return;
    }
    session = new TimedSession({ mode, lang, durationMs: Number(els.dur.value) * 60000, phrases: makePhrases(entries, { seed: 1, count: 60 }) });
    onLang(lang);
    resetField();
    session.start(now());
    els.start.hidden = true;
    els.stop.hidden = false;
    renderStatus();
    clearInterval(timer);
    timer = setInterval(renderStatus, 500);
  });
  els.stop.addEventListener('click', () => {
    session?.stop();
    finish();
  });
  q('.m-export').addEventListener('click', () => {
    const blob = new Blob([JSON.stringify(store.toJSON(), null, 1)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `nextglyph-mesures-${mode}.json`;
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  });
  q('.m-clear').addEventListener('click', () => {
    store.clear();
    renderResults();
  });
  renderResults();

  return {
    get active() {
      return session?.state === 'running';
    },
    /** Un tap (toutes touches) : lance le chronomètre de la phrase et alimente les compteurs. */
    tap(kind, info) {
      if (session?.state !== 'running') return;
      session.touch(now());
      session.tally.tap(kind, info);
    },
    escape(kind) {
      if (session?.state === 'running') session.tally.escape(kind);
    },
    word(free) {
      if (session?.state === 'running') session.tally.word(free);
    },
    /** ↵ pendant une session : termine la phrase. Retourne true si la session a consommé l'appui. */
    enter(finalText) {
      if (session?.state !== 'running') return false;
      const r = session.finishPhrase(finalText, now());
      if (r.finished) finish();
      else {
        resetField();
        renderStatus();
      }
      return true;
    },
  };
}
