package nextglyph.engine.glide

/** Levée quand un modèle de glissement est invalide : en-tête inconnu, tailles incohérentes, fichier tronqué ou trop long. */
class GlideFormatException(message: String) : RuntimeException(message)
