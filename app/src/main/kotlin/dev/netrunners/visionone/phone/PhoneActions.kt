package dev.netrunners.visionone.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.icu.text.NumberFormat
import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import android.icu.util.ULocale
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.ContactsContract.CommonDataKinds.Phone as Numbers
import android.telecom.TelecomManager
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.core.net.toUri
import dev.netrunners.visionone.R
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.localized
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
import dev.netrunners.visionone.session.Choice
import dev.netrunners.visionone.session.Command
import dev.netrunners.visionone.session.Controller
import dev.netrunners.visionone.session.MusicAction
import dev.netrunners.visionone.session.Phone
import dev.netrunners.visionone.session.Reply
import dev.netrunners.visionone.session.Travel
import dev.netrunners.visionone.session.named
import dev.netrunners.visionone.session.placeNames
import dev.netrunners.visionone.web.Forecast
import dev.netrunners.visionone.web.Web
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A call that starts soon, so there is time to stop it when the wrong name was understood. */
data class PendingCall(val name: String, val number: String, val secondsLeft: Int)

/** Everything here happens on the phone itself. Only the weather asks the internet. */
class PhoneActions(
    private val app: Application,
    private val scope: CoroutineScope,
    private val settings: SettingsStore,
    private val permissions: Permissions,
    private val association: Association,
    private val calls: Calls,
    private val reminders: Reminders,
    private val web: Web,
    private val music: () -> MusicRelay,
    private val controller: () -> Controller,
    private val exitButton: () -> PendingIntent?,
) : Phone {
    private val _call = MutableStateFlow<PendingCall?>(null)
    val call: StateFlow<PendingCall?> = _call.asStateFlow()
    private var callGoes: CompletableDeferred<Boolean>? = null

    override suspend fun run(command: Command, language: Language): Reply {
        val texts = localized(app, language)
        return when (command) {
            is Command.Timer -> Reply(texts.getString(R.string.reply_timer, duration(command.request.seconds)))
            is Command.Alarm -> alarm(command.at, texts)
            is Command.Reminder -> remind(command, texts)
            is Command.When -> Reply(texts.getString(if (command.what == null) R.string.reply_when_alarm else R.string.reply_when_reminder))
            is Command.Where -> Reply(texts.getString(R.string.reply_where))
            is Command.Navigate -> navigate(command, texts)
            is Command.EndNavigation -> endNavigation(texts)
            is Command.Call -> call(command, texts)
            is Command.Message -> message(command, texts)
            is Command.Music -> music(command.action, texts)
            is Command.Open -> open(command.app, texts)
            is Command.Show -> Reply(texts.getString(R.string.reply_show))
            is Command.Steps -> steps(texts)
            is Command.Weather -> weather(command, language, texts)
        }
    }

    fun cancelCall() {
        callGoes?.complete(false)
    }

    private fun alarm(at: LocalTime, texts: Resources): Reply {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, at.hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, at.minute)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return start(intent, texts, texts.getString(R.string.reply_alarm, time(at)))
    }

    private suspend fun remind(command: Command.Reminder, texts: Resources): Reply {
        permissions.ask(Manifest.permission.POST_NOTIFICATIONS)
        reminders.add(Reminder(command.at.atZone(ZoneId.systemDefault()).toEpochSecond(), command.what))
        return Reply(texts.getString(R.string.reply_reminder, day(command.at, texts)))
    }

    private suspend fun call(command: Command.Call, texts: Resources): Reply {
        val (contact, problem) = contact(command.who, texts, Manifest.permission.CALL_PHONE) { command.copy(who = it) }
        if (contact == null) return problem!!
        cancelCall()
        val goes = CompletableDeferred<Boolean>()
        callGoes = goes
        // The call does not depend on the assistant, which may already do something else.
        scope.launch {
            val countdown = launch {
                for (left in CALL_DELAY downTo 1) {
                    _call.value = PendingCall(contact.name, contact.number, left)
                    delay(1.seconds)
                }
                goes.complete(true)
            }
            val question = launch {
                controller().confirm(texts.getString(R.string.calling, contact.name), CALL_DELAY.seconds)?.let { goes.complete(it == Gesture.Yes) }
            }
            val go = goes.await()
            question.cancel()
            countdown.cancelAndJoin()
            _call.value = null
            if (!go) return@launch
            calls.follow()
            @SuppressLint("MissingPermission") // asked for with the contacts
            app.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", contact.number, null), Bundle())
        }
        // Glasses that ask show the question meanwhile. Others have to say right away what is going to happen.
        val stopped = controller().canAsk && !goes.await()
        return Reply(texts.getString(if (stopped) R.string.reply_no_call else R.string.reply_call, contact.name))
    }

    private fun steps(texts: Resources): Reply {
        val steps = controller().stepsToday.value ?: return Reply(texts.getString(R.string.reply_no_steps))
        val number = NumberFormat.getIntegerInstance(locale(texts)).format(steps)
        return Reply(texts.getQuantityString(R.plurals.reply_steps, steps, number))
    }

    /** Opens the message for the user to check and send. */
    private suspend fun message(command: Command.Message, texts: Resources): Reply {
        val (contact, problem) = contact(command.who, texts) { command.copy(who = it) }
        if (contact == null) return problem!!
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)).putExtra("sms_body", command.text)
        return start(intent, texts, texts.getString(R.string.reply_message, contact.name))
    }

    private data class Contact(val name: String, val number: String)

    /** Returns the one contact that was meant, or what to say when there is none, or more than one. */
    private suspend fun contact(who: String, texts: Resources, vararg also: String, choose: (String) -> Command): Pair<Contact?, Reply?> {
        if (!permissions.ask(Manifest.permission.READ_CONTACTS, *also)) return null to Reply(texts.getString(R.string.reply_allow_contacts))
        val found = withContext(Dispatchers.IO) { contacts() }.named(who) { it.name }
        return when (found.size) {
            0 -> null to Reply(texts.getString(R.string.reply_no_contact, who))
            1 -> found[0] to null
            else -> null to Reply(texts.getString(R.string.reply_which), choices = found.take(4).map { Choice(it.name, choose(it.name)) })
        }
    }

    /** One number for each person, the one they chose as the default or else the first mobile number. */
    private fun contacts(): List<Contact> = buildList {
        val columns = arrayOf(Numbers.DISPLAY_NAME, Numbers.NUMBER)
        val order = "${Numbers.IS_SUPER_PRIMARY} DESC, ${Numbers.TYPE} = ${Numbers.TYPE_MOBILE} DESC"
        app.contentResolver.query(Numbers.CONTENT_URI, columns, null, null, order)?.use {
            while (it.moveToNext()) {
                val name = it.getString(0)
                val number = it.getString(1)
                if (!name.isNullOrBlank() && !number.isNullOrBlank()) add(Contact(name, number))
            }
        }
    }.distinctBy { it.name }

    private suspend fun music(action: MusicAction, texts: Resources): Reply {
        val done = withContext(Dispatchers.Main) { music().control(action) }
        // Without access to the players, a key like the one on headphones still works.
        if (!done) {
            val key = when (action) {
                MusicAction.Play -> KeyEvent.KEYCODE_MEDIA_PLAY
                MusicAction.Pause -> KeyEvent.KEYCODE_MEDIA_PAUSE
                MusicAction.Next -> KeyEvent.KEYCODE_MEDIA_NEXT
                MusicAction.Previous -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            }
            val audio = app.getSystemService(AudioManager::class.java)
            for (movement in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(movement, key))
        }
        return Reply(
            texts.getString(
                when (action) {
                    MusicAction.Play -> R.string.reply_play
                    MusicAction.Pause -> R.string.reply_pause
                    MusicAction.Next -> R.string.music_next
                    MusicAction.Previous -> R.string.music_previous
                },
            ),
        )
    }

    /** The maps find the way, and the glasses follow their notification. */
    private fun navigate(command: Command.Navigate, texts: Resources): Reply {
        val mode = when (command.by) {
            Travel.Walk -> "w"
            Travel.Drive -> "d"
            Travel.Cycle -> "b"
        }
        controller().setNavigation(null) // a new way is worth seeing, also after the last one was put away
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val done = texts.getString(if (locked) R.string.reply_navigate_locked else R.string.reply_navigate, command.words)
        return start(Intent(Intent.ACTION_VIEW, "google.navigation:q=${Uri.encode(command.place)}&mode=$mode".toUri()), texts, done)
    }

    /** Other apps than Google Maps go on, but the glasses do not show them any more. */
    private fun endNavigation(texts: Resources): Reply {
        val button = exitButton() ?: return Reply(texts.getString(if (controller().hideTurns()) R.string.reply_turns_away else R.string.reply_no_navigation))
        return try {
            button.send()
            Reply(texts.getString(R.string.reply_navigation_over))
        } catch (_: PendingIntent.CanceledException) {
            Reply(texts.getString(R.string.reply_no_navigation))
        }
    }

    private suspend fun open(name: String, texts: Resources): Reply {
        val packages = app.packageManager
        val found = withContext(Dispatchers.IO) {
            val all = packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            // The phone may be in another language than the one that was spoken.
            (all.named(name) { it.loadLabel(packages).toString() } + all.named(name) { it.activityInfo.label(texts) }).firstOrNull()
        }
        val intent = found?.let { packages.getLaunchIntentForPackage(it.activityInfo.packageName) } ?: return Reply(texts.getString(R.string.reply_no_app, name))
        return start(intent, texts, texts.getString(R.string.reply_open, found.loadLabel(packages)))
    }

    /** What an app calls itself in the language of [texts]. */
    private fun ActivityInfo.label(texts: Resources): String = try {
        app.packageManager.getResourcesForApplication(applicationInfo, texts.configuration).getString(if (labelRes != 0) labelRes else applicationInfo.labelRes)
    } catch (_: Resources.NotFoundException) {
        ""
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }

    /** Android ignores this for an app that is not on screen and has no association, so nobody is told that it worked then. */
    private fun start(intent: Intent, texts: Resources, done: String): Reply {
        if (!permissions.visible && !association.exists) return Reply(texts.getString(R.string.reply_open_app))
        return try {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Reply(done)
        } catch (_: ActivityNotFoundException) {
            Reply(texts.getString(R.string.reply_no_app_for_this))
        }
    }

    private suspend fun weather(command: Command.Weather, language: Language, texts: Resources): Reply {
        val spoken = command.place ?: settings.current().city.ifBlank { homeCity(language) }
        val names = if (command.place == null) listOf(spoken) else placeNames(spoken)
        val forecast = try {
            names.firstNotNullOfOrNull { web.forecast(it, language) }
        } catch (_: IOException) {
            return Reply(texts.getString(R.string.reply_no_internet))
        } ?: return Reply(texts.getString(R.string.reply_no_place, spoken))
        return Reply(describe(forecast, command.day, texts), listOf(forecast.source))
    }

    private fun describe(forecast: Forecast, wanted: LocalDate?, texts: Resources): String {
        fun sky(code: Int) = texts.getStringArray(R.array.sky)[Forecast.sky(code)]
        val today = LocalDate.now()
        val day = forecast.days.firstOrNull { it.date == (wanted ?: today) } ?: return texts.getString(R.string.reply_no_forecast)
        val range = texts.getString(R.string.weather_day, sky(day.code), day.low, day.high, day.rain)
        if (wanted != null) return "${forecast.place}, ${dayName(day.date, texts)}: $range"
        return texts.getString(R.string.weather_now, forecast.place, forecast.temperature, sky(forecast.code), forecast.feelsLike) + " " +
            "${dayName(today, texts).replaceFirstChar(Char::uppercase)}: $range"
    }

    private fun day(at: LocalDateTime, texts: Resources) = texts.getString(R.string.day_at_time, dayName(at.toLocalDate(), texts), time(at.toLocalTime()))

    private fun dayName(date: LocalDate, texts: Resources): String {
        val today = LocalDate.now()
        return when (date) {
            today -> texts.getString(R.string.today)
            today.plusDays(1) -> texts.getString(R.string.tomorrow)
            else -> DateTimeFormatter.ofPattern("EEEE, d. MMMM", locale(texts)).format(date)
        }
    }

    private fun time(at: LocalTime): String =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(app)) "H:mm" else "h:mm a", Locale.ENGLISH).format(at)

    private fun duration(seconds: Long): String =
        if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)

    private fun locale(texts: Resources): Locale = texts.configuration.locales[0]

    private companion object {
        const val CALL_DELAY = 4
    }
}

/** The city that the time zone of the phone is named after, until the user enters their own. */
fun homeCity(language: Language): String {
    val locale = ULocale(if (language == Language.Serbian) "sr_Latn" else "en")
    return TimeZoneNames.getInstance(locale).getExemplarLocationName(TimeZone.getDefault().id) ?: "Beograd"
}
