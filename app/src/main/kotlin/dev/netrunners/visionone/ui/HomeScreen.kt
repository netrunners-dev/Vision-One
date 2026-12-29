package dev.netrunners.visionone.ui

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.EngineActivity
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.label
import dev.netrunners.visionone.localized
import dev.netrunners.visionone.phone.Reminder
import dev.netrunners.visionone.phone.appName
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.session.MusicAction
import dev.netrunners.visionone.session.RunningTimer
import dev.netrunners.visionone.session.StepLog
import dev.netrunners.visionone.session.TimerRequest
import java.text.NumberFormat
import java.time.LocalDate
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Page { Home, Captions, Assistant, Music, Settings }

/** The screen of the glasses stays on top. Below it is the mosaic, or the mode that was opened from it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VisionOneScreen(graph: Graph) {
    val controller = graph.controller
    val mode by controller.mode.collectAsStateWithLifecycle()
    var settings by rememberSaveable { mutableStateOf(false) }
    val shown = when (mode) {
        Mode.Captions -> Page.Captions
        Mode.Assistant -> Page.Assistant
        Mode.Music -> Page.Music
        else -> Page.Home
    }
    val page = if (settings) Page.Settings else shown
    fun back() = if (settings) settings = false else controller.show(Mode.Clock)
    PermissionQuestions(graph)
    BackHandler(page != Page.Home) { back() }
    Box(Modifier.fillMaxSize().background(Black).imePadding(), Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
        ) {
            AnimatedContent(page, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "bar") {
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.Edge).height(60.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    if (it == Page.Home) Logo { settings = true } else PageBar(graph, it, ::back)
                }
            }
            // The settings also take the place of the glasses. Otherwise the list would travel over half of the screen while somebody taps on it.
            Change(settings, Modifier.weight(1f)) { inSettings ->
                Column(Modifier.fillMaxSize()) {
                    // The keyboard needs the room.
                    if (!inSettings) AnimatedVisibility(!WindowInsets.isImeVisible, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        Glasses(graph, shown == Page.Home)
                    }
                    Notices(graph)
                    val rest = Modifier.weight(1f).padding(horizontal = Space.Edge)
                    if (inSettings) Box(rest) { SettingsPage(graph) } else Change(shown, rest) {
                        when (it) {
                            Page.Captions -> CaptionsPage(graph)
                            Page.Assistant -> AssistantPage(graph)
                            Page.Music -> MusicPage(graph)
                            else -> Mosaic(graph)
                        }
                    }
                }
            }
        }
    }
}

/** Something new fades in while it moves up a little. */
@Composable
private fun <T> Change(target: T, modifier: Modifier, content: @Composable (T) -> Unit) = AnimatedContent(
    target,
    modifier,
    transitionSpec = { fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 8 } togetherWith fadeOut(tween(120)) },
    label = "page",
) { content(it) }

@Composable
private fun RowScope.Logo(openSettings: () -> Unit) {
    Text("Vision", style = MaterialTheme.typography.headlineSmall)
    Text("One", Modifier.weight(1f), Red, style = MaterialTheme.typography.headlineSmall)
    Key(R.drawable.ic_settings, stringResource(R.string.settings), onClick = openSettings)
}

