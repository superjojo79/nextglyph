package nextglyph.engine.training.game

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NarratorTest {

    private class FakeEngine(
        var voices: List<VoiceInfo> = listOf(voice("fr-1")),
        var refused: Set<String> = emptySet(),
        var accepts: Boolean = true,
    ) : SpeechEngine {
        val selected = ArrayList<String>()

        /** La voix du moteur lié à cet instant : `null` s'il ne connaît pas celle qu'on a prise. */
        var current: VoiceInfo? = null
        val spoken = ArrayList<Pair<List<String>, Int>>()
        var stops = 0
        var shutdowns = 0

        override fun voices() = voices

        override fun select(voice: VoiceInfo): Boolean {
            if (voice.name in refused) return false
            selected += voice.name
            current = voice
            return true
        }

        override fun current() = current

        override fun speak(texts: List<String>, id: Int): Boolean {
            if (accepts) spoken += texts to id
            return accepts
        }

        override fun stop() {
            stops++
        }

        override fun shutdown() {
            shutdowns++
        }
    }

    private fun ready(engine: FakeEngine = FakeEngine()) = Narrator(engine, "fr").apply { onInit(true) }

    @Nested
    inner class HappyPath {
        @Test
        fun `le moteur pret prend la meilleure voix hors ligne et dit le mot`() {
            val engine = FakeEngine(listOf(voice("basse", quality = 100), voice("haute", quality = 400)))
            val narrator = Narrator(engine, "fr")

            assertThat(narrator.state).isEqualTo(NarratorState.STARTING)
            narrator.onInit(true)
            val id = narrator.say(listOf("chat"))

            assertThat(narrator.state).isEqualTo(NarratorState.READY)
            assertThat(engine.selected).containsExactly("haute")
            assertThat(engine.spoken).containsExactly(listOf("chat") to id!!)
            assertThat(narrator.speaking).isEqualTo(id)
            assertThat(narrator.onDone(id)).isTrue()
            assertThat(narrator.speaking).isNull()
        }

        @Test
        fun `a qualite egale la latence puis le nom departagent`() {
            val voices = listOf(voice("c", latency = 100), voice("b", latency = 100), voice("a", latency = 300))

            assertThat(VoiceChoice.candidates(voices, "fr").map { it.name }).containsExactly("b", "c", "a")
        }

        @Test
        fun `un code de langue a trois lettres vaut le code a deux lettres`() {
            val voices = listOf(voice("fra", language = "fra"), voice("nld", language = "nld"), voice("en", language = "en"))

            assertThat(VoiceChoice.candidates(voices, "fr").map { it.name }).containsExactly("fra")
            assertThat(VoiceChoice.candidates(voices, "nl").map { it.name }).containsExactly("nld")
            assertThat(VoiceChoice.candidates(voices, "eng").map { it.name }).containsExactly("en")
        }

        @Test
        fun `apres un changement de moteur une autre voix hors ligne est choisie avant de parler`() {
            val engine = FakeEngine()
            val narrator = ready(engine)
            engine.voices = listOf(voice("autre"))
            engine.current = null

            val id = narrator.say(listOf("chat"))

            assertThat(engine.selected).containsExactly("fr-1", "autre")
            assertThat(engine.spoken).containsExactly(listOf("chat") to id!!)
            assertThat(narrator.state).isEqualTo(NarratorState.READY)
        }

        @Test
        fun `une voix intacte n'est pas reprise a chaque mot`() {
            val engine = FakeEngine()
            val narrator = ready(engine)

            narrator.say(listOf("un"))
            narrator.say(listOf("deux"))

            assertThat(engine.selected).containsExactly("fr-1")
            assertThat(engine.spoken).hasSize(2)
        }

        @Test
        fun `le premier mot d'une prononciation est signale`() {
            val narrator = ready()
            val old = narrator.say(listOf("un"))!!
            val id = narrator.say(listOf("deux"))!!

            assertThat(narrator.onWord(old)).isFalse()
            assertThat(narrator.onWord(id)).isTrue()
            assertThat(narrator.speaking).isEqualTo(id)
            assertThat(narrator.stop()).isTrue()
            assertThat(narrator.onWord(id)).isFalse()
        }

        @Test
        fun `une nouvelle prononciation arrete la precedente`() {
            val engine = FakeEngine()
            val narrator = ready(engine)

            val first = narrator.say(listOf("un"))!!
            val second = narrator.say(listOf("deux"))!!

            assertThat(second).isGreaterThan(first)
            assertThat(engine.stops).isEqualTo(1)
            assertThat(narrator.onDone(first)).isFalse()
            assertThat(narrator.onDone(second)).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `ni voix reseau ni voix a telecharger`() {
            val engine = FakeEngine(listOf(voice("reseau", network = true), voice("absente", installed = false)))
            val narrator = ready(engine)

            assertThat(narrator.state).isEqualTo(NarratorState.NO_VOICE)
            assertThat(engine.selected).isEmpty()
            assertThat(narrator.say(listOf("chat"))).isNull()
            assertThat(engine.spoken).isEmpty()
        }

        @Test
        fun `jamais de voix reseau - sans autre voix hors ligne, rien n'est dit`() {
            // La voix choisie est devenue une voix réseau, a disparu ou n'est plus installée.
            val replaced = listOf(voice("fr-1", network = true), voice("fr-1", installed = false))
            for (now in replaced) {
                val engine = FakeEngine()
                val narrator = ready(engine)
                engine.voices = listOf(now)
                engine.current = now

                assertThat(narrator.say(listOf("chat"))).isNull()
                assertThat(narrator.state).isEqualTo(NarratorState.FAILED)
                assertThat(engine.spoken).isEmpty()
            }
        }

        @Test
        fun `une voix par defaut qui n'est pas la voix choisie ne parle pas`() {
            // Le moteur accepte le choix mais parlerait avec une autre voix, même hors ligne.
            val engine = FakeEngine()
            val narrator = ready(engine)
            engine.voices = emptyList()
            engine.current = voice("defaut")

            assertThat(narrator.say(listOf("chat"))).isNull()
            assertThat(narrator.state).isEqualTo(NarratorState.FAILED)
            assertThat(engine.spoken).isEmpty()
        }

        @Test
        fun `un moteur qui accepte la voix sans la prendre ne parle pas`() {
            val engine = FakeEngine()
            // Choix accepté, voix courante inchangée : réseau.
            val stubborn = object : SpeechEngine by engine {
                override fun select(voice: VoiceInfo) = true

                override fun current() = voice("fr-1", network = true)
            }
            val deaf = Narrator(stubborn, "fr").apply { onInit(true) }

            assertThat(deaf.say(listOf("chat"))).isNull()
            assertThat(deaf.state).isEqualTo(NarratorState.FAILED)
            assertThat(engine.spoken).isEmpty()
        }

        @Test
        fun `une voix d'une autre langue ne sert pas`() {
            assertThat(ready(FakeEngine(listOf(voice("en", language = "en")))).state).isEqualTo(NarratorState.NO_VOICE)
        }

        @Test
        fun `une voix refusee laisse la place a la suivante`() {
            val engine = FakeEngine(listOf(voice("a", quality = 500), voice("b")), refused = setOf("a"))

            assertThat(ready(engine).state).isEqualTo(NarratorState.READY)
            assertThat(engine.selected).containsExactly("b")
            assertThat(ready(FakeEngine(refused = setOf("fr-1"))).state).isEqualTo(NarratorState.NO_VOICE)
        }

        @Test
        fun `un moteur en erreur ou trop lent echoue`() {
            val failed = Narrator(FakeEngine(), "fr").apply { onInit(false) }
            val slow = Narrator(FakeEngine(), "fr").apply { onTimeout() }

            slow.onInit(true)

            assertThat(failed.state).isEqualTo(NarratorState.FAILED)
            assertThat(slow.state).isEqualTo(NarratorState.FAILED)
        }

        @Test
        fun `un refus de parler ou une erreur de prononciation coupe la voix`() {
            val refusing = ready(FakeEngine(accepts = false))
            val failing = ready()
            val id = failing.say(listOf("chat"))!!

            assertThat(refusing.say(listOf("chat"))).isNull()
            assertThat(refusing.state).isEqualTo(NarratorState.FAILED)
            assertThat(refusing.speaking).isNull()
            assertThat(failing.onError(id)).isTrue()
            assertThat(failing.state).isEqualTo(NarratorState.FAILED)
        }

        @Test
        fun `l'erreur d'une prononciation remplacee est ignoree`() {
            val narrator = ready()
            val old = narrator.say(listOf("un"))!!
            narrator.say(listOf("deux"))

            assertThat(narrator.onError(old)).isFalse()
            assertThat(narrator.state).isEqualTo(NarratorState.READY)
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `arreter sans rien dire ne touche pas au moteur`() {
            val engine = FakeEngine()
            val narrator = ready(engine)

            assertThat(narrator.stop()).isFalse()
            val id = narrator.say(listOf("chat"))!!
            assertThat(narrator.stop()).isTrue()

            assertThat(engine.stops).isEqualTo(1)
            assertThat(narrator.onDone(id)).isFalse()
        }

        @Test
        fun `le delai apres le demarrage ne change rien`() {
            val narrator = ready()

            narrator.onTimeout()

            assertThat(narrator.state).isEqualTo(NarratorState.READY)
        }

        @Test
        fun `la fermeture arrete la voix et libere le moteur une seule fois`() {
            val engine = FakeEngine()
            val narrator = ready(engine)
            narrator.say(listOf("chat"))

            narrator.close()
            narrator.close()
            narrator.onInit(true)

            assertThat(engine.stops).isEqualTo(1)
            assertThat(engine.shutdowns).isEqualTo(1)
            assertThat(narrator.state).isEqualTo(NarratorState.CLOSED)
            assertThat(narrator.say(listOf("chat"))).isNull()
        }

        @Test
        fun `un moteur ferme avant de demarrer est libere sans rien arreter`() {
            val engine = FakeEngine()

            Narrator(engine, "fr").close()

            assertThat(engine.stops).isZero()
            assertThat(engine.shutdowns).isEqualTo(1)
        }

        @Test
        fun `un code de langue illisible se compare tel quel`() {
            assertThat(VoiceChoice.candidates(listOf(voice("x", language = "??")), "??")).hasSize(1)
            assertThat(VoiceChoice.candidates(emptyList(), "fr")).isEmpty()
            assertThat(VoiceChoice.candidates(listOf(voice("x", language = "??")), "!!")).isEmpty()
            assertThat(VoiceChoice.candidates(listOf(voice("x", language = "")), "??")).isEmpty()
        }
    }

    private companion object {
        fun voice(
            name: String,
            language: String = "fr",
            quality: Int = 300,
            latency: Int = 200,
            network: Boolean = false,
            installed: Boolean = true,
        ) = VoiceInfo(name, language, quality, latency, network, installed)
    }
}
