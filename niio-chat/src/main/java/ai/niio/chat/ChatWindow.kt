package ai.niio.chat

import android.content.Context
import android.graphics.Color
import org.json.JSONException
import org.json.JSONObject

/**
 * How the chat screen opens and closes, as set in the Niio portal (Deploy ->
 * Android -> Appearance -> Chat window). The widget page says it once it has
 * read it ("niio-widget-window"); it is kept, so the next screen starts with it.
 */
internal data class ChatWindow(
    /** A bar at the top edge to drag the chat by. */
    val dragBar: Boolean = true,
    /** Opens at the small size rather than over the whole screen. */
    val opensSmall: Boolean = false,
    /** How much of the screen's height the small size takes, 0 to 1. */
    val smallHeight: Float = 0.6f,
    /** The chat's own background, for the bar and while the page loads. */
    val background: Int? = null,
) {
    companion object {
        private const val PREFS = "ai.niio.chat"

        private fun key(deploymentId: String, dark: Boolean) =
            "window:$deploymentId:${if (dark) "dark" else "light"}"

        fun load(context: Context, deploymentId: String, dark: Boolean): ChatWindow =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(key(deploymentId, dark), null)?.let { parse(it) } ?: ChatWindow()

        fun save(context: Context, deploymentId: String, dark: Boolean, json: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(key(deploymentId, dark), json).apply()
        }

        /** The page's message, or null if it can't be read. */
        fun parse(json: String): ChatWindow? = try {
            val said = JSONObject(json)
            ChatWindow(
                dragBar = said.optBoolean("dragBar", true),
                opensSmall = said.optString("opens") == "small",
                smallHeight = (said.optInt("smallHeight", 60) / 100f).coerceIn(0.4f, 0.9f),
                background = color(said.optString("background")),
            )
        } catch (e: JSONException) {
            null
        }

        private fun color(hex: String): Int? = try {
            if (hex.isEmpty()) null else Color.parseColor(hex)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}

/** Where the chat's top edge comes to rest. */
internal enum class SheetStop { FULL, SMALL, CLOSED }

/**
 * The places the chat's top edge rests at on a screen this tall, counted from
 * the top of the screen. There is no small size where it would be shorter than
 * [leastSmall] (a phone on its side): the chat is full or closed.
 */
internal class SheetStops(val height: Float, smallHeight: Float?, leastSmall: Float) {
    val small: Float? = smallHeight?.takeIf { height * it >= leastSmall }?.let { height * (1 - it) }

    fun top(stop: SheetStop): Float = when (stop) {
        SheetStop.FULL -> 0f
        SheetStop.SMALL -> small ?: 0f
        SheetStop.CLOSED -> height
    }

    /**
     * Where a chat let go of at [top] goes: with a flick to the next place that
     * way ([velocity] is downwards; a flick is faster than [flick]), otherwise
     * to the nearest one. It closes once a third of what showed is gone.
     */
    fun afterDrag(top: Float, velocity: Float, flick: Float): SheetStop {
        val small = small
        if (velocity < -flick) return if (small != null && top > small) SheetStop.SMALL else SheetStop.FULL
        if (velocity > flick) return if (small != null && top < small) SheetStop.SMALL else SheetStop.CLOSED
        val rest = small ?: 0f
        return when {
            top > rest + (height - rest) / 3 -> SheetStop.CLOSED
            small != null && top > small / 2 -> SheetStop.SMALL
            else -> SheetStop.FULL
        }
    }
}