@Composable
private fun RowScope.PageBar(graph: Graph, page: Page, back: () -> Unit) {
    Key(R.drawable.ic_back, stringResource(R.string.back), onClick = back)
    val title = when (page) {
        Page.Captions -> R.string.mode_captions
        Page.Assistant -> R.string.mode_assistant
        Page.Music -> R.string.mode_music
        else -> R.string.settings
    }
    FitText(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
    when (page) {
        Page.Captions -> TranslateSwitch(graph)
        Page.Assistant -> AssistantKeys(graph)
        else -> Unit
    }
}

/** What the glasses show, and on the home page also how they are connected. */
@Composable
private fun Glasses(graph: Graph, connection: Boolean) = Column(Modifier.fillMaxWidth().animateContentSize()) {
    GlassesScreen(graph.preview)
    if (connection) Connection(graph)
}

@Composable
private fun Connection(graph: Graph) {
    val context = LocalContext.current
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val connect = rememberPermissionGate(GlassesService.CONNECT_PERMISSIONS, listOf(Manifest.permission.POST_NOTIFICATIONS))
    val now = link
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.Edge), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val searching = now != LinkState.Off && now !is LinkState.Connected && now != LinkState.PairAgain
        val lit = now is LinkState.Connected || searching && ticks(400) % 2 == 0
        Box(Modifier.size(10.dp).background(if (lit) Red else White.copy(alpha = 0.3f)))
        FitText(stringResource(if (now == LinkState.PairAgain) R.string.pair_again else now.label()), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        val label = when (now) {
            LinkState.Off -> R.string.connect
            is LinkState.Connected -> R.string.disconnect
            else -> R.string.cancel
        }
        BlockButton(stringResource(label), color = if (now == LinkState.Off) Red else Ink, style = MaterialTheme.typography.titleSmall) {
            if (now == LinkState.Off) connect { GlassesService.connect(context) } else GlassesService.disconnect(context)
        }
    }
    if (now is LinkState.Updating) BlockBar(now.percent / 100f, Modifier.padding(horizontal = Space.Edge, vertical = 6.dp))
    if (now == LinkState.PairAgain) Hint(stringResource(now.label()), Modifier.padding(horizontal = Space.Edge, vertical = 8.dp))
}

/** Tiles that show something themselves, and open the rest. They share the height of the screen, or scroll when it is small. */
@Composable
private fun Mosaic(graph: Graph) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val reminders by graph.reminders.upcoming.collectAsStateWithLifecycle()
    val steps by graph.controller.stepsToday.collectAsStateWithLifecycle()
    // Two tiles on top of each other need this much, and more when the text of the phone is large.
    val least = with(LocalDensity.current) { 132.dp + 100.sp.toDp() }
    val more = steps != null || reminders.isNotEmpty()
    val row = if (more) least else ((maxHeight - Space.Gap * 2 - 40.dp) / 2).coerceIn(least, 290.dp)
    val scroll = rememberScrollState()
    Column(
        Modifier
            .fillMaxSize()
            .fadingEdges(top = if (scroll.canScrollBackward) 16.dp else 0.dp, bottom = 0.dp)
            .verticalScroll(scroll)
            .padding(top = Space.Gap)
            .navigationBarsPadding()
            .padding(bottom = Space.Edge),
        Arrangement.spacedBy(Space.Gap),
    ) {
        if (!notificationAccess()) AccessTile()
        Row(Modifier.height(row), Arrangement.spacedBy(Space.Gap)) {
            CaptionsTile(graph, Modifier.weight(1f).fillMaxHeight())
            Column(Modifier.weight(1f), Arrangement.spacedBy(Space.Gap)) {
                MusicTile(graph, Modifier.weight(1f).fillMaxWidth())
                TimerTile(graph, Modifier.weight(1f).fillMaxWidth())
            }
        }
        steps?.let { StepsTile(graph, it) }
        AssistantTile(graph, Modifier.fillMaxWidth().heightIn(min = if (more) 0.dp else row), if (more) 2 else Int.MAX_VALUE)
        if (reminders.isNotEmpty()) RemindersTile(graph, reminders)
    }
}

@Composable
private fun CaptionsTile(graph: Graph, modifier: Modifier) = Tile(modifier, Red, onClick = { graph.controller.show(Mode.Captions) }) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    SpeechBubble(Modifier.size(72.dp))
    Spacer(Modifier.weight(1f))
    FitText(stringResource(R.string.mode_captions), style = MaterialTheme.typography.titleLarge)
    val other = if (settings.spoken == Language.English) Language.Serbian else Language.English
    val line = if (settings.translate) stringResource(R.string.from_to, settings.spoken.title(), other.title()) else settings.spoken.title()
    Text(line, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun MusicTile(graph: Graph, modifier: Modifier) = Tile(modifier, onClick = { graph.controller.show(Mode.Music) }) {
    val music by graph.controller.music.collectAsStateWithLifecycle()
    val now = music
    if (now == null) {
        Glyph(R.drawable.ic_music, null, Modifier.size(28.dp), Red)
        Spacer(Modifier.weight(1f))
        return@Tile FitText(stringResource(R.string.mode_music), style = MaterialTheme.typography.titleMedium)
    }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Equalizer(now.playing, 7, Modifier.size(54.dp, 38.dp), gap = 2.dp)
        Key(
            if (now.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (now.playing) R.string.music_pause else R.string.music_play),
            color = Black, size = 44.dp,
        ) { graph.music.control(if (now.playing) MusicAction.Pause else MusicAction.Play) }
    }
    Spacer(Modifier.weight(1f))
    RunningTitle(now.title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 18.sp))
    Hint(now.artist, maxLines = 1)
}

