package dev.netrunners.visionone.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.netrunners.visionone.protocol.GlassesMessage
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The steps of the last [DAYS] days. The last thing that the glasses told is in there already, and was [counted] since their [start]. */
data class StepLog(val start: Int? = null, val counted: Long = 0, val days: Map<LocalDate, Int> = emptyMap()) {
    fun on(day: LocalDate) = days[day] ?: 0

    /** Without a day the steps are only remembered as old ones, so that they do not count later. */
    fun add(told: GlassesMessage.Steps, today: LocalDate?): StepLog {
        val new = when (start) {
            null -> 0 // glasses that are new here may have counted for days
            told.start -> told.count - counted
            else -> told.count
        }
        if (today == null || new <= 0) return copy(start = told.start, counted = told.count)
        return StepLog(told.start, told.count, (days + (today to on(today) + new.toInt())).filterKeys { it > today.minusDays(DAYS) })
    }

    companion object {
        const val DAYS = 7L
    }
}

/** Adds up the steps of each day. The glasses only know how many there were since they started. */
class Steps(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    val log: StateFlow<StepLog> = store.data.map(::read).stateIn(scope, SharingStarted.Eagerly, StepLog())

    suspend fun add(told: GlassesMessage.Steps, today: LocalDate?) {
        store.edit { write(it, read(it).add(told, today)) }
    }

    private fun read(p: Preferences) = StepLog(
        p[START], p[COUNTED] ?: 0,
        p[DAYS].orEmpty().associate { LocalDate.parse(it.substringBefore(' ')) to it.substringAfter(' ').toInt() },
    )

    private fun write(p: MutablePreferences, log: StepLog) {
        log.start?.let { p[START] = it }
        p[COUNTED] = log.counted
        p[DAYS] = log.days.map { (day, steps) -> "$day $steps" }.toSet()
    }

    private companion object {
        val START = intPreferencesKey("start")
        val COUNTED = longPreferencesKey("counted")
        val DAYS = stringSetPreferencesKey("days")
    }
}

val Context.stepsFile: DataStore<Preferences> by preferencesDataStore("steps")
