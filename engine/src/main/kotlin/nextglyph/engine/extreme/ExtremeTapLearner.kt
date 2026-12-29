package nextglyph.engine.extreme

import nextglyph.engine.learn.SpatialModel
import nextglyph.engine.predict.PredictionSettings

/**
 * Apprentissage spatial du mode extrême (issue #106, §5.15, §12) : transforme les frappes d'un mot en échantillons
 * d'un [SpatialModel] propre à la disposition (classique ou alphabétique), **une fois le mot validé**.
 *
 * Règles :
 * - **étiquette = lettre du mot finalement validé**, jamais la lettre décodée (sinon le modèle se confirmerait
 *   lui-même) : la frappe est exprimée par rapport à la case de cette lettre ([ExtremeCells.offsetOf]) ;
 * - **sélection selon la situation, jamais selon le doigt** : une frappe n'est retenue que si l'appelant l'a jugée
 *   « informative » à l'instant de la frappe, c'est-à-dire première lettre du mot ou lettre qui avait une voisine
 *   active (voir [ExtremeCells.hasActiveNeighbour]), dans une case non redistribuée et hors mode libre ;
 * - **alignement** : seuls comptent les mots dont la longueur égale le nombre de frappes (une omission, une lettre en
 *   trop, une élision ou un trait d'union omis les écartent), dont au plus [MAX_MISMATCHES] lettres diffèrent de la
 *   lettre décodée (au-delà, le mot validé n'est probablement pas celui visé) ; seules les lettres `a`–`z` du mot
 *   sont apprises (une lettre accentuée, une apostrophe ou un trait d'union ne le sont pas) ;
 * - une frappe à plus de `SpatialConfig.maxSampleOffset` de la case de son étiquette est ignorée par le modèle.
 *
 * **Vie privée.** Les frappes en attente (position, lettre décodée, un indicateur) ne vivent qu'en mémoire vive, bornées
 * à [MAX_STAGED] ; elles ne sont jamais sérialisées. Seuls les compteurs agrégés du [SpatialModel] (par lettre : nombre,
 * moyennes, variances) sont enregistrés, sans ordre ni texte.
 *
 * Non thread-safe : fil de l'interface, comme la session.
 */
class ExtremeTapLearner {

    private class Tap(val cells: TapCells, val x: Float, val y: Float, val decoded: Char, val informative: Boolean)

    private val staged = ArrayDeque<Tap>()
    private var overflowed = false

    /** Nombre de frappes en attente. */
    val size: Int get() = staged.size

    /**
     * Met en attente la frappe ([x], [y]) (pixels, repère de [cells]) décodée comme la lettre [decoded] ; [informative] :
     * voir la description de la classe. Chaque frappe de lettre du mot doit être mise en attente, informative ou non,
     * pour que les positions restent alignées sur celles du mot validé.
     */
    fun stage(cells: TapCells, x: Float, y: Float, decoded: Char, informative: Boolean) {
        if (!x.isFinite() || !y.isFinite()) {
            // Un point invalide ne peut pas être exprimé en case : la position reste occupée mais ne sera pas apprise.
            staged.addLast(Tap(cells, 0f, 0f, decoded, false))
        } else {
            staged.addLast(Tap(cells, x, y, decoded, informative))
        }
        if (staged.size > MAX_STAGED) {
            staged.removeFirst()
            overflowed = true
        }
    }

    /** Retire la dernière frappe en attente (lettre effacée). Faux s'il n'y en a pas. */
    fun discardLast(): Boolean = staged.removeLastOrNull() != null

    /** Écarte toutes les frappes en attente (mot annulé, curseur déplacé, champ changé). */
    fun discardStaged() {
        staged.clear()
        overflowed = false
    }

    /**
     * Intègre dans [model] les frappes du mot validé [word] (mot validé sans annulation) ; renvoie le nombre
     * d'échantillons retenus. Les frappes en attente sont vidées dans tous les cas. [maxSamples] : une lettre dont le
     * modèle compte déjà autant de frappes n'en reçoit plus (calibration de l'entraînement, issue #107).
     */
    fun confirm(word: String, model: SpatialModel, settings: PredictionSettings, maxSamples: Int = Int.MAX_VALUE): Int {
        val taps = staged.toList()
        val skip = overflowed
        discardStaged()
        val lower = word.lowercase()
        if (skip || taps.isEmpty() || lower.length != taps.size) return 0
        var mismatches = 0
        for (i in taps.indices) if (lower[i] != taps[i].decoded) mismatches++
        if (mismatches > MAX_MISMATCHES) return 0
        var kept = 0
        // Frappes déjà mises en attente pour chaque lettre : le modèle ne les compte qu'à sa confirmation.
        val added = IntArray(26)
        for (i in taps.indices) {
            val tap = taps[i]
            val letter = lower[i]
            if (!tap.informative || letter !in 'a'..'z') continue
            if (model.sampleCount(letter) + added[letter - 'a'] >= maxSamples) continue
            val offset = tap.cells.offsetOf(letter, tap.x, tap.y) ?: continue
            if (model.stage(letter, offset.dx, offset.dy, settings)) {
                kept++
                added[letter - 'a']++
            }
        }
        model.confirm()
        return kept
    }

    companion object {
        /** Frappes en attente au plus (un mot ne dépasse pas cette longueur ; au-delà il n'est pas appris). */
        const val MAX_STAGED: Int = 64

        /** Lettres du mot validé qui peuvent différer de la lettre décodée sans que le mot soit écarté. */
        const val MAX_MISMATCHES: Int = 2
    }
}
