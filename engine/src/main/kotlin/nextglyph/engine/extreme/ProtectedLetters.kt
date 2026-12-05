package nextglyph.engine.extreme

/**
 * Lettres protégées (§5.15, cadrage §3.7) : celles qui prolongent un mot du dictionnaire personnel ou un nom de contact
 * sont toujours actives, quelle que soit leur masse (la fréquence de base de ces mots passerait sinon sous ε).
 */
fun interface ProtectedLetters {
    /**
     * Masque (bit `i` = [AlphabeticGrid.CHARS]`[i]`) des lettres qui prolongent le préfixe normalisé [prefix] vers
     * un mot appris ou un contact ; 0 s'il n'y en a pas.
     */
    fun mask(prefix: String): Int
}
