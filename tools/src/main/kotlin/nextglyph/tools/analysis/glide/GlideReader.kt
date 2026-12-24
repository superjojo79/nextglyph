package nextglyph.tools.analysis.glide

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import nextglyph.engine.glide.Point
import nextglyph.tools.analysis.AnalysisException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Un glissement du jeu FUTO. [trace] est en unités de touche, non rééchantillonné ; il est vide pour une saisie à
 * deux doigts ([dualFinger]), que la mesure écarte.
 */
class GlideRecord(
    val word: String,
    val session: String,
    val sentence: String,
    val wordIndex: Int,
    val language: String,
    val layout: String,
    val dualFinger: Boolean,
    val trace: List<Point>,
)

/** Lecture en flux des fichiers JSONL du jeu FUTO (une saisie par ligne, jamais tout le fichier en mémoire). */
object GlideReader {

    /**
     * Appelle [consume] pour chaque saisie de [file]. Les champs `language` et `layout`, absents du fichier de test
     * anglais, valent alors `en` et `qwerty`.
     *
     * @throws AnalysisException si le fichier est illisible ou une ligne invalide (numéro de ligne dans le message).
     */
    fun read(file: Path, config: GlideConfig, consume: (GlideRecord) -> Unit) {
        try {
            Files.newBufferedReader(file).useLines { lines ->
                lines.forEachIndexed { i, line ->
                    if (line.isNotBlank()) consume(parse(line, i + 1, config))
                }
            }
        } catch (e: java.io.IOException) {
            throw AnalysisException("Jeu de glissements illisible : $file (${e.javaClass.simpleName}).")
        }
    }

    /** @throws AnalysisException si [line] n'est pas une saisie valide. */
    fun parse(line: String, number: Int, config: GlideConfig): GlideRecord = try {
        val json = JsonParser.parseString(line).asJsonObject
        val dual = json.has("dual_finger") && json.get("dual_finger").asInt != 0
        GlideRecord(
            word = field(json, "word").asString,
            session = field(json, "session").asString,
            sentence = field(json, "sentence").asString,
            wordIndex = field(json, "word_idx").asInt,
            language = if (json.has("language")) json.get("language").asString else "en",
            layout = if (json.has("layout")) json.get("layout").asString else "qwerty",
            dualFinger = dual,
            trace = if (dual) emptyList() else trace(json, config),
        )
    } catch (e: RuntimeException) {
        throw AnalysisException("Ligne $number invalide : ${e.message}")
    }

    private fun field(json: JsonObject, name: String) = requireNotNull(json.get(name)) { "champ « $name » absent" }

    private fun trace(json: JsonObject, config: GlideConfig): List<Point> {
        val data = field(json, "data").asJsonArray
        require(!data.isEmpty) { "tracé vide" }
        return data.map { element ->
            val p = element.asJsonObject
            GlideFutoLayout.scaled(field(p, "x").asDouble, field(p, "y").asDouble, config)
        }
    }
}
