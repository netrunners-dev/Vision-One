package dev.netrunners.visionone.glasses

import android.graphics.Bitmap
import android.os.SystemClock
import java.nio.ByteBuffer

/** Draws what the glasses show, with the glasses' own drawing code. */
class Preview {
    private val handle = create()
    private val pixels = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 2)

    init {
        connected(handle, now())
    }

    @Synchronized
    fun send(message: ByteArray) = message(handle, message, now())

    @Synchronized
    fun setBattery(percent: Int?) = battery(handle, percent ?: -1)

    /** Updates [bitmap], which must be [WIDTH] x [HEIGHT] in RGB_565. Returns false when nothing changed. */
    @Synchronized
    fun render(bitmap: Bitmap): Boolean {
        if (!draw(handle, pixels, now())) return false
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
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
