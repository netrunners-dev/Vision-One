package dev.netrunners.visionone.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.phone.NotificationRelay
import dev.netrunners.visionone.session.CaptionLine
import dev.netrunners.visionone.session.Phase
import dev.netrunners.visionone.session.RunningTimer
import dev.netrunners.visionone.session.TimerRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ClockPane(graph: Graph) {
    val timer by graph.controller.timer.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(NotificationRelay.isAllowed(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationRelay.isAllowed(context)
        onPauseOrDispose {}
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(Modifier.animateContentSize()) {
            Text(stringResource(R.string.timer), style = MaterialTheme.typography.titleMedium)
            val running = timer
            if (running != null) {
                RunningTimerRow(running, graph.controller::cancelTimer)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (minutes in listOf(1, 5, 10, 30)) {
                        FilledTonalButton(
                            { graph.controller.startTimer(TimerRequest(minutes * 60L)) },
                            Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                        ) { Text(stringResource(R.string.timer_minutes, minutes), maxLines = 1) }
                    }
                }
            }
        }
        Panel {
            if (allowed) {
                SwitchRow(stringResource(R.string.notifications), settings.notifications, stringResource(R.string.notifications_on_hint)) { on ->
                    scope.launch { graph.settings.update { it.copy(notifications = on) } }
                }
            } else {
                Text(stringResource(R.string.notifications), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(R.string.notifications_off_hint))
                FilledTonalButton({ context.openNotificationAccess() }) { Text(stringResource(R.string.allow)) }
            }
        }
    }
}

