package dev.netrunners.visionone

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.text.format.DateFormat
import android.util.Log
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.glasses.Preview
import dev.netrunners.visionone.glasses.Program
import dev.netrunners.visionone.phone.Association
import dev.netrunners.visionone.phone.Calls
import dev.netrunners.visionone.phone.MusicRelay
import dev.netrunners.visionone.phone.Permissions
import dev.netrunners.visionone.phone.PhoneActions
import dev.netrunners.visionone.phone.Reminders
import dev.netrunners.visionone.phone.covered
import dev.netrunners.visionone.phone.ongoingCalls
import dev.netrunners.visionone.phone.showLive
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.session.Controller
import dev.netrunners.visionone.session.Steps
import dev.netrunners.visionone.session.stepsFile
import dev.netrunners.visionone.web.Web
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class VisionOneApp : Application() {
    private val parts = lazy { Graph(this) }

    /** Lazy, because the AI worker process also creates this class and needs none of it. */
    val graph by parts

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (parts.isInitialized()) graph.controller.languageChanged()
    }
}

fun phoneTime(context: Context): PhoneMessage.Time {
    val now = System.currentTimeMillis()
    return PhoneMessage.Time(now / 1000, TimeZone.getDefault().getOffset(now) / 60_000, DateFormat.is24HourFormat(context))
}

private fun phoneLanguages() = Resources.getSystem().configuration.locales.let { list -> List(list.size()) { list[it].language } }

/** The parts of the app that live as long as its process. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app.settingsFile, scope, homeLanguage(phoneLanguages(), TimeZone.getDefault().id))
    val preview = Preview()

    /** Always shows the clock, for the card among the notifications. */
    val clock by lazy { Preview() }
    val glasses = createGlasses(app, scope, settings)
    val permissions = Permissions(app)
    val association = Association(app)
    val calls = Calls(scope, covered(app), ongoingCalls) { settings.current().loudInPocket }
    val reminders = Reminders(app, scope) { controller.notification("", app.getString(R.string.reminder), it.what) }
    val steps = Steps(app.stepsFile, scope)
    private val web = Web()
    val phone = PhoneActions(app, scope, settings, permissions, association, calls, reminders, web, { music }, { controller }, { endNavigation })
    val controller: Controller = Controller(
        scope, glasses, createEngine(app), settings, steps, phone, web, ::createMicrophone, preview::send,
        time = { phoneTime(app) },
        serbian = { app.serbian },
        log = { Log.w("VisionOne", it) },
    )
    val music: MusicRelay = MusicRelay(app, controller)

    /** The package of a navigation app that is under way, but does not say where to turn. */
    val hidesTurns = MutableStateFlow<String?>(null)

    /** The button of the maps that ends their navigation. */
    @Volatile
    var endNavigation: PendingIntent? = null

    /** A newer program for the connected glasses, when the app has one. */
    val newProgram: StateFlow<Program?> = glasses.state
        .map { (it as? LinkState.Connected)?.info }
        .distinctUntilChanged()
        .map { info -> info?.let { Program.forBoard(it.board, app.assets) }?.takeIf { it.replaces(info) } }
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            glasses.state.collect { preview.setBattery((it as? LinkState.Connected)?.status?.batteryPercent) }
        }
        scope.launch { showLive(app, glasses.state, controller.onGlasses, controller.timer, settings.settings) }
    }

    /** Connects to glasses that were paired before. */
    fun reconnect(activity: Activity) {
        if (glasses.state.value != LinkState.Off || !GlassesService.canConnect(activity)) return
        scope.launch(Dispatchers.Main) { if (settings.current().address != null) GlassesService.connect(activity) }
    }
}
