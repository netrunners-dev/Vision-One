package dev.netrunners.visionone.session

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.netrunners.visionone.Settings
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
import dev.netrunners.visionone.protocol.GlassesMessage.Gesture
import dev.netrunners.visionone.protocol.Mode
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.protocol.PhoneMessage.Caption
import dev.netrunners.visionone.web.Source
import dev.netrunners.visionone.web.Web
import java.time.LocalDateTime
import java.time.LocalTime
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.toList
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
        override val events = MutableSharedFlow<GlassesMessage>()
        override fun sound() = flowOf(byteArrayOf(1))
        override fun update(program: ByteArray) = Unit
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
        var sound = emptyList<ByteArray>()
        override fun transcribe(audio: Flow<ByteArray>, language: Language, model: String?) = heard.onStart { sound = audio.toList() }
        var translation: () -> String = { "Драго ми је" }
        override suspend fun translate(text: String, from: Language, to: Language) = translation()
        var words: String? = null
        var facts: String? = null
        override fun answer(turns: List<Turn>, language: Language, model: String?, lookup: (suspend (String) -> String?)?): Flow<String> = flow {
            asked = turns
            facts = words?.let { lookup?.invoke(it) }
            emitAll(answer)
        }

        override suspend fun release() {
            releases++
        }
    }

    private val commands = mutableListOf<Command>()
    private val phone = Phone { command, _ ->
        commands += command
        if (command == Command.Call("Luku")) Reply("Koga?", choices = listOf("Luka Primerić", "Luka Rakić").map { Choice(it, Command.Call(it)) }) else Reply("Važi.")
    }
    private val web = Web { _, _, _ -> """{"query":{"pages":[{"index":1,"title":"Niš","extract":"A city.","fullurl":"https://nis"}]}}""" }
    private val glasses = FakeGlasses()
    private val engine = FakeEngine()
    private val connected = LinkState.Connected(GlassesMessage.Info(1, 1, 160, 80, 3, "2.0.0"))
    private val listening = LinkState.Connected(GlassesMessage.Info(1, 2, 160, 80, 0b10111, "2.1.0", 1, listOf("Jarvis", "Computer")))
    private val moving = LinkState.Connected(GlassesMessage.Info(1, 2, 160, 80, 0b11111, "2.2.0", 2, listOf("Hey, Vision")))
    private lateinit var settings: SettingsStore
    private val time = PhoneMessage.Time(1000, 60, true)
    private var serbian = true

    private fun test(block: suspend TestScope.(Controller) -> Unit) = runTest {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "s.preferences_pb") }
        settings = SettingsStore(store, backgroundScope)
        val steps = Steps(PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "steps.preferences_pb") }, backgroundScope)
        val controller = Controller(
            backgroundScope, glasses, engine, settings, steps, phone, web, { emptyFlow() }, {}, { time }, { serbian }, testScheduler.timeSource, { LocalDateTime.of(2026, 12, 29, 10, 15) },
        )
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
    fun glassesFollowTheLanguageOfThePhone() = test { controller ->
        serbian = false
        controller.languageChanged()
        settle()
        assertEquals(listOf(PhoneMessage.Display(80, 0, mirror = false, rotated = false, serbian = false), time), glasses.sent)
    }

    @Test
    fun glassesGetEverythingWhenTheyReconnect() = test { controller ->
        controller.show(Mode.Music)
        controller.setMusic(PhoneMessage.Music(true, 10, 200, "The Weeknd", "Blinding Lights"))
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
    fun turnsStayUntilTheWayIsOver() = test { controller ->
        val turn = PhoneMessage.Navigation(close = false, 0, emptyList(), "200 m", listOf("21:45"), "Knez Mihailova")
        controller.setNavigation(turn)
        settle()
        assertEquals(listOf<PhoneMessage>(turn), glasses.sent)
        glasses.state.value = LinkState.Connecting
        settle()
        glasses.sent.clear()
        glasses.state.value = connected
        settle()
        assertTrue(turn in glasses.sent)

        settings.update { it.copy(navigation = false) }
        settle()
        assertEquals(PhoneMessage.NavigationOver, glasses.sent.last())
        settings.update { it.copy(navigation = true) }
        settle()
        assertEquals(turn, glasses.sent.last())

        controller.ask("Prikaži navigaciju")
        settle()
        assertEquals(turn, glasses.sent.last { it is PhoneMessage.Navigation || it is PhoneMessage.NavigationOver })
        // Whoever wants to see the clock does not get the next turn either, until there is another way.
        controller.ask("Prikaži sat")
        settle()
        assertTrue(PhoneMessage.NavigationOver in glasses.sent)
        glasses.sent.clear()
        controller.setNavigation(turn.copy(distance = "150 m"))
        settle()
        assertEquals(emptyList<PhoneMessage>(), glasses.sent)
        controller.setNavigation(null)
        settle()
        controller.setNavigation(turn)
        settle()
        assertEquals(turn, glasses.sent.last())
    }

    @Test
    fun theClockHasNothingToHideWithoutAWay() = test { controller ->
        controller.ask("Prikaži sat")
        settle()
        val turn = PhoneMessage.Navigation(close = false, 0, emptyList(), "200 m", listOf("21:45"), "Knez Mihailova")
        controller.setNavigation(turn)
        settle()
        assertEquals(turn, glasses.sent.last())
        assertTrue(controller.hideTurns())
        settle()
        assertEquals(PhoneMessage.NavigationOver, glasses.sent.last())
    }

    @Test
    fun aTimerGetsMoreTime() = test { controller ->
        controller.extendTimer(1.minutes)
        assertNull(controller.timer.value)
        controller.startTimer(TimerRequest(300, "Čaj"))
        advanceTimeBy(60_000)
        controller.extendTimer(1.minutes)
        assertEquals(300L, controller.timer.value?.seconds)
        assertEquals("the blocks go on from where they were", 360L, controller.timer.value?.request?.seconds)
        assertEquals(PhoneMessage.Timer(300, "Čaj"), glasses.sent.last())
        advanceTimeBy(299_000)
        assertEquals(1L, controller.timer.value?.seconds)
        advanceTimeBy(2_000)
        assertNull(controller.timer.value)
    }

    @Test
    fun theCardFollowsWhatGoesOn() = test { controller ->
        assertTrue(controller.scene() is Scene.Home)
        controller.startTimer(TimerRequest(300))
        assertTrue(controller.scene() is Scene.Countdown)
        engine.heard = flow {
            emit(Heard.Final("Nice to meet you."))
            emit(Heard.Partial("How"))
            delay(60_000)
        }
        controller.startCaptions()
        settle()
        assertEquals("Drago mi je", (controller.scene() as Scene.Captions).line?.translation)
        glasses.state.value = LinkState.Updating(43)
        assertEquals(Scene.Update(43), controller.scene())
        glasses.state.value = connected
        controller.stopWork()
        assertTrue(controller.scene() is Scene.Countdown)
        controller.cancelTimer()
        glasses.state.value = connected.copy(worn = false)
        assertTrue(controller.scene() is Scene.Link)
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
        assertNull(controller.microphone.value)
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
    fun commandsGoToThePhoneAndNotToTheModel() = test { controller ->
        controller.ask("Probudi me u 7")
        settle()
        assertEquals(listOf(Command.Alarm(LocalTime.of(7, 0))), commands)
        assertEquals(listOf("Probudi me u 7", "Važi."), controller.assistant.chat.value.messages.map { it.text })
        assertEquals(PhoneMessage.Assistant(AssistantState.Append, "Važi."), glasses.sent.dropLast(1).last())

        // The model would think that it set the alarm itself, so it does not get to see this.
        engine.answer = flowOf("Zdravo!")
        controller.ask("Zdravo")
        settle()
        assertEquals(listOf("Zdravo"), engine.asked.map { it.text })
    }

    @Test
    fun choicesRunTheCommandThatWasPicked() = test { controller ->
        controller.ask("Pozovi Luku")
        settle()
        val choice = controller.assistant.chat.value.messages.last().choices.last()
        controller.choose(choice)
        settle()
        assertEquals(listOf(Command.Call("Luku"), Command.Call("Luka Rakić")), commands)
        assertEquals("Luka Rakić", controller.assistant.chat.value.messages[2].text)
    }

    private fun question() = glasses.sent.filterIsInstance<PhoneMessage.Question>().lastOrNull()

    @Test
    fun theHeadPicksOneOfTheChoices() = test { controller ->
        glasses.state.value = moving
        controller.ask("Pozovi Luku")
        settle()
        assertEquals(PhoneMessage.Question(10, "Luka Primerić?"), question())
        glasses.events.emit(Gesture.No)
        settle()
        assertEquals(PhoneMessage.Question(10, "Luka Rakić?"), question())
        assertEquals(listOf(Command.Call("Luku")), commands)
        glasses.events.emit(Gesture.Yes)
        settle()
        assertEquals(PhoneMessage.Question(0), question())
        assertEquals(listOf(Command.Call("Luku"), Command.Call("Luka Rakić")), commands)
        assertEquals("Važi.", controller.assistant.chat.value.messages.last().text)

        // A double tap ends it, and so does a choice in the app.
        controller.ask("Pozovi Luku")
        settle()
        glasses.events.emit(Gesture.DoubleTap)
        settle()
        assertEquals(PhoneMessage.Question(0), question())
        assertEquals(3, commands.size)
        controller.ask("Pozovi Luku")
        settle()
        controller.choose(Choice("Luka Rakić", Command.Call("Luka Rakić")))
        settle()
        assertEquals(PhoneMessage.Question(0), question())
        assertEquals(Command.Call("Luka Rakić"), commands.last())
        assertTrue(controller.assistant.hasAnswer)
    }

    @Test
    fun questionsNeedSomebodyWhoCanNod() = test { controller ->
        suspend fun ask() = controller.confirm("Luka Rakić?", 5.seconds)
        assertNull(ask())
        assertNull(question())
        glasses.state.value = moving
        val start = testScheduler.currentTime
        assertNull(ask()) // nobody answers
        assertEquals(5000, testScheduler.currentTime - start)
        assertEquals(PhoneMessage.Question(0), question())

        val asking = backgroundScope.async { ask() }
        settle()
        assertEquals(PhoneMessage.Question(5, "Luka Rakić?"), question())
        glasses.state.value = moving.copy(worn = false)
        settle()
        assertTrue(asking.isCompleted)
        glasses.sent.clear()
        assertNull(ask())
        glasses.state.value = moving
        settings.update { it.copy(nod = false) }
        settle()
        assertNull(ask())
        assertNull(question())
    }

    @Test
    fun aDoubleTapLeadsToTheNextScreen() = test { controller ->
        glasses.state.value = moving
        engine.heard = flow { awaitCancellation() }
        suspend fun tap(): Mode {
            glasses.events.emit(Gesture.DoubleTap)
            settle()
            return (glasses.sent.last { it is PhoneMessage.SetMode } as PhoneMessage.SetMode).mode
        }
        assertEquals(Mode.Captions, tap())
        assertEquals(Microphone.Glasses, controller.microphone.value)
        assertEquals(Mode.Clock, tap())
        assertNull(controller.microphone.value)
        controller.setMusic(PhoneMessage.Music(true, 10, 200, "The Weeknd", "Blinding Lights"))
        assertEquals(listOf(Mode.Music, Mode.Captions, Mode.Clock, Mode.Music), List(4) { tap() })

        // It puts an answer away for good, and captions that it interrupted go on.
        engine.answer = flowOf("Da.")
        controller.ask("Radi li?")
        settle()
        assertEquals(Mode.Clock, tap())
        controller.show(Mode.Music)
        advanceTimeBy(60_000)
        settle()
        assertEquals(PhoneMessage.SetMode(Mode.Music), glasses.sent.last { it is PhoneMessage.SetMode })
        controller.startCaptions()
        settle()
        engine.heard = flowOf(Heard.Final("Radi li?"), Heard.EndOfTurn)
        glasses.events.emit(GlassesMessage.Wake)
        settle()
        engine.heard = flow { awaitCancellation() }
        assertEquals(PhoneMessage.SetMode(Mode.Assistant), glasses.sent.last { it is PhoneMessage.SetMode })
        assertEquals(Mode.Captions, tap())
    }

    @Test
    fun glassesThatAreTakenOffStopListening() = test { controller ->
        glasses.state.value = moving
        engine.heard = flow { awaitCancellation() }
        controller.startCaptions()
        settle()
        assertEquals(Microphone.Glasses, controller.microphone.value)
        glasses.state.value = moving.copy(worn = false)
        settle()
        assertNull(controller.microphone.value)
        // Captions from the phone can also be read there.
        controller.startCaptions(Microphone.Phone)
        glasses.state.value = moving
        settle()
        glasses.state.value = moving.copy(worn = false)
        settle()
        assertEquals(Microphone.Phone, controller.microphone.value)
    }

    @Test
    fun stepsAreAddedUpAndShownOnTheClock() = test { controller ->
        glasses.state.value = LinkState.Connecting
        settle()
        glasses.state.value = moving
        settle()
        assertTrue(PhoneMessage.Motion(doubleTap = true, lookUp = false, answers = true, takenOff = true) in glasses.sent)
        assertTrue(PhoneMessage.Display(80, 10, mirror = false, rotated = false, serbian = true) in glasses.sent)
        assertNull(controller.stepsToday.value)
        glasses.events.emit(GlassesMessage.Steps(5, 1000))
        settle()
        glasses.events.emit(GlassesMessage.Steps(5, 1240))
        settle()
        assertEquals(PhoneMessage.StepsToday(240), glasses.sent.last())
        assertEquals(240, controller.stepsToday.value)
        settings.update { it.copy(steps = false) }
        settle()
        assertNull(controller.stepsToday.value)
        assertEquals(PhoneMessage.StepsToday(0), glasses.sent.last { it is PhoneMessage.StepsToday })
    }

    @Test
    fun aMissingTimeIsAskedFor() = test { controller ->
        val spoken = ArrayDeque(listOf("Podseti me da kupim hleb", "Sutra u 9"))
        engine.heard = flow {
            emit(Heard.Final(spoken.removeFirst()))
            emit(Heard.EndOfTurn)
        }
        controller.listenForQuestion()
        settle()
        assertEquals(listOf(Command.When("Da kupim hleb"), Command.Reminder(LocalDateTime.of(2026, 12, 30, 9, 0), "Da kupim hleb")), commands)
        assertEquals(PhoneMessage.Assistant(AssistantState.Done), glasses.sent.last())
    }

    @Test
    fun answersComeWithTheirSources() = test { controller ->
        engine.words = "Niš"
        engine.answer = flowOf("Grad.")
        controller.ask("Šta je Niš?")
        settle()
        assertEquals("Niš: A city.", engine.facts)
        assertEquals(Message(fromUser = false, "Grad.", listOf(Source("Niš", "https://nis"))), controller.assistant.chat.value.messages.last())
        assertEquals(Phase.Idle, controller.assistant.chat.value.phase)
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
        assertNull(controller.microphone.value)
    }

    @Test
    fun theWakeWordAsksThroughTheGlasses() = test { controller ->
        glasses.state.value = LinkState.Connecting
        settle()
        glasses.state.value = listening
        settle()
        assertEquals(PhoneMessage.Microphone(send = false, wake = true, word = 0), glasses.sent.last { it is PhoneMessage.Microphone })
        settings.update { it.copy(wakeWord = "Computer") }
        settle()
        assertEquals(PhoneMessage.Microphone(send = false, wake = true, word = 1), glasses.sent.last { it is PhoneMessage.Microphone })

        engine.heard = flowOf(Heard.Final("Radi li?"), Heard.EndOfTurn)
        engine.answer = flow {
            delay(1000)
            emit("Da.")
        }
        glasses.sent.clear()
        glasses.events.emit(GlassesMessage.Wake)
        settle()
        assertEquals(listOf(1), engine.sound.map { it[0].toInt() })
        assertTrue(PhoneMessage.Microphone(send = true, wake = true, word = 1) in glasses.sent)
        assertTrue(controller.working.value)
        advanceTimeBy(2000)
        settle()
        assertEquals("Da.", controller.assistant.chat.value.messages.last().text)
        assertEquals(PhoneMessage.Microphone(send = false, wake = true, word = 1), glasses.sent.last { it is PhoneMessage.Microphone })
        assertFalse(controller.working.value)

        settings.update { it.copy(wakeWord = Settings.NO_WAKE_WORD) }
        settle()
        assertEquals(PhoneMessage.Microphone(send = false, wake = false, word = 0), glasses.sent.last { it is PhoneMessage.Microphone })
    }

    @Test
    fun answersLeaveByThemselvesAndCaptionsGoOn() = test { controller ->
        glasses.state.value = listening
        engine.answer = flowOf("Da.")
        controller.ask("Radi li?")
        settle()
        assertEquals(PhoneMessage.Assistant(AssistantState.Done), glasses.sent.last())
        advanceTimeBy(5_000)
        assertEquals(PhoneMessage.Assistant(AssistantState.Done), glasses.sent.last())
        advanceTimeBy(7_000)
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last())
        assertEquals(Mode.Assistant, controller.mode.value) // the app stays where it is

        engine.heard = flow { awaitCancellation() }
        controller.startCaptions()
        settle()
        engine.heard = flowOf(Heard.Final("Radi li?"), Heard.EndOfTurn)
        glasses.events.emit(GlassesMessage.Wake)
        settle()
        engine.heard = flow { awaitCancellation() }
        assertEquals(Mode.Assistant, controller.mode.value)
        advanceTimeBy(12_000)
        settle()
        assertEquals(Mode.Captions, controller.mode.value)
        assertEquals(Microphone.Glasses, controller.microphone.value)

        // Not when they were stopped in between.
        engine.heard = flowOf(Heard.Final("Radi li?"), Heard.EndOfTurn)
        glasses.events.emit(GlassesMessage.Wake)
        settle()
        controller.show(Mode.Clock)
        advanceTimeBy(60_000)
        settle()
        assertEquals(Mode.Clock, controller.mode.value)
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last { it is PhoneMessage.SetMode })
    }

    @Test
    fun theVoiceChangesWhatTheGlassesShow() = test { controller ->
        engine.heard = flow { awaitCancellation() }
        controller.ask("Pokreni titlove")
        settle()
        assertEquals(Mode.Captions, controller.mode.value)
        assertEquals(PhoneMessage.SetMode(Mode.Captions), glasses.sent.last { it is PhoneMessage.SetMode })
        controller.ask("Ugasi titlove")
        settle()
        assertEquals(Mode.Clock, controller.mode.value)
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last { it is PhoneMessage.SetMode })
    }

    @Test
    fun thePhoneListensWhenTheGlassesCannot() = test { controller ->
        assertEquals(Microphone.Phone, controller.nextMicrophone)
        glasses.state.value = listening
        assertEquals(Microphone.Glasses, controller.nextMicrophone)
        settings.update { it.copy(glassesMicrophone = false) }
        settle()
        assertEquals(Microphone.Phone, controller.nextMicrophone)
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
        assertEquals(Microphone.Phone, controller.microphone.value)
        assertEquals(PhoneMessage.SetMode(Mode.Captions), glasses.sent.last())
        controller.show(Mode.Clock)
        settle()
        assertNull(controller.microphone.value)
        assertEquals(PhoneMessage.SetMode(Mode.Clock), glasses.sent.last())
        assertEquals(0, engine.releases)
        advanceTimeBy(121_000)
        assertEquals(1, engine.releases)
    }
}
