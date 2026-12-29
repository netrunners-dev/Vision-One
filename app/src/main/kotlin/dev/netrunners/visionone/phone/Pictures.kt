package dev.netrunners.visionone.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import dev.netrunners.visionone.R
import dev.netrunners.visionone.glasses.Preview
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Pictures for the card among the notifications. Android draws that outside of the app, where neither Compose nor the font of the brand
 * work. In a picture made of blocks, `#` is white and `o` is red.
 */

private val GLASSES = listOf(
    ".oooooooo..oooooooo.",
    "oooooooooooooooooooo",
    "oo......oooo......oo",
    "oo.##....oo.##....oo",
    "oo.#.....oo.#.....oo",
    "oo.......oo.......oo",
    ".oo.....oooo.....oo.",
    "..ooooooo..ooooooo..",
)

/** The glasses fill up while they get a new program. */
fun glasses(filled: Float = 0f): List<String> {
    val lenses = 2..6
    val full = (filled * lenses.count()).roundToInt()
    return GLASSES.mapIndexed { y, row ->
        if (y !in lenses || y <= lenses.last - full) row else row.first() + row.drop(1).dropLast(1).replace('.', '#') + row.last()
    }
}

private val HOURGLASS = listOf(
    "##########",
    ".#......#.",
    ".#......#.",
    ".#......#.",
    "..#....#..",
    "...#..#...",
    "...#oo#...",
    "...#oo#...",
    "...#..#...",
    "..#....#..",
    ".#......#.",
    ".#......#.",
    ".#......#.",
    "##########",
)

/** The sand runs down grain by grain, from the middle of the top and to the middle of the bottom. */
fun hourglass(progress: Float): List<String> {
    fun grains(rows: IntProgression) = rows.flatMap { y ->
        val inside = HOURGLASS[y].indexOf('#') + 1 until HOURGLASS[y].lastIndexOf('#')
        inside.sortedBy { abs(it - 4.5f) }.map { x -> x to y }
    }
    val above = grains(2..5)
    val below = grains(12 downTo 10)
    val fallen = (progress.coerceIn(0f, 1f) * above.size).roundToInt()
    val sand = (above.drop(fallen) + below.take(fallen)).toSet()
    return HOURGLASS.mapIndexed { y, row -> String(CharArray(row.length) { x -> if (x to y in sand) 'o' else row[x] }) }
}

/** The screen of the glasses. */
fun screen(context: Context, preview: Preview): Bitmap {
    val picture = preview.still()
    // As wide as the card or wider, because the sides fade out anyway.
    val (columns, rows) = Preview.WIDTH + 32 to Preview.HEIGHT + 8
    return lights(context, columns, rows, size = 1.6f, left = 0.2f) { x, y ->
        val (px, py) = x - (columns - Preview.WIDTH) / 2 to y - (rows - Preview.HEIGHT) / 2
        val color = if (px in 0 until Preview.WIDTH && py in 0 until Preview.HEIGHT) picture[px, py] else Color.BLACK
        if (color == Color.BLACK) 0 else color
    }
}

/** A picture of blocks at the right side of the card, on a field of lights that begins next to the words. */
fun art(context: Context, picture: List<String>): Bitmap {
    val (columns, rows) = 52 to 25
    val (left, top) = columns - 4 - picture[0].length to (rows - picture.size) / 2
    return lights(context, columns, rows, size = 3.5f, left = 0.35f) { x, y -> color(context, picture.getOrNull(y - top)?.getOrNull(x - left)) }
}

/** The same without the lights around it, for the folded card. */
fun smallArt(context: Context, picture: List<String>): Bitmap =
    lights(context, picture[0].length, picture.size, size = 3f) { x, y -> color(context, picture[y][x]) }

private fun color(context: Context, block: Char?) = when (block) {
    '#' -> Color.WHITE
    'o' -> context.getColor(R.color.red)
    else -> 0
}

/**
 * Small lights, like the screen of the glasses in the app. [lit] has the color of a light, or 0 for one that is off. All have the same
 * whole number of pixels, about [size] dp, so none looks thicker than the others. Those that are off fade out towards the edges, on the
 * [left] within this part of the width. Without it they are not there at all.
 */
private fun lights(context: Context, columns: Int, rows: Int, size: Float, left: Float? = null, lit: (x: Int, y: Int) -> Int): Bitmap {
    val light = (size * context.resources.displayMetrics.density).toInt().coerceAtLeast(2)
    val bitmap = createBitmap(columns * light, rows * light)
    val canvas = Canvas(bitmap)
    val paint = Paint()
    fun draw(color: (Int, Int) -> Int) {
        for (y in 0 until rows) for (x in 0 until columns) {
            paint.color = color(x, y)
            val (px, py) = (x * light).toFloat() to (y * light).toFloat()
            if (paint.alpha > 0) canvas.drawRect(px, py, px + light - 1, py + light - 1, paint)
        }
    }
    if (left != null) {
        draw { _, _ -> UNLIT }
        val edges = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        val (width, height) = bitmap.width.toFloat() to bitmap.height.toFloat()
        val colors = intArrayOf(0, Color.BLACK, Color.BLACK, 0)
        edges.shader = LinearGradient(0f, 0f, width, 0f, colors, floatArrayOf(0f, left, 0.8f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPaint(edges)
        edges.shader = LinearGradient(0f, 0f, 0f, height, colors, floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPaint(edges)
    }
    draw(lit)
    return bitmap.asShared() // Android passes it on without a copy
}

/** A number in the font of the brand, with blocks of so many pixels. The colon is red, like that of the clock. */
fun number(context: Context, text: String, block: Int): Bitmap {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(context, R.font.vision_pixel)
        textSize = block * FONT_BLOCKS
    }
    val top = -Rect().also { paint.getTextBounds(text, 0, text.length, it) }.top
    val bitmap = createBitmap(paint.measureText(text).roundToInt(), top)
    val canvas = Canvas(bitmap)
    var x = 0f
    for (c in text) {
        paint.color = if (c == ':') context.getColor(R.color.red) else Color.WHITE
        canvas.drawText(c.toString(), x, top.toFloat(), paint)
        x += paint.measureText(c.toString())
    }
    return bitmap.asShared()
}

private const val UNLIT = 0x17FFFFFF

/** The size of the font of the brand, in its blocks. */
private const val FONT_BLOCKS = 2048f / 200
