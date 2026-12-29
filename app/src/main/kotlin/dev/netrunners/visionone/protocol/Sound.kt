package dev.netrunners.visionone.protocol

/** Turns the sound of the glasses back into 16-bit little-endian PCM, see docs/protocol.md. Use one per stream. */
class SoundDecoder {
    private var next = -1

    /** Fills in silence for lost packets, so that the time stays right. */
    fun decode(packet: ByteArray): ByteArray {
        if (packet.size <= HEADER || packet[3] !in STEPS.indices) return ByteArray(0)
        val sequence = packet[0].toInt() and 0xFF
        val size = (packet.size - HEADER) * 4
        val lost = if (next < 0) 0 else (sequence - next) and 0xFF
        next = (sequence + 1) and 0xFF

        val start = if (lost <= MAX_LOST) lost * size else 0
        val out = ByteArray(start + size)
        var at = start
        var last = (packet[1].toInt() and 0xFF) or (packet[2].toInt() shl 8)
        var index = packet[3].toInt()
        for (i in HEADER until packet.size) {
            for (code in intArrayOf(packet[i].toInt() and 15, packet[i].toInt() shr 4 and 15)) {
                val step = STEPS[index]
                val change = (step shr 3) + (if (code and 4 != 0) step else 0) + (if (code and 2 != 0) step shr 1 else 0) + if (code and 1 != 0) step shr 2 else 0
                last = (if (code and 8 != 0) last - change else last + change).coerceIn(-32768, 32767)
                index = (index + NEXT_INDEX[code and 7]).coerceIn(STEPS.indices)
                out[at++] = last.toByte()
                out[at++] = (last shr 8).toByte()
            }
        }
        return out
    }

    private companion object {
        const val HEADER = 4
        const val MAX_LOST = 60 // almost two seconds
        val NEXT_INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)
        val STEPS = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209,
            230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749,
            3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623,
            27086, 29794, 32767,
        )
    }
}
