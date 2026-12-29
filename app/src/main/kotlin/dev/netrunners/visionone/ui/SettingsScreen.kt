package dev.netrunners.visionone.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
fun SettingsScreen(graph: Graph, onBack: () -> Unit) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    fun update(change: (Settings) -> Settings) {
        scope.launch { graph.settings.update(change) }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Glyph(R.drawable.ic_back, stringResource(R.string.back)) }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel {
                Text(stringResource(R.string.display), style = MaterialTheme.typography.titleMedium)
                Brightness(settings.brightness) { value -> update { it.copy(brightness = value) } }
                Text(stringResource(R.string.screen_off))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (seconds in listOf(0, 10, 30, 60)) {
                        FilterChip(settings.screenOffSeconds == seconds, { update { it.copy(screenOffSeconds = seconds) } }, {
                            Text(if (seconds == 0) stringResource(R.string.never) else stringResource(R.string.seconds, seconds))
                        })
                    }
                }
                SwitchRow(stringResource(R.string.mirror), settings.mirror, stringResource(R.string.mirror_hint)) { on -> update { it.copy(mirror = on) } }
                SwitchRow(stringResource(R.string.rotate), settings.rotated) { on -> update { it.copy(rotated = on) } }
            }
            Panel {
                val engine = graph.controller.engine
                Text(stringResource(R.string.ai), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(if (engine.available) R.string.ai_hint else R.string.engine_unavailable, engine.name))
                Models(stringResource(R.string.speech_model), engine.speechModels, settings.speechModel) { id -> update { it.copy(speechModel = id) } }
                Models(stringResource(R.string.assistant_model), engine.assistantModels, settings.assistantModel) { id ->
                    update { it.copy(assistantModel = id) }
                }
                SwitchRow(stringResource(R.string.cyrillic), settings.cyrillic) { on -> update { it.copy(cyrillic = on) } }
            }
            if (settings.seenApps.isNotEmpty()) Panel {
                Text(stringResource(R.string.apps), style = MaterialTheme.typography.titleMedium)
                for ((name, source) in settings.seenApps.map { context.appName(it) to it }.sortedBy { it.first.lowercase() }) {
                    SwitchRow(name, source !in settings.mutedApps) { on ->
                        update { it.copy(mutedApps = if (on) it.mutedApps - source else it.mutedApps + source) }
                    }
                }
            }
            if (link != LinkState.Off) Panel {
                Text(stringResource(R.string.glasses), style = MaterialTheme.typography.titleMedium)
                (link as? LinkState.Connected)?.let { Hint(stringResource(R.string.firmware, it.info.firmware)) }
                Row {
                    TextButton({ GlassesService.disconnect(context) }) { Text(stringResource(R.string.disconnect)) }
                    TextButton({ scope.launch { graph.glasses.forget() } }) {
                        Text(stringResource(R.string.forget), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun Brightness(saved: Int, onChange: (Int) -> Unit) {
    var value by remember(saved) { mutableFloatStateOf(saved.toFloat()) }
    Row {
        Text(stringResource(R.string.brightness), Modifier.weight(1f))
        Hint(stringResource(R.string.battery, value.toInt()))
    }
    Slider(value, { value = it }, valueRange = 5f..100f, onValueChangeFinished = { onChange(value.toInt()) })
}

@Composable
private fun Models(title: String, models: List<ModelOption>, chosen: String?, onChoose: (String) -> Unit) = Column {
    Text(title, Modifier.padding(bottom = 4.dp))
    val current = models.firstOrNull { it.id == chosen } ?: models.firstOrNull()
    for (model in models) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(model == current, role = Role.RadioButton) { onChoose(model.id) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(model == current, { onChoose(model.id) })
            Text(model.name, Modifier.weight(1f))
            Hint(stringResource(R.string.megabytes, model.megabytes), Modifier.padding(end = 8.dp))
        }
    }
}
