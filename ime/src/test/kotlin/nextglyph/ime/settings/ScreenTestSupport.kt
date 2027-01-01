package nextglyph.ime.settings

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import nextglyph.engine.extreme.ExtremeLayoutKind
import nextglyph.engine.layout.LayoutKind
import nextglyph.engine.training.TrainingDisposition
import nextglyph.engine.training.TrainingFieldOptions
import nextglyph.engine.training.TrainingSentence
import nextglyph.engine.training.TrainingSentences
import nextglyph.ime.AppServices
import nextglyph.ime.NextglyphInputMethodService
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.TimeUnit

/** Réglages communs des essais d'écran : bac à sable Robolectric isolé pour chaque test. */
object ScreenTestSupport {

    val app: Application get() = RuntimeEnvironment.getApplication()

    fun resetAppServices() {
        val field = AppServices::class.java.getDeclaredField("instance")
        field.isAccessible = true
        field.set(null, null)
    }

    /** Repart des réglages et des scores par défaut, dans le bac à sable du test. */
    fun resetStorage() {
        val services = AppServices.get(app)
        services.preferences.edit().clear().commit()
        services.clearTraining()
        idle()
        resetAppServices()
    }

    fun currentKeyboard(current: Boolean) {
        val value = if (current) {
            ComponentName(app, NextglyphInputMethodService::class.java).flattenToString()
        } else {
            "com.example.other/.OtherInputMethod"
        }
        Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, value)
    }

    fun serveField(
        disposition: TrainingDisposition,
        language: String,
        layout: LayoutKind = LayoutKind.AZERTY,
        extremeShown: ExtremeLayoutKind? = null,
    ) {
        val services = AppServices.get(app)
        services.trainingField = TrainingFieldOptions(disposition, language, calibrate = false)
        services.trainingLayout = layout
        services.trainingExtremeShown = { extremeShown }
    }

    fun stopServingField() {
        AppServices.get(app).trainingField = null
    }

    fun animations(enabled: Boolean) {
        Settings.Global.putFloat(
            app.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            if (enabled) 1f else 0f,
        )
    }

    fun talkBack(enabled: Boolean) {
        val manager = app.getSystemService(AccessibilityManager::class.java)
        Shadows.shadowOf(manager).setTouchExplorationEnabled(enabled)
    }

    fun <T : Activity> launch(
        activityClass: Class<T>,
        disposition: TrainingDisposition = TrainingDisposition.NORMAL,
        language: String? = "fr",
    ): ActivityController<T> {
        val intent = Intent(app, activityClass)
            .putExtra(RaceActivity.EXTRA_DISPOSITION, disposition.storedName)
        if (language != null) intent.putExtra(RaceActivity.EXTRA_LANGUAGE, language)
        return Robolectric.buildActivity(activityClass, intent).setup()
    }

    fun sentences(activity: Activity, language: String): List<TrainingSentence> =
        activity.assets.open("training/$language.tsv").bufferedReader().use { TrainingSentences.parse(it.readText()) }

    fun views(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) yieldAll(views(root.getChildAt(index)))
        }
    }

    fun views(activity: Activity): Sequence<View> = views(activity.window.decorView)

    fun textViews(activity: Activity): List<TextView> = views(activity).filterIsInstance<TextView>().toList()

    fun shown(activity: Activity): List<TextView> = textViews(activity).filter { it.isShownInHierarchy() }

    fun hasText(activity: Activity, value: String): Boolean =
        shown(activity).any { it.text.toString() == value }

    fun textContaining(activity: Activity, fragment: String): Boolean =
        shown(activity).any { it.text.toString().contains(fragment) }

    fun button(activity: Activity, title: String): Button? =
        views(activity).filterIsInstance<Button>().firstOrNull { it.text.toString() == title }

    fun visibleButton(activity: Activity, title: String): Button? =
        button(activity, title)?.takeIf { it.isShownInHierarchy() }

    fun field(activity: Activity): EditText? =
        views(activity).filterIsInstance<EditText>().firstOrNull()

    fun View.isShownInHierarchy(): Boolean {
        var current: View? = this
        while (current != null) {
            if (current.visibility != View.VISIBLE) return false
            current = current.parent as? View
        }
        return true
    }

    fun idle() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    fun idleFor(durationMs: Long) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(durationMs, TimeUnit.MILLISECONDS)
    }

    /** Frappe lettre par lettre : une insertion de deux caractères serait lue comme un collage. */
    fun type(activity: Activity, value: String) {
        typeRaw(activity, value)
        idleFor(1)
    }

    /** Frappe sans pomper le looper : indispensable pendant la chute, qui reposte une image à chaque tour. */
    fun typeRaw(activity: Activity, value: String) {
        val edit = requireNotNull(field(activity)) { "Le champ de saisie n'est pas affiché." }
        for (character in value) edit.append(character.toString())
    }

    fun privateField(target: Any, name: String): Any? {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                return type.getDeclaredField(name).apply { isAccessible = true }.get(target)
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            }
        }
        throw NoSuchFieldException(name)
    }
}