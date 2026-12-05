package nextglyph.tools.analysis.extreme

import nextglyph.engine.layout.KeyboardLayouts
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.predict.Predictor
import nextglyph.tools.analysis.EngineAnalysis
import nextglyph.tools.analysis.LanguageInput
import nextglyph.tools.wordlists.Language
import nextglyph.tools.wordlists.SentencePartition
import nextglyph.tools.wordlists.Tokenizer

/**
 * Simulation hors ligne X1 du mode extrême (cadrage §11.2) : joue le corpus de test avec les lexiques de production
 * et le `Predictor` réel, en français, en anglais et en mélange, et rend le rapport Markdown.
 */
class ExtremeAnalysis(private val config: ExtremeConfig = ExtremeConfig(), private val log: (String) -> Unit = {}) {

    fun run(fr: LanguageInput, en: LanguageInput, mixed: List<String>, mixedLanguages: List<Language>): String {
        require(mixed.size == mixedLanguages.size) {
            "Le corpus mixte (${mixed.size} phrases) et ses étiquettes (${mixedLanguages.size}) ne correspondent pas."
        }
        val stats = listOf(single(fr), single(en), mixed(fr, en, mixed, mixedLanguages))
        val lexicons = "Lexiques : " + listOf(fr, en).joinToString(" ; ") { "${it.language.code} ${it.set.members.size} fichier(s)" }
        return ExtremeReport(config).render(stats, lexicons)
    }

    private fun single(input: LanguageInput): ScenarioStats {
        val code = input.language.code
        log("X1 $code : début")
        val kind = EngineAnalysis.layoutKind(input.layout)
        val predictor = Predictor(mapOf(code to input.set), KeyboardLayouts.of(kind), cacheSize = config.cacheSize)
        val scenario = ExtremeScenario(code, predictor, kind, stateful = false, config = config)
        val tokenizer = Tokenizer(input.language)
        val state = predictor.initialLanguageState(code)
        input.test.forEachIndexed { index, sentence ->
            if (keep(index, config.samplePercent)) scenario.sentence(sentence, tokenizer, state)
        }
        log("X1 $code : ${scenario.stats.sentences} phrases, ${scenario.stats.words} mots")
        return scenario.stats
    }

    /** Corpus mixte : début du corpus (blocs de phrases contigus), deux lexiques actifs, disposition AZERTY. */
    private fun mixed(fr: LanguageInput, en: LanguageInput, sentences: List<String>, languages: List<Language>): ScenarioStats {
        log("X1 mixte : début")
        val predictor = Predictor(mapOf("fr" to fr.set, "en" to en.set), KeyboardLayouts.AZERTY, cacheSize = config.cacheSize)
        val scenario = ExtremeScenario("mixte", predictor, LayoutKind.AZERTY, stateful = true, config = config)
        val tokenizers = Language.entries.associateWith(::Tokenizer)
        var state = predictor.initialLanguageState("fr")
        val kept = (sentences.size.toLong() * config.mixedSamplePercent / 100).toInt()
        for (i in 0 until kept) state = scenario.sentence(sentences[i], tokenizers.getValue(languages[i]), state)
        log("X1 mixte : ${scenario.stats.sentences} phrases, ${scenario.stats.words} mots")
        return scenario.stats
    }

    private fun keep(index: Int, percent: Int): Boolean =
        percent == 100 || Math.floorMod(SentencePartition.mix(index.toLong()), 100L) < percent
}