/** Somebody is talking: the lines in the bubble get longer, word by word. */
@Composable
private fun SpeechBubble(modifier: Modifier) {
    val step = ticks(140)
    Canvas(modifier) {
        val u = floor(size.minDimension / 12)
        fun block(x: Int, y: Int, width: Int, height: Int, color: Color) = drawRect(color, Offset(x * u, y * u), Size(width * u, height * u))
        block(0, 0, 12, 9, White)
        block(2, 9, 3, 1, White)
        block(2, 10, 2, 1, White)
        block(2, 11, 1, 1, White)
        val words = step % 26
        block(2, 2, words.coerceIn(0, 8), 2, Red)
        block(2, 5, (words - 9).coerceIn(0, 6), 2, Red)
    }
}

/** One tap starts a timer. While it runs, the tile counts down. */
@Composable
private fun TimerTile(graph: Graph, modifier: Modifier) = Tile(modifier) {
    val timer by graph.controller.timer.collectAsStateWithLifecycle()
    val running = timer
    if (running != null) return@Tile Countdown(running, graph.controller::cancelTimer)
    Label(stringResource(R.string.timer))
    Spacer(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (minutes in listOf(1, 5, 15)) {
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(KeyShape)
                    .background(Black)
                    .clickable(onClickLabel = stringResource(R.string.timer_minutes, minutes), role = Role.Button) {
                        graph.controller.startTimer(TimerRequest(minutes * 60L))
                    },
                Alignment.Center,
            ) { FitText("$minutes'", style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun Countdown(timer: RunningTimer, cancel: () -> Unit) {
    var left by remember(timer) { mutableLongStateOf(timer.seconds) }
    LaunchedEffect(timer) {
        while (true) {
            left = timer.seconds
            delay(200)
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        FitText(clock(left), Modifier.weight(1f), style = MaterialTheme.typography.displaySmall)
        Key(R.drawable.ic_close, stringResource(R.string.cancel), color = Black, size = 40.dp, onClick = cancel)
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { BlockBar(left.toFloat() / timer.request.seconds) }
}

/** What the glasses counted today, and a column for each day of the week that ends today. */
@Composable
private fun StepsTile(graph: Graph, today: Int) = Tile(Modifier.fillMaxWidth(), padding = 12.dp) {
    val log by graph.steps.log.collectAsStateWithLifecycle()
    val week = LocalDate.now().let { day -> (StepLog.DAYS - 1 downTo 0).map { log.on(day.minusDays(it)) } }
    val number = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(today)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_steps, null, Modifier.size(30.dp), Red)
        Text(number, maxLines = 1, style = MaterialTheme.typography.titleLarge)
        Hint(pluralStringResource(R.plurals.steps_today, today), Modifier.weight(1f), maxLines = 1)
        BlockColumns(week, 4, Modifier.size(64.dp, 36.dp))
    }
}

/** The robot, a microphone, and a few things to try. After a question, the last answer instead. */
@Composable
private fun AssistantTile(graph: Graph, modifier: Modifier, lines: Int) = Tile(modifier, White, onClick = { graph.controller.show(Mode.Assistant) }) {
    val controller = graph.controller
    val chat by controller.assistant.chat.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val listen = rememberListen(graph)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Robot(Modifier.size(44.dp))
        FitText(stringResource(R.string.mode_assistant), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        if (controller.engine.available) Key(R.drawable.ic_mic, stringResource(R.string.speak), color = Red, size = 56.dp) { listen { controller.listenForQuestion() } }
    }
    Spacer(Modifier.height(18.dp))
    val answer = chat.messages.lastOrNull { !it.fromUser }
    if (answer != null) return@Tile Text(answer.text, overflow = TextOverflow.Ellipsis, maxLines = 4, style = MaterialTheme.typography.bodyLarge)
    val examples = localized(LocalContext.current, settings.spokenByUser).getStringArray(R.array.examples)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxLines = lines) {
        for (example in examples) {
            Text(
                example,
                Modifier
                    .clip(KeyShape)
                    .background(Black.copy(alpha = 0.08f))
                    .clickable(enabled = controller.engine.available) { controller.ask(example) }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** Blinks now and then. */
@Composable
fun Robot(modifier: Modifier = Modifier, tint: Color = Red) =
    Glyph(if (ticks(150) % 26 == 0) R.drawable.ic_assistant_blink else R.drawable.ic_assistant, null, modifier, tint)

/** What the user asked to be reminded of. */
@Composable
private fun RemindersTile(graph: Graph, reminders: List<Reminder>) {
    val scope = rememberCoroutineScope()
    Tile(Modifier.fillMaxWidth(), arrangement = Arrangement.spacedBy(12.dp)) {
        Label(stringResource(R.string.reminders))
        for (reminder in reminders) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(reminder.what, style = MaterialTheme.typography.bodyLarge)
                    Hint(DateUtils.formatDateTime(LocalContext.current, reminder.at * 1000, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME))
                }
                Key(R.drawable.ic_close, stringResource(R.string.delete), color = Black, size = 40.dp) { scope.launch { graph.reminders.remove(reminder) } }
            }
        }
    }
}

/** Asks for what the assistant needs, for example contacts when it is told to call somebody. */
@Composable
private fun PermissionQuestions(graph: Graph) {
    val wanted by graph.permissions.wanted.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { graph.permissions.answered() }
    LaunchedEffect(wanted) { if (wanted.isNotEmpty()) launcher.launch(wanted.toTypedArray()) }
}

/** Newer phones may only let the maps themselves say where to turn, until the user changes that. */
@Composable
private fun HiddenTurns(graph: Graph) {
    val context = LocalContext.current
    val app by graph.hidesTurns.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val source = app?.takeIf { settings.navigation } ?: return
    Tile(Modifier.padding(horizontal = Space.Edge).padding(top = Space.Gap).fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.turns_hidden, context.appName(source)), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            BlockButton(stringResource(R.string.change), color = Red) {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, source))
            }
        }
    }
}

