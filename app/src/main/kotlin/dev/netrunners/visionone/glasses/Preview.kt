package dev.netrunners.visionone.glasses

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer

/** Draws what the glasses show, with the glasses' own drawing code. */
class Preview {
    private val handle = create()
    private val pixels = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 2)

    /** The picture on the glasses. It stays here, so a screen that opens later has it at once. */
    val picture: Bitmap = createBitmap(WIDTH, HEIGHT, Bitmap.Config.RGB_565)

    init {
        connected(handle, now())
    }

    @Synchronized
    fun send(message: ByteArray) = message(handle, message, now())

    @Synchronized
    fun setBattery(percent: Int?) = battery(handle, percent ?: -1)

    /** The picture once everything that moved into it has arrived. */
    @Synchronized
    fun still(): Bitmap {
        render()
        render(ahead = 1000)
        return picture
    }

    /** Updates [picture]. Returns false when nothing changed. */
    @Synchronized
    fun render(ahead: Int = 0): Boolean {
        if (!draw(handle, pixels, now() + ahead)) return false
        pixels.rewind()
        picture.copyPixelsFromBuffer(pixels)
        return true
    }

    private fun now() = SystemClock.uptimeMillis().toInt()

    private external fun create(): Long
    private external fun connected(handle: Long, now: Int)
    private external fun battery(handle: Long, percent: Int)
    private external fun message(handle: Long, data: ByteArray, now: Int)
    private external fun draw(handle: Long, buffer: ByteBuffer, now: Int): Boolean

    companion object {
        const val WIDTH = 160
        const val HEIGHT = 80

        init {
            System.loadLibrary("preview")
        }
    }
}
