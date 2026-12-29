package dev.netrunners.visionone.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.netrunners.visionone.R
import dev.netrunners.visionone.ai.Language
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

/** Lets scrolling content dissolve at its edges instead of being cut off. */
fun Modifier.fadingEdges(top: Dp = 16.dp, bottom: Dp = 28.dp) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val (upper, lower) = top.toPx() to bottom.toPx()
    val clear = Color.Transparent
    drawRect(Brush.verticalGradient(listOf(clear, Ink), 0f, upper), size = Size(size.width, upper), blendMode = BlendMode.DstIn)
    drawRect(
        Brush.verticalGradient(listOf(Ink, clear), size.height - lower, size.height),
        Offset(0f, size.height - lower), Size(size.width, lower), blendMode = BlendMode.DstIn,
    )
}

@Composable
fun Glyph(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color = White) =
    Icon(painterResource(icon), description, modifier, tint)

/** The big red word at the top of a page. It fills the width, like the logo. */
@Composable
fun PageTitle(text: String) = Text(
    text,
    Modifier.fillMaxWidth().padding(top = 24.dp).semantics { heading() },
    color = Red,
    autoSize = TextAutoSize.StepBased(24.sp, 70.sp, 1.sp),
    softWrap = false,
    maxLines = 1,
    style = MaterialTheme.typography.displayLarge,
)

/** One line of the brand font. It gets smaller when it has no room, for example with large text on the phone. */
@Composable
fun FitText(
    text: String, modifier: Modifier = Modifier, color: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.labelLarge, textAlign: TextAlign? = null,
) = Text(
    text, modifier, color, autoSize = TextAutoSize.StepBased(6.sp, style.fontSize, 0.5.sp),
    textAlign = textAlign, softWrap = false, maxLines = 1, style = style,
)

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = Red, style: TextStyle = MaterialTheme.typography.titleMedium) =
    Text(text, modifier.semantics { heading() }, color = color, style = style)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Panel(modifier: Modifier = Modifier, spacing: Dp = 14.dp, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(CardShape).background(Ink).padding(horizontal = 22.dp, vertical = 20.dp),
    verticalArrangement = Arrangement.spacedBy(spacing),
    content = content,
)

/** Dark words on a white pill, for things to read rather than press. */
@Composable
fun WhiteSign(text: String) = FitText(
    text, Modifier.fillMaxWidth().background(White, CircleShape).padding(horizontal = 10.dp, vertical = 13.dp),
    Ink, MaterialTheme.typography.titleSmall, TextAlign.Center,
)

/** One of a few choices. The chosen one is white. */
@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, onSelect: () -> Unit) = Box(
    modifier
        .heightIn(min = 44.dp)
        .clip(CircleShape)
        .background(if (selected) White else Color.Transparent)
        .border(2.dp, if (selected) White else MaterialTheme.colorScheme.outline, CircleShape)
        .selectable(selected, role = Role.RadioButton, onClick = onSelect)
        .padding(horizontal = 10.dp),
    Alignment.Center,
) {
    FitText(text, color = if (selected) Ink else White, style = MaterialTheme.typography.titleSmall)
}

/** A white dot with a red heart, and what it stands for. */
@Composable
fun RadioRow(text: String, selected: Boolean, hint: String, onSelect: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).selectable(selected, role = Role.RadioButton, onClick = onSelect),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    Box(Modifier.size(25.dp).background(White, CircleShape), Alignment.Center) {
        if (selected) Box(Modifier.size(15.dp).background(Red, CircleShape))
    }
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
    Hint(hint)
}

@Composable
fun SwitchRow(title: String, checked: Boolean, hint: String? = null, onChange: (Boolean) -> Unit) = Row(
    Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .clip(RoundedCornerShape(12.dp))
        .toggleable(checked, role = Role.Switch, onValueChange = onChange),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (hint != null) Hint(hint)
    }
    Toggle(checked, null)
}

@Composable
fun Toggle(checked: Boolean, onChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) = Switch(
    checked, onChange, modifier,
    colors = SwitchDefaults.colors(
        checkedThumbColor = White,
        checkedTrackColor = Red,
        uncheckedThumbColor = White,
        uncheckedTrackColor = White.copy(alpha = 0.25f),
        uncheckedBorderColor = Color.Transparent,
    ),
)

/** Progress in blocks, like the letters of the logo. Without a value the blocks run along. */
@Composable
fun BlockBar(progress: Float?, modifier: Modifier = Modifier) {
    val step = if (progress == null) ticks(90) else 0
    Canvas(
        modifier.fillMaxWidth().height(10.dp).semantics {
            progressBarRangeInfo = if (progress == null) ProgressBarRangeInfo.Indeterminate else ProgressBarRangeInfo(progress, 0f..1f)
        },
    ) {
        val gap = 3.dp.toPx()
        val count = ((size.width + gap) / (size.height + gap)).toInt().coerceAtLeast(1)
        val each = (size.width + gap) / count
        val lit = ((progress ?: 0f) * count).roundToInt()
        for (i in 0 until count) {
            val on = if (progress == null) (i - step).mod(count) < 4 else i < lit
            drawRect(if (on) Red else White.copy(alpha = 0.16f), Offset(i * each, 0f), Size(each - gap, size.height))
        }
    }
}

/** Columns of blocks that move with the sound. The height decides how many blocks fit on top of each other. */
@Composable
fun Equalizer(moving: Boolean, columns: Int, modifier: Modifier = Modifier) {
    val step = if (moving) ticks(110) else 0
    Canvas(modifier) {
        val gap = 3.dp.toPx()
        val block = (size.width + gap) / columns - gap
        val rows = ((size.height + gap) / (block + gap)).toInt().coerceAtLeast(1)
        for (x in 0 until columns) {
            val swing = (sin(step * 0.9f + x * 1.7f) + sin(step * 0.53f + x * 2.9f) + 2) / 4
            val height = if (moving) 1 + (swing * (rows - 1)).roundToInt() else 1
            for (y in 0 until height) {
                drawRect(Red, Offset(x * (block + gap), size.height - (y + 1) * (block + gap) + gap), Size(block, block))
            }
        }
    }
}

/** Counts up while on screen. */
@Composable
private fun ticks(every: Long): Int {
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(every) {
        while (true) {
            delay(every)
            count++
        }
    }
    return count
}

@Composable
fun Battery(percent: Int?, color: Color, modifier: Modifier = Modifier) = Canvas(modifier.size(38.dp, 19.dp)) {
    val line = 3.dp.toPx()
    drawRoundRect(color, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(size.height), Stroke(line))
    if (percent == null) return@Canvas
    val inset = line * 1.7f
    val height = size.height - 2 * inset
    val width = height + (size.width - 2 * inset - height) * percent.coerceIn(0, 100) / 100
    drawRoundRect(if (percent <= 15) Red else color, Offset(inset, inset), Size(width, height), CornerRadius(height))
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
