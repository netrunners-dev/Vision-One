package dev.netrunners.visionone.ai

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
import java.util.Collections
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
    private val assistant = listOf(Models.QWEN3_5_2B_MULTIMODAL_Q4_K_M to "Qwen3.5 2B", Models.QWEN3_1_7B_INST_Q4 to "Qwen3 1.7B")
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
        // The model reads both scripts, but in Latin it turns Novi Sad into New York.
        val source = if (from == Language.Serbian) text.toCyrillic() else text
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
                .also { translations[source] = it }
        } catch (e: Exception) {
            throw recover(e)
        }
    }

    /**
     * Models that fit on a phone hardly know Serbian, but answer well in English. So a Serbian conversation
     * is translated on the way in, and the answer on the way out, one sentence at a time.
     */
    override fun answer(turns: List<Turn>, language: Language, model: String?): Flow<String> {
        if (language == Language.English) return complete(turns, model)
        return flow {
            val english = turns.map { it.copy(text = translate(it.text, language, Language.English)) }
            complete(english, model).sentences().collect { emit(translate(it, Language.English, language) + " ") }
        }
    }

    private fun complete(turns: List<Turn>, model: String?): Flow<String> = flow {
        val source = choose(assistant, model)
        val id = load(Purpose.Assistant, source, source.first.name, llm())
        val run = connected().completion.run(
            modelId = id,
            history = listOf(QvacMessage.system(INSTRUCTIONS)) +
                turns.map { if (it.fromUser) QvacMessage.user(it.text) else QvacMessage.assistant(it.text) },
            options = QvacCompletionOptions(
                captureThinking = true, // keeps the model's reasoning out of the answer
                generation = QvacGenerationOptions(temperature = 0.6, predict = 400, reasoningBudget = 0),
            ),
        )
        emitAll(run.tokens.onCompletion { if (it != null) withContext(NonCancellable) { run.cancel() } })
        run.final.await()
    }.catch { throw recover(it) }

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
        put("ctxSize", 2048)
        put("device", "gpu")
        put("gpuLayers", 99)
    }

    private fun choose(models: List<Pair<ModelConstant, String>>, id: String?) = models.firstOrNull { it.first.name == id } ?: models.first()

    private fun option(model: Pair<ModelConstant, String>) =
        ModelOption(model.first.name, model.second, (model.first.expectedSize / 1_000_000).toInt())

    private companion object {
        const val INSTRUCTIONS =
            "You answer on the tiny screen of smart glasses. Answer in one or two short sentences. " +
                "Use plain text without lists, markdown or emoji."
    }
}
