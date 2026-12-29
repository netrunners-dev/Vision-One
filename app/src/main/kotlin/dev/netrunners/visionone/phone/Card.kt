package dev.netrunners.visionone.phone

import android.app.PendingIntent
import android.content.Context
import android.graphics.Color
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import dev.netrunners.visionone.R
import dev.netrunners.visionone.Settings
import dev.netrunners.visionone.ai.Language
import dev.netrunners.visionone.glasses.Preview
import dev.netrunners.visionone.label
import dev.netrunners.visionone.phoneTime
import dev.netrunners.visionone.protocol.PhoneMessage
import dev.netrunners.visionone.serbian
import dev.netrunners.visionone.session.CaptionLine
import dev.netrunners.visionone.session.Chat
import dev.netrunners.visionone.session.Phase
import dev.netrunners.visionone.session.RunningTimer
import dev.netrunners.visionone.session.Scene
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** What can be pressed on the card. [Hide] is when somebody wipes it away. */
enum class Press { Captions, Ask, Stop, CancelTimer, ExtendTimer, Disconnect, Hide }

/**
 * The card of the glasses among the notifications, with what goes on and the keys for it. It is black like the glasses, also while the
 * phone has its light theme. Android only allows that for a service in the foreground. For every new card it builds all views again, and
 * when the cards come faster than that, none of them gets on screen. So the layouts are small, and nothing is put together from parts.
 */
class Card(private val context: Context, private val clock: Preview, private val hears: Boolean, private val press: (Press) -> PendingIntent) {
    private enum class Look(@param:ColorRes val back: Int, @param:ColorRes val front: Int) {
        Red(R.color.red, android.R.color.white),
        White(android.R.color.white, R.color.red),
        Dark(R.color.background, android.R.color.white),
    }

    private enum class Key(@param:DrawableRes val icon: Int, @param:StringRes val label: Int, val press: Press, val look: Look) {
        Captions(R.drawable.ic_captions, R.string.mode_captions, Press.Captions, Look.Red),
        Assistant(R.drawable.ic_assistant, R.string.mode_assistant, Press.Ask, Look.White),
        Speak(R.drawable.ic_mic, R.string.speak, Press.Ask, Look.Red),
        Stop(R.drawable.ic_stop, R.string.stop, Press.Stop, Look.White),
        CancelTimer(R.drawable.ic_close, R.string.cancel, Press.CancelTimer, Look.Dark),
        ExtendTimer(R.drawable.ic_plus_one, R.string.one_more_minute, Press.ExtendTimer, Look.Dark),
        Disconnect(R.drawable.ic_close, R.string.disconnect, Press.Disconnect, Look.Dark),
    }

    /** Something large is a [number] in the font of the brand, and one that [counts] goes on every second. Everything else is a [title]. */
    private class Face(
        val header: String? = null,
        val title: String? = null,
        val number: String? = null,
        val counts: Boolean = false,
        val text: String? = null,
        val art: List<String>? = null,
        val progress: Float? = null,
        val main: Key? = null,
        val left: Key? = null,
        val right: Key? = null,
    )

    // A timer needs many cards, but these stay the same for longer.
    private val art = Last<List<String>, _> { art(context, it) }
    private val end = Last<RunningTimer, _> { end(context, it) }

    fun draw(scene: Scene, settings: Settings): NotificationCompat.Builder = when (scene) {
        is Scene.Home -> home(scene)
        is Scene.Update -> card(
            Face(
                number = context.getString(R.string.battery, scene.percent),
                text = context.getString(R.string.link_updating),
                art = glasses(scene.percent / 100f),
                progress = scene.percent / 100f,
            ),
        )
        is Scene.Captions -> card(captions(scene.line, settings))
        is Scene.Answer -> card(answer(scene.chat))
        is Scene.Countdown -> card(countdown(scene.timer))
        is Scene.Link -> card(Face(title = context.getString(scene.state.label()), main = Key.Disconnect))
    }

    /** For when Android does not allow the card. */
    fun plain(card: NotificationCompat.Builder): NotificationCompat.Builder =
        card.setCustomContentView(null).setCustomBigContentView(null).setStyle(null).setColorized(false).setColor(context.getColor(R.color.red))
            .setContentIntent(openApp(context))

