package dev.netrunners.visionone.session

import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.web.Source

/** What the assistant says. [choices] are commands to pick from when it was not clear what was meant. */
data class Reply(val text: String, val sources: List<Source> = emptyList(), val choices: List<Choice> = emptyList())

data class Choice(val label: String, val command: Command)

/** Does things on the phone, and says in [Language] what happened. */
fun interface Phone {
    suspend fun run(command: Command, language: Language): Reply
}
