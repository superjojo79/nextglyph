import { describe, it } from 'node:test';
import assert from 'node:assert/strict';

import { candidates, typingDistribution } from '../src/distribution.js';
import { contextSign } from '../src/extreme-grid.js';
import { Lexicon } from '../src/lexicon.js';
import { addInversions, isQuestion, nextWordFix } from '../src/questions.js';

const lexicon = () => {
  const lex = new Lexicon(
    [
      { w: 'peut', f: 900 },
      { w: 'a', f: 4000 },
      { w: 'faut', f: 700 },
      { w: 'va', f: 700 },
      { w: 'comment', f: 300 },
    ],
    { lang: 'fr' },
  );
  addInversions(lex);
  return lex;
};
const fr = lexicon();
const pi = { fr: 1 };

describe('HappyPath', () => {
  it('les inversions collées sont corrigées et tapables', () => {
    assert.equal(candidates('peuton', [fr], pi).list[0].text, 'peut-on');
    assert.equal(candidates('atil', [fr], pi).list[0].text, 'a-t-il');
    assert.ok(typingDistribution('at', [fr], pi).p.i > 0);
  });

  it('la touche dynamique propose « ? » dans une question', () => {
    assert.equal(contextSign('va', [fr], pi, { text: 'comment ', lang: 'fr' }), '?');
  });

  it('le mot suivant révèle l’apostrophe', () => {
    assert.equal(nextWordFix('sil', 'vous'), "s'il");
    assert.equal(nextWordFix('Dun', 'homme'), "D'un");
    assert.equal(nextWordFix('cet', 'un'), "c'est");
  });
});

describe('ErrorCases', () => {
  it('« cet » reste devant un nom et un sigle n’est pas touché', () => {
    assert.equal(nextWordFix('cet', 'homme'), null);
    assert.equal(nextWordFix('SIL', 'vous'), null);
  });

  it('une affirmation n’est pas une question', () => {
    assert.equal(isQuestion('bonjour à tous', 'fr'), false);
  });
});

describe('BoundaryValues', () => {
  it('après la fin d’une phrase, rien n’est une question', () => {
    assert.equal(isQuestion('comment ça va ? ', 'fr'), false);
    assert.equal(isQuestion('', 'fr'), false);
  });

  it('« faut » ne se combine qu’avec « il »', () => {
    assert.ok(fr.forms('fautil').length > 0);
    assert.equal(fr.forms('fautelle').length, 0);
  });
});