    private fun home(scene: Scene.Home): NotificationCompat.Builder {
        clock.send(PhoneMessage.Display(brightness = 100, screenOffSeconds = 0, mirror = false, rotated = false, context.serbian).encode())
        clock.send(phoneTime(context).encode())
        clock.send(PhoneMessage.StepsToday(scene.steps ?: 0).encode())
        clock.setBattery(scene.battery)
        val steps = scene.steps?.let {
            NumberFormat.getIntegerInstance(context.resources.configuration.locales[0]).format(it) + " " + context.resources.getQuantityString(R.plurals.steps_today, it)
        }
        val face = Face(
            header = context.getString(R.string.link_connected),
            title = context.getString(R.string.link_connected),
            text = listOfNotNull(scene.battery?.let { context.getString(R.string.battery, it) }, steps).joinToString(" · ").ifEmpty { null },
            left = Key.Captions.takeIf { hears },
            right = Key.Assistant.takeIf { hears },
        )
        val open = RemoteViews(context.packageName, R.layout.card_home).apply {
            setImageViewBitmap(R.id.screen, screen(context, clock))
            setContentDescription(R.id.screen, face.text ?: face.title)
            for ((id, label, key) in listOf(Triple(R.id.captions, R.id.captions_label, Key.Captions), Triple(R.id.assistant, R.id.assistant_label, Key.Assistant))) {
                setTextViewText(label, context.getString(key.label))
                setOnClickPendingIntent(id, press(key.press))
                if (!hears) setViewVisibility(id, View.GONE)
            }
            setContentDescription(R.id.disconnect, context.getString(R.string.disconnect))
            setOnClickPendingIntent(R.id.disconnect, press(Press.Disconnect))
        }
        return card(face, open)
    }

    private fun captions(line: CaptionLine?, settings: Settings) = Face(
        header = languages(context, settings),
        title = line?.run { translation ?: text } ?: context.getString(R.string.listening),
        text = line?.run { text.takeIf { translation != null } },
        main = Key.Stop,
    )

    private fun answer(chat: Chat): Face {
        val header = context.getString(R.string.mode_assistant)
        val question = chat.messages.lastOrNull { it.fromUser }?.text
        return when (chat.phase) {
            Phase.Listening -> Face(header, chat.detail.ifEmpty { context.getString(R.string.listening) }, main = Key.Stop)
            Phase.Thinking -> Face(header, question, text = context.getString(R.string.thinking), main = Key.Stop)
            Phase.Searching -> Face(header, question, text = context.getString(R.string.searching, chat.detail), main = Key.Stop)
            Phase.Answering -> Face(header, chat.messages.last().text, text = question, main = Key.Stop)
            Phase.Idle -> Face(header, chat.messages.lastOrNull()?.text, text = question, main = Key.Speak)
            Phase.Failed -> Face(header, chat.detail, main = Key.Speak)
        }
    }

    private fun countdown(timer: RunningTimer): Face {
        val progress = 1 - timer.seconds.toFloat() / timer.request.seconds
        return Face(
            header = timer.request.label.ifEmpty { context.getString(R.string.timer) },
            number = timer.seconds.let { (if (it >= 3600) "${it / 3600}:" else "") + "%02d:%02d".format(Locale.ROOT, it / 60 % 60, it % 60) },
            counts = true,
            text = end(timer),
            art = hourglass(progress),
            progress = progress,
            left = Key.CancelTimer,
            right = Key.ExtendTimer,
        )
    }

