package dev.netrunners.visionone

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.protocol.GlassesMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class Settings(
    val address: String? = null,
    val brightness: Int = 80,
    /** 0 keeps the screen on. Until the user chooses, it depends on the glasses, see [screenOff]. */
    val screenOffSeconds: Int? = null,
    val mirror: Boolean = false,
    val rotated: Boolean = false,
    val notifications: Boolean = true,
    /** Packages that have sent a notification, and those the user turned off. */
    val seenApps: Set<String> = emptySet(),
    val mutedApps: Set<String> = emptySet(),
    /** Whether the turns of a navigation app take the place of the clock. */
    val navigation: Boolean = true,
    /** What people around speak, and what the user speaks to the assistant. */
    val spoken: Language = Language.English,
    val spokenByUser: Language = Language.Serbian,
    val translate: Boolean = true,
    val cyrillic: Boolean = false,
    /** Ids from the AI engine. Null means its default. */
    val speechModel: String? = null,
    val assistantModel: String? = null,
    /** Whether the assistant may look things up. */
    val internet: Boolean = true,
    /** Where the user lives, for the weather. Empty means the city of the phone's time zone. */
    val city: String = "",
    /** The user's own key for a search of the whole internet. Without one it is Wikipedia. */
    val searchKey: String = "",
    /** One of the words that the glasses know. Null means their first one. */
    val wakeWord: String? = null,
    /** Whether to listen through the glasses when they have a microphone. */
    val glassesMicrophone: Boolean = true,
    /** What the motion sensor of the glasses is for. They have to learn first how the user looks up. */
    val doubleTap: Boolean = true,
    val lookUp: Boolean = false,
    val nod: Boolean = true,
    val takenOff: Boolean = true,
    val steps: Boolean = true,
    /** Whether calls that the glasses answer or start go to the loudspeaker while the phone is in a pocket. */
    val loudInPocket: Boolean = true,
    /** Captions, a timer and an update also go into the status bar of the phone. */
    val live: Boolean = true,
) {
    /** Glasses that feel a tap or a look up can always be turned on again. The screen of others stays on. */
    fun screenOff(info: GlassesMessage.Info?) = screenOffSeconds ?: if (info?.hasMotion == true) 10 else 0

    companion object {
        const val NO_WAKE_WORD = ""
    }
}

/**
 * Serbian for everyone who has it on the phone, or lives where it is spoken. Many people there keep their phone in English.
 * [languages] are the codes of the phone's languages.
 */
fun homeLanguage(languages: List<String>, timeZone: String): Language {
    val serbian = languages.any { it in setOf("sr", "bs", "hr", "cnr") } || timeZone in setOf("Europe/Belgrade", "Europe/Podgorica", "Europe/Sarajevo")
    return if (serbian) Language.Serbian else Language.English
}

/** Until the user changes it, the assistant hears the [home] language, and the others speak the other one. */
class SettingsStore(private val store: DataStore<Preferences>, scope: CoroutineScope, home: Language = Language.Serbian) {
    private val initial = Settings(spoken = Language.entries.first { it != home }, spokenByUser = home)
    private val saved = store.data.map(::read)
    val settings: StateFlow<Settings> = saved.stateIn(scope, SharingStarted.Eagerly, initial)

    /** The saved settings, also right after the app started. */
    suspend fun current(): Settings = saved.first()

    suspend fun update(change: (Settings) -> Settings) {
        store.edit { write(it, change(read(it))) }
    }

