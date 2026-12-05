package nextglyph.ime

import android.content.Context
import android.graphics.Point
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import nextglyph.ime.AppServices
import nextglyph.ime.debug.ShowcaseActivity
import nextglyph.ime.settings.HeatmapActivity
import nextglyph.ime.settings.SettingsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestName
import org.junit.Test
import org.junit.experimental.runners.Enclosed
import org.junit.runner.RunWith
import java.io.FileInputStream
import java.util.regex.Pattern

/**
 * Production des visuels bruts des stores : captures d'écran et séquence filmée, dans la langue du système
 * (français AZERTY ou anglais QWERTY : l'émulateur est lancé dans la bonne locale, voir `scripts/store-media.sh`).
 *
 * Le test ouvre `ShowcaseActivity` (fausse messagerie, variante debug), active le clavier NextGlyph (`ime set`) et
 * tape touche par touche : chaque touche et chaque case de la barre est un nœud d'accessibilité virtuel décrit par
 * `KeyDescriptions` (lettre, « Espace », « Effacer », « Majuscule »…), donc trouvable par `By.desc` quelle que soit
 * la géométrie adaptative. Les lettres se cherchent sans tenir compte de la casse (la majuscule automatique en
 * début de phrase les décrit en capitales).
 *
 * **Ne s'exécute que si l'argument d'instrumentation `storeMedia` vaut `true`** (`-e storeMedia true`) : sinon tous
 * les tests sont ignorés (`Assume`) pour ne pas gêner les autres lancements (`connectedDebugAndroidTest`).
 *
 * Les captures sont prises par `screencap` (shell, via `UiAutomation`) dans [OUTPUT_DIR] (`/data/local/tmp`) :
 * le stockage externe de l'APK de test n'est pas monté sur l'émulateur, et le shell écrit et relit ce dossier
 * sans permission (`adb pull`). Fichiers nommés `NN-description.png`.
 *
 * JUnit 4 (AndroidJUnitRunner) n'a pas de `@Nested` : la convention HappyPath / ErrorCases / BoundaryValues est
 * tenue par des classes imbriquées et le lanceur `Enclosed`. L'ordre des méthodes n'étant pas garanti, les captures
 * dépendantes de l'état du champ sont enchaînées dans un seul test séquentiel. Noms de tests sans espaces (DEX < API 30).
 *
 * Lancement : `bash scripts/store-media.sh <dossier>` (émulateur ou appareil), ou seule la vidéo :
 * `-e storeMedia true -e storeVideo true` (le lanceur Enclosed ignore les filtres par méthode).
 */
@RunWith(Enclosed::class)
class StoreMediaTest {

    class HappyPath : StoreMediaFixture() {

        @Test
        fun captures_dans_l_ordre() {
            // 01 : lettres probables pendant la frappe d'un mot.
            typeText(texts.partialWord)
            capture("01-lettres-probables.png")

            // 02 : mot suivant, juste après un mot validé par espace.
            clearField()
            typeText(texts.greeting)
            tapSpace()
            capture("02-mot-suivant.png")

            // 03 : correction annoncée par la barre d'espace (faute de frappe, sans espace).
            clearField()
            typeText(texts.typo)
            capture("03-correction.png")

            // 04 : panneau des émojis (appui long sur ↵).
            clearField()
            val emoji = runCatching {
                openEmojiPanel()
                capture("04-emojis.png")
                tap(Pattern.quote(string(R.string.a11y_letters)), "la touche « ${string(R.string.a11y_letters)} » du panneau émojis")
                waitForKeyboard()
            }

            // 05 et 06 : écrans de l'application, par-dessus le décor.
            captureActivity(SettingsActivity::class.java, "05-reglages.png")
            captureActivity(HeatmapActivity::class.java, "06-carte-de-frappe.png")
            // Panneau émojis : capture facultative (l'appui long glissé n'est pas fiable sur l'émulateur).
            emoji.exceptionOrNull()?.let { Log.w(TAG, "Capture des émojis ignorée : ${it.message}") }
        }

