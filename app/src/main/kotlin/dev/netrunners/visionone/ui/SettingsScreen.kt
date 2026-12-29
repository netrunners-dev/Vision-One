package dev.netrunners.visionone.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.ai.ModelOption
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.phone.appName
import kotlinx.coroutines.launch

@Composable
fun SettingsPage(graph: Graph) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val allowed = notificationAccess()
    fun update(change: (Settings) -> Settings) {
        scope.launch { graph.settings.update(change) }
    }
    Column(
        Modifier.fillMaxSize().fadingEdges().verticalScroll(rememberScrollState()).padding(horizontal = 25.dp).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PageTitle(stringResource(R.string.settings))
        Panel {
            Label(stringResource(R.string.display))
            Brightness(settings.brightness) { value -> update { it.copy(brightness = value) } }
            Text(stringResource(R.string.screen_off), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (seconds in listOf(0, 10, 30, 60)) {
                    val name = if (seconds == 0) stringResource(R.string.never) else stringResource(R.string.seconds, seconds)
                    Choice(name, settings.screenOffSeconds == seconds, Modifier.weight(1f)) { update { it.copy(screenOffSeconds = seconds) } }
                }
            }
            HorizontalDivider(color = Red)
            SwitchRow(stringResource(R.string.mirror), settings.mirror, stringResource(R.string.mirror_hint)) { on -> update { it.copy(mirror = on) } }
            SwitchRow(stringResource(R.string.rotate), settings.rotated) { on -> update { it.copy(rotated = on) } }
        }
        Panel {
            if (!allowed) return@Panel NotificationAccess()
            Label(stringResource(R.string.notifications))
            SwitchRow(stringResource(R.string.notifications_show), settings.notifications, stringResource(R.string.notifications_on_hint)) { on ->
                update { it.copy(notifications = on) }
            }
            if (settings.seenApps.isEmpty() || !settings.notifications) return@Panel
            HorizontalDivider(color = Red)
            for ((name, source) in settings.seenApps.map { context.appName(it) to it }.sortedBy { it.first.lowercase() }) {
                SwitchRow(name, source !in settings.mutedApps) { on ->
                    update { it.copy(mutedApps = if (on) it.mutedApps - source else it.mutedApps + source) }
                }
            }
        }
        Panel {
            val engine = graph.controller.engine
            Label(stringResource(R.string.ai))
            Hint(stringResource(if (engine.available) R.string.ai_hint else R.string.engine_unavailable, engine.name))
            Models(stringResource(R.string.speech_model), engine.speechModels, settings.speechModel) { id -> update { it.copy(speechModel = id) } }
            HorizontalDivider(color = Red)
            Models(stringResource(R.string.assistant_model), engine.assistantModels, settings.assistantModel) { id ->
                update { it.copy(assistantModel = id) }
            }
            HorizontalDivider(color = Red)
            SwitchRow(stringResource(R.string.cyrillic), settings.cyrillic) { on -> update { it.copy(cyrillic = on) } }
        }
        Panel {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Version(stringResource(R.string.app_version), appVersion(), Modifier.weight(1f))
                Version(stringResource(R.string.firmware_version), (link as? LinkState.Connected)?.info?.firmware ?: "–", Modifier.weight(1f))
            }
            if (link == LinkState.Off) return@Panel
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton({ GlassesService.disconnect(context) }, Modifier.weight(1f)) { FitText(stringResource(R.string.disconnect)) }
                Button({ scope.launch { graph.glasses.forget() } }, Modifier.weight(1f)) { FitText(stringResource(R.string.forget)) }
            }
        }
    }
}

/** A version on a white sign, with a small red word above it. */
@Composable
private fun Version(title: String, version: String, modifier: Modifier) = Column(modifier, Arrangement.spacedBy(6.dp)) {
    FitText(title, Modifier.fillMaxWidth(), Red, MaterialTheme.typography.titleSmall, TextAlign.Center)
    WhiteSign(version)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Brightness(saved: Int, onChange: (Int) -> Unit) = Column {
    var value by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    Row {
        Text(stringResource(R.string.brightness), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(R.string.battery, value.toInt()), style = MaterialTheme.typography.titleSmall)
    }
    Slider(
        value, { value = it }, valueRange = 5f..100f, onValueChangeFinished = { onChange(value.toInt()) },
        thumb = { Box(Modifier.size(25.dp).background(White, CircleShape)) },
        track = { BlockBar((value - 5) / 95) },
    )
}

@Composable
private fun Models(title: String, models: List<ModelOption>, chosen: String?, onChoose: (String) -> Unit) = Column {
    Text(title, Modifier.padding(bottom = 4.dp), color = Red, style = MaterialTheme.typography.titleSmall)
    val current = models.firstOrNull { it.id == chosen } ?: models.firstOrNull()
    for (model in models) RadioRow(model.name, model == current, stringResource(R.string.megabytes, model.megabytes)) { onChoose(model.id) }
}