@Composable
private fun RunningTimerRow(timer: RunningTimer, onCancel: () -> Unit) {
    var left by remember(timer) { mutableLongStateOf(timer.left.inWholeSeconds) }
    LaunchedEffect(timer) {
        while (true) {
            left = timer.left.inWholeSeconds.coerceAtLeast(0)
            delay(200)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(clock(left + 1), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
        TextButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
    LinearProgressIndicator({ left.toFloat() / timer.request.seconds }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
}

@Composable
fun CaptionsPane(graph: Graph) {
    val controller = graph.controller
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val lines by controller.captions.lines.collectAsStateWithLifecycle()
    val listening by controller.listening.collectAsStateWithLifecycle()
    val needed = stringResource(R.string.microphone_needed)
    val microphone = rememberPermissionGate(listOf(Manifest.permission.RECORD_AUDIO)) { controller.problem.value = needed }

    if (!controller.engine.available) return EmptyState(R.drawable.ic_captions, stringResource(R.string.engine_unavailable))

    /** The new languages apply at once, also while listening. */
    fun change(update: (dev.netrunners.visionone.Settings) -> dev.netrunners.visionone.Settings) {
        scope.launch {
            graph.settings.update(update)
            if (listening) controller.startCaptions()
        }
    }
    Column(Modifier.fillMaxSize().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val target = if (settings.spoken == Language.English) Language.Serbian else Language.English
        Row(verticalAlignment = Alignment.CenterVertically) {
            LanguageLabel(stringResource(R.string.they_speak), settings.spoken, Modifier.weight(1f))
            IconButton({ change { it.copy(spoken = target) } }) { Glyph(R.drawable.ic_swap, stringResource(R.string.swap_languages)) }
            LanguageLabel(stringResource(R.string.you_read), if (settings.translate) target else settings.spoken, Modifier.weight(1f))
            FilterChip(settings.translate, { change { it.copy(translate = !it.translate) } }, { Text(stringResource(R.string.translate)) })
        }
        if (lines.isEmpty()) {
            EmptyState(R.drawable.ic_captions, stringResource(if (listening) R.string.listening else R.string.captions_hint), Modifier.weight(1f))
        } else {
            CaptionList(lines, Modifier.weight(1f))
        }
        if (listening) {
            FilledTonalButton(controller::stopWork, Modifier.fillMaxWidth().height(56.dp)) {
                Glyph(R.drawable.ic_stop, null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.stop))
            }
        } else {
            Button(
                {
                    microphone {
                        GlassesService.listen(context)
                        controller.startCaptions()
                    }
                },
                Modifier.fillMaxWidth().height(56.dp),
            ) {
                Glyph(R.drawable.ic_mic, null, Modifier.padding(end = 8.dp), MaterialTheme.colorScheme.onPrimary)
                Text(stringResource(R.string.start_captions))
            }
        }
    }
}

@Composable
private fun LanguageLabel(title: String, language: Language, modifier: Modifier) = Column(modifier) {
    Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
    Text(language.title(), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun CaptionList(lines: List<CaptionLine>, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(lines) { state.animateScrollToItem(lines.lastIndex) }
    LazyColumn(modifier.fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(lines, { it.id }) { line ->
            Column(Modifier.animateItem()) {
                val translation = line.translation
                if (translation != null) Text(translation, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Text(
                    line.text,
                    style = if (translation == null) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
                    color = if (line.final && translation == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun AssistantPane(graph: Graph) {
    val controller = graph.controller
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chat by controller.assistant.chat.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    var question by rememberSaveable { mutableStateOf("") }
    val needed = stringResource(R.string.microphone_needed)
    val microphone = rememberPermissionGate(listOf(Manifest.permission.RECORD_AUDIO)) { controller.problem.value = needed }
    val busy = chat.phase != Phase.Idle && chat.phase != Phase.Failed

    if (!controller.engine.available) return EmptyState(R.drawable.ic_assistant, stringResource(R.string.engine_unavailable))

    fun ask() {
        controller.ask(question)
        question = ""
    }
    Column(Modifier.fillMaxSize().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint(stringResource(R.string.i_speak))
            for (language in listOf(Language.Serbian, Language.English)) {
                FilterChip(settings.spokenByUser == language, {
                    scope.launch { graph.settings.update { it.copy(spokenByUser = language) } }
                }, { Text(language.title()) })
            }
            Box(Modifier.weight(1f), Alignment.CenterEnd) {
                if (chat.turns.isNotEmpty() && !busy) TextButton(controller.assistant::clear) { Text(stringResource(R.string.new_chat), maxLines = 1) }
            }
        }
        val state = rememberLazyListState()
        val waiting = when (chat.phase) {
            Phase.Listening -> chat.heard.ifEmpty { stringResource(R.string.listening) }
            Phase.Thinking -> stringResource(R.string.thinking)
            else -> null
        }
        LaunchedEffect(chat) { if (state.layoutInfo.totalItemsCount > 0) state.animateScrollToItem(state.layoutInfo.totalItemsCount - 1) }
        if (chat.turns.isEmpty() && waiting == null && chat.phase != Phase.Failed) {
            EmptyState(R.drawable.ic_assistant, stringResource(R.string.assistant_hint), Modifier.weight(1f))
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(chat.turns) { Bubble(it.text, it.fromUser) }
                if (waiting != null) item { Bubble(waiting, chat.phase == Phase.Listening, dim = true) }
                if (chat.phase == Phase.Failed) item { Text(chat.heard, color = MaterialTheme.colorScheme.error) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                question, { question = it }, Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.ask_hint)) },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { ask() }),
                trailingIcon = {
                    if (question.isNotBlank()) IconButton(::ask) { Glyph(R.drawable.ic_send, stringResource(R.string.send)) }
                },
            )
            FilledIconButton(
                {
                    if (busy) {
                        controller.stopWork()
                    } else {
                        microphone {
                            GlassesService.listen(context)
                            controller.listenForQuestion()
                        }
                    }
                },
                Modifier.size(56.dp),
            ) {
                Glyph(
                    if (busy) R.drawable.ic_stop else R.drawable.ic_mic,
                    stringResource(if (busy) R.string.stop else R.string.speak),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun Bubble(text: String, fromUser: Boolean, dim: Boolean = false) = Box(Modifier.fillMaxWidth(), if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        Modifier
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (fromUser) scheme.primaryContainer else scheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        color = if (dim) scheme.onSurfaceVariant else if (fromUser) scheme.onPrimaryContainer else scheme.onSurface,
    )
}

@Composable
fun MusicPane(graph: Graph) {
    val music by graph.controller.music.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = music
    if (now == null) {
        return Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            val allowed = NotificationRelay.isAllowed(context)
            EmptyState(R.drawable.ic_music, stringResource(if (allowed) R.string.music_hint else R.string.notifications_off_hint))
            if (!allowed) FilledTonalButton({ context.openNotificationAccess() }) { Text(stringResource(R.string.allow)) }
        }
    }
    val position by produceState(now.position, now) {
        while (now.playing && value < now.duration) {
            delay(1000)
            value++
        }
    }
    Panel {
        Text(now.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Hint(now.artist)
        if (now.duration > 0) {
            LinearProgressIndicator({ position.toFloat() / now.duration }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
            Row {
                Hint(clock(position.toLong()), Modifier.weight(1f))
                Hint(clock(now.duration.toLong()))
            }
        }
    }
}

fun clock(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun Context.openNotificationAccess() {
    val component: ComponentName = NotificationRelay.component(this)
    startActivity(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()),
    )
}
