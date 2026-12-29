package dev.netrunners.visionone.session

import dev.netrunners.visionone.glasses.LinkState

/** What goes on right now, for the card among the notifications of the phone. */
sealed interface Scene {
    /** The glasses are getting a new program. */
    data class Update(val percent: Int) : Scene

    /** [line] is what somebody said last. */
    data class Captions(val line: CaptionLine?) : Scene
    data class Answer(val chat: Chat) : Scene
    data class Countdown(val timer: RunningTimer) : Scene

    /** Nothing in particular. The glasses show the clock or music. */
    data class Home(val battery: Int?, val steps: Int?) : Scene

    /** Nobody can look at the glasses now, because they are taken off or not connected. */
    data class Link(val state: LinkState) : Scene
}
