package ai.niio.chat

import org.json.JSONObject

/**
 * What to open the chat on: which of your customer's chats, and what to tell
 * the agent about where they came from.
 *
 * ```
 * NiioChat.open(context, NiioChatOptions(
 *     source = "order",
 *     context = mapOf("order_id" to order.id),
 *     initialMessage = "Hi, I want help with my order #${order.number}",
 * ))
 * ```
 *
 * With a [source] or [context], the chat opens on the customer's latest chat
 * from that same place about that same thing, and starts one if there is none.
 *
 * @param source where in your app the chat is opened from: "order", "ticket",
 *   "search"... The agent reads it. Up to 50 letters, digits, `-`, `_` and `.`;
 *   upper and lower case are the same.
 * @param context what it is about, for the agent to read, such as an order id.
 *   Up to 20 entries; a value is cut at 500 characters and blank ones are left
 *   out. The agent treats it as unverified: anyone can change what an app sends.
 * @param newChat start another chat even if the customer has one from there.
 * @param initialMessage sent as the customer's own first message, once, and
 *   only if nothing has been said in the chat yet.
 * @param chatId open this chat (one you kept from [NiioChatEvent.ChatStarted]).
 *   If it isn't this customer's any more, the other options decide.
 * @param title the chat's heading this time, in place of the one set in the
 *   Niio portal. Up to 80 characters.
 * @throws IllegalArgumentException for a source or context the server would refuse.
 */
data class NiioChatOptions @JvmOverloads constructor(
    val source: String? = null,
    val context: Map<String, String?> = emptyMap(),
    val newChat: Boolean = false,
    val initialMessage: String? = null,
    val chatId: String? = null,
    val title: String? = null,
) {
    init {
        require(source.isNullOrBlank() || SOURCE.matches(source.trim())) {
            "source must be up to 50 letters, digits, '-', '_' or '.': \"$source\""
        }
        require(context.size <= MAX_CONTEXT) { "context can have up to $MAX_CONTEXT entries" }
        context.keys.forEach {
            require(CONTEXT_KEY.matches(it)) {
                "context names must be up to 64 letters, digits, '-', '_' or '.': \"$it\""
            }
        }
    }

    /**
     * What the widget page reads from its URL (niio-frontend,
     * src/lib/widget-open-options.js), or null when there is nothing to say.
     */
    internal fun toJson(): String? {
        val json = JSONObject()
        source?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { json.put("source", it) }
        val details = JSONObject()
        context.forEach { (key, value) ->
            value?.trim()?.take(MAX_CONTEXT_VALUE)?.takeIf { it.isNotEmpty() }?.let { details.put(key, it) }
        }
        if (details.length() > 0) json.put("context", details)
        if (newChat) json.put("newChat", true)
        message(initialMessage)?.let { json.put("message", it) }
        title?.trim()?.take(MAX_TITLE)?.takeIf { it.isNotEmpty() }?.let { json.put(TITLE, it) }
        return if (json.length() > 0) json.toString() else null
    }

    internal companion object {
        private val SOURCE = Regex("^[A-Za-z0-9_.-]{1,50}$")
        private val CONTEXT_KEY = Regex("^[A-Za-z0-9_.-]{1,64}$")
        private const val MAX_CONTEXT = 20
        private const val MAX_CONTEXT_VALUE = 500
        private const val MAX_MESSAGE = 4000
        private const val MAX_TITLE = 80
        private const val TITLE = "title"

        /** What the customer says, as the page takes it: null if that is nothing. */
        fun message(text: String?): String? = text?.trim()?.take(MAX_MESSAGE)?.takeIf { it.isNotEmpty() }

        /**
         * The same place in the app, without what is done once: for a screen
         * Android restores, whose chat was already started and messaged.
         */
        fun afterOpening(json: String?): String? {
            val options = JSONObject(json ?: return null)
            options.remove("newChat")
            options.remove("message")
            return if (options.length() > 0) options.toString() else null
        }

        /** What picks the chat: everything but its heading. */
        fun withoutTitle(json: String?): String? = withTitle(json, null)

        fun withTitle(json: String?, title: String?): String? {
            val options = JSONObject(json ?: "{}")
            options.remove(TITLE)
            if (title != null) options.put(TITLE, title)
            return if (options.length() > 0) options.toString() else null
        }

        fun titleOf(json: String?): String? =
            json?.let { JSONObject(it).optString(TITLE) }?.takeIf { it.isNotEmpty() }
    }
}
