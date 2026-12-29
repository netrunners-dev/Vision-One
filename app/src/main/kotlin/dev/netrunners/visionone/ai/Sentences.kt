package dev.netrunners.visionone.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

private val END = Regex("""[.!?…]["')]?\s+""")

/** Joins the pieces of a streamed text into whole sentences, each passed on as soon as it is complete. */
fun Flow<String>.sentences(): Flow<String> = flow {
    val text = StringBuilder()
    collect { piece ->
        text.append(piece)
        while (true) {
            // "1. " and "Dr. " do not end a sentence.
            val end = END.findAll(text).firstOrNull { it.range.first >= MIN_SENTENCE - 1 } ?: break
            val sentence = text.substring(0, end.range.last + 1).trim()
            text.delete(0, end.range.last + 1)
            emit(sentence)
        }
    }
    val rest = text.trim().toString()
    if (rest.isNotEmpty()) emit(rest)
}

private const val MIN_SENTENCE = 5
