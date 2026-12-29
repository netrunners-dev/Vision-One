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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

data class Settings(
    val address: String? = null,
    val brightness: Int = 80,
    /** 0 keeps the screen on. */
    val screenOffSeconds: Int = 0,
    val mirror: Boolean = false,
    val rotated: Boolean = false,
    val notifications: Boolean = true,
    /** Packages that have sent a notification, and those the user turned off. */
    val seenApps: Set<String> = emptySet(),
    val mutedApps: Set<String> = emptySet(),
    /** What people around speak, and what the user speaks to the assistant. */
    val spoken: Language = Language.English,
    val spokenByUser: Language = Language.Serbian,
    val translate: Boolean = true,
    val cyrillic: Boolean = false,
    /** Ids from the AI engine. Null means its default. */
    val speechModel: String? = null,
    val assistantModel: String? = null,
)

class SettingsStore(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    private val saved = store.data.map(::read)
    val settings: StateFlow<Settings> = saved.stateIn(scope, SharingStarted.Eagerly, Settings())

    /** The saved settings, also right after the app started. */
    suspend fun current(): Settings = saved.first()

    suspend fun update(change: (Settings) -> Settings) {
        store.edit { write(it, change(read(it))) }
    }

    private fun read(p: Preferences) = Settings().let { default ->
        Settings(
            address = p[ADDRESS],
            brightness = p[BRIGHTNESS] ?: default.brightness,
            screenOffSeconds = p[SCREEN_OFF] ?: default.screenOffSeconds,
            mirror = p[MIRROR] ?: default.mirror,
            rotated = p[ROTATED] ?: default.rotated,
            notifications = p[NOTIFICATIONS] ?: default.notifications,
            seenApps = p[SEEN_APPS] ?: default.seenApps,
            mutedApps = p[MUTED_APPS] ?: default.mutedApps,
            spoken = Language.entries.firstOrNull { it.code == p[SPOKEN] } ?: default.spoken,
            spokenByUser = Language.entries.firstOrNull { it.code == p[SPOKEN_BY_USER] } ?: default.spokenByUser,
            translate = p[TRANSLATE] ?: default.translate,
            cyrillic = p[CYRILLIC] ?: default.cyrillic,
            speechModel = p[SPEECH_MODEL],
            assistantModel = p[ASSISTANT_MODEL],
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
        set(SPOKEN, s.spoken.code)
        set(SPOKEN_BY_USER, s.spokenByUser.code)
        set(TRANSLATE, s.translate)
        set(CYRILLIC, s.cyrillic)
        set(SPEECH_MODEL, s.speechModel)
        set(ASSISTANT_MODEL, s.assistantModel)
    }

    private companion object {
        val ADDRESS = stringPreferencesKey("address")
        val BRIGHTNESS = intPreferencesKey("brightness")
        val SCREEN_OFF = intPreferencesKey("screen_off")
        val MIRROR = booleanPreferencesKey("mirror")
        val ROTATED = booleanPreferencesKey("rotated")
        val NOTIFICATIONS = booleanPreferencesKey("notifications")
        val SEEN_APPS = stringSetPreferencesKey("seen_apps")
        val MUTED_APPS = stringSetPreferencesKey("muted_apps")
        val SPOKEN = stringPreferencesKey("spoken")
        val SPOKEN_BY_USER = stringPreferencesKey("spoken_by_user")
        val TRANSLATE = booleanPreferencesKey("translate")
        val CYRILLIC = booleanPreferencesKey("cyrillic")
        val SPEECH_MODEL = stringPreferencesKey("speech_model")
        val ASSISTANT_MODEL = stringPreferencesKey("assistant_model")
    }
}

val Context.settingsFile: DataStore<Preferences> by preferencesDataStore("settings")
