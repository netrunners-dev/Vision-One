package dev.netrunners.visionone.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class Language(val code: String) {
    English("en"),
    Serbian("sr"),
}

/** What the speech model heard. [Partial] text may still change. */
sealed interface Heard {
    data class Partial(val text: String) : Heard
    data class Final(val text: String) : Heard
    data object EndOfTurn : Heard
}

data class Turn(val fromUser: Boolean, val text: String)

data class ModelOption(val id: String, val name: String, val megabytes: Int)

/** Slow work that happens before the engine can answer. */
sealed interface EngineActivity {
    data object Idle : EngineActivity
    data class Downloading(val name: String, val percent: Int) : EngineActivity
    data class Loading(val name: String) : EngineActivity
}

/**
 * Speech, translation and answers on the phone. The rest of the app only knows this interface,
 * so another engine can take the place of QVAC.
 */
interface AiEngine {
    val name: String

    /** False on phones that cannot run this engine. */
    val available: Boolean
    val speechModels: List<ModelOption>
    val assistantModels: List<ModelOption>
    val activity: StateFlow<EngineActivity>

    /** [audio] is 16 kHz mono 16-bit little-endian PCM. */
    fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?): Flow<Heard>
    suspend fun translate(text: String, from: Language, to: Language): String

    /**
     * Streams the answer to the last of [turns] in pieces. The conversation is in [language].
     * [lookup] returns facts from the internet for a few English search words, or null when there are none.
     */
    fun answer(turns: List<Turn>, language: Language, model: String?, lookup: (suspend (words: String) -> String?)?): Flow<String>

    /** Frees the memory of all loaded models. */
    suspend fun release()
}

class EngineException(message: String, cause: Throwable? = null) : Exception(message, cause)
