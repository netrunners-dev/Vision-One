package dev.netrunners.visionone.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.ai.ModelOption
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.phone.appName
import dev.netrunners.visionone.phone.homeCity
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.GlassesMessage.Look
import dev.netrunners.visionone.protocol.PhoneMessage
import kotlinx.coroutines.launch

@Composable
fun SettingsPage(graph: Graph) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val allowed = notificationAccess()
    val info = (link as? LinkState.Connected)?.info
    fun update(change: (Settings) -> Settings) {
        scope.launch { graph.settings.update(change) }
    }
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .fadingEdges(top = if (scroll.canScrollBackward) 16.dp else 0.dp, bottom = 0.dp)
            .verticalScroll(scroll)
            .navigationBarsPadding()
            .padding(bottom = Space.Edge),
        Arrangement.spacedBy(Space.Gap),
    ) {
        Section(stringResource(R.string.display)) {
            Brightness(settings.brightness) { value -> update { it.copy(brightness = value) } }
            Text(stringResource(R.string.screen_off), style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.selectableGroup(), Arrangement.spacedBy(6.dp)) {
                for (seconds in listOf(0, 10, 30, 60)) {
                    val name = if (seconds == 0) stringResource(R.string.never) else stringResource(R.string.seconds, seconds)
                    Choice(name, settings.screenOff(info) == seconds, Modifier.weight(1f)) { update { it.copy(screenOffSeconds = seconds) } }
                }
            }
            SwitchRow(stringResource(R.string.mirror), settings.mirror, stringResource(R.string.mirror_hint)) { on -> update { it.copy(mirror = on) } }
            SwitchRow(stringResource(R.string.rotate), settings.rotated) { on -> update { it.copy(rotated = on) } }
        }
        if (allowed) Section(stringResource(R.string.notifications)) {
            SwitchRow(stringResource(R.string.notifications_show), settings.notifications, stringResource(R.string.notifications_on_hint)) { on ->
                update { it.copy(notifications = on) }
            }
            SwitchRow(stringResource(R.string.navigation), settings.navigation, stringResource(R.string.navigation_hint)) { on -> update { it.copy(navigation = on) } }
            if (!settings.notifications) return@Section
            for ((name, source) in settings.seenApps.map { context.appName(it) to it }.sortedBy { it.first.lowercase() }) {
                SwitchRow(name, source !in settings.mutedApps) { on ->
                    update { it.copy(mutedApps = if (on) it.mutedApps - source else it.mutedApps + source) }
                }
            }
        } else {
            AccessTile()
        }
        if (info?.hasMicrophone == true) GlassesMicrophone(graph, info, settings, ::update)
        (link as? LinkState.Connected)?.takeIf { it.info.hasMotion }?.let { Gestures(graph, it.look, settings, ::update) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) Section(stringResource(R.string.on_the_phone)) {
            SwitchRow(stringResource(R.string.live), settings.live, stringResource(R.string.live_hint)) { on -> update { it.copy(live = on) } }
        }
        Section(stringResource(R.string.mode_assistant)) {
            SwitchRow(stringResource(R.string.internet), settings.internet, stringResource(R.string.internet_hint)) { on -> update { it.copy(internet = on) } }
            if (!settings.internet) return@Section
            Entry(stringResource(R.string.city), settings.city, homeCity(settings.spokenByUser)) { text -> update { it.copy(city = text) } }
            Entry(stringResource(R.string.search_key), settings.searchKey, "tvly-…") { text -> update { it.copy(searchKey = text) } }
            Hint(stringResource(R.string.search_key_hint))
        }
        Section(stringResource(R.string.ai)) {
            val engine = graph.controller.engine
            Hint(stringResource(if (engine.available) R.string.ai_hint else R.string.engine_unavailable, engine.name))
            Hint(stringResource(R.string.models_hint))
            Models(stringResource(R.string.speech_model), engine.speechModels, settings.speechModel) { id -> update { it.copy(speechModel = id) } }
            Models(stringResource(R.string.assistant_model), engine.assistantModels, settings.assistantModel) { id -> update { it.copy(assistantModel = id) } }
            SwitchRow(stringResource(R.string.cyrillic), settings.cyrillic) { on -> update { it.copy(cyrillic = on) } }
        }
        Section(stringResource(R.string.about)) {
            Fact(stringResource(R.string.app_version), appVersion())
            Fact(stringResource(R.string.firmware_version), info?.firmware ?: "–")
            if (link != LinkState.Off) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BlockButton(stringResource(R.string.disconnect), Modifier.weight(1f), Black) { GlassesService.disconnect(context) }
                BlockButton(stringResource(R.string.forget), Modifier.weight(1f)) { scope.launch { graph.glasses.forget() } }
            }
        }
        Creators()
    }
}

