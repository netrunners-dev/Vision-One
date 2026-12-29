package dev.netrunners.visionone.ai

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import dev.netrunners.visionone.R
import io.tether.qvac.sdk.QvacClient
import io.tether.qvac.sdk.QvacCompletionOptions
import io.tether.qvac.sdk.QvacGenerationOptions
import io.tether.qvac.sdk.QvacMessage
import io.tether.qvac.sdk.QvacProgressEvent
import io.tether.qvac.sdk.QvacWorkerStartException
import io.tether.qvac.sdk.barekit.AndroidServiceTransport
import io.tether.qvac.sdk.barekit.QvacWorkerRemoteException
import io.tether.qvac.sdk.completion
import io.tether.qvac.sdk.generated.ModelConstant
import io.tether.qvac.sdk.generated.Models
import io.tether.qvac.sdk.generated.schema.TranscribeStreamRequest
import io.tether.qvac.sdk.models
import io.tether.qvac.sdk.run
import io.tether.qvac.sdk.speech
import io.tether.qvac.sdk.translation
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Runs everything on the phone with the QVAC SDK. Models are downloaded on first use and kept by the SDK. */
class QvacEngine(private val context: Context) : AiEngine {
    override val name = "QVAC"
    override val available = "arm64-v8a" in Build.SUPPORTED_ABIS
    override val activity = MutableStateFlow<EngineActivity>(EngineActivity.Idle)

    private val speech = listOf(Models.WHISPER_SMALL_Q8_0 to "Whisper Small", Models.WHISPER_BASE_Q8_0 to "Whisper Base")

    /** Gemma gets more answers right, but takes almost 5 GB while it works. The first one is used until the user picks another. */
    private val assistant = listOf(Models.GEMMA4_2B_MULTIMODAL_Q4_K_M to "Gemma 4 E2B", Models.QWEN3_5_2B_MULTIMODAL_Q4_K_M to "Qwen3.5 2B")
        .let { if (memory() > MEMORY_FOR_GEMMA) it else it.reversed() }
    override val speechModels = speech.map(::option)
    override val assistantModels = assistant.map(::option)

    private val mutex = Mutex()
    private var client: QvacClient? = null

