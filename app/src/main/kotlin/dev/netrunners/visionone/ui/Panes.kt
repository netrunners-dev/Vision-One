package dev.netrunners.visionone.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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

/** The dark card of a mode. It fills the space above the navigation bar. */
@Composable
private fun ModePanel(content: @Composable ColumnScope.() -> Unit) =
    Panel(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp), content = content)

@Composable
private fun ModeHeader(title: String, content: @Composable RowScope.() -> Unit = {}) =
    Row(Modifier.height(40.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Label(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        content()
    }

@Composable
fun ClockPane(graph: Graph) {
    val timer by graph.controller.timer.collectAsStateWithLifecycle()
    val allowed = notificationAccess()
    val side = Modifier.padding(horizontal = 25.dp)
    Panel(side.animateContentSize()) {
        val running = timer
        if (running != null) {
            Countdown(running, graph.controller::cancelTimer)
        } else {
            Label(stringResource(R.string.timer))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (minutes in listOf(1, 5, 10, 30)) {
                    FilledTonalButton(
                        { graph.controller.startTimer(TimerRequest(minutes * 60L)) },
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) { FitText(stringResource(R.string.timer_minutes, minutes)) }
                }
            }
        }
    }
    if (!allowed) Panel(side) { NotificationAccess() }
}

@Composable
private fun Countdown(timer: RunningTimer, onCancel: () -> Unit) {
    var left by remember(timer) { mutableLongStateOf(timer.left.inWholeSeconds) }
    LaunchedEffect(timer) {
        while (true) {
            left = timer.left.inWholeSeconds.coerceAtLeast(0)
            delay(200)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(clock(left + 1), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
        FilledTonalButton(onCancel) { Text(stringResource(R.string.cancel)) }
    }
    BlockBar(left.toFloat() / timer.request.seconds)
}

@Composable
fun CaptionsPane(graph: Graph, compact: Boolean) {
    val controller = graph.controller
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val lines by controller.captions.lines.collectAsStateWithLifecycle()
    val listening by controller.listening.collectAsStateWithLifecycle()
    val needed = stringResource(R.string.microphone_needed)
    val microphone = rememberPermissionGate(listOf(Manifest.permission.RECORD_AUDIO)) { controller.problem.value = needed }

    if (!controller.engine.available) return ModePanel { EmptyState(stringResource(R.string.engine_unavailable), Modifier.weight(1f), R.drawable.ic_captions) }

    /** The new languages apply at once, also while listening. */
    fun change(update: (dev.netrunners.visionone.Settings) -> dev.netrunners.visionone.Settings) {
        scope.launch {
            graph.settings.update(update)
            if (listening) controller.startCaptions()
        }
    }
    ModePanel {
        val target = if (settings.spoken == Language.English) Language.Serbian else Language.English
        ModeHeader(stringResource(R.string.mode_captions)) {
            FitText(stringResource(R.string.translate), style = MaterialTheme.typography.titleSmall)
            Toggle(settings.translate, { on -> change { it.copy(translate = on) } })
        }
        // A small screen needs the room for the captions themselves.
        if (!compact || !listening && lines.isEmpty()) Row(verticalAlignment = Alignment.Bottom) {
            LanguageSign(stringResource(R.string.they_speak), settings.spoken, Modifier.weight(1f))
            IconButton({ change { it.copy(spoken = target) } }) { Glyph(R.drawable.ic_swap, stringResource(R.string.swap_languages)) }
            LanguageSign(stringResource(R.string.you_read), if (settings.translate) target else settings.spoken, Modifier.weight(1f))
        }
        when {
            lines.isNotEmpty() -> CaptionList(lines, Modifier.weight(1f))
            listening -> EmptyState(stringResource(R.string.listening), Modifier.weight(1f))
            else -> EmptyState(stringResource(R.string.captions_hint), Modifier.weight(1f), R.drawable.ic_captions)
        }
        val start = {
            microphone {
                GlassesService.listen(context)
                controller.startCaptions()
            }
        }
        val button = Modifier.fillMaxWidth().height(54.dp)
        if (listening) {
            FilledTonalButton(controller::stopWork, button) { IconText(R.drawable.ic_stop, stringResource(R.string.stop), Red) }
        } else {
            Button(start, button) { IconText(R.drawable.ic_mic, stringResource(R.string.start_captions), White) }
        }
    }
}

@Composable
private fun IconText(icon: Int, text: String, tint: Color) {
    Glyph(icon, null, Modifier.padding(end = 12.dp).size(22.dp), tint)
    FitText(text, style = MaterialTheme.typography.titleMedium)
}

/** A language on a white sign, with a small red word above it. */
@Composable
private fun LanguageSign(title: String, language: Language, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    FitText(title, Modifier.padding(bottom = 6.dp), Red, MaterialTheme.typography.labelMedium)
    WhiteSign(language.title())
}

@Composable
private fun CaptionList(lines: List<CaptionLine>, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(lines) { state.animateScrollToItem(lines.lastIndex) }
    LazyColumn(modifier.fillMaxWidth().fadingEdges(8.dp, 8.dp), state, PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items(lines, { it.id }) { line ->
            Column(Modifier.animateItem()) {
                val translation = line.translation
                val large = MaterialTheme.typography.bodyLarge.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize, lineHeight = 1.35.em)
                if (translation != null) Text(translation, color = Red, style = large)
                Text(
                    line.text,
                    color = if (line.final && translation == null) White else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (translation == null) large else MaterialTheme.typography.bodyMedium,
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
    val focus = LocalFocusManager.current
    var question by rememberSaveable { mutableStateOf("") }
    val needed = stringResource(R.string.microphone_needed)
    val microphone = rememberPermissionGate(listOf(Manifest.permission.RECORD_AUDIO)) { controller.problem.value = needed }
    val busy = chat.phase != Phase.Idle && chat.phase != Phase.Failed

    if (!controller.engine.available) return ModePanel { EmptyState(stringResource(R.string.engine_unavailable), Modifier.weight(1f), R.drawable.ic_assistant) }

    fun ask() {
        controller.ask(question)
        question = ""
        focus.clearFocus() // closes the keyboard, so the glasses are in view again
    }
    ModePanel {
        ModeHeader(stringResource(R.string.mode_assistant)) {
            if (chat.turns.isNotEmpty() && !busy) {
                TextButton(controller::newChat, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Glyph(R.drawable.ic_new, null, Modifier.padding(end = 8.dp).size(14.dp))
                    FitText(stringResource(R.string.new_chat), color = White)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.i_speak), Modifier.weight(1f), color = Red, style = MaterialTheme.typography.labelMedium)
            for (language in listOf(Language.Serbian, Language.English)) {
                Choice(language.title(), settings.spokenByUser == language) {
                    scope.launch { graph.settings.update { it.copy(spokenByUser = language) } }
                }
            }
        }
        val state = rememberLazyListState()
        LaunchedEffect(chat) { if (state.layoutInfo.totalItemsCount > 0) state.animateScrollToItem(state.layoutInfo.totalItemsCount - 1) }
        if (chat.turns.isEmpty() && !busy && chat.phase != Phase.Failed) {
            EmptyState(stringResource(R.string.assistant_hint), Modifier.weight(1f), R.drawable.ic_assistant)
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().fadingEdges(8.dp, 8.dp), state, PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(chat.turns) { Bubble(it.text, it.fromUser) }
                when (chat.phase) {
                    Phase.Listening -> item { Bubble(chat.heard.ifEmpty { stringResource(R.string.listening) }, true) }
                    Phase.Thinking -> item { Bubble(stringResource(R.string.thinking), false) }
                    Phase.Failed -> item { Text(chat.heard, color = Red) }
                    else -> {}
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                question, { question = it }, Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.ask_hint)) },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { ask() }),
                trailingIcon = {
                    if (question.isNotBlank()) IconButton(::ask) { Glyph(R.drawable.ic_send, stringResource(R.string.send), Modifier.size(20.dp), Red) }
                },
                colors = TextFieldDefaults.colors(
                    focusedTextColor = Ink, unfocusedTextColor = Ink,
                    focusedContainerColor = White, unfocusedContainerColor = White,
                    focusedPlaceholderColor = Ink.copy(alpha = 0.6f), unfocusedPlaceholderColor = Ink.copy(alpha = 0.6f),
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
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
                Glyph(if (busy) R.drawable.ic_stop else R.drawable.ic_mic, stringResource(if (busy) R.string.stop else R.string.speak))
            }
        }
    }
}

/** Questions are red, answers are white. The corner towards the speaker is sharp. */
@Composable
private fun Bubble(text: String, fromUser: Boolean) = Box(Modifier.fillMaxWidth(), if (fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
    val shape = RoundedCornerShape(24.dp, 24.dp, if (fromUser) 6.dp else 24.dp, if (fromUser) 24.dp else 6.dp)
    Text(
        text, Modifier.widthIn(max = 290.dp).background(if (fromUser) Red else White, shape).padding(horizontal = 17.dp, vertical = 11.dp),
        color = if (fromUser) White else Ink,
    )
}

@Composable
fun MusicPane(graph: Graph) {
    val music by graph.controller.music.collectAsStateWithLifecycle()
    val allowed = notificationAccess()
    val now = music
    ModePanel {
        ModeHeader(stringResource(R.string.mode_music))
        if (!allowed) return@ModePanel NotificationAccess()
        if (now == null) return@ModePanel EmptyState(stringResource(R.string.music_hint), Modifier.weight(1f), R.drawable.ic_music)
        val position by produceState(now.position, now) {
            while (now.playing && value < now.duration) {
                delay(1000)
                value++
            }
        }
        Equalizer(now.playing, 17, Modifier.fillMaxWidth().weight(1f).padding(bottom = 6.dp))
        Text(now.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(now.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (now.duration > 0) {
            BlockBar(position.toFloat() / now.duration)
            Row {
                Text(clock(position.toLong()), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(clock(now.duration.toLong()), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** Whether Android lets the app see notifications and music. Checked again when the user comes back. */
@Composable
fun notificationAccess(): Boolean {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(NotificationRelay.isAllowed(context)) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationRelay.isAllowed(context)
        onPauseOrDispose {}
    }
    return allowed
}

@Composable
fun ColumnScope.NotificationAccess() {
    val context = LocalContext.current
    Label(stringResource(R.string.notifications))
    Hint(stringResource(R.string.notifications_off_hint))
    FilledTonalButton({ context.openNotificationAccess() }, Modifier.align(Alignment.End)) { Text(stringResource(R.string.allow)) }
}

fun clock(seconds: Long): String {
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

private fun Context.openNotificationAccess() {
    val component: ComponentName = NotificationRelay.component(this)
    startActivity(
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString()),
    )
}
