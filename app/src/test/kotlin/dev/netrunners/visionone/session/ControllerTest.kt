package dev.netrunners.visionone.session

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.netrunners.visionone.SettingsStore
import dev.netrunners.visionone.ai.AiEngine
import dev.netrunners.visionone.ai.EngineActivity
import dev.netrunners.visionone.ai.EngineException
import dev.netrunners.visionone.ai.Heard
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.ai.ModelOption
import dev.netrunners.visionone.ai.Turn
import dev.netrunners.visionone.glasses.Glasses
import dev.netrunners.visionone.glasses.LinkState
import dev.netrunners.visionone.protocol.AssistantState
import dev.netrunners.visionone.protocol.GlassesMessage
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ControllerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class FakeGlasses : Glasses {
        override val state = MutableStateFlow<LinkState>(LinkState.Off)
        val sent = mutableListOf<PhoneMessage>()
        override fun start() = Unit
        override fun stop() = Unit
        override suspend fun forget() = Unit
        override fun send(message: PhoneMessage) {
            if (state.value is LinkState.Connected) sent += message
        }
    }

    private class FakeEngine : AiEngine {
        override val name = "Fake"
        override val available = true
        override val speechModels = emptyList<ModelOption>()
        override val assistantModels = emptyList<ModelOption>()
        override val activity = MutableStateFlow<EngineActivity>(EngineActivity.Idle)
        var heard: Flow<Heard> = emptyFlow()
        var answer: Flow<String> = emptyFlow()
        var asked = emptyList<Turn>()
        var releases = 0
        override fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?) = heard
        var translation: () -> String = { "Драго ми је" }
        override suspend fun translate(text: String, from: Language, to: Language) = translation()
        override fun answer(turns: List<Turn>, language: Language, model: String?): Flow<String> = answer.also { asked = turns }
        override suspend fun release() {
            releases++
        }
    }

    private val glasses = FakeGlasses()
    private val engine = FakeEngine()
    private val connected = LinkState.Connected(GlassesMessage.Info(1, 1, 160, 80, 3, "2.0.0"))
    private val time = PhoneMessage.Time(1000, 60, true)

    private fun test(block: suspend TestScope.(Controller) -> Unit) = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "s.preferences_pb") }
        val settings = SettingsStore(store, backgroundScope)
        val controller = Controller(backgroundScope, glasses, engine, settings, { emptyFlow() }, {}, { time }, { true }, testScheduler.timeSource)
        glasses.state.value = connected
        settle()
        glasses.sent.clear()
        block(controller)
    }

    /** The settings file is read on a real thread, so waits for that as well. */
    private fun TestScope.settle() = repeat(20) {
        runCurrent()
        Thread.sleep(5)
    }

    @Test
    fun glassesGetEverythingWhenTheyReconnect() = test { controller ->
        controller.show(Mode.Music)
        controller.setMusic(PhoneMessage.Music(true, 10, 200, "Bajaga", "Moji drugovi"))
        controller.startTimer(TimerRequest(300, "Čaj"))
        glasses.state.value = LinkState.Connecting
        settle()
        advanceTimeBy(60_000)
        glasses.sent.clear()
        glasses.state.value = connected
        settle()
        assertTrue(time in glasses.sent)
        assertTrue(PhoneMessage.SetMode(Mode.Music) in glasses.sent)
        assertTrue(PhoneMessage.Timer(240, "Čaj") in glasses.sent)
        assertTrue(PhoneMessage.Display(80, 0, mirror = false, rotated = false, serbian = true) in glasses.sent)
        assertTrue(glasses.sent.any { it is PhoneMessage.Music })
    }

    @Test
    fun captionsAreReplacedByTheirTranslation() = test { controller ->
        engine.heard = flowOf(Heard.Partial("Nice to"), Heard.Final("Nice to meet you."), Heard.Final("Bye."))
        controller.startCaptions()
        settle()
        val first = glasses.sent.filterIsInstance<Caption>().filter { it.line == 0 }
        assertEquals(
            listOf(
                Caption(0, "Nice to", final = false, translated = false),
                Caption(0, "Nice to meet you.", final = true, translated = false),
                Caption(0, "Drago mi je", final = true, translated = true),
            ),
            first,
        )
        assertEquals(listOf("Drago mi je", "Drago mi je"), controller.captions.lines.value.map { it.translation })
        assertFalse(controller.listening.value)
    }

    @Test
    fun captionsGoOnWhenTheTranslationFails() = test { controller ->
        engine.heard = flowOf(Heard.Final("One."), Heard.Final("Two."))
        engine.translation = { throw EngineException("No model") }
        controller.startCaptions()
        settle()
        assertEquals(listOf("One.", "Two."), controller.captions.lines.value.map { it.text })
        assertEquals("No model", controller.problem.value)
    }

    @Test
    fun answersStreamAndKeepTheConversation() = test { controller ->
        engine.heard = flowOf(Heard.Final("Koliko ljudi živi u Nišu?"), Heard.EndOfTurn, Heard.Final("ignored"))
        engine.answer = flowOf("\n", "Oko **180", " хиљада**.")
        controller.listenForQuestion()
        settle()
        val sent = glasses.sent.filterIsInstance<PhoneMessage.Assistant>()
        assertEquals(listOf(AssistantState.Listening, AssistantState.Thinking), sent.take(2).map { it.state })
        assertEquals("Oko 180 hiljada.", sent.filter { it.state == AssistantState.Append }.joinToString("") { it.text })
        assertEquals(AssistantState.Done, sent.last().state)

        controller.ask("A u Beogradu?")
        settle()
        assertEquals(listOf("Koliko ljudi živi u Nišu?", "Oko 180 hiljada.", "A u Beogradu?"), engine.asked.map { it.text })
    }

    @Test
    fun spokenTimersSkipTheModel() = test { controller ->
        controller.ask("Tajmer 2 minuta")
        settle()
        assertTrue(PhoneMessage.Timer(120) in glasses.sent && engine.asked.isEmpty())
        advanceTimeBy(119_000)
        assertTrue(controller.timer.value != null)
        advanceTimeBy(2_000)
        assertNull(controller.timer.value)
    }

    @Test
    fun problemsAreShownAndTheNextTryWorks() = test { controller ->
        engine.answer = flow { throw EngineException("Out of memory") }
        controller.ask("Hej")
        settle()
        assertEquals(Phase.Failed, controller.assistant.chat.value.phase)
        assertEquals(PhoneMessage.Assistant(AssistantState.Error, "Out of memory"), glasses.sent.last())
        engine.heard = flow { throw EngineException("No model") }
        controller.startCaptions()
        settle()
        assertEquals("No model", controller.problem.value)
        assertFalse(controller.listening.value)
    }

    @Test
    fun glassesOnlyChangeWhenThereIsSomethingToShow() = test { controller ->
        controller.show(Mode.Captions)
        controller.show(Mode.Assistant)
        settle()
        assertEquals(emptyList<PhoneMessage>(), glasses.sent)
        // Nobody said anything, so the clock comes back.
        engine.heard = flowOf(Heard.EndOfTurn)
        controller.listenForQuestion()
        settle()
        assertEquals(PhoneMessage.SetMode(Mode.Assistant), glasses.sent.first())
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last())
        // An answer stays until the chat is cleared.
        engine.answer = flowOf("Da.")
        controller.ask("Radi li?")
        settle()
        assertEquals(PhoneMessage.Assistant(AssistantState.Done), glasses.sent.last())
        controller.newChat()
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last())
    }

    @Test
    fun leavingAModeStopsTheMicrophoneAndLaterFreesTheModels() = test { controller ->
        engine.heard = flow { awaitCancellation() }
        controller.startCaptions()
        settle()
        assertTrue(controller.listening.value)
        assertEquals(PhoneMessage.SetMode(Mode.Captions), glasses.sent.last())
        controller.show(Mode.Clock)
        settle()
        assertFalse(controller.listening.value)
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last())
        assertEquals(0, engine.releases)
        advanceTimeBy(121_000)
        assertEquals(1, engine.releases)
    }
}
