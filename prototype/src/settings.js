// Réglages du prototype : noms alignés sur la spécification (§5.2, §5.3, §5.5, §14).

export const SCHEMA = [
  { key: 'layout', group: 'Clavier', type: 'enum', options: ['azerty', 'qwerty'], def: 'azerty', label: 'Disposition' },
  { key: 'ui.rowHeight', group: 'Clavier', type: 'number', min: 34, max: 56, step: 1, def: 44, label: 'Hauteur des rangées (px)' },
  { key: 'adapt.mode', group: 'Adaptation', type: 'enum', options: ['off', 'calm', 'strong', 'elastic'], def: 'strong', label: 'Mode (Désactivé / Calme / Calme renforcé / Élastique)' },
  { key: 'adapt.minOpacity', group: 'Adaptation', type: 'number', min: 0.1, max: 1, step: 0.05, def: 0.3, label: 'Opacité minimale' },
  { key: 'adapt.minWidth', group: 'Adaptation', type: 'number', min: 0.3, max: 1, step: 0.05, def: 0.6, label: 'Largeur minimale (u)' },
  { key: 'adapt.gain', group: 'Adaptation', type: 'number', min: 0, max: 1.5, step: 0.05, def: 0.5, label: 'Gain de largeur' },
  { key: 'adapt.spaceGain', group: 'Adaptation', type: 'number', min: 0, max: 2, step: 0.05, def: 0.8, label: 'Gain de l’espace (u)' },
  { key: 'adapt.maxDisplacement', group: 'Adaptation', type: 'number', min: 0, max: 1, step: 0.05, def: 0.5, label: 'Déplacement max (largeur de touche)' },
  { key: 'adapt.fastTypingMs', group: 'Adaptation', type: 'number', min: 0, max: 400, step: 10, def: 120, label: 'Saisie rapide (ms)' },
  { key: 'adapt.animationMs', group: 'Adaptation', type: 'number', min: 0, max: 400, step: 10, def: 100, label: 'Animation (ms)' },
  { key: 'decode.alpha', group: 'Décodage', type: 'number', min: 0, max: 1, step: 0.05, def: 0.5, label: 'α (affiché vs repos)' },
  { key: 'decode.lambda', group: 'Décodage', type: 'number', min: 0, max: 2, step: 0.05, def: 0.6, label: 'λ (poids du modèle de langue)' },
  { key: 'decode.sigma', group: 'Décodage', type: 'number', min: 0.15, max: 1.2, step: 0.05, def: 0.3, label: 'σ (u)' },
  { key: 'autocommit.enabled', group: 'Validation', type: 'boolean', def: true, label: 'Validation par espace' },
  { key: 'autocommit.minProb', group: 'Validation', type: 'number', min: 0, max: 1, step: 0.05, def: 0.7, label: 'Probabilité minimale' },
  { key: 'autocommit.minRatio', group: 'Validation', type: 'number', min: 1, max: 10, step: 0.1, def: 2, label: 'Ratio minimal 1er / 2e' },
  { key: 'autocommit.rejectLimit', group: 'Validation', type: 'number', min: 1, max: 5, step: 1, def: 2, label: 'Annulations avant abandon' },
  { key: 'typo.french', group: 'Texte', type: 'boolean', def: true, label: 'Typographie française' },
  { key: 'typo.doubleSpace', group: 'Texte', type: 'boolean', def: true, label: 'Double espace → point' },
  { key: 'caps.auto', group: 'Texte', type: 'boolean', def: true, label: 'Majuscules automatiques' },
  { key: 'lang.active', group: 'Langues', type: 'enum', options: ['both', 'fr', 'en'], def: 'both', label: 'Langues actives' },
  { key: 'lang.preferred', group: 'Langues', type: 'enum', options: ['fr', 'en'], def: 'fr', label: 'Langue préférée de départ' },
  { key: 'lang.lock', group: 'Langues', type: 'enum', options: ['auto', 'fr', 'en'], def: 'auto', label: 'Verrouillage de la langue' },
  { key: 'lang.window', group: 'Langues', type: 'number', min: 1, max: 20, step: 1, def: 4, label: 'Fenêtre du score (mots)' },
  { key: 'ui.debug', group: 'Débogage', type: 'boolean', def: false, label: 'Afficher r(c), P(fin), langue' },
];