    /** Earlier turns of a conversation are needed in English again with every question. */
    private val translations: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>() {
            override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 100
        },
    )

    /** Loaded model ids by what they were loaded for. */
    private val loaded = mutableMapOf<Purpose, Loaded>()

    private enum class Purpose { Speech, Assistant, ToEnglish, FromEnglish }
    private data class Loaded(val key: String, val id: String)

    override fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?): Flow<Heard> = flow<Heard> {
        val source = choose(speech, model)
        val id = load(Purpose.Speech, source, "${source.first.name}:${language.code}", whisper(language))
        val request = TranscribeStreamRequest(modelId = id, emitVadEvents = true, endOfTurnSilenceMs = 1200)
        connected().speech.transcribeStream(request, audio).collect { event ->
            event.error?.let { throw EngineException(it) }
            val text = (event.text ?: event.segment?.text)?.trim()
            if (!text.isNullOrEmpty()) emit(Heard.Final(text))
            if (event.endOfTurn != null) emit(Heard.EndOfTurn)
        }
    }.catch { throw recover(it) }

    override suspend fun translate(text: String, from: Language, to: Language): String {
        val fromEnglish = from == Language.English
        val model = if (fromEnglish) Models.BERGAMOT_EN_SR else Models.BERGAMOT_SR_EN
        val source = if (from == Language.Serbian) text.forTranslation() else text
        translations[source]?.let { return it }
        val config = buildJsonObject {
            put("engine", "Bergamot")
            put("from", from.code)
            put("to", to.code)
            put("beamSize", 1)
            put("normalize", 1)
        }
        return try {
            val id = load(if (fromEnglish) Purpose.FromEnglish else Purpose.ToEnglish, model to "Bergamot", model.name, config)
            // The direction is part of the loaded model. Passing it here again is an error.
            connected().translation.run(modelId = id, text = source, modelType = model.engine, stream = false).text().trim()
                .let { if (fromEnglish) it.withNamesFrom(text) else it }.also { translations[source] = it }
        } catch (e: Exception) {
            throw recover(e)
        }
    }

    /**
     * Models that fit on a phone hardly know Serbian, but answer well in English. So a Serbian conversation
     * is translated on the way in, and the answer on the way out, one sentence at a time.
     */
    override fun answer(turns: List<Turn>, language: Language, model: String?, lookup: (suspend (String) -> String?)?): Flow<String> {
        if (language == Language.English) return complete(turns, model, lookup)
        return flow {
            val english = turns.map { it.copy(text = translate(it.text, language, Language.English)) }
            complete(english, model, lookup).sentences().collect { emit(translate(it, Language.English, language) + " ") }
        }
    }

    /**
     * A model of this size makes facts up, and does not notice when it should look something up. So it first only writes
     * what to search for, and then answers with what was found.
     */
    private fun complete(turns: List<Turn>, model: String?, lookup: (suspend (String) -> String?)?): Flow<String> = flow {
        val source = choose(assistant, model)
        val id = load(Purpose.Assistant, source, source.first.name, llm())
        val now = "Now it is ${NOW.format(LocalDateTime.now())}."
        val words = if (lookup == null) null else searchWords(id, turns, now)
        val facts = if (words == null) null else lookup?.invoke(words)
        val question = turns.last().text + when {
            words == null -> ""
            facts == null -> "\n\nThere is no internet now. Say so if you are not sure of the answer."
            else -> "\n\nUse these facts if they help, and do not mention them. If they do not help, say that you are not sure.\n\n$facts"
        }
        val earlier = turns.dropLast(1).map { if (it.fromUser) QvacMessage.user(it.text) else QvacMessage.assistant(it.text) }
        val run = generate(id, listOf(QvacMessage.system("$INSTRUCTIONS $now")) + earlier + QvacMessage.user(question), length = 400)
        emitAll(run.tokens.onCompletion { if (it != null) withContext(NonCancellable) { run.cancel() } })
        run.final.await()
    }.catch { throw recover(it) }

    /** Returns null when the question does not need any facts. */
    private suspend fun searchWords(id: String, turns: List<Turn>, now: String): String? {
        val examples = SEARCHES.flatMap { (question, words) -> listOf(QvacMessage.user(question), QvacMessage.assistant(words)) }
        // Together with the question before, "And in Paris?" makes sense.
        val questions = turns.filter { it.fromUser }.takeLast(2).joinToString("\n") { it.text }
        val answer = generate(id, listOf(QvacMessage.system("$SEARCH_INSTRUCTIONS $now")) + examples + QvacMessage.user(questions), length = 24)
        val words = answer.final.await().text.trim().lineSequence().first().trim('"', ' ', '.')
        return words.takeUnless { it.isEmpty() || it.equals("none", ignoreCase = true) }
    }

    private suspend fun generate(id: String, history: List<QvacMessage>, length: Long) = connected().completion.run(
        modelId = id,
        history = history,
        options = QvacCompletionOptions(
            captureThinking = true, // keeps the model's reasoning out of the answer
            generation = QvacGenerationOptions(temperature = 0.3, predict = length, reasoningBudget = 0),
        ),
    )

    override suspend fun release() = mutex.withLock {
        loaded.values.forEach { runCatching { client?.models?.unload(it.id, clearStorage = false) } }
        loaded.clear()
        client?.close()
        client = null
    }

    /** A worker that died or did not start stays unusable, so the next request gets a new one. */
    private suspend fun recover(error: Throwable): Throwable {
        if (error !is QvacWorkerRemoteException && error !is QvacWorkerStartException) return error
        withContext(NonCancellable) {
            mutex.withLock {
                loaded.clear()
                runCatching { client?.close() }
                client = null
            }
        }
        return EngineException(context.getString(R.string.engine_stopped), error)
    }

    private suspend fun connected(): QvacClient = mutex.withLock { open() }

    private suspend fun open(): QvacClient = client ?: QvacClient(AndroidServiceTransport.connect(context)).also { client = it }

    /** Loads a model, or returns it when the same one is loaded already. One model per purpose stays in memory. */
    private suspend fun load(purpose: Purpose, source: Pair<ModelConstant, String>, key: String, config: JsonObject): String =
        mutex.withLock {
            loaded[purpose]?.let { current ->
                if (current.key == key) return@withLock current.id
                loaded.remove(purpose)
                runCatching { open().models.unload(current.id, clearStorage = false) }
            }
            val (model, title) = source
            requireWifi(model, title)
            activity.value = EngineActivity.Loading(title)
            try {
                var id: String? = null
                open().models.loadWithProgress(model.src, model.engine, model.name, modelConfig = config).collect { event ->
                    when (event) {
                        is QvacProgressEvent.Progress -> {
                            val percent = event.value.percentage.toInt()
                            activity.value =
                                if (percent < 100) EngineActivity.Downloading(title, percent) else EngineActivity.Loading(title)
                        }
                        is QvacProgressEvent.Result -> {
                            if (!event.value.success) throw EngineException(event.value.error ?: "$title did not load")
                            id = event.value.modelId
                        }
                    }
                }
                (id ?: throw EngineException("$title did not load")).also { loaded[purpose] = Loaded(key, it) }
            } finally {
                activity.value = EngineActivity.Idle
            }
        }

    /** The models are large, so they are never downloaded over mobile data. */
    private suspend fun requireWifi(model: ModelConstant, title: String) {
        if (!context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered) return
        if (open().models.info(model.name).modelInfo.isCached) return
        throw EngineException(context.getString(R.string.needs_wifi, title, (model.expectedSize / 1_000_000).toInt()))
    }

    private fun whisper(language: Language) = buildJsonObject {
        put("audioFormat", "s16le")
        put("language", language.code)
        put("strategy", "greedy")
        put("threads", 4)
        put("translate", false)
        put("noTimestamps", true)
        put("suppressBlank", true)
        put("suppressNst", true)
        put("temperature", 0.0)
        // Whisper always works through 30 seconds of sound. Speech is cut after 7, so half of that is enough,
        // and a processor keeps up with live speech.
        put("audioCtx", 768)
        put("vadModelSrc", Models.VAD_SILERO_5_1_2.src)
        put("vadParams", buildJsonObject {
            put("threshold", 0.6)
            put("minSpeechDurationMs", 250)
            put("minSilenceDurationMs", 300)
            put("maxSpeechDurationS", 7.0) // long sentences appear in parts instead of all at the end
            put("speechPadMs", 100)
        })
        // Like the SDK's own Android sample. The GPU is left to the assistant.
        put("contextParams", buildJsonObject {
            put("useGpu", false)
            put("flashAttention", false)
        })
    }

    private fun llm() = buildJsonObject {
        put("ctxSize", 4096)
        put("device", "gpu")
        put("gpuLayers", 99)
    }

    private fun memory() = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem

    private fun choose(models: List<Pair<ModelConstant, String>>, id: String?) = models.firstOrNull { it.first.name == id } ?: models.first()

    private fun option(model: Pair<ModelConstant, String>) =
        ModelOption(model.first.name, model.second, (model.first.expectedSize / 1_000_000).toInt())

    private companion object {
        /** Lies between phones with 8 and with 12 GB, which report a little less than that. */
        const val MEMORY_FOR_GEMMA = 10_000_000_000

        const val INSTRUCTIONS =
            "You answer on the tiny screen of smart glasses. Answer in one or two short sentences. " +
                "Use plain text without lists, markdown or emoji. " +
                "You cannot do anything on the phone, like setting an alarm or calling, so never say that you did."

        const val SEARCH_INSTRUCTIONS =
            "You write search words for the English Wikipedia. Answer the last line with English search words only. " +
                "Answer NONE when no facts have to be looked up."

        /** They show the model what is wanted better than a longer instruction. */
        val SEARCHES = listOf(
            "Who is the mayor of Paris?" to "mayor of Paris",
            "Thank you!" to "NONE",
            "How many people live in Rome?\nAnd in Milan?" to "Milan population",
            "What is 12 times 8?" to "NONE",
            "Who sings Bad Guy?" to "Bad Guy song",
            "Who wrote Hamlet?\nTell me a joke" to "NONE",
            "Who won the last Super Bowl?" to "list of Super Bowl champions",
            "How do you say hello in French?" to "NONE",
        )

        val NOW: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm", Locale.ENGLISH)
    }
}
