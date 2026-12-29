package dev.netrunners.visionone.session

import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.EngineException
import dev.netrunners.visionone.ai.Heard
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.ai.Turn
import dev.netrunners.visionone.ai.toCyrillic
import dev.netrunners.visionone.ai.toLatin
import dev.netrunners.visionone.protocol.AssistantState
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.web.Source
import dev.netrunners.visionone.web.Web
import java.io.IOException
import java.time.LocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { Idle, Listening, Thinking, Searching, Answering, Failed }

/** Something that was said. The model only gets to see its own part of the conversation, not the [command]s that the app handled. */
data class Message(
    val fromUser: Boolean,
    val text: String,
    val sources: List<Source> = emptyList(),
    val choices: List<Choice> = emptyList(),
    val command: Boolean = false,
)

/** [detail] is what was heard so far, what is looked up, or what went wrong, depending on the [phase]. */
data class Chat(val messages: List<Message> = emptyList(), val phase: Phase = Phase.Idle, val detail: String = "")

/** Commands go to the phone, questions to the language model. Earlier ones stay in the conversation, so follow-ups work. */
class Assistant(
    private val engine: AiEngine,
    private val settings: SettingsStore,
    private val phone: Phone,
    private val web: Web,
    private val audio: () -> Flow<ByteArray>,
    private val send: (PhoneMessage) -> Unit,
    private val startTimer: (TimerRequest) -> Unit,
    private val show: (Command.Show) -> Unit,
    private val confirm: suspend (question: String, within: Duration) -> Gesture?,
    private val now: () -> LocalDateTime,
    private val log: (Throwable) -> Unit,
) {
    private val _chat = MutableStateFlow(Chat())
    val chat: StateFlow<Chat> = _chat.asStateFlow()

    /** True when the glasses have an answer or an error to show. */
    val hasAnswer get() = _chat.value.let { it.phase == Phase.Failed || it.messages.lastOrNull()?.fromUser == false && !cancelled }
    private var cancelled = false

    /** How long the last answer is worth a look. The glasses scroll long ones, about 20 letters in 1.5 seconds. */
    val readingTime: Duration get() = 10.seconds + 75.milliseconds * (_chat.value.messages.lastOrNull()?.text?.length ?: 0)
    private var last: Command? = null

    /** Listens for a question and answers it. The question ends with a pause. When something is missing, listens for that too. */
    suspend fun listen(language: Language) = guarded {
        do {
            val question = hear(language)
            if (question.isEmpty()) {
                cancelled = true
                return@guarded enter(Phase.Idle)
            }
            answer(question, language)
        } while (last is Command.Unfinished)
    }

    suspend fun ask(question: String, language: Language) = guarded { answer(question.trim(), language) }

    suspend fun choose(choice: Choice, language: Language) = guarded { run(choice.command, choice.label, language) }

    fun clear() {
        _chat.value = Chat()
        last = null
    }

    private suspend fun hear(language: Language): String {
        enter(Phase.Listening)
        val heard = StringBuilder()
        withTimeoutOrNull(MAX_LISTENING) {
            engine.transcribe(audio(), language, settings.current().speechModel)
                .takeWhile { it != Heard.EndOfTurn || heard.isEmpty() }
                .collect {
                    if (it is Heard.Final) heard.append(it.text).append(' ')
                    val partial = (it as? Heard.Partial)?.text.orEmpty()
                    _chat.update { chat -> chat.copy(detail = "$heard$partial".trim()) }
                }
        }
        return heard.trim().toString()
    }

    private suspend fun answer(question: String, language: Language) {
        parseCommand(question, now(), last)?.let { return run(it, question, language) }
        last = null
        add(Message(fromUser = true, question))
        enter(Phase.Thinking)
        val saved = settings.current()
        val found = mutableListOf<Source>()
        val turns = _chat.value.messages.filterNot { it.command }.takeLast(MAX_TURNS).map { Turn(it.fromUser, it.text) }
        val text = StringBuilder()
        engine.answer(turns, language, saved.assistantModel, if (saved.internet) lookup(saved.searchKey, found) else null).collect { piece ->
            val clean = piece.filterNot { it in MARKDOWN }.let { if (saved.cyrillic) it else it.toLatin() }
            if (clean.isEmpty() || (text.isEmpty() && clean.isBlank())) return@collect
            text.append(clean)
            if (_chat.value.phase != Phase.Answering) {
                add(Message(fromUser = false, ""))
                _chat.update { it.copy(phase = Phase.Answering, detail = "") }
            }
            _chat.update { it.copy(messages = it.messages.dropLast(1) + Message(fromUser = false, text.toString(), found)) }
            send(PhoneMessage.Assistant(AssistantState.Append, clean))
        }
        if (text.isEmpty()) throw EngineException("The answer was empty")
        send(PhoneMessage.Assistant(AssistantState.Done))
        _chat.update { it.copy(phase = Phase.Idle) }
    }

    /** Gives the engine facts for some search words, and keeps where they came from. */
    private fun lookup(key: String, found: MutableList<Source>): suspend (String) -> String? = { words ->
        _chat.update { it.copy(phase = Phase.Searching, detail = words) }
        try {
            web.search(words, key)?.also { found += it.sources }?.text
        } catch (e: IOException) {
            log(e)
            null
        } finally {
            _chat.update { it.copy(phase = Phase.Thinking, detail = "") }
        }
    }

    private suspend fun run(command: Command, spoken: String, language: Language) {
        last = command
        add(Message(fromUser = true, spoken, command = true))
        enter(Phase.Thinking)
        if (command is Command.Timer) startTimer(command.request)
        val reply = phone.run(command, language)
        val text = if (language == Language.Serbian && settings.current().cyrillic) reply.text.toCyrillic() else reply.text
        add(Message(fromUser = false, text, reply.sources, reply.choices, command = true))
        _chat.update { it.copy(phase = Phase.Idle) }
        if (command is Command.Show) return show(command)
        send(PhoneMessage.Assistant(AssistantState.Append, text))
        send(PhoneMessage.Assistant(AssistantState.Done))
        pick(reply.choices)?.let { run(it.command, it.label, language) }
    }

    /** Offers one after the other on the glasses. A nod takes it, a shake of the head leads to the next. */
    private suspend fun pick(choices: List<Choice>): Choice? {
        for (choice in choices) when (confirm("${choice.label}?", TO_ANSWER)) {
            Gesture.Yes -> return choice
            Gesture.No -> continue
            else -> return null
        }
        return null
    }

    private fun add(message: Message) = _chat.update { it.copy(messages = it.messages + message, detail = "") }

    private fun enter(phase: Phase) {
        _chat.update { it.copy(phase = phase, detail = "") }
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
            _chat.update { it.copy(phase = Phase.Idle, detail = "") }
            throw e
        } catch (e: EngineException) {
            fail(e)
        } catch (e: IOException) {
            fail(e)
        }
    }

    private fun fail(e: Exception) {
        log(e)
        _chat.update { it.copy(phase = Phase.Failed, detail = e.message.orEmpty()) }
        send(PhoneMessage.Assistant(AssistantState.Error, e.message.orEmpty()))
    }

    private companion object {
        val MAX_LISTENING = 30.seconds
        val TO_ANSWER = 10.seconds
        const val MAX_TURNS = 8
        const val MARKDOWN = "*#`"
    }
}
