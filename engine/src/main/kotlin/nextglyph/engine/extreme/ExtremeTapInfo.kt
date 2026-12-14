package nextglyph.engine.extreme

/**
 * Description d'une frappe du mode extrême faite par la vue (issue #106, §5.15), transmise à la session juste avant la
 * touche elle-même ([nextglyph.engine.session.InputSession.onExtremeTap]) : où le doigt est tombé et si la frappe peut
 * enseigner quelque chose au modèle spatial de la disposition.
 *
 * @property cells cases de la géométrie au repos dans laquelle [x] et [y] sont exprimés.
 * @property x abscisse de la frappe, en pixels du repère de [cells].
 * @property y ordonnée de la frappe, en pixels du repère de [cells].
 * @property decoded lettre (ou signe de la touche de ponctuation) que le décodeur a choisie.
 * @property informative vrai si la frappe peut être apprise : mode non libre, frappe non redistribuée, et première lettre
 *   du mot ou lettre qui avait une voisine active ([ExtremeCells.hasActiveNeighbour]).
 */
class ExtremeTapInfo(val cells: ExtremeCells, val x: Float, val y: Float, val decoded: Char, val informative: Boolean)
