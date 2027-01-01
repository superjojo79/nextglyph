package nextglyph.engine.training.screen

import nextglyph.engine.training.game.NarratorState
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class DictationRulesTest {

    @Nested
    inner class HappyPath {
        @Test
        fun `l'ecran lit le message et les boutons de la voix`() {
            val ready = DictationRules.voiceView(NarratorState.READY, warning = true)
            val missing = DictationRules.voiceView(NarratorState.NO_VOICE, warning = false)

            assertThat(ready.message).isEqualTo(VoiceMessage.WARNING)
            assertThat(ready.canListen).isTrue()
            assertThat(ready.broken).isFalse()
            assertThat(ready.stopsWaiting).isTrue()
            assertThat(missing.broken).isTrue()
            assertThat(missing.canListen).isFalse()
            assertThat(DictationRules.voiceView(NarratorState.READY, warning = false).stopsWaiting).isFalse()
        }

        @Test
        fun `une voix prete permet de reecouter sans message`() {
            assertThat(DictationRules.voiceView(NarratorState.READY, warning = false))
                .isEqualTo(VoiceView(message = null, broken = false, canListen = true, stopsWaiting = false))
        }

        @Test
        fun `un mot nouveau est dit de lui-meme`() {
            assertThat(DictationRules.speaksNewWord(false, false, false, false, false)).isTrue()
        }

        @Test
        fun `le chronometre attend une voix qui va redire le mot`() {
            assertThat(DictationRules.awaitsVoice(talkBack = false, voice = NarratorState.READY)).isTrue()
            assertThat(DictationRules.awaitsVoice(talkBack = false, voice = NarratorState.STARTING)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `une voix absente ou en panne propose les reglages et libere le chronometre`() {
            assertThat(DictationRules.voiceView(NarratorState.NO_VOICE, warning = false))
                .isEqualTo(VoiceView(VoiceMessage.NO_VOICE, broken = true, canListen = false, stopsWaiting = true))
            assertThat(DictationRules.voiceView(NarratorState.FAILED, warning = true))
                .isEqualTo(VoiceView(VoiceMessage.FAILED, broken = true, canListen = false, stopsWaiting = true))
        }

        @Test
        fun `le chronometre n'attend ni sous TalkBack ni une voix hors service`() {
            assertThat(DictationRules.awaitsVoice(talkBack = true, voice = NarratorState.READY)).isFalse()
            assertThat(DictationRules.awaitsVoice(talkBack = false, voice = NarratorState.FAILED)).isFalse()
            assertThat(DictationRules.awaitsVoice(talkBack = false, voice = null)).isFalse()
        }

        @Test
        fun `rien n'est dit sous TalkBack, a la fin, en pause, deja entendu ou deja en cours`() {
            assertThat(DictationRules.speaksNewWord(true, false, false, false, false)).isFalse()
            assertThat(DictationRules.speaksNewWord(false, true, false, false, false)).isFalse()
            assertThat(DictationRules.speaksNewWord(false, false, true, false, false)).isFalse()
            assertThat(DictationRules.speaksNewWord(false, false, false, true, false)).isFalse()
            assertThat(DictationRules.speaksNewWord(false, false, false, false, true)).isFalse()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `au demarrage le message ne libere pas le chronometre`() {
            assertThat(DictationRules.voiceView(NarratorState.STARTING, warning = true))
                .isEqualTo(VoiceView(VoiceMessage.STARTING, broken = false, canListen = false, stopsWaiting = false))
        }

        @Test
        fun `un avertissement sur une voix prete ou fermee est montre`() {
            assertThat(DictationRules.voiceView(NarratorState.READY, warning = true))
                .isEqualTo(VoiceView(VoiceMessage.WARNING, broken = false, canListen = true, stopsWaiting = true))
            assertThat(DictationRules.voiceView(NarratorState.CLOSED, warning = false).message).isNull()
        }
    }
}
