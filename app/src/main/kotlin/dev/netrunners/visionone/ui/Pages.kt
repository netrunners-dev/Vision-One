package dev.netrunners.visionone.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.phone.NotificationRelay
import dev.netrunners.visionone.session.CaptionLine
import dev.netrunners.visionone.session.Choice
import dev.netrunners.visionone.session.Message
import dev.netrunners.visionone.session.Microphone
import dev.netrunners.visionone.session.MusicAction
import dev.netrunners.visionone.session.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything below the screen of the glasses. What the thumb needs is at the bottom. */
@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().padding(top = Space.Gap).navigationBarsPadding().padding(bottom = 12.dp), Arrangement.spacedBy(Space.Gap), content = content,
)

/** Asks for the phone's microphone when it is needed, and keeps the app alive while it listens. */
@Composable
fun rememberListen(graph: Graph): (() -> Unit) -> Unit {
    val context = LocalContext.current
    val needed = stringResource(R.string.microphone_needed)
    val microphone = rememberPermissionGate(listOf(Manifest.permission.RECORD_AUDIO)) { graph.controller.problem.value = needed }
    return { start ->
        if (graph.controller.nextMicrophone == Microphone.Glasses) {
            start()
        } else {
            microphone {
                GlassesService.listen(context)
                start()
            }
        }
    }
}

@Composable
fun TranslateSwitch(graph: Graph) {
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    Row(
        Modifier.clip(KeyShape).toggleable(settings.translate, role = Role.Switch) { on ->
            scope.launch { graph.settings.update { it.copy(translate = on) }; graph.controller.restartCaptions() }
        }.padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        FitText(stringResource(R.string.translate), style = MaterialTheme.typography.titleSmall)
        Toggle(settings.translate)
    }
}

@Composable
fun CaptionsPage(graph: Graph) = Page {
    val controller = graph.controller
    val scope = rememberCoroutineScope()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val lines by controller.captions.lines.collectAsStateWithLifecycle()
    val microphone by controller.microphone.collectAsStateWithLifecycle()
    val listening = microphone != null
    val listen = rememberListen(graph)
    if (!controller.engine.available) return@Page Empty(stringResource(R.string.engine_unavailable), Modifier.weight(1f))
    val other = if (settings.spoken == Language.English) Language.Serbian else Language.English
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.Gap), Alignment.CenterVertically) {
        LanguageSign(stringResource(R.string.they_speak), settings.spoken, Modifier.weight(1f))
        Key(R.drawable.ic_swap, stringResource(R.string.swap_languages), size = 56.dp, tint = Red) {
            scope.launch { graph.settings.update { it.copy(spoken = other) }; controller.restartCaptions() }
        }
        LanguageSign(stringResource(R.string.you_read), if (settings.translate) other else settings.spoken, Modifier.weight(1f))
    }
    when {
        lines.isNotEmpty() -> CaptionList(lines, Modifier.weight(1f))
        listening -> Empty(stringResource(R.string.listening), Modifier.weight(1f)) { Equalizer(true, 9, Modifier.size(96.dp, 60.dp)) }
        else -> Empty(stringResource(R.string.captions_hint), Modifier.weight(1f)) { Glyph(R.drawable.ic_captions, null, Modifier.size(60.dp), Red) }
    }
    val wide = Modifier.fillMaxWidth().heightIn(min = 60.dp)
    if (listening) {
        BlockButton(stringResource(R.string.stop), wide, White, R.drawable.ic_stop, onClick = controller::stopWork)
    } else {
        BlockButton(stringResource(R.string.start_captions), wide, Red, R.drawable.ic_mic) { listen(controller::startCaptions) }
    }
}

