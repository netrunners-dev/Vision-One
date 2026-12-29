package dev.netrunners.visionone.ui

import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import dev.netrunners.visionone.R
import dev.netrunners.visionone.glasses.Preview
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Corners in the picture of the glasses, clockwise from the top left: the clear plate, and the image on it.
private val PLATE = floatArrayOf(301f, 49f, 684f, 72f, 684f, 287f, 301f, 282f)
private val IMAGE = floatArrayOf(322f, 68f, 664f, 89f, 664f, 269f, 322f, 263f)

/** The width that all sizes below are made for. Other screens scale the whole picture. */
private const val WIDTH = 411f

/**
 * The logo with the glasses in front of it. Their plate shows what the wearer sees right now.
 * When [focused], the logo makes room and the glasses come closer. On a [compact] screen only the plate stays.
 */
@Composable
fun Hero(preview: Preview, focused: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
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
    val focus by animateFloatAsState(if (focused) 1f else 0f, tween(450), label = "focus")
    val vision = painterResource(R.drawable.logo_vision)
    val one = painterResource(R.drawable.logo_one)
    val glasses = ImageBitmap.imageResource(R.drawable.glasses_front)
    val version = rememberTextMeasurer().measure(stringResource(R.string.version, appVersion().substringBeforeLast('.')), MaterialTheme.typography.titleSmall)
    val plate = remember {
        Path().apply {
            moveTo(PLATE[0], PLATE[1])
            for (i in 2 until PLATE.size step 2) lineTo(PLATE[i], PLATE[i + 1])
            close()
        }
    }
    val onPlate = remember {
        val w = Preview.WIDTH.toFloat()
        val h = Preview.HEIGHT.toFloat()
        Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, IMAGE, 0, 4) }
    }
    // Like the real thing: light adds to what is behind it, and black stays clear.
    val light = remember {
        Paint().apply {
            isFilterBitmap = true
            blendMode = android.graphics.BlendMode.SCREEN
        }
    }
    val layer = remember { androidx.compose.ui.graphics.Paint() }
    val window = LocalWindowInfo.current.containerSize
    val description = stringResource(R.string.preview)
    Canvas(
        modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val height = (lerp(278f, if (compact) 150f else 186f, focus) * constraints.maxWidth / WIDTH).roundToInt()
                val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(placeable.width, height) { placeable.place(0, 0) }
            }
            .semantics { contentDescription = description },
    ) {
        frame // redraws when it changes
        val unit = size.width / WIDTH
        val fade = 1 - focus
        fun logo(part: Painter, top: Float, ratio: Float) = translate(25 * unit, (top - 30 * focus) * unit) {
            with(part) { draw(Size(361 * unit, 361 * unit * ratio), fade) }
        }
        if (fade > 0) {
            logo(vision, 12f, 50f / 327)
            logo(one, 158f, 100f / 327)
            drawText(version, White, Offset(284 * unit, 113 * unit - version.size.height / 2f), fade)
        }
        val scale = lerp(0.426f, 0.593f, focus) * unit
        val whole = Size(size.width, 300 * unit)
        drawContext.canvas.saveLayer(Rect(Offset.Zero, whole), layer)
        withTransform({
            translate(lerp(-22f, -78f, focus) * unit, lerp(42f, if (compact) -14f else 6f, focus) * unit)
            scale(scale, scale, Offset.Zero)
        }) {
            drawPath(plate, Ink, 0.82f)
            drawImage(glasses, filterQuality = FilterQuality.Medium)
            drawIntoCanvas { it.nativeCanvas.drawBitmap(preview.picture, onPlate, light) }
        }
        if (focus > 0) {
            // Up close, the frame fades out towards the line above and the buttons below.
            val clear = Ink.copy(alpha = fade)
            val end = if (compact) 150f else 186f
            drawRect(
                Brush.verticalGradient(0f to clear, 40f / 300 to Ink, end / 300 to Ink, (end + 70) / 300 to clear, endY = whole.height),
                size = whole, blendMode = BlendMode.DstIn,
            )
        }
        if (size.width < window.width) {
            // On a tablet the picture ends before the screen does.
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.12f to Ink, 0.88f to Ink, 1f to Color.Transparent), size = whole, blendMode = BlendMode.DstIn)
        }
        drawContext.canvas.restore()
    }
}

@Composable
fun appVersion(): String {
    val context = LocalContext.current
    return remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
}
