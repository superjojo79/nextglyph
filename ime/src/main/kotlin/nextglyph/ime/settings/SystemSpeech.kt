package nextglyph.ime.settings

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import nextglyph.engine.training.game.SpeechEngine
import nextglyph.engine.training.game.VoiceInfo

/**
 * La synthèse vocale du système (issue #110), derrière [SpeechEngine]. Les textes dits sont transmis au moteur vocal
 * choisi dans les réglages Android (§12) ; les voix réseau ou à télécharger sont écartées par
 * [nextglyph.engine.training.game.VoiceChoice]. Tous les retours arrivent sur le fil de l'interface.
 */
class SystemSpeech(context: Context, private val listener: Listener) : SpeechEngine {

    interface Listener {
        fun onInit(success: Boolean)

        /** Le mot seul, première partie de la prononciation [id], commence ; redit à sa fin, au cas où. */
        fun onWord(id: Int)

        fun onDone(id: Int)

        fun onError(id: Int)
    }

    private val main = Handler(Looper.getMainLooper())
    private var closed = false

    // Sans moteur installé, la réponse peut arriver avant la fin du constructeur : elle est différée.
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        post { ready(status == TextToSpeech.SUCCESS) }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = word(utteranceId)

            // Seule la première partie est le mot seul avant la phrase. Sa fin le signale aussi, pour un moteur qui
            // n'annoncerait pas les débuts.
            private fun word(utteranceId: String?) {
                if (utteranceId?.endsWith(FIRST_PART) != true) return
                val id = utteranceId.removeSuffix(FIRST_PART).toIntOrNull() ?: return
                post { listener.onWord(id) }
            }

            // Seule la dernière partie porte l'identifiant nu : la prononciation est finie avec elle.
            override fun onDone(utteranceId: String?) {
                val whole = utteranceId?.toIntOrNull()
                if (whole != null) post { listener.onDone(whole) } else word(utteranceId)
            }

            @Deprecated("Ancienne forme, encore appelée par certains moteurs.")
            override fun onError(utteranceId: String?) = failed(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) = failed(utteranceId)
        })
    }

    private fun failed(utteranceId: String?) {
        val id = utteranceId?.substringBefore(PART)?.toIntOrNull() ?: return
        post { listener.onError(id) }
    }

    private fun post(action: () -> Unit) {
        main.post { if (!closed) action() }
    }

    private fun ready(success: Boolean) {
        if (success) runCatching { tts.setAudioAttributes(ATTRIBUTES) }
        listener.onInit(success)
    }

    // Un moteur tiers défaillant ne doit pas fermer l'application : sa réponse vaut alors « aucune voix ».
    override fun voices(): List<VoiceInfo> = runCatching { tts.voices.orEmpty().map(::info) }.getOrDefault(emptyList())

    // `tts.voice` cherche le nom choisi chez le moteur lié à cet instant : `null` si c'en est un autre.
    override fun current(): VoiceInfo? = runCatching { tts.voice?.let(::info) }.getOrNull()

    private fun info(voice: Voice) = VoiceInfo(
        name = voice.name,
        language = voice.locale.language,
        quality = voice.quality,
        latency = voice.latency,
        requiresNetwork = voice.isNetworkConnectionRequired,
        installed = TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty(),
    )

    override fun select(voice: VoiceInfo): Boolean = runCatching {
        val found = tts.voices.orEmpty().firstOrNull { it.name == voice.name }
        found != null && tts.setVoice(found) == TextToSpeech.SUCCESS
    }.getOrDefault(false)

    override fun speak(texts: List<String>, id: Int): Boolean = runCatching {
        texts.withIndex().all { (part, text) ->
            val last = part == texts.lastIndex
            val queue = if (part == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(text, queue, null, if (last) "$id" else "$id$PART$part") == TextToSpeech.SUCCESS &&
                (last || tts.playSilentUtterance(SILENCE_MS, TextToSpeech.QUEUE_ADD, "$id$PART$part-s") == TextToSpeech.SUCCESS)
        }
    }.getOrDefault(false)

    override fun stop() {
        runCatching { tts.stop() }
    }

    override fun shutdown() {
        closed = true
        runCatching { tts.shutdown() }
    }

    companion object {
        /** La voix passe par le volume des médias. */
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        private const val PART = "."
        private const val FIRST_PART = "${PART}0"
        private const val SILENCE_MS = 400L
    }
}