@Composable
private fun NewProgram(graph: Graph) {
    val program by graph.newProgram.collectAsStateWithLifecycle()
    val image = program?.image ?: return
    Tile(Modifier.padding(horizontal = Space.Edge).padding(top = Space.Gap).fillMaxWidth(), padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.new_program), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            BlockButton(stringResource(R.string.update), color = Red) { graph.glasses.update(image) }
        }
    }
}

/** A call that is about to start, model downloads and errors, under the screen of the glasses. */
@Composable
private fun Notices(graph: Graph) {
    val call by graph.phone.call.collectAsStateWithLifecycle()
    call?.let {
        Tile(Modifier.padding(horizontal = Space.Edge).padding(top = Space.Gap).fillMaxWidth(), White, 14.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Glyph(R.drawable.ic_phone, null, Modifier.size(28.dp), Red)
                FitText(stringResource(R.string.calling, it.name), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("${it.secondsLeft}", style = MaterialTheme.typography.headlineSmall)
                BlockButton(stringResource(R.string.cancel), color = Ink) { graph.phone.cancelCall() }
            }
        }
    }
    NewProgram(graph)
    HiddenTurns(graph)
    val activity by graph.controller.engine.activity.collectAsStateWithLifecycle()
    val problem by graph.controller.problem.collectAsStateWithLifecycle()
    LaunchedEffect(problem) {
        if (problem == null) return@LaunchedEffect
        delay(10_000)
        graph.controller.problem.value = null
    }
    val now = activity
    val message = when (now) {
        is EngineActivity.Downloading -> stringResource(R.string.downloading, now.name, now.percent)
        is EngineActivity.Loading -> stringResource(R.string.loading, now.name)
        EngineActivity.Idle -> problem ?: return
    }
    Tile(Modifier.padding(horizontal = Space.Edge).padding(top = Space.Gap).fillMaxWidth(), if (now == EngineActivity.Idle) Red else Ink, 14.dp, Arrangement.spacedBy(10.dp)) {
        Text(message, style = MaterialTheme.typography.bodyMedium)
        if (now != EngineActivity.Idle) BlockBar((now as? EngineActivity.Downloading)?.let { it.percent / 100f })
    }
}
