package dev.netrunners.visionone.session

import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.Heard
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.ai.toCyrillic
import dev.netrunners.visionone.ai.toLatin
import dev.netrunners.visionone.protocol.PhoneMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CaptionLine(val id: Int, val text: String, val final: Boolean, val translation: String? = null)

/** Shows what people around say, translated when that is on. */
class Captions(
    private val engine: AiEngine,
    private val settings: SettingsStore,
    private val audio: () -> Flow<ByteArray>,
    private val send: (PhoneMessage) -> Unit,
    private val report: (Exception) -> Unit,
) {
    private val _lines = MutableStateFlow<List<CaptionLine>>(emptyList())
    val lines: StateFlow<List<CaptionLine>> = _lines.asStateFlow()
    private var nextId = 0

    /** Listens until cancelled. */
    suspend fun run() = coroutineScope {
        val s = settings.current()
        val spoken = s.spoken
        val target = if (spoken == Language.English) Language.Serbian else Language.English
        fun script(text: String, language: Language) =
            if (language != Language.Serbian) text else if (s.cyrillic) text.toCyrillic() else text.toLatin()

        val finished = Channel<CaptionLine>(Channel.UNLIMITED)
        val translator = launch {
            for (line in finished) {
                try {
                    val translated = engine.translate(line.text, spoken, target)
                    if (translated.isNotBlank()) show(line.copy(translation = script(translated, target)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    report(e) // the captions go on without it
                }
            }
        }
        var id = newId()
        engine.transcribe(audio(), spoken, s.speechModel).collect { heard ->
            when (heard) {
                is Heard.Partial -> show(CaptionLine(id, script(heard.text, spoken), final = false))
                is Heard.Final -> {
                    val line = CaptionLine(id, script(heard.text, spoken), final = true)
                    show(line)
                    if (s.translate) finished.send(line)
                    id = newId()
                }
                Heard.EndOfTurn -> Unit
            }
        }
        finished.close()
        translator.join()
    }

    fun clear() {
        _lines.value = emptyList()
    }

    /** Sends the last lines again, for glasses that just connected. */
    fun resend() = _lines.value.takeLast(4).forEach { send(it.message()) }

    private fun show(line: CaptionLine) {
        _lines.update { lines -> (if (lines.any { it.id == line.id }) lines.map { if (it.id == line.id) line else it } else lines + line).takeLast(200) }
        send(line.message())
    }

    // The translation takes the place of the original, because the screen only fits four rows.
    private fun CaptionLine.message() = PhoneMessage.Caption(id, translation ?: text, final, translated = translation != null)

    private fun newId() = nextId.also { nextId = (nextId + 1) and 0xFFFF }
}