/** For glasses that can listen: the wake word, and what else their microphone is for. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlassesMicrophone(graph: Graph, info: GlassesMessage.Info, settings: Settings, update: ((Settings) -> Settings) -> Unit) = Section(stringResource(R.string.glasses)) {
    val chosen = if (settings.wakeWord == Settings.NO_WAKE_WORD) null else info.wakeWords.firstOrNull { it == settings.wakeWord } ?: info.wakeWords.firstOrNull()
    Text(stringResource(R.string.wake_word), style = MaterialTheme.typography.bodyLarge)
    FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
        for (word in info.wakeWords) Choice(word, word == chosen) { update { it.copy(wakeWord = word) } }
        Choice(stringResource(R.string.wake_word_off), chosen == null) { update { it.copy(wakeWord = Settings.NO_WAKE_WORD) } }
    }
    if (chosen != null) Hint(stringResource(R.string.wake_word_hint, chosen))
    SwitchRow(stringResource(R.string.glasses_microphone), settings.glassesMicrophone, stringResource(R.string.glasses_microphone_hint)) { on ->
        update { it.copy(glassesMicrophone = on) }
    }
    InPocket(graph, settings, update)
}

/** For glasses with a motion sensor. */
@Composable
private fun Gestures(graph: Graph, look: Look, settings: Settings, update: ((Settings) -> Settings) -> Unit) = Section(stringResource(R.string.gestures)) {
    SwitchRow(stringResource(R.string.double_tap), settings.doubleTap, stringResource(R.string.double_tap_hint)) { on -> update { it.copy(doubleTap = on) } }
    LookUp(look, settings.lookUp, { on -> update { it.copy(lookUp = on) } }) { on -> graph.glasses.send(PhoneMessage.LearnLook(on)) }
    SwitchRow(stringResource(R.string.nod), settings.nod, stringResource(R.string.nod_hint)) { on -> update { it.copy(nod = on) } }
    SwitchRow(stringResource(R.string.taken_off), settings.takenOff, stringResource(R.string.taken_off_hint)) { on -> update { it.copy(takenOff = on) } }
    SwitchRow(stringResource(R.string.count_steps), settings.steps, stringResource(R.string.count_steps_hint)) { on -> update { it.copy(steps = on) } }
}

/** The glasses have to see once how the wearer looks up, and show the same instructions. */
@Composable
private fun LookUp(look: Look, on: Boolean, onChange: (Boolean) -> Unit, learn: (Boolean) -> Unit) {
    val learning = look == Look.Straight || look == Look.Up
    val hint = when (look) {
        Look.Unknown -> R.string.look_up_unknown
        Look.Straight -> R.string.look_up_straight
        Look.Up -> R.string.look_up_now
        Look.Known -> R.string.look_up_hint
        Look.Failed -> R.string.look_up_failed
    }
    SwitchRow(stringResource(R.string.look_up), on, stringResource(hint)) {
        onChange(it)
        if (it && look != Look.Known) learn(true) else if (!it && learning) learn(false)
    }
    val label = if (learning) R.string.cancel else if (look == Look.Known) R.string.look_up_again else R.string.look_up_learn
    if (on) BlockButton(stringResource(label), color = Black) { learn(!learning) }
}

