package dev.netrunners.visionone

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import dev.netrunners.visionone.ai.Language
import java.util.Locale

/** Whether the app is in Serbian. */
val Context.serbian get() = resources.configuration.locales[0].language == "sr"

fun Language.label() = if (this == Language.English) R.string.english else R.string.serbian

/** The app's texts in the language of a conversation, which can differ from the language of the phone. */
fun localized(context: Context, language: Language): Resources {
    val configuration = Configuration(context.resources.configuration)
    configuration.setLocale(Locale.forLanguageTag(if (language == Language.Serbian) "sr-Latn-RS" else "en-US"))
    return context.createConfigurationContext(configuration).resources
}
