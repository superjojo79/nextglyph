package nextglyph.engine.pack

import nextglyph.engine.lexicon.LexiconFixtures
import nextglyph.engine.lexicon.LexiconFormat
import nextglyph.engine.lm.tinyModel
import nextglyph.engine.ngram.NgramFixtures
import nextglyph.engine.ngram.NgramFormat
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyPair

class PackSpecTest {

    @TempDir
    lateinit var dir: File

    private val key: KeyPair = PackFixtures.keyPair()
    private val spanish = PackSpec.forLanguage("es")

    private fun spanishFiles(): Map<String, ByteArray> = mapOf(
        "es.nglx" to LexiconFixtures.builder(LexiconFixtures.SAMPLE, "es").toByteArray(),
        "es.ngrm" to NgramFixtures.bytes(),
        PackFormat.NOTICE to "attributions".toByteArray(),
    )

    private fun spanishPack(version: Long, files: Map<String, ByteArray> = spanishFiles()): ByteArray {
        val manifest = PackManifest(
            version, LexiconFormat.VERSION, NgramFormat.VERSION,
            files.map { (name, bytes) -> PackEntry(name, bytes.size.toLong(), PackFixtures.sha256(bytes)) },
        ).serialize(spanish)
        val signature = PackSignature.sign(manifest, key.private)
        return PackFixtures.zip(listOf(PackFormat.MANIFEST to manifest, PackFormat.SIGNATURE to signature) + files.toList())
    }

    private val spanishModel = PackSpec.forNeuralModel("es")

    private fun modelPack(model: ByteArray): ByteArray {
        val files = mapOf("es.nglm" to model, PackFormat.NOTICE to "attributions".toByteArray())
        val manifest = PackManifest(
            1, LexiconFormat.VERSION, NgramFormat.VERSION,
            files.map { (name, bytes) -> PackEntry(name, bytes.size.toLong(), PackFixtures.sha256(bytes)) },
        ).serialize(spanishModel)
        val signature = PackSignature.sign(manifest, key.private)
        return PackFixtures.zip(listOf(PackFormat.MANIFEST to manifest, PackFormat.SIGNATURE to signature) + files.toList())
    }