    private fun read(p: Preferences) = initial.let { default ->
        Settings(
            address = p[ADDRESS],
            brightness = p[BRIGHTNESS] ?: default.brightness,
            screenOffSeconds = p[SCREEN_OFF],
            mirror = p[MIRROR] ?: default.mirror,
            rotated = p[ROTATED] ?: default.rotated,
            notifications = p[NOTIFICATIONS] ?: default.notifications,
            seenApps = p[SEEN_APPS] ?: default.seenApps,
            mutedApps = p[MUTED_APPS] ?: default.mutedApps,
            navigation = p[NAVIGATION] ?: default.navigation,
            spoken = Language.entries.firstOrNull { it.code == p[SPOKEN] } ?: default.spoken,
            spokenByUser = Language.entries.firstOrNull { it.code == p[SPOKEN_BY_USER] } ?: default.spokenByUser,
            translate = p[TRANSLATE] ?: default.translate,
            cyrillic = p[CYRILLIC] ?: default.cyrillic,
            speechModel = p[SPEECH_MODEL],
            assistantModel = p[ASSISTANT_MODEL],
            internet = p[INTERNET] ?: default.internet,
            city = p[CITY] ?: default.city,
            searchKey = p[SEARCH_KEY] ?: default.searchKey,
            wakeWord = p[WAKE_WORD],
            glassesMicrophone = p[GLASSES_MICROPHONE] ?: default.glassesMicrophone,
            doubleTap = p[DOUBLE_TAP] ?: default.doubleTap,
            lookUp = p[LOOK_UP] ?: default.lookUp,
            nod = p[NOD] ?: default.nod,
            takenOff = p[TAKEN_OFF] ?: default.takenOff,
            steps = p[STEPS] ?: default.steps,
            loudInPocket = p[LOUD_IN_POCKET] ?: default.loudInPocket,
            live = p[LIVE] ?: default.live,
        )
    }

    private fun write(p: MutablePreferences, s: Settings) {
        fun <T> set(key: Preferences.Key<T>, value: T?) = if (value == null) p -= key else p[key] = value
        set(ADDRESS, s.address)
        set(BRIGHTNESS, s.brightness)
        set(SCREEN_OFF, s.screenOffSeconds)
        set(MIRROR, s.mirror)
        set(ROTATED, s.rotated)
        set(NOTIFICATIONS, s.notifications)
        set(SEEN_APPS, s.seenApps)
        set(MUTED_APPS, s.mutedApps)
        set(NAVIGATION, s.navigation)
        set(SPOKEN, s.spoken.code)
        set(SPOKEN_BY_USER, s.spokenByUser.code)
        set(TRANSLATE, s.translate)
        set(CYRILLIC, s.cyrillic)
        set(SPEECH_MODEL, s.speechModel)
        set(ASSISTANT_MODEL, s.assistantModel)
        set(INTERNET, s.internet)
        set(CITY, s.city)
        set(SEARCH_KEY, s.searchKey)
        set(WAKE_WORD, s.wakeWord)
        set(GLASSES_MICROPHONE, s.glassesMicrophone)
        set(DOUBLE_TAP, s.doubleTap)
        set(LOOK_UP, s.lookUp)
        set(NOD, s.nod)
        set(TAKEN_OFF, s.takenOff)
        set(STEPS, s.steps)
        set(LOUD_IN_POCKET, s.loudInPocket)
        set(LIVE, s.live)
    }

    private companion object {
        val ADDRESS = stringPreferencesKey("address")
        val BRIGHTNESS = intPreferencesKey("brightness")
        val SCREEN_OFF = intPreferencesKey("screen_off_after")
        val MIRROR = booleanPreferencesKey("mirror")
        val ROTATED = booleanPreferencesKey("rotated")
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val SEEN_APPS = stringSetPreferencesKey("seen_apps")
        val MUTED_APPS = stringSetPreferencesKey("muted_apps")
        val NAVIGATION = booleanPreferencesKey("navigation")
        val SPOKEN = stringPreferencesKey("spoken")
        val SPOKEN_BY_USER = stringPreferencesKey("spoken_by_user")
        val TRANSLATE = booleanPreferencesKey("translate")
        val CYRILLIC = booleanPreferencesKey("cyrillic")
        val SPEECH_MODEL = stringPreferencesKey("speech_model")
        val ASSISTANT_MODEL = stringPreferencesKey("assistant_model")
        val INTERNET = booleanPreferencesKey("internet")
        val CITY = stringPreferencesKey("city")
        val SEARCH_KEY = stringPreferencesKey("search_key")
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val GLASSES_MICROPHONE = booleanPreferencesKey("glasses_microphone")
        val DOUBLE_TAP = booleanPreferencesKey("double_tap")
        val LOOK_UP = booleanPreferencesKey("look_up")
        val NOD = booleanPreferencesKey("nod")
        val TAKEN_OFF = booleanPreferencesKey("taken_off")
        val STEPS = booleanPreferencesKey("steps")
        val LOUD_IN_POCKET = booleanPreferencesKey("loud_in_pocket")
        val LIVE = booleanPreferencesKey("live")
    }
}

val Context.settingsFile: DataStore<Preferences> by preferencesDataStore("settings")
