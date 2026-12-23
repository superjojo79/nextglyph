package nextglyph.tools.analysis.glide

import com.google.gson.JsonParser
import nextglyph.tools.analysis.AnalysisException
import java.nio.file.Files
import java.nio.file.Path

/** Centres des touches d'une disposition, en unités de touche ; [apostrophe] si la disposition en a une touche. */
class GlideLayout(private val centres: Map<Char, Point>) {

    init {
        val missing = ('a'..'z').filter { it !in centres }
        require(missing.isEmpty()) { "Touches absentes de la disposition : ${missing.joinToString("")}." }
    }

    private val letters = Array(LETTERS) { centres.getValue('a' + it) }

    val apostrophe: Point? = centres['\'']

    /** Centre de la lettre d'indice [index] (0 pour `a`). */
    fun centre(index: Int): Point = letters[index]

    /** Chemin idéal de [key] : les centres de ses lettres (apostrophes et traits d'union ignorés, doublons fusionnés). */
    fun path(key: String): List<Point> = keysOf(key).map { centre(it) }

    companion object {
        const val LETTERS: Int = 26

        /** Indices des touches parcourues pour [key] : lettres seules, lettres répétées fusionnées. */
        fun keysOf(key: String): List<Int> {
            val result = ArrayList<Int>()
            for (c in key) {
                if (c !in 'a'..'z') continue
                if (result.lastOrNull() != c - 'a') result += c - 'a'
            }
            return result
        }

        /**
         * Lit une disposition du jeu FUTO : `{"keys":[{"letter":"a","cx":…,"cy":…}]}`, coordonnées normalisées.
         *
         * @throws AnalysisException si le fichier est absent ou invalide.
         */
        fun read(file: Path, config: GlideConfig): GlideLayout = try {
            val keys = JsonParser.parseString(Files.readString(file)).asJsonObject.getAsJsonArray("keys")
            val centres = keys.associate { element ->
                val key = element.asJsonObject
                key.get("letter").asString.single() to scaled(key.get("cx").asDouble, key.get("cy").asDouble, config)
            }
            GlideLayout(centres)
        } catch (e: java.io.IOException) {
            throw AnalysisException("Disposition illisible : $file (${e.javaClass.simpleName}).")
        } catch (e: RuntimeException) {
            throw AnalysisException("Disposition invalide : $file (${e.message}).")
        }

        /** Coordonnées normalisées (0..1) converties en unités de touche. */
        fun scaled(x: Double, y: Double, config: GlideConfig): Point {
            require(x.isFinite() && y.isFinite()) { "Coordonnée non finie ($x, $y)." }
            return Point(x * config.columns, y * config.rows * config.rowAspect)
        }
    }
}
