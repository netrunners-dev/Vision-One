package dev.netrunners.visionone.session

import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.EngineException
import dev.netrunners.visionone.ai.Heard
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.ai.Turn
import dev.netrunners.visionone.ai.toLatin
import dev.netrunners.visionone.protocol.AssistantState
import dev.netrunners.visionone.protocol.PhoneMessage
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { Idle, Listening, Thinking, Answering, Failed }

data class Chat(val turns: List<Turn> = emptyList(), val phase: Phase = Phase.Idle, val heard: String = "")

/** Questions and answers. Earlier turns stay in the conversation, so follow-up questions work. */
class Assistant(
    private val engine: AiEngine,
    private val settings: SettingsStore,
    private val audio: () -> Flow<ByteArray>,
    private val send: (PhoneMessage) -> Unit,
    private val startTimer: (TimerRequest) -> Unit,
    private val log: (Throwable) -> Unit,
) {
    private val _chat = MutableStateFlow(Chat())
    val chat: StateFlow<Chat> = _chat.asStateFlow()

    /** True when the glasses have an answer or an error to show. */
    val hasAnswer get() = _chat.value.let { it.phase == Phase.Failed || it.turns.lastOrNull()?.fromUser == false && !cancelled }
    private var cancelled = false

    /** Listens for one question and answers it. The question ends with a pause. */
    suspend fun listen(language: Language) = guarded {
        enter(Phase.Listening)
        val heard = StringBuilder()
        withTimeoutOrNull(MAX_LISTENING) {
            engine.transcribe(audio(), language, settings.current().speechModel)
                .takeWhile { it != Heard.EndOfTurn || heard.isEmpty() }
                .collect {
                    if (it is Heard.Final) heard.append(it.text).append(' ')
                    val partial = (it as? Heard.Partial)?.text.orEmpty()
                    _chat.update { chat -> chat.copy(heard = "$heard$partial".trim()) }
                }
        }
        val question = heard.trim().toString()
        if (question.isNotEmpty()) return@guarded answer(question, language)
        cancelled = true
        enter(Phase.Idle)
    }

    suspend fun ask(question: String, language: Language) = guarded { answer(question.trim(), language) }

    fun clear() {
        _chat.value = Chat()
    }

    private suspend fun answer(question: String, language: Language) {
        _chat.update { it.copy(turns = it.turns + Turn(fromUser = true, question), heard = "") }
        parseTimer(question)?.let {
            startTimer(it)
            reply(timerReply(it, question))
            return enter(Phase.Idle)
        }
        enter(Phase.Thinking)
        val latin = !settings.current().cyrillic
        val text = StringBuilder()
        engine.answer(_chat.value.turns.takeLast(MAX_TURNS), language, settings.current().assistantModel).collect { piece ->
            val clean = piece.filterNot { it in MARKDOWN }.let { if (latin) it.toLatin() else it }
            if (clean.isEmpty() || (text.isEmpty() && clean.isBlank())) return@collect
            text.append(clean)
            if (_chat.value.phase != Phase.Answering) {
                _chat.update { it.copy(phase = Phase.Answering, turns = it.turns + Turn(fromUser = false, "")) }
            }
            _chat.update { it.copy(turns = it.turns.dropLast(1) + Turn(fromUser = false, text.toString())) }
            send(PhoneMessage.Assistant(AssistantState.Append, clean))
        }
        if (text.isEmpty()) throw EngineException("The answer was empty")
        send(PhoneMessage.Assistant(AssistantState.Done))
        _chat.update { it.copy(phase = Phase.Idle) }
    }

    private fun reply(text: String) {
        _chat.update { it.copy(turns = it.turns + Turn(fromUser = false, text)) }
        send(PhoneMessage.Assistant(AssistantState.Thinking))
        send(PhoneMessage.Assistant(AssistantState.Append, text))
        send(PhoneMessage.Assistant(AssistantState.Done))
    }

    private fun enter(phase: Phase) {
        _chat.update { it.copy(phase = phase, heard = "") }
        when (phase) {
            Phase.Listening -> send(PhoneMessage.Assistant(AssistantState.Listening))
            Phase.Thinking -> send(PhoneMessage.Assistant(AssistantState.Thinking))
            else -> Unit
        }
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        cancelled = false
        try {
            block()
        } catch (e: CancellationException) {
            cancelled = true
            _chat.update { it.copy(phase = Phase.Idle, heard = "") }
            throw e
        } catch (e: EngineException) {
            fail(e)
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun fail(e: Exception) {
        log(e)
        _chat.update { it.copy(phase = Phase.Failed, heard = e.message.orEmpty()) }
        send(PhoneMessage.Assistant(AssistantState.Error, e.message.orEmpty()))
    }

    private companion object {
        val MAX_LISTENING = 30.seconds
        const val MAX_TURNS = 8
        const val MARKDOWN = "*#`"
    }
}

private val SERBIAN_HINT = Regex("tajmer|podseti|odbroj", RegexOption.IGNORE_CASE)

internal fun timerReply(timer: TimerRequest, question: String): String {
    val serbian = SERBIAN_HINT.containsMatchIn(question.toLatin())
    val h = timer.seconds / 3600
    val m = timer.seconds / 60 % 60
    val s = timer.seconds % 60
    val time = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    return if (serbian) "Tajmer je pokrenut: $time" else "Timer started: $time"
}
