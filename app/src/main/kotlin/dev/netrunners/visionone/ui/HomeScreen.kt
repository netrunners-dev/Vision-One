package dev.netrunners.visionone.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.EngineActivity
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.label
import dev.netrunners.visionone.protocol.Mode
import kotlinx.coroutines.delay

@Composable
fun VisionOneScreen(graph: Graph) {
    var settings by rememberSaveable { mutableStateOf(false) }
    BackHandler(settings) { settings = false }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        AnimatedContent(settings, label = "screen") { open ->
            if (open) SettingsScreen(graph) { settings = false } else HomeScreen(graph) { settings = true }
        }
    }
}

@Composable
private fun HomeScreen(graph: Graph, onSettings: () -> Unit) {
    val controller = graph.controller
    val mode by controller.mode.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header(graph, onSettings)
        GlassesPreview(graph.preview)
        ModeBar(mode, controller::show)
        Status(graph)
        Box(Modifier.weight(1f)) {
            AnimatedContent(mode, label = "mode") {
                when (it) {
                    Mode.Clock -> ClockPane(graph)
                    Mode.Captions -> CaptionsPane(graph)
                    Mode.Assistant -> AssistantPane(graph)
                    Mode.Music -> MusicPane(graph)
                }
            }
        }
    }
}

@Composable
private fun Header(graph: Graph, onSettings: () -> Unit) {
    val context = LocalContext.current
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val connect = rememberPermissionGate(GlassesService.CONNECT_PERMISSIONS, listOf(Manifest.permission.POST_NOTIFICATIONS))
    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Vision One", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val color = when (link) {
                    is LinkState.Connected -> MaterialTheme.colorScheme.onSurface
                    LinkState.Off -> MaterialTheme.colorScheme.outline
                    LinkState.BluetoothOff, LinkState.PairAgain -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Box(Modifier.size(8.dp).background(color, CircleShape))
                val battery = (link as? LinkState.Connected)?.status?.batteryPercent
                Hint(stringResource(link.label()) + if (battery != null) " · " + stringResource(R.string.battery, battery) else "")
            }
        }
        if (link == LinkState.Off) {
            Button({ connect { GlassesService.connect(context) } }) { Text(stringResource(R.string.connect)) }
        } else if (link !is LinkState.Connected) {
            TextButton({ GlassesService.disconnect(context) }) { Text(stringResource(R.string.cancel)) }
        }
        IconButton(onSettings) { Glyph(R.drawable.ic_settings, stringResource(R.string.settings)) }
    }
}

private enum class ModeButton(val mode: Mode, @param:DrawableRes val icon: Int, @param:StringRes val title: Int) {
    Clock(Mode.Clock, R.drawable.ic_clock, R.string.mode_clock),
    Captions(Mode.Captions, R.drawable.ic_captions, R.string.mode_captions),
    Assistant(Mode.Assistant, R.drawable.ic_assistant, R.string.mode_assistant),
    Music(Mode.Music, R.drawable.ic_music, R.string.mode_music),
}

@Composable
private fun ModeBar(current: Mode, onSelect: (Mode) -> Unit) = Row(
    Modifier.fillMaxWidth().selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    for (button in ModeButton.entries) {
        val selected = button.mode == current
        val back by animateColorAsState(
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer, label = "back",
        )
        val front by animateColorAsState(
            if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = "front",
        )
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(back)
                .selectable(selected, role = Role.Tab) { onSelect(button.mode) }
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Glyph(button.icon, null, tint = front)
            Text(stringResource(button.title), color = front, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/** Model downloads and errors, above the content of every mode. */
@Composable
private fun Status(graph: Graph) {
    val activity by graph.controller.engine.activity.collectAsStateWithLifecycle()
    val problem by graph.controller.problem.collectAsStateWithLifecycle()
    LaunchedEffect(problem) {
        if (problem == null) return@LaunchedEffect
        delay(10_000)
        graph.controller.problem.value = null
    }
    when (val now = activity) {
        is EngineActivity.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(stringResource(R.string.downloading, now.name, now.percent))
            LinearProgressIndicator({ now.percent / 100f }, Modifier.fillMaxWidth())
        }
        is EngineActivity.Loading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(stringResource(R.string.loading, now.name))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        EngineActivity.Idle -> problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun EmptyState(@DrawableRes icon: Int, text: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
) {
    Glyph(icon, null, Modifier.size(40.dp), MaterialTheme.colorScheme.outline)
    Spacer(Modifier.height(12.dp))
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}