        @Test
        fun video_scenario() {
            // Laisse le temps à l'enregistrement d'écran (lancé par le script juste avant ce test) de démarrer.
            Thread.sleep(2_000)
            // Chaque chapitre est horodaté (epoch ms de l'appareil) dans chapters.tsv : le montage en tire les légendes.
            // Un chapitre qui échoue est sauté (et journalisé), sans faire échouer le reste de la vidéo.
            chapter("adaptatif") {
                val words = texts.sentence.split(' ')
                for ((index, word) in words.withIndex()) {
                    if (index == texts.acceptedWordIndex) typeWordAcceptingSuggestion(word) else typeText(word, VIDEO_KEY_PAUSE_MS)
                    if (index < words.lastIndex && !fieldText().endsWith(" ")) tapSpace(VIDEO_KEY_PAUSE_MS)
                }
                Thread.sleep(1_500)
                capture("07-video-fin.png")
                assertTrue("La phrase doit être dans le champ : « ${fieldText()} ».", fieldText().isNotBlank())
            }
            chapter("raccourci") {
                resetField()
                onMain { AppServices.get(context).shortcuts.put(texts.shortcutAbbreviation, texts.shortcutText) }
                Thread.sleep(600)
                typeText(texts.shortcutAbbreviation, VIDEO_KEY_PAUSE_MS)
                Thread.sleep(1_200)
                val chip = device.wait(Until.findObject(By.descContains("Lil")), 3_000)
                if (chip != null) chip.click() else tapAt(0.5f, BAR_Y)
                device.waitForIdle()
                Thread.sleep(1_800)
                assertTrue(fieldText(), fieldText().contains(texts.shortcutText))
            }
            chapter("tiroir") {
                resetField()
                openDrawer()
                Thread.sleep(2_200)
                tap(Pattern.quote(string(R.string.a11y_drawer_emoji)), "la case Émojis du tiroir", 1_000)
                Thread.sleep(1_200)
                // Les cases d'émojis n'ont pas de nœud d'accessibilité : appuis par position (deux premières rangées).
                for ((x, y) in listOf(0.30f to 0.40f, 0.55f to 0.64f, 0.80f to 0.40f, 0.42f to 0.64f)) tapAt(x, y, 900L)
                Thread.sleep(800)
                // L'onglet « ABC » du panneau émojis n'est pas un nœud d'accessibilité : appui par position.
                tapAt(0.035f, BAR_Y, 900L)
                waitForKeyboard()
            }
            chapter("presse-papiers") {
                resetField()
                onMain {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("nextglyph", texts.clipText))
                }
                Thread.sleep(1_500)
                val prefix = string(R.string.a11y_clip_chip).substringBefore("%").trim()
                val chip = device.wait(Until.findObject(By.descStartsWith(prefix)), 3_000)
                Thread.sleep(1_200)
                if (chip != null) chip.click() else tapAt(CLIP_X, BAR_Y)
                device.waitForIdle()
                Thread.sleep(1_800)
                assertTrue(fieldText(), fieldText().contains(texts.clipText.take(6)))
            }
            chapter("fonctions") {
                openDrawer()
                tap(Pattern.quote(string(R.string.a11y_navigation)), "la case Navigation du tiroir", 1_200)
                Thread.sleep(2_000)
                backToLetters(force = true)
                openDrawer()
                tap(Pattern.quote(string(R.string.a11y_drawer_pc)), "la case Touches PC du tiroir", 1_200)
                Thread.sleep(2_200)
                backToLetters(force = true)
            }
            chapter("extreme-classique") {
                resetField()
                setExtreme("classic")
                typeText(texts.extremeWordClassic, EXTREME_KEY_PAUSE_MS)
                Thread.sleep(1_500)
                tapSpace(VIDEO_KEY_PAUSE_MS)
            }
            chapter("extreme-alphabetique") {
                resetField()
                setExtreme("alphabetic")
                typeText(texts.extremeWordAlphabetic, EXTREME_KEY_PAUSE_MS)
                Thread.sleep(1_500)
                tapSpace(VIDEO_KEY_PAUSE_MS)
                Thread.sleep(1_000)
            }
            writeChapters()
            assertTrue("Au moins un chapitre doit réussir.", chapters.isNotEmpty())
        }
    }

    class ErrorCases : StoreMediaFixture() {

        @Test
        fun une_touche_inconnue_echoue_avec_un_message_clair() {
            try {
                tap(Pattern.quote("touche-inexistante"), "la touche de test", timeoutMs = 1_500)
                fail("Une touche absente doit faire échouer le tap.")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("Touche introuvable"))
                assertTrue(e.message.orEmpty(), e.message.orEmpty().contains("la touche de test"))
            }
            assertEquals("", fieldText())
        }

        @Test
        fun la_capture_dans_un_dossier_impossible_echoue() {
            val blocked = "$OUTPUT_DIR/fichier-ordinaire"
            shell("touch $blocked")
            try {
                val error = runCatching { screenshot("$blocked/inaccessible.png") }.exceptionOrNull()
                assertTrue("Une capture sous un fichier ordinaire doit échouer.", error != null)
            } finally {
                shell("rm -f $blocked")
            }
        }
    }

    class BoundaryValues : StoreMediaFixture() {

        @Test
        fun capture_du_clavier_au_repos_avec_le_champ_vide() {
            assertEquals("", fieldText())
            capture("00-repos.png")
            assertTrue(sizeOf("$OUTPUT_DIR/00-repos.png") > 0)
        }

        @Test
        fun effacer_un_champ_deja_vide_ne_boucle_pas() {
            clearField()
            assertEquals("", fieldText())
        }
    }

    /** Activation du clavier, décor, frappe touche par touche et captures. Ignoré sans `-e storeMedia true`. */
    abstract class StoreMediaFixture {
        private val instrumentation = InstrumentationRegistry.getInstrumentation()
        protected val context: Context = instrumentation.targetContext
        protected val device: UiDevice = UiDevice.getInstance(instrumentation)
        private var scenario: ActivityScenario<ShowcaseActivity>? = null
        private var previousIme: String? = null

        @get:Rule
        val testName = TestName()

        internal val texts: StoreTexts = when (context.resources.configuration.locales.get(0)?.language) {
            "fr" -> StoreTexts("Bonj", "Bonjour", "bonjoir", "Salut Camille", 1,
                "adr", "12 rue des Lilas, 69003 Lyon", "Rendez-vous a 19 h devant le cinema", "demain", "merci")
            else -> StoreTexts("Hel", "Hello", "helli", "Hi Camille", 1,
                "adr", "12 Lilac Street, Springfield", "Meet at 7 pm in front of the cinema", "today", "thanks")
        }

        @Before
        fun open() {
            assumeTrue(
                "Visuels des stores : lancer avec -e storeMedia true.",
                InstrumentationRegistry.getArguments().getString("storeMedia") == "true",
            )
            // Le lanceur Enclosed ignore les filtres par méthode : `-e storeVideo true` ne garde que la vidéo
            // (filmée par le script), sinon la vidéo est sautée.
            val videoRun = InstrumentationRegistry.getArguments().getString("storeVideo") == "true"
            assumeTrue("Vidéo et captures sont lancées séparément.", videoRun == (testName.methodName == VIDEO_TEST))
            previousIme = shell("settings get secure default_input_method").trim().takeIf { it.isNotEmpty() && it != "null" }
            shell("ime enable $IME_ID")
            shell("ime set $IME_ID")
            scenario = ActivityScenario.launch(ShowcaseActivity::class.java)
            waitForKeyboard()
            device.waitForIdle()
            Thread.sleep(SETTLE_MS)
        }

        @After
        fun close() {
            scenario?.close()
            AppServices.get(context).preferences.edit().remove("adaptation_mode").remove("extreme_layout").commit()
            previousIme?.let { if (it != IME_ID) shell("ime set $it") }
        }

        protected val chapters = ArrayList<String>()
        private val failures = ArrayList<String>()

        protected fun onMain(block: () -> Unit) {
            scenario?.onActivity { block() }
        }

        /** Exécute [block] en notant son début et sa fin ; en cas d'échec le chapitre est sauté et le clavier remis à plat. */
        protected fun chapter(name: String, block: () -> Unit) {
            val start = System.currentTimeMillis()
            val ok = runCatching(block).onFailure {
                Log.w(TAG, "Chapitre $name ignoré : ${it.message}")
                failures += "$name : ${it.javaClass.simpleName} ${it.message}"
            }.isSuccess
            if (ok) chapters += "$name\t$start\t${System.currentTimeMillis()}" else runCatching { backToLetters(); clearField() }
        }

        /** Écrit chapters.tsv (nom, début, fin en ms epoch de l'appareil) à côté des captures. */
        protected fun writeChapters() {
            shell("mkdir -p $OUTPUT_DIR")
            // `tee` lit l'entrée standard : pas besoin d'interpréteur pour rediriger (executeShellCommand n'en lance pas).
            val pipes = instrumentation.uiAutomation.executeShellCommandRw("tee $OUTPUT_DIR/chapters.tsv")
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { it.write((chapters.joinToString("\n") + "\n").toByteArray()) }
            FileInputStream(pipes[0].fileDescriptor).use { it.readBytes() }
            pipes[0].close()
            val errors = instrumentation.uiAutomation.executeShellCommandRw("tee $OUTPUT_DIR/chapitres-ignores.txt")
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(errors[1]).use { it.write((failures.joinToString("\n") + "\n").toByteArray()) }
            FileInputStream(errors[0].fileDescriptor).use { it.readBytes() }
            errors[0].close()
        }

        /** Touche le clavier à la fraction [x] de sa largeur, sur la barre de suggestions ([yFraction] de sa hauteur). */
        protected fun tapAt(x: Float, yFraction: Float, pauseMs: Long = 700L) {
            val keyboard = device.findObject(By.desc(string(R.string.keyboard_content_description)))
                ?: throw IllegalStateException("Clavier introuvable pour un appui par position.")
            val bounds = keyboard.visibleBounds
            device.click(bounds.left + (bounds.width() * x).toInt(), bounds.top + (bounds.height() * yFraction).toInt())
            device.waitForIdle()
            Thread.sleep(pauseMs)
        }

        protected fun openDrawer() = tap(Pattern.quote(string(R.string.a11y_drawer_open)), "le bouton du tiroir", 900)

        /**
         * Quitte un panneau (navigation, touches PC) par sa touche « ABC » (nœud « Lettres » ou « ABC » selon le panneau) ;
         * avec [force], appui par position (coin bas gauche) si aucun nœud n'est trouvé.
         */
        protected fun backToLetters(force: Boolean = false) {
            // Pas de vérification par l'arbre d'accessibilité : il garde des nœuds périmés après un changement de panneau.
            val letters = string(R.string.a11y_letters)
            val key = device.findObject(By.descContains(letters)) ?: device.findObject(By.descContains("ABC"))
            if (key != null) {
                key.click()
                device.waitForIdle()
                Thread.sleep(900)
            } else if (force) {
                Log.w(TAG, "Touche ABC introuvable : appui par position.")
                tapAt(0.06f, 0.76f, 900L)
            }
            waitForKeyboard()
        }

        /** Vide le champ d'un coup (sans passer par `⌫`, dont le nœud peut être périmé après un changement de panneau). */
        protected fun resetField() {
            scenario?.onActivity { it.findViewById<EditText>(R.id.showcase_input).setText("") }
            device.waitForIdle()
            Thread.sleep(400)
        }

        /** Active le mode extrême avec la disposition [layout] (`classic` ou `alphabetic`) et laisse le clavier se redessiner. */
        protected fun setExtreme(layout: String) {
            AppServices.get(context).preferences.edit()
                .putString("adaptation_mode", "extreme").putString("extreme_layout", layout).commit()
            // L'arbre d'accessibilité garde un temps les positions de l'ancienne disposition : on laisse le clavier se
            // redessiner et on attend que les touches aient bougé avant de taper (sinon les appuis tombent à côté).
            Thread.sleep(1_500)
            waitForKeyboard()
            // Les positions des nœuds restent celles de l'ancienne disposition : on masque puis on réaffiche le clavier.
            device.pressBack()
            Thread.sleep(1_200)
            scenario?.onActivity {
                val input = it.findViewById<EditText>(R.id.showcase_input)
                input.requestFocus()
                it.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
            }
            waitForKeyboard()
            device.waitForIdle()
            Thread.sleep(1_500)
        }

        protected fun string(id: Int): String = context.getString(id)

        protected fun waitForKeyboard() {
            val selector = By.desc(string(R.string.keyboard_content_description))
            var keyboard = device.wait(Until.findObject(selector), TIMEOUT_MS)
            var attempt = 1
            while (keyboard == null && attempt < KEYBOARD_ATTEMPTS) {
                // Juste après le démarrage à froid de l'émulateur ou le changement de clavier, il ne s'affiche pas
                // toujours : on réaffirme le clavier actif, puis on le redemande (de plus en plus patiemment).
                attempt++
                shell("ime set $IME_ID")
                scenario?.onActivity {
                    val input = it.findViewById<EditText>(R.id.showcase_input)
                    input.requestFocus()
                    it.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
                }
                keyboard = device.wait(Until.findObject(selector), TIMEOUT_MS * attempt)
            }
            checkNotNull(keyboard) { "Le clavier NextGlyph ne s'est pas affiché après $KEYBOARD_ATTEMPTS tentatives." }
        }

        protected fun fieldText(): String {
            var text = ""
            scenario?.onActivity { text = it.findViewById<EditText>(R.id.showcase_input).text.toString() }
            return text
        }

        /**
         * Touche le nœud dont la description correspond entièrement à [regex] ; [what] nomme la touche dans le message
         * d'erreur. Courte pause ensuite pour un rendu naturel.
         */
        protected fun tap(regex: String, what: String, pauseMs: Long = KEY_PAUSE_MS, timeoutMs: Long = TIMEOUT_MS) {
            val node = find(regex, timeoutMs)
                ?: throw IllegalStateException("Touche introuvable : $what (description « $regex »). Le clavier est-il affiché ?")
            node.click()
            device.waitForIdle()
            Thread.sleep(pauseMs)
        }

        private fun find(regex: String, timeoutMs: Long = 0): UiObject2? {
            val selector = By.desc(Pattern.compile(regex))
            return if (timeoutMs > 0) device.wait(Until.findObject(selector), timeoutMs) else device.findObject(selector)
        }

        /** Touche une lettre (casse ignorée), un chiffre ou une ponctuation ; bascule sur les symboles si nécessaire. */
        protected fun tapChar(char: Char, pauseMs: Long = KEY_PAUSE_MS) {
            if (char == ' ') return tapSpace(pauseMs)
            val regex = "(?i)" + Pattern.quote(char.toString())
            if (find(regex) != null) return tap(regex, "le caractère « $char »", pauseMs)
            val symbols = Pattern.quote(string(R.string.a11y_symbols))
            if (find(symbols) != null) {
                tap(symbols, "la touche Symboles", pauseMs)
                if (find(regex) != null) tap(regex, "le caractère « $char »", pauseMs)
                else Log.w(TAG, "Caractère « $char » absent des symboles : ignoré.")
                find(Pattern.quote(string(R.string.a11y_letters)))?.let {
                    tap(Pattern.quote(string(R.string.a11y_letters)), "la touche Lettres", pauseMs)
                }
            } else {
                Log.w(TAG, "Caractère « $char » absent du clavier : ignoré.")
            }
        }

        protected fun typeText(text: String, pauseMs: Long = KEY_PAUSE_MS) {
            for (char in text) tapChar(char, pauseMs)
        }

        protected fun tapSpace(pauseMs: Long = KEY_PAUSE_MS) =
            tap(Pattern.quote(string(R.string.a11y_space)) + ".*", "la barre d'espace", pauseMs)

        /**
         * Frappe le début d'un mot puis une lettre de plus tant que la barre ne propose pas exactement ce mot ;
         * touche la suggestion dès qu'elle apparaît, sinon finit le mot à la main.
         */
        protected fun typeWordAcceptingSuggestion(word: String) {
            val start = word.length / 2
            typeText(word.take(start), VIDEO_KEY_PAUSE_MS)
            val selector = Pattern.quote(string(R.string.a11y_suggestion).substringBefore("%")) + "(?i)" + Pattern.quote(word)
            for (typed in start until word.length) {
                tapChar(word[typed], VIDEO_KEY_PAUSE_MS)
                if (typed == word.lastIndex) break
                Thread.sleep(600)
                val suggestion = find(selector)
                if (suggestion != null) {
                    suggestion.click()
                    device.waitForIdle()
                    Thread.sleep(800)
                    return
                }
            }
            Log.w(TAG, "Aucune suggestion pour « $word » : le mot est tapé en entier.")
        }

        /** Vide le champ avec `⌫` (au plus [MAX_ERASE] appuis). */
        protected fun clearField() {
            var guard = 0
            while (fieldText().isNotEmpty() && guard++ < MAX_ERASE) {
                tap(Pattern.quote(string(R.string.a11y_backspace)), "la touche Effacer", ERASE_PAUSE_MS)
            }
            check(fieldText().isEmpty()) { "Impossible de vider le champ : « ${fieldText()} »." }
        }

        /** Le panneau émojis s'ouvre par un appui long sur `↵` (menu de touche, spec §7) puis relâchement sur « 😀 ». */
        protected fun openEmojiPanel() {
            val enter = listOf(
                R.string.a11y_enter_send, R.string.a11y_enter, R.string.a11y_enter_go, R.string.a11y_enter_done,
                R.string.a11y_enter_next, R.string.a11y_enter_search,
            ).map { Pattern.quote(string(it)) }.joinToString("|")
            val node = device.wait(Until.findObject(By.desc(Pattern.compile(enter))), TIMEOUT_MS)
                ?: throw IllegalStateException("Touche introuvable : la touche Entrée (description « $enter »).")
            // Le menu de l'appui long s'ouvre au-dessus de la première rangée, à gauche (KeyboardView.showPopup) :
            // on garde le doigt sur ↵, puis on glisse jusqu'à l'entrée « émojis » avant de relâcher.
            val start = node.visibleCenter
            val topLeft = if (context.resources.configuration.locales.get(0)?.language == "fr") "a" else "q"
            val firstKey = device.findObject(By.desc(Pattern.compile("(?i)$topLeft")))
                ?: throw IllegalStateException("Touche introuvable : première touche de la rangée du haut (a ou q).")
            val target = Point(firstKey.visibleBounds.left + firstKey.visibleBounds.width() / 2, firstKey.visibleCenter.y)
            // `input motionevent` (API 30+) : appui, maintien réel, glissement puis relâchement, comme un doigt.
            shell("input motionevent DOWN ${start.x} ${start.y}")
            Thread.sleep(HOLD_MS)
            for (step in 1..MOVE_STEPS) {
                val x = start.x + (target.x - start.x) * step / MOVE_STEPS
                val y = start.y + (target.y - start.y) * step / MOVE_STEPS
                shell("input motionevent MOVE $x $y")
            }
            Thread.sleep(MOVE_PAUSE_MS)
            shell("input motionevent UP ${target.x} ${target.y}")
            val letters = string(R.string.a11y_letters)
            checkNotNull(device.wait(Until.findObject(By.desc(letters)), TIMEOUT_MS)) {
                "Le panneau émojis ne s'est pas ouvert (touche « $letters » introuvable)."
            }
            device.waitForIdle()
            Thread.sleep(SETTLE_MS)
        }

        protected fun <T : android.app.Activity> captureActivity(type: Class<T>, name: String) {
            ActivityScenario.launch(type).use {
                device.waitForIdle()
                Thread.sleep(SETTLE_MS)
                capture(name)
            }
            device.waitForIdle()
        }

        protected fun capture(name: String) {
            device.waitForIdle()
            Thread.sleep(SETTLE_MS / 2)
            val file = "$OUTPUT_DIR/$name"
            screenshot(file)
            Log.i(TAG, "Capture : $file")
        }

        /** Capture d'écran par le shell ; échoue si le fichier n'existe pas ou est vide. */
        protected fun screenshot(path: String) {
            shell("mkdir -p $OUTPUT_DIR")
            shell("screencap -p $path")
            check(sizeOf(path) > 0) { "La capture d'écran a échoué pour $path." }
        }

        /** Taille du fichier [path] lue par le shell, 0 s'il n'existe pas. */
        protected fun sizeOf(path: String): Long = shell("stat -c %s $path").trim().toLongOrNull() ?: 0L

        protected fun shell(command: String): String {
            val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
            return FileInputStream(descriptor.fileDescriptor).use { it.readBytes().decodeToString() }.also { descriptor.close() }
        }
    }

    private companion object {
        const val IME_ID = "io.github.superjojo79.nextglyph/nextglyph.ime.NextglyphInputMethodService"
        const val TAG = "StoreMediaTest"
        const val VIDEO_TEST = "video_scenario"
        const val OUTPUT_DIR = "/data/local/tmp/store-media"
        const val TIMEOUT_MS = 10_000L
        const val KEYBOARD_ATTEMPTS = 4
        const val SETTLE_MS = 1_000L
        const val KEY_PAUSE_MS = 120L
        const val ERASE_PAUSE_MS = 60L
        const val VIDEO_KEY_PAUSE_MS = 250L
        const val BAR_Y = 0.07f
        const val CLIP_X = 0.90f
        const val EXTREME_KEY_PAUSE_MS = 300L
        const val HOLD_MS = 1_200L
        const val MOVE_STEPS = 8
        const val MOVE_PAUSE_MS = 300L
        const val MAX_ERASE = 40
    }
}

/** Textes des scénarios, selon la langue du système (hors de `StoreMediaTest` : `Enclosed` n'accepte que des classes de test). */
internal class StoreTexts(
    val partialWord: String,
    val greeting: String,
    val typo: String,
    val sentence: String,
    val acceptedWordIndex: Int,
    val shortcutAbbreviation: String,
    val shortcutText: String,
    val clipText: String,
    val extremeWordClassic: String,
    val extremeWordAlphabetic: String,
)
