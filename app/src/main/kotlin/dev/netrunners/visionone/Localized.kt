package dev.netrunners.visionone

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import dev.netrunners.visionone.ai.Language
import java.util.Locale

/** The app's texts in the language of a conversation, which can differ from the language of the phone. */
fun localized(context: Context, language: Language): Resources {
    val configuration = Configuration(context.resources.configuration)
    configuration.setLocale(Locale.forLanguageTag(if (language == Language.Serbian) "sr-Latn-RS" else "en-US"))
    return context.createConfigurationContext(configuration).resources
}
