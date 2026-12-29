package dev.netrunners.visionone

import android.app.Activity
import android.app.Application
import android.text.format.DateFormat
import android.util.Log
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.glasses.Preview
import dev.netrunners.visionone.phone.MusicRelay
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.session.Controller
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class VisionOneApp : Application() {
    /** Lazy, because the AI worker process also creates this class and needs none of it. */
    val graph by lazy { Graph(this) }
}

/** The parts of the app that live as long as its process. */
class Graph(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app.settingsFile, scope)
    val preview = Preview()
    val glasses = createGlasses(app, scope, settings)
    val controller = Controller(
        scope, glasses, createEngine(app), settings, ::createMicrophone, preview::send,
        time = {
            val now = System.currentTimeMillis()
            PhoneMessage.Time(now / 1000, TimeZone.getDefault().getOffset(now) / 60_000, DateFormat.is24HourFormat(app))
        },
        serbian = { app.resources.configuration.locales[0].language == "sr" },
        log = { Log.w("VisionOne", it) },
    )
    val music = MusicRelay(app, controller)

    init {
        scope.launch {
            glasses.state.collect { preview.setBattery((it as? LinkState.Connected)?.status?.batteryPercent) }
        }
    }

    /** Connects to glasses that were paired before. */
    fun reconnect(activity: Activity) {
        if (glasses.state.value != LinkState.Off || !GlassesService.canConnect(activity)) return
        scope.launch(Dispatchers.Main) { if (settings.current().address != null) GlassesService.connect(activity) }
    }
}
