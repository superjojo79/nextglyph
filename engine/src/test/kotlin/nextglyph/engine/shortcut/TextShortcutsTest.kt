package nextglyph.engine.shortcut

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

class TextShortcutsTest {

    private fun shortcuts(vararg pairs: Pair<String, String>) = TextShortcuts().also { s -> pairs.forEach { s.put(it.first, it.second) } }

    private fun TextShortcuts.importText(text: String) = import(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))

    @Nested
    inner class HappyPath {
        @Test
        fun `ajoute puis retrouve un raccourci en fin de texte`() {
            val s = shortcuts("@@" to "jean@exemple.fr")
            assertThat(s.match("Mon mail : @@")).isEqualTo(TextShortcuts.Match("@@", "jean@exemple.fr"))
        }

        @Test
        fun `la recherche ignore la casse et rend l'abréviation telle qu'écrite`() {
            val s = shortcuts("adr" to "1 rue de la Paix")
            assertThat(s.match("Adr")).isEqualTo(TextShortcuts.Match("Adr", "1 rue de la Paix"))
        }

        @Test
        fun `remplacer une abréviation garde un seul raccourci`() {
            val s = shortcuts("tel" to "01", "TEL" to "02")
            assertThat(s.size).isEqualTo(1)
            assertThat(s.match("tel")?.expansion).isEqualTo("02")
        }

        @Test
        fun `retire un raccourci sans tenir compte de la casse`() {
            val s = shortcuts("adr" to "x")
            assertThat(s.remove("ADR")).isTrue()
            assertThat(s.isEmpty).isTrue()
        }

        @Test
        fun `la liste est triée par abréviation`() {
            val s = shortcuts("b" to "2", "a" to "1")
            assertThat(s.all().map { it.abbreviation }).containsExactly("a", "b")
        }

        @Test
        fun `l'export puis l'import redonnent les mêmes raccourcis avec retours à la ligne`() {
            val source = shortcuts("adr" to "1 rue de la Paix\n75002 Paris", "bs" to "a\\b\tc")
            val out = ByteArrayOutputStream()
            source.export(out)
            val copy = TextShortcuts()
            val report = copy.import(ByteArrayInputStream(out.toByteArray()))
            assertThat(report.imported).isEqualTo(2)
            assertThat(report.isClean).isTrue()
            assertThat(copy.all()).isEqualTo(source.all())
        }

        @Test
        fun `la révision change à chaque modification`() {
            val s = TextShortcuts()
            s.put("a", "b")
            s.remove("a")
            assertThat(s.revision).isEqualTo(2L)
        }

        @Test
        fun `effacer vide la liste`() {
            val s = shortcuts("a" to "b")
            s.clear()
            assertThat(s.isEmpty).isTrue()
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `refuse une abréviation vide ou avec une espace`() {
            val s = TextShortcuts()
            assertThat(s.put("", "x")).isFalse()
            assertThat(s.put("a b", "x")).isFalse()
            assertThat(s.put("   ", "x")).isFalse()
        }

        @Test
        fun `refuse un texte vide ou blanc`() {
            val s = TextShortcuts()
            assertThat(s.put("a", "")).isFalse()
            assertThat(s.put("a", "  \n ")).isFalse()
        }

        @Test
        fun `refuse un caractère de contrôle dans le texte`() {
            assertThat(TextShortcuts().put("a", "x\u0007y")).isFalse()
        }

        @Test
        fun `ne reconnaît rien sans texte ni raccourci`() {
            assertThat(shortcuts("a" to "b").match(null)).isNull()
            assertThat(shortcuts("a" to "b").match("")).isNull()
            assertThat(TextShortcuts().match("a")).isNull()
        }

        @Test
        fun `ne reconnaît pas l'abréviation au milieu d'un mot`() {
            assertThat(shortcuts("adr" to "x").match("madr")).isNull()
        }

        @Test
        fun `ne reconnaît rien après une espace`() {
            assertThat(shortcuts("adr" to "x").match("adr ")).isNull()
        }

        @Test
        fun `retirer un raccourci absent est sans effet`() {
            val s = TextShortcuts()
            assertThat(s.remove("a")).isFalse()
            assertThat(s.revision).isEqualTo(0L)
        }

        @Test
        fun `l'import ignore les lignes invalides et les compte`() {
            val s = TextShortcuts()
            val report = s.importText("# Nextglyph raccourcis texte v1\nok\tbonjour\nsans-tabulation\n\tx\nespace ici\tx\n")
            assertThat(report.imported).isEqualTo(1)
            assertThat(report.skipped).isEqualTo(3)
            assertThat(report.isClean).isFalse()
        }

        @Test
        fun `l'import refuse une version inconnue`() {
            val s = TextShortcuts()
            val report = s.importText("# Nextglyph raccourcis texte v2\na\tb\n")
            assertThat(report.unsupportedVersion).isTrue()
            assertThat(s.isEmpty).isTrue()
        }

        @Test
        fun `l'import signale un flux illisible`() {
            val failing = object : InputStream() {
                override fun read(): Int = throw IOException("illisible")
            }
            assertThat(TextShortcuts().import(failing).unreadable).isTrue()
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `accepte une abréviation de douze caractères et refuse treize`() {
            val s = TextShortcuts()
            assertThat(s.put("a".repeat(TextShortcuts.MAX_ABBREVIATION), "x")).isTrue()
            assertThat(s.put("a".repeat(TextShortcuts.MAX_ABBREVIATION + 1), "x")).isFalse()
        }

        @Test
        fun `ne cherche pas un mot plus long que la limite`() {
            val s = shortcuts("a" to "x")
            assertThat(s.match("a".repeat(TextShortcuts.MAX_ABBREVIATION + 1))).isNull()
            assertThat(shortcuts("b".repeat(TextShortcuts.MAX_ABBREVIATION) to "x").match("b".repeat(TextShortcuts.MAX_ABBREVIATION))).isNotNull()
        }

        @Test
        fun `accepte un texte de 500 caractères et refuse 501`() {
            val s = TextShortcuts()
            assertThat(s.put("a", "x".repeat(TextShortcuts.MAX_EXPANSION))).isTrue()
            assertThat(s.put("b", "x".repeat(TextShortcuts.MAX_EXPANSION + 1))).isFalse()
        }

        @Test
        fun `accepte cent raccourcis et refuse le suivant mais permet de remplacer`() {
            val s = TextShortcuts()
            repeat(TextShortcuts.MAX_ENTRIES) { assertThat(s.put("k$it", "v")).isTrue() }
            assertThat(s.put("trop", "v")).isFalse()
            assertThat(s.put("k0", "autre")).isTrue()
            assertThat(s.size).isEqualTo(TextShortcuts.MAX_ENTRIES)
        }

        @Test
        fun `reconnaît un raccourci en tout début de texte`() {
            assertThat(shortcuts("@@" to "m").match("@@")?.expansion).isEqualTo("m")
        }

        @Test
        fun `un fichier importé trop gros est lu en partie`() {
            val big = "a\tb\n".repeat(TextShortcuts.MAX_IMPORT_BYTES)
            val s = TextShortcuts()
            val report = s.importText(big)
            assertThat(report.imported).isGreaterThan(0)
            assertThat(s.size).isEqualTo(1)
        }

        @Test
        fun `un en-tête de version 1 avec BOM et fins de ligne Windows est accepté`() {
            val s = TextShortcuts()
            val report = s.importText("﻿# Nextglyph raccourcis texte v1\r\nadr\t1 rue\\n75000\r\n")
            assertThat(report.isClean).isTrue()
            assertThat(s.match("adr")?.expansion).isEqualTo("1 rue\n75000")
        }
    }
}
