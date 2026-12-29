package dev.netrunners.visionone.glasses

import dev.netrunners.visionone.protocol.AssistantState
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.PhoneMessage.Assistant
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import kotlinx.coroutines.flow.StateFlow

sealed interface LinkState {
    data object Off : LinkState
    data object BluetoothOff : LinkState
    data object Searching : LinkState
    data object Connecting : LinkState

    /** The glasses show a code that has to be entered on the phone. */
    data object Pairing : LinkState

    /** The glasses forgot this phone. The old pairing has to be removed in the Bluetooth settings. */
    data object PairAgain : LinkState
    data class Connected(val info: GlassesMessage.Info, val status: GlassesMessage.Status? = null) : LinkState
}

/** The connection to one pair of glasses. */
interface Glasses {
    val state: StateFlow<LinkState>

    /** Finds the glasses and stays connected until [stop]. */
    fun start()
    fun stop()

    /** Forgets the paired glasses, so that [start] looks for new ones. */
    suspend fun forget()

    /** Queues a message. It is dropped when the glasses are not connected. */
    fun send(message: PhoneMessage)
}

/** Messages waiting for the radio. Newer ones replace those that no longer matter. */
class Outbox {
    private val waiting = ArrayDeque<PhoneMessage>()

    @Synchronized
    fun put(message: PhoneMessage) {
        val last = waiting.lastOrNull()
        if (message is Assistant && message.state == AssistantState.Append && last is Assistant && last.state == AssistantState.Append &&
            (last.text.length + message.text.length) * MAX_BYTES_PER_CHAR < MAX_TEXT
        ) {
            waiting[waiting.lastIndex] = Assistant(AssistantState.Append, last.text + message.text)
            return
        }
        val old = waiting.indexOfFirst { replaces(message, it) }
        if (old >= 0) waiting[old] = message else waiting.addLast(message)
    }

    @Synchronized
    fun take(): PhoneMessage? = waiting.removeFirstOrNull()

    @Synchronized
    fun clear() = waiting.clear()

    private fun replaces(new: PhoneMessage, old: PhoneMessage) = when (new) {
        is Caption -> old is Caption && old.line == new.line
        is PhoneMessage.Time, is PhoneMessage.Display, is PhoneMessage.Music, is PhoneMessage.Timer -> new::class == old::class
        else -> false
    }

    private companion object {
        const val MAX_BYTES_PER_CHAR = 3
        const val MAX_TEXT = 1000
    }
}