@Composable
private fun LanguageSign(title: String, language: Language, modifier: Modifier) = Column(
    modifier.heightIn(min = 56.dp).background(Ink, KeyShape).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
) {
    FitText(title, color = Red, style = MaterialTheme.typography.labelMedium)
    FitText(language.title(), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun CaptionList(lines: List<CaptionLine>, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(lines.size) { state.animateScrollToItem(0) }
    LazyColumn(
        modifier.fillMaxWidth().fadingEdges(), state, PaddingValues(4.dp, 14.dp),
        reverseLayout = true, verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.Top),
    ) {
        items(lines.asReversed(), { it.id }) { line ->
            Column(Modifier.animateItem(), Arrangement.spacedBy(3.dp)) {
                val translation = line.translation
                val large = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 1.3.em)
                if (translation != null) Text(translation, color = Red, style = large)
                Text(
                    line.text,
                    color = if (line.final && translation == null) White else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = if (translation == null) large else MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/** The language of the conversation, and a way to start over. */
@Composable
fun AssistantKeys(graph: Graph) {
    val scope = rememberCoroutineScope()
    val chat by graph.controller.assistant.chat.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    Row(Modifier.clip(KeyShape).background(Ink).selectableGroup()) {
        for (language in listOf(Language.Serbian, Language.English)) {
            Choice(language.code, settings.spokenByUser == language, rest = Ink) { scope.launch { graph.settings.update { it.copy(spokenByUser = language) } } }
        }
    }
    if (chat.messages.isNotEmpty()) Key(R.drawable.ic_new, stringResource(R.string.new_chat), onClick = graph.controller::newChat)
}

@Composable
fun AssistantPage(graph: Graph) = Page {
    val controller = graph.controller
    val chat by controller.assistant.chat.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    val listen = rememberListen(graph)
    var question by rememberSaveable { mutableStateOf("") }
    val busy = chat.phase != Phase.Idle && chat.phase != Phase.Failed
    if (!controller.engine.available) return@Page Empty(stringResource(R.string.engine_unavailable), Modifier.weight(1f))
    fun ask() {
        controller.ask(question)
        question = ""
        focus.clearFocus() // closes the keyboard, so the glasses are in view again
    }
    val state = rememberLazyListState()
    LaunchedEffect(chat.messages.size) { state.animateScrollToItem(0) }
    if (chat.messages.isEmpty() && !busy && chat.phase != Phase.Failed) {
        Empty(stringResource(R.string.assistant_hint), Modifier.weight(1f)) { Robot(Modifier.size(72.dp)) }
    } else {
        // Starts from the end, so that the last message stays in view when the keyboard comes and goes.
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().fadingEdges(), state, PaddingValues(vertical = 12.dp),
            reverseLayout = true, verticalArrangement = Arrangement.spacedBy(Space.Gap, Alignment.Top),
        ) {
            when (chat.phase) {
                Phase.Listening -> item { Bubble(Message(true, chat.detail.ifEmpty { stringResource(R.string.listening) })) }
                Phase.Thinking -> item { Bubble(Message(false, stringResource(R.string.thinking))) }
                Phase.Searching -> item { Bubble(Message(false, stringResource(R.string.searching, chat.detail))) }
                Phase.Failed -> item { Text(chat.detail, color = Red) }
                else -> {}
            }
            items(chat.messages.asReversed()) { Bubble(it, controller::choose) }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.Gap), Alignment.CenterVertically) {
        TextField(
            question, { question = it }, Modifier.weight(1f).heightIn(min = 60.dp),
            placeholder = { Text(stringResource(R.string.ask_hint)) },
            singleLine = true,
            shape = KeyShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { ask() }),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Ink, unfocusedContainerColor = Ink, cursorColor = Red,
                focusedPlaceholderColor = White.copy(alpha = 0.6f), unfocusedPlaceholderColor = White.copy(alpha = 0.6f),
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        when {
            busy -> Key(R.drawable.ic_stop, stringResource(R.string.stop), color = White, tint = Red, size = 60.dp, onClick = controller::stopWork)
            question.isNotBlank() -> Key(R.drawable.ic_send, stringResource(R.string.send), color = Red, size = 60.dp, onClick = ::ask)
            else -> Key(R.drawable.ic_mic, stringResource(R.string.speak), color = Red, size = 60.dp) { listen { controller.listenForQuestion() } }
        }
    }
}

/** Questions are red and on the right, answers dark and on the left, with their sources and things to pick below. */
@Composable
private fun Bubble(message: Message, choose: (Choice) -> Unit = {}) = Column(
    Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), if (message.fromUser) Alignment.End else Alignment.Start,
) {
    Text(
        message.text, Modifier.widthIn(max = 320.dp).background(if (message.fromUser) Red else Ink, KeyShape).padding(horizontal = 16.dp, vertical = 12.dp),
        color = White, style = MaterialTheme.typography.bodyLarge,
    )
    for (choice in message.choices) BlockButton(choice.label, color = White) { choose(choice) }
    val browser = LocalUriHandler.current
    if (message.sources.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for (source in message.sources) {
            Row(Modifier.clickable(role = Role.Button) { browser.openUri(source.url) }.padding(vertical = 6.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Glyph(R.drawable.ic_globe, null, Modifier.size(14.dp), Red)
                Hint(source.title, maxLines = 1)
            }
        }
    }
}

@Composable
fun MusicPage(graph: Graph) = Page {
    val music by graph.controller.music.collectAsStateWithLifecycle()
    val now = music
    if (!notificationAccess()) return@Page AccessTile()
    if (now == null) {
        return@Page Empty(stringResource(R.string.music_hint), Modifier.weight(1f)) { Glyph(R.drawable.ic_music, null, Modifier.size(60.dp), Red) }
    }
    val position by produceState(now.position, now) {
        while (now.playing && value < now.duration) {
            delay(1000)
            value++
        }
    }
    Equalizer(now.playing, 19, Modifier.fillMaxWidth().weight(1f).padding(vertical = 16.dp))
    RunningTitle(now.title)
    Text(now.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis, maxLines = 1, style = MaterialTheme.typography.bodyLarge)
    if (now.duration > 0) {
        BlockBar(position.toFloat() / now.duration, Modifier.padding(top = 12.dp))
        Row {
            Text(clock(position.toLong()), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(clock(now.duration.toLong()), style = MaterialTheme.typography.titleSmall)
        }
    }
    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(Space.Gap)) {
        Key(R.drawable.ic_previous, stringResource(R.string.music_previous), Modifier.weight(1f), size = 60.dp) { graph.music.control(MusicAction.Previous) }
        Key(
            if (now.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (now.playing) R.string.music_pause else R.string.music_play),
            Modifier.weight(1.6f), Red, size = 60.dp,
        ) { graph.music.control(if (now.playing) MusicAction.Pause else MusicAction.Play) }
        Key(R.drawable.ic_next, stringResource(R.string.music_next), Modifier.weight(1f), size = 60.dp) { graph.music.control(MusicAction.Next) }
    }
}

/** A sign and a sentence in the middle of an empty page. */
@Composable
private fun Empty(text: String, modifier: Modifier, sign: @Composable () -> Unit = {}) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    sign()
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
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
fun AccessTile() = Tile(Modifier.fillMaxWidth(), arrangement = Arrangement.spacedBy(10.dp)) {
    val context = LocalContext.current
    Label(stringResource(R.string.notifications))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Hint(stringResource(R.string.notifications_off_hint), Modifier.weight(1f))
        BlockButton(stringResource(R.string.allow), color = White) { context.openNotificationAccess() }
    }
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
