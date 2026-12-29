package dev.netrunners.visionone.glasses

import android.content.res.AssetManager
import dev.netrunners.visionone.protocol.GlassesMessage
import java.io.FileNotFoundException

/** A program for the glasses, as the compiler made it. The app carries the ones that belong to it. */
class Program(val image: ByteArray) {
    /** See the capabilities and boards in docs/protocol.md. Null when it is not for any glasses. */
    val board: Int? = when (if (image.size > HEADER_SIZE && image[0] == MAGIC) image[12].toInt() else -1) {
        5 -> 1
        9 -> 2
        else -> null
    }
    val build: Long = if (board == null) 0 else (0..3).sumOf { (image[BUILD_AT + it].toLong() and 0xFF) shl (8 * it) }
    val version: String = image.after(MARK)

    /** Also true for another program with the same version, which happens while it is being developed. */
    fun replaces(info: GlassesMessage.Info): Boolean {
        if (!info.canUpdate || board != info.board || build == info.build) return false
        return compareVersions(version, info.firmware) >= 0
    }

    companion object {
        private const val MAGIC = 0xE9.toByte()
        private const val HEADER_SIZE = 288
        private const val BUILD_AT = 0xB0 // the start of app_elf_sha256 in the application description of ESP-IDF
        private const val MARK = "vision-one-firmware "

        fun forBoard(board: Int, assets: AssetManager): Program? = try {
            Program(assets.open("glasses/$board.bin").use { it.readBytes() })
        } catch (_: FileNotFoundException) {
            null // the app was built without it
        }

        internal fun compareVersions(a: String, b: String): Int {
            fun numbers(version: String) = version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val (first, second) = numbers(a) to numbers(b)
            for (i in 0 until maxOf(first.size, second.size)) {
                val order = (first.getOrNull(i) ?: 0).compareTo(second.getOrNull(i) ?: 0)
                if (order != 0) return order
            }
            return 0
        }

        /** The text that follows [mark] in a file, up to its end sign. */
        private fun ByteArray.after(mark: String): String {
            val wanted = mark.encodeToByteArray()
            val start = (0..size - wanted.size).firstOrNull { at -> wanted.indices.all { this[at + it] == wanted[it] } } ?: return ""
            val from = start + wanted.size
            var end = from
            while (end < size && this[end] > ' '.code) end++
            return decodeToString(from, end)
        }
    }
}

/**
 * Cuts a program into packets: a 32-bit offset and what belongs there. The glasses confirm every few kilobytes.
 * Only so much is on its way at a time, and what got lost is sent again.
 */
class Upload(private val image: ByteArray, maxPacket: Int) {
    private val piece = maxPacket - 4
    private var sent = 0
    private var confirmed = 0
    val percent get() = (confirmed.toLong() * 100 / image.size).toInt()

    /** Null when it is time to wait for the glasses. */
    fun next(): ByteArray? {
        if (sent >= image.size || sent - confirmed >= WINDOW) return null
        val end = minOf(sent + piece, image.size)
        val offset = ByteArray(4) { (sent shr (8 * it)).toByte() }
        return (offset + image.copyOfRange(sent, end)).also { sent = end }
    }

    fun confirm(offset: Int) {
        confirmed = maxOf(confirmed, offset)
        sent = maxOf(sent, confirmed)
    }

    /** Nothing was heard for a while. */
    fun startAgain() {
        sent = confirmed
    }

    private companion object {
        const val WINDOW = 12 * 1024 // the glasses keep 80 packets
    }
}
