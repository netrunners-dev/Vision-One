package dev.netrunners.visionone.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.R
import dev.netrunners.visionone.glasses.Preview
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything has corners cut in steps, like the letters of the logo. [insets] are the blocks missing in each row of a corner. */
class BlockShape(private val block: Dp, private vararg val insets: Int) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val (w, h) = size
        // Something small gets smaller steps instead of steps that run into each other.
        val u = with(density) { block.toPx() }.coerceAtMost(size.minDimension / (2 * insets.max().coerceAtLeast(insets.size)))
        val corner = buildList {
            add(Offset(0f, insets.size * u))
            for (i in insets.indices.reversed()) {
                add(Offset(insets[i] * u, (i + 1) * u))
                add(Offset(insets[i] * u, i * u))
            }
        }
        return Outline.Generic(
            Path().apply {
                moveTo(corner[0].x, corner[0].y)
                corner.forEach { lineTo(it.x, it.y) }
                corner.asReversed().forEach { lineTo(w - it.x, it.y) }
                corner.forEach { lineTo(w - it.x, h - it.y) }
                corner.asReversed().forEach { lineTo(it.x, h - it.y) }
                close()
            },
        )
    }
}

val TileShape = BlockShape(4.dp, 3, 1, 1)
val KeyShape = BlockShape(3.dp, 2, 1)

/**
 * What the wearer sees right now, as a field of small lights that fades out towards the edges.
 * The picture comes from the same code that runs on the glasses.
 */
@Composable
fun GlassesScreen(preview: Preview, modifier: Modifier = Modifier) {
    var frame by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(preview) {
        val drawing = lifecycleScope.launch {
            while (true) {
                if (preview.render()) frame++
                delay(33)
            }
        }
        onStopOrDispose { drawing.cancel() }
    }
    val description = stringResource(R.string.preview)
    Spacer(
        modifier.fillMaxWidth().aspectRatio(1.72f).semantics { contentDescription = description }.drawWithCache {
            // Every pixel of the glasses is a whole number of pixels here, so all lights have the same size.
            val light = ((size.width - 2 * Space.Edge.toPx()) / Preview.WIDTH).toInt().coerceAtLeast(1)
            val picture = RectF(0f, 0f, light * Preview.WIDTH.toFloat(), light * Preview.HEIGHT.toFloat())
            picture.offsetTo(((size.width - picture.width()) / 2).roundToInt().toFloat(), ((size.height - picture.height()) / 2).roundToInt().toFloat())
            val unlit = lights(light, picture) { gap -> if (gap) Color.Transparent else White.copy(alpha = 0.09f) }
            val gaps = lights(light, picture) { gap -> if (gap) Black else Color.Transparent }
            val lit = Paint().apply {
                isFilterBitmap = false
                blendMode = BlendMode.SCREEN
            }
            val clear = Black.copy(alpha = 0f)
            val sides = Brush.horizontalGradient(0f to Black, 0.14f to clear, 0.86f to clear, 1f to Black)
            val ends = Brush.verticalGradient(0f to Black, 0.2f to clear, 0.8f to clear, 1f to Black)
            onDrawBehind {
                frame // redraws when it changes
                drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, size.height, unlit) }
                drawRect(sides)
                drawRect(ends)
                drawIntoCanvas {
                    it.nativeCanvas.drawBitmap(preview.picture, null, picture, lit)
                    if (light > 2) it.nativeCanvas.drawRect(picture, gaps)
                }
            }
        },
    )
}

/** Repeats one light with the gap next to it. */
private fun lights(size: Int, area: RectF, color: (gap: Boolean) -> Color): Paint {
    val picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    for (x in 0 until size) for (y in 0 until size) picture.setPixel(x, y, color(x == size - 1 || y == size - 1).toArgb())
    val repeated = BitmapShader(picture, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    repeated.setLocalMatrix(Matrix().apply { setTranslate(area.left, area.top) })
    return Paint().apply { shader = repeated }
}

/** Progress in blocks. Without a value the blocks run along. */
@Composable
fun BlockBar(progress: Float?, modifier: Modifier = Modifier, color: Color = Red, rest: Color = White.copy(alpha = 0.14f)) {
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
            drawRect(if (on) color else rest, Offset(i * each, 0f), Size(each - gap, size.height))
        }
    }
}

/** Columns of blocks that move with the sound. The height decides how many blocks fit on top of each other. */
@Composable
fun Equalizer(moving: Boolean, columns: Int, modifier: Modifier = Modifier, color: Color = Red, gap: Dp = 3.dp) {
    val step = if (moving) ticks(110) else 0
    Canvas(modifier) {
        val space = gap.toPx()
        val block = (size.width + space) / columns - space
        val rows = ((size.height + space) / (block + space)).toInt().coerceAtLeast(1)
        for (x in 0 until columns) {
            val swing = (sin(step * 0.9f + x * 1.7f) + sin(step * 0.53f + x * 2.9f) + 2) / 4
            val height = if (moving) 1 + (swing * (rows - 1)).roundToInt() else 1
            for (y in 0 until height) {
                drawRect(color, Offset(x * (block + space), size.height - (y + 1) * (block + space) + space), Size(block, block))
            }
        }
    }
}

/** Compares some numbers in columns of [rows] blocks. The last one is the one that matters now. */
@Composable
fun BlockColumns(values: List<Int>, rows: Int, modifier: Modifier = Modifier) = Canvas(modifier) {
    val gap = 2.dp.toPx()
    val width = (size.width + gap) / values.size - gap
    val height = (size.height + gap) / rows - gap
    val most = values.max().coerceAtLeast(1)
    values.forEachIndexed { x, value ->
        val lit = if (value == 0) 0 else (rows * value.toFloat() / most).roundToInt().coerceAtLeast(1)
        for (y in 0 until rows) {
            val color = if (y >= lit) White.copy(alpha = 0.1f) else if (x == values.lastIndex) Red else White.copy(alpha = 0.6f)
            drawRect(color, Offset(x * (width + gap), size.height - (y + 1) * (height + gap) + gap), Size(width, height))
        }
    }
}

/** Counts up while on screen. */
@Composable
fun ticks(every: Long): Int {
    var count by remember { mutableIntStateOf(0) }
    LaunchedEffect(every) {
        while (true) {
            delay(every)
            count++
        }
    }
    return count
}
