package nextglyph.tools.analysis.glide

import com.google.gson.JsonParser
import nextglyph.engine.glide.GlideLayout
import nextglyph.engine.glide.Point
import nextglyph.tools.analysis.AnalysisException
import java.nio.file.Files
import java.nio.file.Path

/** Dispositions du jeu FUTO, en unités de touche. */
object GlideFutoLayout {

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
