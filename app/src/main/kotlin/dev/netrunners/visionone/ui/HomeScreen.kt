package dev.netrunners.visionone.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.netrunners.visionone.GlassesService
import dev.netrunners.visionone.Graph
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.EngineActivity
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.label
import dev.netrunners.visionone.protocol.Mode
import kotlinx.coroutines.delay

private enum class Page(@param:DrawableRes val icon: Int, @param:StringRes val title: Int) {
    Home(R.drawable.ic_home, R.string.home),
    Creators(R.drawable.ic_creators, R.string.creators),
    Settings(R.drawable.ic_settings, R.string.settings),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VisionOneScreen(graph: Graph) {
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    BackHandler(page != Page.Home) { page = Page.Home }
    Column(Modifier.fillMaxSize().background(Glow).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedContent(
            page,
            Modifier.weight(1f).widthIn(max = 520.dp).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
            label = "page",
        ) {
            when (it) {
                Page.Home -> HomePage(graph)
                Page.Creators -> CreatorsPage()
                Page.Settings -> SettingsPage(graph)
            }
        }
        if (!WindowInsets.isImeVisible) NavBar(page) { page = it }
    }
}

@Composable
private fun NavBar(current: Page, onSelect: (Page) -> Unit) = Box(
    Modifier
        .fillMaxWidth()
        .background(Ink, RoundedCornerShape(topStart = 35.dp, topEnd = 35.dp))
        .navigationBarsPadding(),
    Alignment.Center,
) {
    Box(Modifier.widthIn(max = 520.dp).fillMaxWidth().height(81.dp).padding(horizontal = 20.dp), Alignment.Center) {
        val bias by animateFloatAsState(current.ordinal.toFloat() - 1, tween(250), label = "page")
        Box(Modifier.align(BiasAlignment(bias, 0f)).size(54.dp).background(White, CircleShape))
        Row(Modifier.fillMaxWidth().selectableGroup(), Arrangement.SpaceBetween) {
            for (page in Page.entries) {
                Box(
                    Modifier.size(54.dp).clip(CircleShape).selectable(page == current, role = Role.Tab) { onSelect(page) },
                    Alignment.Center,
                ) { Glyph(page.icon, stringResource(page.title), Modifier.size(25.dp), Red) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomePage(graph: Graph) {
    val controller = graph.controller
    val mode by controller.mode.collectAsStateWithLifecycle()
    // Small phones, and phones set to a large display size.
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 720.dp
    BackHandler(mode != Mode.Clock) { controller.show(Mode.Clock) }
    Column(Modifier.fillMaxSize()) {
        // The keyboard needs the room.
        if (!WindowInsets.isImeVisible) {
            Box {
                Hero(graph.preview, mode != Mode.Clock, compact)
                this@Column.AnimatedVisibility(mode != Mode.Clock, enter = fadeIn(tween(450)), exit = fadeOut(tween(200))) { TopLine(graph) }
            }
            ModeBar(mode) { controller.show(if (it == mode) Mode.Clock else it) }
        }
        Status(graph)
        AnimatedContent(
            mode,
            Modifier.weight(1f),
            transitionSpec = { fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 6 } togetherWith fadeOut(tween(120)) },
            label = "mode",
        ) {
            when (it) {
                Mode.Clock -> Overview(graph)
                Mode.Captions -> CaptionsPane(graph, compact)
                Mode.Assistant -> AssistantPane(graph)
                Mode.Music -> MusicPane(graph)
            }
        }
    }
}

/** What the big logo and the card say, on one line above a mode. */
@Composable
private fun TopLine(graph: Graph) = Row(Modifier.fillMaxWidth().height(36.dp).padding(horizontal = 25.dp), verticalAlignment = Alignment.CenterVertically) {
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    Text("Vision ", style = MaterialTheme.typography.titleSmall)
    Text("One", Modifier.weight(1f), color = Red, style = MaterialTheme.typography.titleSmall)
    val battery = (link as? LinkState.Connected)?.status?.batteryPercent
    if (link !is LinkState.Connected) Text(stringResource(R.string.link_off), style = MaterialTheme.typography.labelMedium)
    if (battery != null) {
        Text(stringResource(R.string.battery, battery), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium)
        Battery(battery, White)
    }
}

/** Three red buttons on a white bar. While a mode is on, its button stays red and the others go dark. */
@Composable
private fun ModeBar(current: Mode, onSelect: (Mode) -> Unit) = Box(Modifier.fillMaxWidth().height(94.dp).padding(horizontal = 25.dp)) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(71.dp).background(White, CardShape))
    Row(Modifier.padding(horizontal = 14.dp).selectableGroup(), Arrangement.spacedBy(13.dp)) {
        val idle = current == Mode.Clock
        ModeButton(R.drawable.ic_music, R.string.mode_music, idle, current == Mode.Music, Modifier.weight(1f)) { onSelect(Mode.Music) }
        ModeButton(R.drawable.ic_captions, R.string.mode_captions, idle, current == Mode.Captions, Modifier.weight(2.1f), wide = true) { onSelect(Mode.Captions) }
        ModeButton(R.drawable.ic_assistant, R.string.mode_assistant, idle, current == Mode.Assistant, Modifier.weight(1f)) { onSelect(Mode.Assistant) }
    }
}

private val ModeShape = RoundedCornerShape(35.dp, 35.dp, 25.dp, 25.dp)

@Composable
private fun ModeButton(
    @DrawableRes icon: Int, @StringRes title: Int, idle: Boolean, selected: Boolean, modifier: Modifier, wide: Boolean = false, onClick: () -> Unit,
) {
    val back by animateColorAsState(if (idle || selected) Red else Ink, tween(300), label = "back")
    val drop by animateDpAsState(if (idle || selected) 0.dp else 8.dp, tween(300), label = "drop")
    val name = stringResource(title)
    Row(
        modifier
            .offset { IntOffset(0, drop.roundToPx()) }
            .height(72.dp)
            .shadow(3.dp, ModeShape)
            .background(back, ModeShape)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 11.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        Glyph(icon, if (wide) null else name, Modifier.size(38.dp))
        if (wide) FitText(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Overview(graph: Graph) = Column(
    Modifier.fillMaxSize().fadingEdges().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 28.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
) {
    GlassesCard(graph)
    ClockPane(graph)
}

private val SignWidth = 0.7f
private val SignHeight = 74.dp
private val SignGap = 9.dp

/** A white card with a step at its top left, for the sign of Netrunners. */
private object StepShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val r = 35.dp.toPx()
        val x = size.width * SignWidth + SignGap.toPx()
        val y = (SignHeight + SignGap).toPx()
        val (w, h) = size
        fun corner(left: Float, top: Float) = Rect(left, top, left + 2 * r, top + 2 * r)
        Outline.Generic(
            Path().apply {
                moveTo(x + r, 0f)
                arcTo(corner(w - 2 * r, 0f), -90f, 90f, false)
                arcTo(corner(w - 2 * r, h - 2 * r), 0f, 90f, false)
                arcTo(corner(0f, h - 2 * r), 90f, 90f, false)
                arcTo(corner(0f, y), 180f, 90f, false)
                arcTo(corner(x - 2 * r, y - 2 * r), 90f, -90f, false)
                arcTo(corner(x, 0f), 180f, 90f, false)
                close()
            },
        )
    }
}

@Composable
private fun GlassesCard(graph: Graph) = BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 25.dp).height(214.dp)) {
    val link by graph.glasses.state.collectAsStateWithLifecycle()
    val battery = (link as? LinkState.Connected)?.status?.batteryPercent
    val sign = maxWidth * SignWidth
    Box(
        Modifier.size(sign, SignHeight).background(Ink, RoundedCornerShape(35.dp, 35.dp, 17.dp, 35.dp)),
        Alignment.Center,
    ) { Image(painterResource(R.drawable.logo_netrunners), "Netrunners", Modifier.width(sign - 50.dp)) }
    Box(Modifier.matchParentSize().shadow(4.dp, StepShape).background(White, StepShape))
    Column(
        Modifier.align(Alignment.TopEnd).width(maxWidth - sign - SignGap).padding(top = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Battery(battery, Ink)
        FitText(battery?.let { stringResource(R.string.battery, it) } ?: "--%", Modifier.padding(top = 4.dp), Ink, MaterialTheme.typography.titleMedium)
    }
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(214.dp - SignHeight - SignGap).padding(start = 16.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.glasses_side), null, Modifier.weight(1f))
        Connection(link, Modifier.width(140.dp))
    }
}

@Composable
private fun Connection(link: LinkState, modifier: Modifier) = Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    val context = LocalContext.current
    val connect = rememberPermissionGate(GlassesService.CONNECT_PERMISSIONS, listOf(Manifest.permission.POST_NOTIFICATIONS))
    val on = link is LinkState.Connected
    val label = when {
        on -> R.string.disconnect
        link == LinkState.Off -> R.string.connect
        else -> R.string.cancel
    }
    Button(
        { if (link == LinkState.Off) connect { GlassesService.connect(context) } else GlassesService.disconnect(context) },
        Modifier.shadow(3.dp, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(if (link == LinkState.Off) Red else Ink),
        contentPadding = PaddingValues(horizontal = 14.dp),
    ) {
        if (link == LinkState.Off) Glyph(R.drawable.ic_glasses, null, Modifier.padding(end = 8.dp))
        FitText(stringResource(label))
    }
    FitText(stringResource(R.string.status), Modifier.padding(top = 6.dp), Ink, MaterialTheme.typography.headlineSmall)
    Text(
        stringResource(link.label()), Modifier.height(if (link == LinkState.PairAgain) 44.dp else 34.dp),
        color = if (on) Red else Ink, autoSize = TextAutoSize.StepBased(7.sp, if (on) 17.sp else 14.sp, 0.5.sp),
        textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium,
    )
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
    val side: Dp = 16.dp
    when (val now = activity) {
        is EngineActivity.Downloading -> Panel(Modifier.padding(start = side, end = side, top = 12.dp), 10.dp) {
            Text(stringResource(R.string.downloading, now.name, now.percent), style = MaterialTheme.typography.titleSmall)
            BlockBar(now.percent / 100f)
        }
        is EngineActivity.Loading -> Panel(Modifier.padding(start = side, end = side, top = 12.dp), 10.dp) {
            Text(stringResource(R.string.loading, now.name), style = MaterialTheme.typography.titleSmall)
            BlockBar(null)
        }
        EngineActivity.Idle -> problem?.let {
            Text(
                it,
                Modifier.padding(start = side, end = side, top = 12.dp).fillMaxWidth().background(Red, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** A picture and a sentence in the middle of an empty card. Little room leaves just the sentence. */
@Composable
internal fun EmptyState(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) = BoxWithConstraints(
    modifier.fillMaxWidth().clipToBounds().padding(horizontal = 24.dp), Alignment.Center,
) {
    val picture = maxHeight > 140.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (picture && icon != null) Glyph(icon, null, Modifier.size(52.dp), Red)
        if (picture && icon == null) Equalizer(true, 7, Modifier.size(90.dp, 66.dp))
        Text(
            text, color = MaterialTheme.colorScheme.onSurfaceVariant, autoSize = TextAutoSize.StepBased(9.sp, 16.sp, 0.5.sp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 1.4.em),
        )
    }
}