/** One question from Android, once. Without it nobody can answer calls, set alarms or open apps from the glasses while the phone is locked. */
@Composable
private fun InPocket(graph: Graph, settings: Settings, update: ((Settings) -> Settings) -> Unit) {
    var allowed by remember { mutableStateOf(graph.association.exists) }
    LifecycleResumeEffect(Unit) {
        allowed = graph.association.exists
        onPauseOrDispose {}
    }
    val question = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { allowed = graph.association.exists }
    if (allowed && graph.association.calls) {
        SwitchRow(stringResource(R.string.loud_in_pocket), settings.loudInPocket, stringResource(R.string.loud_in_pocket_hint)) { on ->
            update { it.copy(loudInPocket = on) }
        }
    }
    val address = settings.address
    if (allowed || address == null || !graph.association.possible) return
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.in_pocket), style = MaterialTheme.typography.bodyLarge)
            Hint(stringResource(R.string.in_pocket_hint))
        }
        BlockButton(stringResource(R.string.allow), color = White) {
            graph.association.request(address) { question.launch(IntentSenderRequest.Builder(it).build()) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) = Tile(Modifier.fillMaxWidth(), arrangement = Arrangement.spacedBy(14.dp)) {
    Label(title)
    content()
}

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth()) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Hint(value)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Brightness(saved: Int, onChange: (Int) -> Unit) = Column {
    var value by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    Fact(stringResource(R.string.brightness), stringResource(R.string.battery, value.toInt()))
    Slider(
        value, { value = it }, valueRange = 5f..100f, onValueChangeFinished = { onChange(value.toInt()) },
        thumb = { Box(Modifier.size(16.dp, 28.dp).background(White, KeyShape)) },
        track = { BlockBar((value - 5) / 95) },
    )
}

@Composable
private fun Models(title: String, models: List<ModelOption>, chosen: String?, onChoose: (String) -> Unit) = Column(Modifier.selectableGroup()) {
    FitText(title, Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
    val current = models.firstOrNull { it.id == chosen } ?: models.firstOrNull()
    for (model in models) RadioRow(model.name, model == current, stringResource(R.string.megabytes, model.megabytes)) { onChoose(model.id) }
}

/** A short text that is saved while it is typed. */
@Composable
private fun Entry(title: String, saved: String, example: String, onChange: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    var text by rememberSaveable { mutableStateOf(saved) }
    Text(title, style = MaterialTheme.typography.bodyLarge)
    BasicTextField(
        text, { text = it; onChange(it.trim()) }, Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = White), singleLine = true, cursorBrush = SolidColor(Red),
    ) { field ->
        Box(Modifier.background(Black, KeyShape).padding(horizontal = 14.dp, vertical = 12.dp)) {
            if (text.isEmpty()) Hint(example)
            field()
        }
    }
}

private enum class Place(val title: String, @param:DrawableRes val icon: Int, val address: String) {
    Instagram("Instagram", R.drawable.ic_instagram, "https://www.instagram.com/netrunners_dev/"),
    X("X", R.drawable.ic_x, "https://x.com/netrunners_dev"),
    GitHub("GitHub", R.drawable.ic_github, "https://github.com/netrunners-dev"),
    Mail("Email", R.drawable.ic_mail, "mailto:netrunners.work@gmail.com"),
}

/** Who made it, and where to find them. */
@Composable
private fun Creators() = Tile(Modifier.fillMaxWidth(), Red, arrangement = Arrangement.spacedBy(16.dp)) {
    val context = LocalContext.current
    FitText(stringResource(R.string.made_by), style = MaterialTheme.typography.titleSmall)
    Box(Modifier.fillMaxWidth().background(Black, KeyShape).padding(horizontal = 20.dp, vertical = 18.dp)) {
        Image(painterResource(R.drawable.logo_netrunners), "Netrunners", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (place in Place.entries) Key(place.icon, place.title, Modifier.weight(1f), White, Red, 56.dp) { context.open(place.address) }
    }
}

private fun Context.open(address: String) = try {
    startActivity(Intent(if (address.startsWith("mailto:")) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, address.toUri()))
} catch (_: ActivityNotFoundException) {
    // No browser or mail app. There is nothing to open the address with.
}

@Composable
private fun appVersion(): String {
    val context = LocalContext.current
    return remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
}
