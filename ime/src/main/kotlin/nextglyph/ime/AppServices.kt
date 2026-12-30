package nextglyph.ime

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import nextglyph.engine.lexicon.LexiconLanguage
import nextglyph.engine.pack.PackSpec
import nextglyph.engine.pack.PackStore
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.stats.KeyHeatmap
import nextglyph.engine.stats.TypingStats
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingResults
import nextglyph.engine.training.TrainingTap
import nextglyph.engine.training.game.DictationScores
import nextglyph.engine.training.game.FallingScores
import nextglyph.engine.training.game.GameRecords
import nextglyph.ime.contacts.ContactsRepository
import nextglyph.ime.contacts.ContactsSource
import nextglyph.ime.learn.LearnedStore
import nextglyph.ime.settings.KeyboardSettings
import nextglyph.ime.shortcut.ShortcutStore
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Objets partagés par le service et l'activité de réglages, qui vivent dans le même processus : réglages
 * (`SharedPreferences`, §14), état appris ([LearnedStore], §10.5) et contacts ([ContactsRepository], §6).
 * Tout est utilisé depuis le fil de l'interface ; les entrées-sorties passent par un fil unique.
 */
class AppServices private constructor(context: Context) {

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val main = Executor { handler.post(it) }
    private val io = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "nextglyph-io").apply { isDaemon = true } }

    /** Réglages de l'utilisateur. Exclus des sauvegardes (`data_extraction_rules.xml`). */
    val preferences: SharedPreferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    /** État appris, dans le stockage privé non sauvegardé. */
    val learned = LearnedStore(File(app.noBackupFilesDir, LEARNED_FILE), io, main)

    /** Raccourcis texte de l'utilisateur (issue #34), dans le stockage privé non sauvegardé. */
    val shortcuts = ShortcutStore(File(app.noBackupFilesDir, SHORTCUTS_FILE), io, main)

    /**
     * Paquet de dictionnaires installé (issue #62, §10.7), dans le stockage privé non sauvegardé. Les lectures et
     * installations sont bloquantes : jamais sur le fil principal.
     */
    val packs = PackStore(File(app.noBackupFilesDir, PACKS_DIRECTORY))

    /**
     * Paquets de langue installés (espagnol, néerlandais ; spec §10.8), un magasin par langue dans son propre dossier
     * (`packs-es`). Mêmes règles que [packs] : lectures et installations bloquantes, jamais sur le fil principal.
     */
    val languagePacks: Map<String, PackStore> = LexiconLanguage.OPTIONAL.associateWith { language ->
        PackStore(File(app.noBackupFilesDir, "$PACKS_DIRECTORY-$language"), spec = PackSpec.forLanguage(language))
    }

    /** Modèles neuronaux à la demande (espagnol ; §5.5), par identifiant de paquet (`es-lm`). */
    val neuralPacks: Map<String, PackStore> = PackSpec.NEURAL_LANGUAGES.map(PackSpec::neuralId).associateWith { id ->
        PackStore(File(app.noBackupFilesDir, "$PACKS_DIRECTORY-$id"), spec = PackSpec.optional(id))
    }

    /** Magasin du paquet [id] (`es`, `es-lm`), ou du paquet de base si [id] est nul. */
    fun packStore(id: String?): PackStore = if (id == null) packs else languagePacks[id] ?: neuralPacks.getValue(id)

    /** Noms des contacts (en mémoire seulement). */
    val contacts = ContactsRepository({ ContactsSource.read(app.contentResolver) }, io, main)

    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(reloadContacts)
            handler.postDelayed(reloadContacts, CONTACTS_DEBOUNCE_MS)
        }
    }
    private val reloadContacts = Runnable { contacts.reload() }
    private var observing = false

    /** Réglages courants. */
    /**
     * Mesures locales de saisie (issue #36) : partagées par le clavier (qui les alimente) et les réglages
     * (qui les affichent et les remettent à zéro). Fichier de préférences à part, pour que leur
     * enregistrement ne réveille pas l'écouteur des réglages.
     */
    private val statsPreferences: SharedPreferences = app.getSharedPreferences(STATS_PREFERENCES, Context.MODE_PRIVATE)
    val stats = TypingStats({ SystemClock.uptimeMillis() }, TypingStats.Counters.parse(statsPreferences.getString(KEY_STATS, null)))

    /** Enregistre les mesures si elles ont changé. */
    fun saveStats() {
        if (!stats.changed) return
        statsPreferences.edit().putString(KEY_STATS, stats.counters.serialize()).apply()
        stats.markSaved()
    }

    /**
     * Carte de frappe (issue #46) : compteurs par touche (frappes, erreurs, densité), jamais de texte. Même fichier
     * de préférences que les mesures, exclu des sauvegardes.
     */
    val heatmap: KeyHeatmap = KeyHeatmap.parse(statsPreferences.getString(KEY_HEATMAP, null))

    /** Cartes de frappe du mode extrême (issue #106), une par disposition : mêmes compteurs, mêmes règles, fichier séparé de la carte normale. */
    val heatmapExtremeClassic: KeyHeatmap = KeyHeatmap.parse(statsPreferences.getString(KEY_HEATMAP_EXTREME_CLASSIC, null))
    val heatmapExtremeAlphabetic: KeyHeatmap = KeyHeatmap.parse(statsPreferences.getString(KEY_HEATMAP_EXTREME_ALPHABETIC, null))

    /** Toutes les cartes de frappe : normale, puis une par disposition du mode extrême. */
    val allHeatmaps: List<KeyHeatmap> get() = listOf(heatmap, heatmapExtremeClassic, heatmapExtremeAlphabetic)

    /** Carte de frappe de la disposition [kind] du mode extrême. */
    fun heatmapFor(kind: ExtremeLayoutKind): KeyHeatmap = when (kind) {
        ExtremeLayoutKind.CLASSIC -> heatmapExtremeClassic
        ExtremeLayoutKind.ALPHABETIC -> heatmapExtremeAlphabetic
    }

    /** Enregistre les cartes de frappe qui ont changé. */
    fun saveHeatmap() {
        val editor = statsPreferences.edit()
        var dirty = false
        for ((key, map) in listOf(KEY_HEATMAP to heatmap, KEY_HEATMAP_EXTREME_CLASSIC to heatmapExtremeClassic, KEY_HEATMAP_EXTREME_ALPHABETIC to heatmapExtremeAlphabetic)) {
            if (!map.changed) continue
            editor.putString(key, map.serialize())
            map.markSaved()
            dirty = true
        }
        if (dirty) editor.apply()
    }

    /** Champ d'entraînement que le clavier sert en ce moment (issue #107), `null` partout ailleurs. En mémoire. */
    var trainingField: TrainingFieldOptions? = null

    /**
     * Disposition des lettres que le clavier affiche : publiée à sa création, à chaque réglage et à chaque champ
     * d'entraînement. Carte par touche des résultats et clé des scores de jeu.
     */
    var trainingLayout: LayoutKind? = null

    /** Disposition extrême réellement affichée par le clavier, `null` pour le clavier normal ou sans clavier. */
    var trainingExtremeShown: () -> ExtremeLayoutKind? = { null }

    /** Reçoit les frappes de lettres de ce champ, le temps de la phrase en cours. Elles ne sont jamais enregistrées. */
    var trainingTapListener: ((TrainingTap) -> Unit)? = null

    /** Résultats d'entraînement et rang des phrases servies : fichier de préférences à part, exclu des sauvegardes. */
    private val trainingPreferences: SharedPreferences = app.getSharedPreferences(TRAINING_PREFERENCES, Context.MODE_PRIVATE)

    fun trainingResults(disposition: TrainingDisposition): TrainingResults =
        TrainingResults.parse(trainingPreferences.getString(KEY_TRAINING_RESULTS + disposition.storedName, null))

    fun saveTrainingResults(disposition: TrainingDisposition, results: TrainingResults) {
        trainingPreferences.edit().putString(KEY_TRAINING_RESULTS + disposition.storedName, results.serialize()).apply()
    }

    /** Nombre de phrases de [language] déjà servies : la séance suivante reprend après elles. */
    fun trainingCursor(language: String): Int = trainingPreferences.getInt(KEY_TRAINING_CURSOR + language, 0).coerceAtLeast(0)

    fun saveTrainingCursor(language: String, cursor: Int) {
        trainingPreferences.edit().putInt(KEY_TRAINING_CURSOR + language, cursor).apply()
    }

    /** Records et badges des jeux (#108), dans le même fichier : exclus des sauvegardes et effacés avec l'entraînement. */
    fun gameRecords(): GameRecords = GameRecords.parse(trainingPreferences.getString(KEY_GAME_RECORDS, null))

    fun saveGameRecords(records: GameRecords) {
        trainingPreferences.edit().putString(KEY_GAME_RECORDS, records.serialize()).apply()
    }

    /** Meilleurs scores et badges de « mots qui tombent » (#109), dans le même fichier. */
    fun fallingScores(): FallingScores = FallingScores.parse(trainingPreferences.getString(KEY_FALLING_SCORES, null))

    fun saveFallingScores(scores: FallingScores) {
        trainingPreferences.edit().putString(KEY_FALLING_SCORES, scores.serialize()).apply()
    }

    /** Meilleurs scores des « mots dictés » (#110), dans le même fichier. */
    fun dictationScores(): DictationScores = DictationScores.parse(trainingPreferences.getString(KEY_DICTATION_SCORES, null))

    fun saveDictationScores(scores: DictationScores) {
        trainingPreferences.edit().putString(KEY_DICTATION_SCORES, scores.serialize()).apply()
    }

    /** « Effacer les données apprises » : résultats d'entraînement, rang des phrases, records, scores et badges des jeux. */
    fun clearTraining() {
        trainingPreferences.edit().clear().apply()
    }

    /**
     * À appeler après une installation ou un retour à l'origine d'un paquet : incrémente
     * [KeyboardSettings.KEY_DICTIONARIES_GENERATION], que le service écoute pour recharger ses dictionnaires.
     * Utilisable depuis n'importe quel fil.
     */
    fun notifyDictionariesChanged() {
        synchronized(this) {
            val generation = preferences.getInt(KeyboardSettings.KEY_DICTIONARIES_GENERATION, 0)
            preferences.edit().putInt(KeyboardSettings.KEY_DICTIONARIES_GENERATION, generation + 1).apply()
        }
    }

    val settings: KeyboardSettings get() = KeyboardSettings.read { preferences.all[it] }

    /**
     * Applique le réglage et la permission des contacts (§6.1) : lecture et suivi des modifications du carnet
     * si les deux sont réunis, effacement immédiat sinon.
     */
    fun syncContacts() {
        val active = settings.contacts && ContactsSource.isPermitted(app)
        if (active && !observing) {
            app.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
            observing = true
        } else if (!active && observing) {
            app.contentResolver.unregisterContentObserver(observer)
            observing = false
        }
        contacts.setEnabled(active)
    }

    companion object {
        const val PREFERENCES = "nextglyph_settings"
        const val LEARNED_FILE = "learned.ngls"
        const val SHORTCUTS_FILE = "shortcuts.tsv"
        const val PACKS_DIRECTORY = "packs"
        const val STATS_PREFERENCES = "nextglyph_stats"
        const val TRAINING_PREFERENCES = "nextglyph_training"
        private const val KEY_TRAINING_RESULTS = "results_"
        private const val KEY_TRAINING_CURSOR = "cursor_"
        private const val KEY_GAME_RECORDS = "game_records"
        private const val KEY_FALLING_SCORES = "falling_scores"
        private const val KEY_DICTATION_SCORES = "dictation_scores"
        private const val KEY_STATS = "typing_stats"
        private const val KEY_HEATMAP = "key_heatmap"
        private const val KEY_HEATMAP_EXTREME_CLASSIC = "key_heatmap_extreme_classic"
        private const val KEY_HEATMAP_EXTREME_ALPHABETIC = "key_heatmap_extreme_alphabetic"
        private const val CONTACTS_DEBOUNCE_MS = 2000L

        @Volatile
        private var instance: AppServices? = null

        fun get(context: Context): AppServices =
            instance ?: synchronized(this) { instance ?: AppServices(context).also { instance = it } }
    }
}
