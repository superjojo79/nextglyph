package nextglyph.ime.view

/**
 * Ajustement de la taille d'un libellé à la largeur disponible (spec §5.1 et §13, issue #142).
 *
 * Le clavier dessine ses libellés avec des tailles en `sp`, donc multipliées par la taille de texte du
 * système : à 200 %, « ?123 » ou « ABC » dépassaient leur touche. [scale] donne le facteur à appliquer
 * à la taille prévue (facteur animé d'une lettre, taille de base d'une touche de fonction, d'un mot
 * proposé sur l'espace ou d'un indice en coin) pour que le texte mesuré tienne dans la largeur
 * disponible. Aucune allocation : le dessin appelle `Paint.measureText`, puis applique le facteur aux
 * `Paint` réutilisés.
 *
 * Fonction pure et totale : une largeur mesurée nulle, négative ou indéfinie (libellé vide) ne change
 * rien ; une largeur disponible indéfinie ne réduit pas non plus ; une largeur disponible nulle ou
 * négative rend le plancher [minScale], et [minScale] est ramené dans `[0, 1]` pour ne jamais agrandir
 * un libellé.
 */
object LabelFit {

    /**
     * Facteur de réduction dans `[0, 1]` pour un libellé mesuré à [measuredTextPx] dans [availableWidthPx].
     *
     * @param availableWidthPx largeur disponible, en pixels.
     * @param measuredTextPx largeur du libellé à sa taille prévue, en pixels (`Paint.measureText`).
     * @param minScale plancher du facteur (0 par défaut : le libellé tient toujours dans la largeur).
     */
    fun scale(availableWidthPx: Float, measuredTextPx: Float, minScale: Float = 0f): Float {
        if (!(measuredTextPx > 0f) || availableWidthPx >= measuredTextPx) return 1f
        if (availableWidthPx.isNaN()) return 1f
        val floor = if (minScale > 0f) minOf(minScale, 1f) else 0f
        if (availableWidthPx <= 0f) return floor
        return maxOf(floor, availableWidthPx / measuredTextPx)
    }

    /**
     * Abscisse du centre d'un signe du coin large de [widthPx] : à [anchorInsetPx] du bord droit [keyRight] de la
     * touche, ou plus à gauche s'il en laisserait dépasser le signe à moins de [edgeInsetPx] de ce bord.
     */
    fun cornerCenter(keyRight: Float, widthPx: Float, anchorInsetPx: Float, edgeInsetPx: Float): Float =
        minOf(keyRight - anchorInsetPx, keyRight - edgeInsetPx - widthPx / 2)

    /**
     * Vrai si le libellé principal (encre de [mainLeft] à [mainRight], haut à [mainTop]) toucherait le signe du coin
     * supérieur droit (encre à partir de [cornerLeft], bas à [cornerBottom]), à moins de [gapPx] près. Le coin étant en
     * haut à droite, ces quatre bords suffisent. Un libellé ou un signe sans encre (largeur nulle) ne touche rien.
     */
    fun reachesCorner(
        mainLeft: Float,
        mainRight: Float,
        mainTop: Float,
        cornerLeft: Float,
        cornerRight: Float,
        cornerBottom: Float,
        gapPx: Float,
    ): Boolean = mainRight > mainLeft && cornerRight > cornerLeft &&
        mainRight + gapPx > cornerLeft && mainLeft < cornerRight && mainTop < cornerBottom + gapPx
}
