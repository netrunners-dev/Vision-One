package dev.netrunners.visionone

import android.content.Context
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.QvacEngine
import dev.netrunners.visionone.ai.microphone
import dev.netrunners.visionone.glasses.BleGlasses
import dev.netrunners.visionone.glasses.Glasses
import kotlinx.coroutines.CoroutineScope

fun createGlasses(context: Context, scope: CoroutineScope, settings: SettingsStore): Glasses = BleGlasses(context, scope, settings)
fun createEngine(context: Context): AiEngine = QvacEngine(context)
fun createMicrophone() = microphone()
