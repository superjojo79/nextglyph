package nextglyph.engine.training.screen

import nextglyph.engine.training.game.NarratorState

/** Message sur la voix : un état de la voix, ou l'avertissement en cours (volume, son pris). */
enum class VoiceMessage { STARTING, NO_VOICE, FAILED, WARNING }

/**
 * Ce que l'écran montre de la voix : [message] (`null` : rien), réglages et nouvel essai ([broken]), « Réécouter »
 * ([canListen]), et chronomètre qui n'attend plus la voix ([stopsWaiting]).
 */
data class VoiceView(val message: VoiceMessage?, val broken: Boolean, val canListen: Boolean, val stopsWaiting: Boolean)

/** Décisions de l'écran « Mots dictés » (spec §5.20). */
object DictationRules {

    fun voiceView(state: NarratorState, warning: Boolean): VoiceView {
        val message = when (state) {
            NarratorState.STARTING -> VoiceMessage.STARTING
            NarratorState.NO_VOICE -> VoiceMessage.NO_VOICE
            NarratorState.FAILED -> VoiceMessage.FAILED
            NarratorState.READY, NarratorState.CLOSED -> VoiceMessage.WARNING.takeIf { warning }
        }
        return VoiceView(
            message = message,
            broken = state == NarratorState.NO_VOICE || state == NarratorState.FAILED,
            canListen = state == NarratorState.READY,
            stopsWaiting = message != null && state != NarratorState.STARTING,
        )
    }

    /** Au retour sur l'écran, le chronomètre attend la voix si elle va redire le mot ([voice] `null` : arrêtée). */
    fun awaitsVoice(talkBack: Boolean, voice: NarratorState?): Boolean =
        !talkBack && (voice == NarratorState.STARTING || voice == NarratorState.READY)

    /** Un mot pas encore entendu est dit de lui-même, sauf sous TalkBack : les deux voix se couvriraient. */
    fun speaksNewWord(talkBack: Boolean, over: Boolean, paused: Boolean, heard: Boolean, speaking: Boolean): Boolean =
        !talkBack && !over && !paused && !heard && !speaking
}