    private fun card(face: Face, open: RemoteViews = open(face)): NotificationCompat.Builder = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_glasses)
        .setSubText(face.header)
        // For screen readers and watches.
        .setContentTitle(face.title ?: face.number)
        .setContentText(face.text)
        .setCustomContentView(folded(face).opensApp())
        .setCustomBigContentView(open.opensApp())
        .setStyle(NotificationCompat.DecoratedCustomViewStyle())
        .setColor(Color.BLACK)
        .setColorized(true)
        .setDeleteIntent(press(Press.Hide))
        .setShowWhen(false)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

    /**
     * With every new card Android replaces the keys, and a finger that is on one of them at that moment misses it. It should not open the
     * app instead, so that belongs to the views and not to the notification.
     */
    private fun RemoteViews.opensApp() = apply { setOnClickPendingIntent(R.id.card, openApp(context)) }

    private fun folded(face: Face) = RemoteViews(context.packageName, R.layout.card_small).apply {
        words(face, size = 3.5f)
        // A long title takes the place of the text.
        val room = context.resources.configuration.run { (screenWidthDp - 212) / (6.5f * fontScale) }
        if (face.title != null && face.title.length > room) setViewVisibility(R.id.text, View.GONE) else setInt(R.id.title, "setMaxLines", 1)
        val keys = listOfNotNull(face.main, face.left, face.right)
        keys.zip(listOf(R.id.first, R.id.second)).forEach { (key, id) -> key(id, key) }
        if (keys.isEmpty() && face.art != null) {
            setViewVisibility(R.id.art, View.VISIBLE)
            setImageViewBitmap(R.id.art, smallArt(context, face.art))
        }
    }

    private fun open(face: Face) = RemoteViews(context.packageName, R.layout.card).apply {
        words(face, size = 5.3f)
        face.main?.let { key(R.id.main, it) }
        if (face.art != null) {
            setViewVisibility(R.id.art, View.VISIBLE)
            setImageViewBitmap(R.id.art, art(face.art))
        }
        if (face.progress != null) {
            setViewVisibility(R.id.row, View.VISIBLE)
            face.left?.let { key(R.id.left, it) }
            face.right?.let { key(R.id.right, it) }
            val (bar, blocks) = if (face.left == null) R.id.wide_bar to 20 else R.id.bar to 12
            setViewVisibility(bar, View.VISIBLE)
            setProgressBar(bar, blocks, (face.progress * blocks).roundToInt(), false)
        }
    }

    /** The blocks of a number are about [size] dp large. */
    private fun RemoteViews.words(face: Face, size: Float) {
        if (face.number != null) {
            setViewVisibility(R.id.number, View.VISIBLE)
            setContentDescription(R.id.number, face.number)
            val block = (size * context.resources.displayMetrics.density).roundToInt()
            val last = LAST_DIGITS[face.number.last()].takeIf { face.counts }
            setImageViewBitmap(R.id.digits, number(context, if (last == null) face.number else face.number.dropLast(1), block))
            if (last != null) {
                setViewVisibility(last, View.VISIBLE)
                setViewLayoutWidth(R.id.last_digit, 5f * block, TypedValue.COMPLEX_UNIT_PX)
                setViewLayoutHeight(R.id.last_digit, 5f * block, TypedValue.COMPLEX_UNIT_PX)
            }
        }
        for ((id, text) in listOf(R.id.title to face.title, R.id.text to face.text)) {
            if (text == null) continue
            setViewVisibility(id, View.VISIBLE)
            setTextViewText(id, text)
        }
    }

    private fun RemoteViews.key(id: Int, key: Key) {
        setViewVisibility(id, View.VISIBLE)
        setImageViewResource(id, key.icon)
        setColorStateList(id, "setBackgroundTintList", key.look.back)
        setColorStateList(id, "setImageTintList", key.look.front)
        setContentDescription(id, context.getString(key.label))
        setOnClickPendingIntent(id, press(key.press))
    }

    companion object {
        const val CHANNEL = "card"

        /**
         * How long a card counts down by itself. A new one every second would swallow too many presses, see [opensApp]. With more seconds
         * it would be wrong when somebody opens the notifications, because it does not count while nobody can see it.
         */
        const val COUNTDOWN_SECONDS = 2

        /** The digits that go on by themselves. */
        private val LAST_DIGITS = mapOf('9' to R.id.from_9, '7' to R.id.from_7, '5' to R.id.from_5, '3' to R.id.from_3, '1' to R.id.from_1)
    }
}

/** What the captions are in, and what they are translated to. */
fun languages(context: Context, settings: Settings): String {
    val spoken = context.getString(settings.spoken.label())
    val read = context.getString((if (settings.spoken == Language.English) Language.Serbian else Language.English).label())
    return if (settings.translate) context.getString(R.string.from_to, spoken, read) else spoken
}

/** When a timer is done, as the clock of the phone will show it. */
fun end(context: Context, timer: RunningTimer): String =
    context.getString(R.string.timer_end, DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + timer.left.inWholeMilliseconds)))

/** Remembers what it made last. */
private class Last<K, V : Any>(private val make: (K) -> V) {
    private var made: Pair<K, V>? = null

    operator fun invoke(key: K): V = made?.takeIf { it.first == key }?.second ?: make(key).also { made = key to it }
}