// Réglages propres au mode extrême (docs de cadrage §12.2) ; lus par extreme.html seulement.
export const EXTREME_SCHEMA = [
  { key: 'extreme.layout', group: 'Mode extrême : disposition', type: 'enum', options: ['alpha', 'azerty', 'qwerty'], def: 'azerty', label: 'Disposition (Alphabétique / AZERTY / QWERTY)' },
  { key: 'extreme.epsilon', group: 'Mode extrême : lettres actives', type: 'enum', options: ['0.001', '0.002', '0.005', '0.01'], def: '0.002', label: 'ε (Prudente 0,1 % / Normale 0,2 % / Audacieuse 0,5 % / 1 %)' },
  { key: 'extreme.filterFirst', group: 'Mode extrême : lettres actives', type: 'boolean', def: false, label: 'Filtrer aussi la position 1' },
  { key: 'extreme.growth', group: 'Mode extrême : rendu', type: 'enum', options: ['strong', 'stronger', 'none'], def: 'strong', label: 'Croissance visuelle (Calme renforcé / plus forte / aucune)' },
  { key: 'extreme.overflow', group: 'Mode extrême : rendu', type: 'number', min: 0, max: 0.3, step: 0.05, def: 0.15, label: 'Débordement visuel (case)' },
  { key: 'extreme.inactiveContrast', group: 'Mode extrême : rendu', type: 'number', min: 1.5, max: 6, step: 0.25, def: 3, label: 'Contraste des lettres inactives (n:1)' },
  { key: 'extreme.dashed', group: 'Mode extrême : rendu', type: 'boolean', def: false, label: 'Contour pointillé des inactives' },
  { key: 'extreme.zones', group: 'Mode extrême : zones de frappe', type: 'enum', options: ['voronoi', 'nearest'], def: 'voronoi', label: 'Zones (Voronoï pondéré / plus proche voisin)' },
  { key: 'extreme.core', group: 'Mode extrême : zones de frappe', type: 'number', min: 0.3, max: 0.6, step: 0.05, def: 0.5, label: 'Noyau d’ancrage (fraction de la case)' },
  { key: 'extreme.animationMs', group: 'Mode extrême : animation', type: 'enum', options: ['0', '60', '100', '150'], def: '100', label: 'Animation (ms)' },
  { key: 'extreme.freeze', group: 'Mode extrême : animation', type: 'boolean', def: true, label: 'Gel pendant le toucher' },
  { key: 'extreme.escapePos', group: 'Mode extrême : touche ✦', type: 'enum', options: ['second', 'afterSpace', 'last'], def: 'second', label: 'Position de ✦ (2ᵉ / après espace / dernière)' },
  { key: 'extreme.escapeLabels', group: 'Mode extrême : touche ✦', type: 'enum', options: ['symbols', 'text'], def: 'symbols', label: 'Libellés (✦ ✧ / Magique Libre)' },
  { key: 'extreme.blockedHint', group: 'Mode extrême : touche ✦', type: 'boolean', def: true, label: 'Indice « mot bloqué » (✦ clignote après un ⌫ de tap redistribué)' },
  { key: 'extreme.accentDisplay', group: 'Mode extrême : accents', type: 'boolean', def: true, label: 'Affichage accentué en composition' },
  { key: 'extreme.accentKey', group: 'Mode extrême : accents', type: 'boolean', def: false, label: 'Touche accent cyclique (e → é → è → ê)' },
  { key: 'extreme.debugZones', group: 'Mode extrême : débogage', type: 'boolean', def: false, label: 'Superposer zones de frappe, noyaux et V(p)' },
];

const BY_KEY = new Map([...SCHEMA, ...EXTREME_SCHEMA].map((s) => [s.key, s]));

/** Valeurs par défaut d'un schéma (celui du clavier normal par défaut). */
export function defaults(schema = SCHEMA) {
  return Object.fromEntries(schema.map((s) => [s.key, s.def]));
}

/** Valide une valeur selon le schéma ; retourne la valeur par défaut si invalide. */
export function sanitizeValue(key, value) {
  const spec = BY_KEY.get(key);
  if (!spec) return undefined;
  switch (spec.type) {
    case 'boolean':
      return typeof value === 'boolean' ? value : spec.def;
    case 'enum':
      return spec.options.includes(value) ? value : spec.def;
    case 'number': {
      if (typeof value !== 'number' || !Number.isFinite(value)) return spec.def;
      return Math.min(spec.max, Math.max(spec.min, value));
    }
    default:
      return spec.def;
  }
}

/** Fusionne des valeurs partielles (ex. lues du stockage) avec les défauts ; clés inconnues ignorées. */
export function sanitize(values, schema = SCHEMA) {
  const out = defaults(schema);
  if (values && typeof values === 'object') {
    for (const key of Object.keys(out)) {
      if (key in values) out[key] = sanitizeValue(key, values[key]);
    }
  }
  return out;
}