    @Nested
    inner class HappyPath {
        @Test
        fun `le modèle neuronal espagnol a son propre paquet, installé après chargement à l'essai`() {
            assertThat(spanishModel.id).isEqualTo("es-lm")
            assertThat(spanishModel.packedFiles).containsExactly("es.nglm", PackFormat.NOTICE)
            assertThat(PackSpec.OPTIONAL_IDS).containsExactly("es", "nl", "es-lm")
            assertThat(PackSpec.optional("es-lm")).isEqualTo(spanishModel)
            assertThat(PackSpec.optional("es")).isEqualTo(spanish)

            val installed = PackStore(dir, listOf(key.public), spec = spanishModel).install(ByteArrayInputStream(modelPack(tinyModel())))

            assertThat(installed.file("es.nglm")).isFile()
        }

        @Test
        fun `spécification du paquet de base - lexiques et modèles du français et de l'anglais`() {
            assertThat(PackSpec.BASE.id).isEqualTo("base")
            assertThat(PackSpec.BASE.dataFiles).containsExactly(
                "fr-lexique.nglx", "fr-dicollecte.nglx", "en.nglx", "fr.ngrm", "en.ngrm",
            )
            assertThat(PackSpec.BASE.packedFiles).isEqualTo(PackFormat.PACKED_FILES)
        }

        @Test
        fun `spécification d'un paquet de langue - un lexique, un modèle et la notice`() {
            assertThat(spanish.id).isEqualTo("es")
            assertThat(spanish.dataFiles).containsExactly("es.nglx", "es.ngrm")
            assertThat(spanish.packedFiles).containsExactly("es.nglx", "es.ngrm", PackFormat.NOTICE)
            assertThat(PackSpec.LANGUAGES.map { it.id }).containsExactly("es", "nl")
            assertThat(PackSpec.forLanguage("nl")).isEqualTo(PackSpec.LANGUAGES[1]).hasSameHashCodeAs(PackSpec.LANGUAGES[1])
            assertThat(PackSpec.BASE).isNotEqualTo(spanish).isNotEqualTo("base").hasToString("PackSpec(base)")
        }

        @Test
        fun `noms publiés - paquet de base ou d'une langue`() {
            assertThat(PackFormat.packFileName(null)).isEqualTo("nextglyph-dictionnaires.ngpk").isEqualTo(PackFormat.BASE_PACK_NAME)
            assertThat(PackFormat.packFileName("nl")).isEqualTo("nextglyph-nl.ngpk")
            assertThat(PackFormat.manifestFileName(null)).isEqualTo("manifest.txt")
            assertThat(PackFormat.manifestFileName("nl")).isEqualTo("nl-manifest.txt")
            assertThat(PackFormat.signatureFileName(null)).isEqualTo("manifest.sig")
            assertThat(PackFormat.signatureFileName("nl")).isEqualTo("nl-manifest.sig")
        }

        @Test
        fun `un paquet de langue s'installe dans son propre magasin et se retrouve`() {
            val store = PackStore(File(dir, "packs-es"), listOf(key.public), spec = spanish)

            val installed = store.install(ByteArrayInputStream(spanishPack(202612051200)))

            assertThat(installed.version).isEqualTo(202612051200)
            assertThat(installed.file("es.nglx")).isFile()
            assertThat(store.current()).isEqualTo(installed)
        }

        @Test
        fun `le manifeste d'un paquet de langue se lit avec sa spécification et se réécrit à l'identique`() {
            val bytes = PackManifest(
                202612051200, LexiconFormat.VERSION, NgramFormat.VERSION,
                spanishFiles().map { (name, content) -> PackEntry(name, content.size.toLong(), PackFixtures.sha256(content)) },
            ).serialize(spanish)

            val parsed = PackManifest.parse(bytes, spanish)

            assertThat(parsed.files.map { it.name }).containsExactly("es.nglx", "es.ngrm", PackFormat.NOTICE)
            assertThat(parsed.serialize(spanish)).isEqualTo(bytes)
        }

        @Test
        fun `l'écriture d'un paquet de langue suit sa spécification`() {
            val files = spanishFiles().mapValues { (name, bytes) -> File(dir, name).also { it.writeBytes(bytes) } }
            val out = ByteArrayOutputStream()

            PackWriter.write(out, "m".toByteArray(), "s".toByteArray(), files, spanish)

            val names = ArrayList<String>()
            java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) names += (zip.nextEntry ?: break).name
            }
            assertThat(names).containsExactly(PackFormat.MANIFEST, PackFormat.SIGNATURE, "es.nglx", "es.ngrm", PackFormat.NOTICE)
        }
    }

    @Nested
    inner class ErrorCases {
        @Test
        fun `un modèle neuronal illisible ou d'une langue embarquée est refusé`() {
            assertThatThrownBy { PackStore(dir, listOf(key.public), spec = spanishModel).install(ByteArrayInputStream(modelPack(byteArrayOf(1, 2, 3)))) }
                .hasMessageContaining("ne se charge pas")
            assertThatThrownBy {
                PackStore(dir, listOf(key.public), spec = spanishModel)
                    .install(ByteArrayInputStream(modelPack(ByteArray(PackFormat.MAX_NEURAL_BYTES.toInt() + 1))))
            }.hasMessageContaining("dépasse")
            assertThatThrownBy { PackSpec.forNeuralModel("en") }.isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { PackSpec.optional("en-lm") }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `un paquet de langue est refusé par le magasin du paquet de base`() {
            val store = PackStore(File(dir, "packs"), listOf(key.public))

            assertThatThrownBy { store.install(ByteArrayInputStream(spanishPack(202612051200))) }
                .isInstanceOf(PackException::class.java)
        }

        @Test
        fun `le paquet de base est refusé par le magasin d'une langue`() {
            val store = PackStore(File(dir, "packs-es"), listOf(key.public), spec = spanish)

            assertThatThrownBy { store.install(ByteArrayInputStream(PackFixtures.pack(202612051200, key))) }
                .isInstanceOf(PackException::class.java)
        }

        @Test
        fun `un paquet d'une autre langue est refusé`() {
            val dutch = PackSpec.forLanguage("nl")
            val store = PackStore(File(dir, "packs-nl"), listOf(key.public), spec = dutch)

            assertThatThrownBy { store.install(ByteArrayInputStream(spanishPack(202612051200))) }
                .isInstanceOf(PackException::class.java)
        }

        @Test
        fun `langue sans paquet de langue - refusée`() {
            assertThatThrownBy { PackSpec.forLanguage("fr") }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("« fr »")
            assertThatThrownBy { PackSpec.forLanguage("") }.isInstanceOf(IllegalArgumentException::class.java)
        }

        @Test
        fun `écriture d'un paquet de langue avec un fichier manquant - refusée`() {
            val files = mapOf("es.nglx" to File(dir, "es.nglx"))

            assertThatThrownBy { PackWriter.write(ByteArrayOutputStream(), ByteArray(0), ByteArray(0), files, spanish) }
                .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("es.ngrm")
        }
    }

    @Nested
    inner class BoundaryValues {
        @Test
        fun `les deux magasins d'un même dossier racine restent indépendants`() {
            val root = File(dir, "packs")
            val base = PackStore(root, listOf(key.public))
            val es = PackStore(File(root, "es"), listOf(key.public), spec = spanish)

            base.install(ByteArrayInputStream(PackFixtures.pack(202612051200, key)))
            es.install(ByteArrayInputStream(spanishPack(202612051200)))
            base.reset()

            assertThat(base.current()).isNull()
            assertThat(es.current()?.version).isEqualTo(202612051200)
        }

        @Test
        fun `mise à jour d'un paquet de langue - plus récent accepté, identique refusé`() {
            val store = PackStore(File(dir, "packs-es"), listOf(key.public), spec = spanish)
            store.install(ByteArrayInputStream(spanishPack(202612051200)))

            assertThatThrownBy { store.install(ByteArrayInputStream(spanishPack(202612051200))) }
                .isInstanceOf(PackException::class.java)
            assertThat(store.install(ByteArrayInputStream(spanishPack(202612051201))).version).isEqualTo(202612051201)
        }

        @Test
        fun `vérification d'un manifeste distant - nouveauté signalée selon la spécification du magasin`() {
            val store = PackStore(File(dir, "packs-es"), listOf(key.public), spec = spanish)
            val manifest = PackManifest(
                202612051200, LexiconFormat.VERSION, NgramFormat.VERSION,
                spanishFiles().map { (name, content) -> PackEntry(name, content.size.toLong(), PackFixtures.sha256(content)) },
            ).serialize(spanish)

            val update = store.checkUpdate(manifest, PackSignature.sign(manifest, key.private))

            assertThat(update?.version).isEqualTo(202612051200)
        }
    }
}
