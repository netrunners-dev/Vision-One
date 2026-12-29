package dev.netrunners.visionone.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.Language
import kotlinx.coroutines.delay

/** Lets scrolling content dissolve at its edges instead of being cut off. */
fun Modifier.fadingEdges(top: Dp = 12.dp, bottom: Dp = 12.dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val (upper, lower) = top.toPx() to bottom.toPx()
    val clear = Color.Transparent
    if (upper > 0) drawRect(Brush.verticalGradient(listOf(clear, Black), 0f, upper), size = Size(size.width, upper), blendMode = BlendMode.DstIn)
    if (lower > 0) drawRect(
        Brush.verticalGradient(listOf(Black, clear), size.height - lower, size.height),
        Offset(0f, size.height - lower), Size(size.width, lower), blendMode = BlendMode.DstIn,
    )
}

/** The words on a color of the brand. */
private fun on(color: Color) = if (color == White) Ink else White

/** One card of the mosaic. Everything on it takes the color that can be read there. */
@Composable
fun Tile(
    modifier: Modifier = Modifier, color: Color = Ink, padding: Dp = Space.Tile,
    arrangement: Arrangement.Vertical = Arrangement.Top, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit,
) = CompositionLocalProvider(LocalContentColor provides on(color)) {
    Column(
        modifier.clip(TileShape).background(color).then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).padding(padding),
        arrangement,
        content = content,
    )
}

@Composable
fun Glyph(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

/** One line that gets smaller when it has no room, for example with large text on the phone. */
@Composable
fun FitText(
    text: String, modifier: Modifier = Modifier, color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.labelLarge, textAlign: TextAlign? = null,
) = Text(
    text, modifier, color, autoSize = TextAutoSize.StepBased(6.sp, style.fontSize, 0.5.sp),
    textAlign = textAlign, softWrap = false, maxLines = 1, style = style,
)

/** A title in the brand font. One that is too long runs around after a pause and fades out at the sides, as on the glasses. */
@Composable
fun RunningTitle(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.headlineSmall) = BoxWithConstraints(modifier) {
    val color = LocalContentColor.current
    val title = rememberTextMeasurer().measure(text, style, softWrap = false, maxLines = 1)
    val width = constraints.maxWidth
    val (gap, fade) = with(LocalDensity.current) { 40.dp.toPx() to 24.dp.toPx() }
    val shift = remember(text, width) { Animatable(0f) }
    LaunchedEffect(shift) {
        val way = title.size.width + gap
        while (title.size.width > width) {
            delay(1500)
            shift.animateTo(way, tween((way / gap * 900).toInt(), easing = LinearEasing))
            shift.snapTo(0f)
        }
    }
    val height = with(LocalDensity.current) { title.size.height.toDp() }
    Canvas(Modifier.fillMaxWidth().height(height).clipToBounds().semantics { contentDescription = text }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        drawText(title, color, Offset(-shift.value, 0f))
        if (title.size.width <= width) return@Canvas
        drawText(title, color, Offset(title.size.width + gap - shift.value, 0f))
        val clear = Color.Transparent
        drawRect(Brush.horizontalGradient(listOf(Black, clear), size.width - fade, size.width), blendMode = BlendMode.DstIn)
        // While it waits, nothing is cut off on this side.
        if (shift.value > 0) drawRect(Brush.horizontalGradient(listOf(clear, Black), 0f, fade), blendMode = BlendMode.DstIn)
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Red) =
    FitText(text, modifier.semantics { heading() }, color, MaterialTheme.typography.titleMedium)

/** Smaller words of the phone's font, in a lighter shade of the color around them. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    text, modifier, LocalContentColor.current.copy(alpha = 0.65f),
    overflow = TextOverflow.Ellipsis, maxLines = maxLines, style = MaterialTheme.typography.bodyMedium,
)

@Composable
fun BlockButton(
    text: String, modifier: Modifier = Modifier, color: Color = Red, @DrawableRes icon: Int? = null,
    style: TextStyle = MaterialTheme.typography.labelLarge, onClick: () -> Unit,
) = Row(
    modifier.heightIn(min = 44.dp).clip(KeyShape).background(color).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
    Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    Alignment.CenterVertically,
) {
    if (icon != null) Glyph(icon, null, Modifier.size(20.dp), if (color == White) Red else White)
    FitText(text, color = on(color), style = style)
}

/** A square button with a sign on it. */
@Composable
fun Key(
    @DrawableRes icon: Int, description: String, modifier: Modifier = Modifier, color: Color = Ink,
    tint: Color = on(color), size: Dp = 48.dp, onClick: () -> Unit,
) = Box(
    modifier.size(size).clip(KeyShape).background(color).clickable(role = Role.Button, onClick = onClick), Alignment.Center,
) { Glyph(icon, description, Modifier.size(size * 0.42f), tint) }

/** One of a few choices. The chosen one is white. */
@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, rest: Color = Black, onSelect: () -> Unit) = Box(
    modifier
        .heightIn(min = 44.dp)
        .clip(KeyShape)
        .background(if (selected) White else rest)
        .selectable(selected, role = Role.RadioButton, onClick = onSelect)
        .padding(horizontal = 12.dp),
    Alignment.Center,
) { FitText(text, color = if (selected) Ink else White, style = MaterialTheme.typography.titleSmall) }

@Composable
fun RadioRow(text: String, selected: Boolean, hint: String, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onSelect),
    Arrangement.spacedBy(14.dp),
    Alignment.CenterVertically,
) {
    Box(Modifier.size(22.dp).background(if (selected) White else MaterialTheme.colorScheme.outline, DotShape), Alignment.Center) {
        Box(Modifier.size(if (selected) 10.dp else 16.dp).background(if (selected) Red else Ink))
    }
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Hint(hint)
}

@Composable
fun SwitchRow(title: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange),
    Arrangement.spacedBy(16.dp),
    Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (hint != null) Hint(hint)
    }
    Toggle(checked)
}

private val DotShape = BlockShape(2.dp, 1)

/** Only the picture of a switch. The row around it takes the touch. */
@Composable
fun Toggle(checked: Boolean, modifier: Modifier = Modifier) {
    val place by animateFloatAsState(if (checked) 1f else 0f, label = "place")
    val back by animateColorAsState(if (checked) Red else MaterialTheme.colorScheme.outline, label = "back")
    Box(modifier.size(50.dp, 28.dp).background(back, KeyShape).padding(5.dp)) {
        Box(Modifier.offset { IntOffset((22.dp.toPx() * place).toInt(), 0) }.size(18.dp).background(White, DotShape))
    }
}

@Composable
fun Language.title() = stringResource(if (this == Language.English) R.string.english else R.string.serbian)

/** Returns a function that asks for the permissions when needed and runs its action once all are given. */
@Composable
fun rememberPermissionGate(permissions: List<String>, optional: List<String> = emptyList(), onDenied: () -> Unit = {}): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (permissions.all(::granted)) pending?.invoke() else onDenied()
        pending = null
    }
    return { action ->
        val missing = (permissions + optional).filterNot(::granted)
        if (missing.isEmpty() || permissions.all(::granted) && missing.all { it == Manifest.permission.POST_NOTIFICATIONS } && asked) {
            action()
        } else {
            asked = true
            pending = action
            launcher.launch(missing.toTypedArray())
        }
    }
}

/** Android only shows the notification question once, so there is no point in asking again. */
private var asked = false
