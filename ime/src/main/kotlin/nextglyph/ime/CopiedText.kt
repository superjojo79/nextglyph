package nextglyph.ime

import android.content.ClipData

/**
 * Le texte copié, ou `null` si l'application n'en a pas fourni (fichier, image, lien vers un contenu ; §5.13).
 *
 * Jamais `coerceToText` : pour une URI `content://`, il ouvre le fournisseur de l'application qui a copié et lit son
 * flux jusqu'au bout. Appelé sur le fil de saisie, il laisserait une application lente ou malveillante figer le clavier.
 */
fun ClipData.Item.copiedText(): String? = text?.toString()
