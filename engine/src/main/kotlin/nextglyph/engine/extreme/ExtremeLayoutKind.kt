package nextglyph.engine.extreme

/** Disposition des lettres du mode extrême (§5.15), au choix de l'utilisateur. */
enum class ExtremeLayoutKind {
    /** La disposition AZERTY ou QWERTY habituelle de l'utilisateur, chaque lettre restant à sa place (défaut). */
    CLASSIC,

    /** Grille fixe 3 × 9 : `abcdefghi` / `jklmnopqr` / `stuvwxyz'`. */
    ALPHABETIC,
}
