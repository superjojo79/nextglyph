package nextglyph.engine.training.game

import java.util.Locale

/**
 * Une voix d'un moteur de synthèse vocale.
 *
 * @property language code de langue de la voix, à deux ou trois lettres.
 * @property requiresNetwork la voix a besoin du réseau.
 * @property installed ses données sont sur l'appareil.
 */
data class VoiceInfo(
    val name: String,
    val language: String,
    val quality: Int,
    val latency: Int,
    val requiresNetwork: Boolean,
    val installed: Boolean,
)

/** Choix d'une voix **hors ligne** : jamais une voix réseau, jamais une voix à télécharger. */
object VoiceChoice {

    /** Les voix utilisables pour [language], la meilleure d'abord. */
    fun candidates(voices: Collection<VoiceInfo>, language: String): List<VoiceInfo> = voices
        .filter { !it.requiresNetwork && it.installed && iso3(it.language) == iso3(language) }
        .sortedWith(compareByDescending<VoiceInfo> { it.quality }.thenBy { it.latency }.thenBy { it.name })

    private fun iso3(code: String): String =
        runCatching { Locale.forLanguageTag(code).isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() } ?: code
}

/** Le moteur de synthèse vocale, tel que le jeu s'en sert. */
interface SpeechEngine {
    fun voices(): List<VoiceInfo>

    /** Prend [voice] ; faux si le moteur la refuse. */
    fun select(voice: VoiceInfo): Boolean

    /** La voix avec laquelle le moteur parlerait maintenant, ou `null` s'il ne la connaît pas. */
    fun current(): VoiceInfo?

    /** Dit [texts] à la suite ; [id] revient à la fin. Faux si le moteur refuse. */
    fun speak(texts: List<String>, id: Int): Boolean

    fun stop()

    fun shutdown()
}

enum class NarratorState {
    /** Le moteur démarre. */
    STARTING,
    READY,

    /** Aucune voix hors ligne installée pour la langue. */
    NO_VOICE,

    /** Moteur absent, en erreur ou trop lent. */
    FAILED,
    CLOSED,
}

/**
 * Cycle de vie de la voix : démarrage, choix d'une voix hors ligne, une seule prononciation à la fois. La voix est
 * **revérifiée avant chaque prononciation** : un moteur relancé, ou remplacé par le système, peut ne plus la connaître
 * et parler avec sa voix par défaut, qui peut passer par le réseau. Les retours d'une prononciation remplacée ou
 * interrompue sont ignorés. Non thread-safe : fil de l'interface.
 */
class Narrator(private val engine: SpeechEngine, private val language: String) {

    var state: NarratorState = NarratorState.STARTING
        private set

    /** Prononciation en cours, ou `null`. */
    var speaking: Int? = null
        private set

    private var lastId = 0

    /** Nom de la voix hors ligne choisie. */
    private var chosen: String? = null

    /** Réponse du moteur à son démarrage. */
    fun onInit(success: Boolean) {
        if (state != NarratorState.STARTING) return
        state = when {
            !success -> NarratorState.FAILED
            choose() -> NarratorState.READY
            else -> NarratorState.NO_VOICE
        }
    }

    private fun choose(): Boolean {
        chosen = VoiceChoice.candidates(engine.voices(), language).firstOrNull(engine::select)?.name
        return chosen != null
    }

    /** Vrai si le moteur parlerait avec la voix choisie, toujours installée et sans réseau. */
    private fun verified(): Boolean {
        val voice = engine.current() ?: return false
        return voice.name == chosen && voice.installed && !voice.requiresNetwork
    }

    /** Le démarrage a trop duré. */
    fun onTimeout() {
        if (state == NarratorState.STARTING) state = NarratorState.FAILED
    }

    /** Dit [texts], à la place de ce qui se disait ; l'identifiant de la prononciation, ou `null` si rien n'est dit. */
    fun say(texts: List<String>): Int? {
        if (state != NarratorState.READY) return null
        stop()
        val id = ++lastId
        // Sans voix hors ligne vérifiée, rien n'est dit : d'abord un nouveau choix, sinon l'échec.
        if (!(verified() || (choose() && verified())) || !engine.speak(texts, id)) {
            state = NarratorState.FAILED
            return null
        }
        speaking = id
        return id
    }

    /** Vrai si le premier mot de la prononciation en cours, [id], vient d'être dit. */
    fun onWord(id: Int): Boolean = id == speaking

    /** Vrai si la prononciation [id], celle en cours, vient de finir. */
    fun onDone(id: Int): Boolean {
        if (id != speaking) return false
        speaking = null
        return true
    }

    /** Vrai si la prononciation en cours vient d'échouer : la voix ne sert plus. */
    fun onError(id: Int): Boolean {
        if (!onDone(id)) return false
        state = NarratorState.FAILED
        return true
    }

    /** Coupe la prononciation en cours ; vrai s'il y en avait une. */
    fun stop(): Boolean {
        if (speaking == null) return false
        speaking = null
        engine.stop()
        return true
    }

    /** Arrête et libère le moteur, une seule fois. */
    fun close() {
        if (state == NarratorState.CLOSED) return
        stop()
        state = NarratorState.CLOSED
        engine.shutdown()
    }
}
