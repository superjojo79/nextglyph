// Inversions verbe-pronom, questions et apostrophes révélées par le mot suivant (SPEC §5.5, §5.8, §5.15).
// Mêmes listes que le moteur (Inversions.kt, Questions.kt, NextWordFixes.kt).

import { normalize, toKey } from './normalize.js';

const SINGULAR = ['il', 'elle', 'on'];
const words = (s) => s.split(' ');
const GROUPS = [
  [words('suis puis ai dois'), ['je']],
  [words('es as vas peux veux fais sais dois viens avais pourrais voudrais aimerais'), ['tu']],
  [words('est était serait peut doit fait veut sait vient dit voit prend avait aurait pourrait devrait vaut'), SINGULAR],
  [words('faut faudrait'), ['il']],
  [words('a va aura sera ira fera pourra voudra devra pense parle reste existe aime manque marche passe arrive'), SINGULAR.map((p) => `t-${p}`)],
  [words('avons sommes allons pouvons devons'), ['nous']],
  [words('avez êtes allez pouvez voulez savez faites pourriez voudriez devez venez pensez connaissez'), ['vous']],
  [words('sont ont vont peuvent doivent veulent font'), ['ils', 'elles']],
  [words('est était serait sont'), ['ce']],
];
const SHARE = 50;
const ALL = GROUPS.flatMap(([verbs, pronouns]) => verbs.flatMap((v) => pronouns.map((p) => [v, `${v}-${p}`])));
const KEYS = new Set(ALL.map(([, w]) => normalize(w)));

/**
 * Ajoute au lexique français les inversions des verbes qu'il connaît. Les clés du prototype ignorent les traits
 * d'union : une inversion tapée collée (`atil`) est donc trouvée comme un mot.
 */
export function addInversions(lex) {
  if (lex.lang !== 'fr') return [];
  const frequencies = new Map();
  const additions = [];
  for (const [verb, written] of ALL) {
    if (!frequencies.has(verb)) {
      frequencies.set(verb, lex.forms(toKey(verb)).reduce((a, x) => a + (x.w.toLowerCase() === verb ? x.f : 0), 0));
    }
    const f = Math.floor(frequencies.get(verb) / SHARE);
    if (f > 0) additions.push([written, f]);
  }
  for (const [written, f] of additions) lex.add(written, f);
}

const FRENCH_STARTS = new Set(words("pourquoi comment combien où qui quel quelle quels quelles est-ce qu'est-ce"));
const FRENCH_LINKS = new Set(['et', 'mais', 'alors', 'donc']);
const ENGLISH_STARTS = new Set(words('what why how who where which do does did is are was were can could would should have has'));
const ENDS = /[.?!…\n]/;

/** La phrase qui précède le curseur commence-t-elle comme une question ? */
export function isQuestion(text, lang) {
  const trimmed = text.replaceAll('’', "'").replace(/[ \u00a0\u202f]+$/, '');
  if (trimmed === '' || ENDS.test(trimmed.at(-1))) return false;
  const sentence = trimmed.split(ENDS).at(-1).toLowerCase();
  const list = sentence.split(/[ \u00a0\u202f,]+/).filter(Boolean);
  if (list.length === 0) return false;
  if (lang === 'en') return ENGLISH_STARTS.has(list[0]);
  if (lang !== 'fr') return false;
  const first = list.length > 1 && FRENCH_LINKS.has(list[0]) ? list[1] : list[0];
  return FRENCH_STARTS.has(first) || list.some((w) => KEYS.has(normalize(w.split("'").at(-1))));
}

const RULES = {
  dun: { fixed: "d'un", followers: null },
  sil: { fixed: "s'il", followers: new Set(words('vous te il ils y en faut le la les ne me nous')) },
  nest: { fixed: "n'est", followers: new Set(words('pas plus jamais rien que ce')) },
  cet: {
    fixed: "c'est",
    followers: new Set(words('un une le la les pas très trop bien mon ton son ça pour plus moi toi lui quoi de des du à comme tout vraiment')),
  },
};

/** La forme du mot précédent devant `next` (`sil` devant `vous` → `s'il`), ou null. */
export function nextWordFix(previous, next) {
  const rule = RULES[previous.toLowerCase()];
  if (!rule || previous.slice(1) !== previous.slice(1).toLowerCase()) return null;
  const follower = next.toLowerCase();
  if (rule.followers ? !rule.followers.has(follower) : !/^\p{L}/u.test(follower)) return null;
  return previous[0] === previous[0].toLowerCase() ? rule.fixed : rule.fixed[0].toUpperCase() + rule.fixed.slice(1);
}
