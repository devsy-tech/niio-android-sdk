package ai.niio.chat

/** Which of the widget's colour sets the chat uses. */
enum class NiioChatTheme(internal val value: String) {
    LIGHT("light"),
    DARK("dark"),

    /** Follows the phone's light or dark mode. */
    SYSTEM("system"),
}

/**
 * Which widget the chat shows, and where from.
 *
 * @param deploymentId the Android widget's id, from the Niio portal (Deploy -> Android).
 * @param widgetUrl the Niio web app that serves the widget page.
 * @param apiUrl the Niio API, if not the one the widget page uses by default.
 * @param theme light, dark, or the phone's mode.
 */
data class NiioChatConfig @JvmOverloads constructor(
    val deploymentId: String,
    val widgetUrl: String = DEFAULT_WIDGET_URL,
    val apiUrl: String? = null,
    val theme: NiioChatTheme = NiioChatTheme.SYSTEM,
) {
    init {
        require(UUID.matches(deploymentId.trim())) { "deploymentId must be the widget's id (a UUID)" }
        require(widgetUrl.startsWith("https://") || widgetUrl.startsWith("http://")) {
            "widgetUrl must be an http(s) URL"
        }
        require(apiUrl == null || apiUrl.startsWith("https://") || apiUrl.startsWith("http://")) {
            "apiUrl must be an http(s) URL"
        }
    }

    companion object {
        const val DEFAULT_WIDGET_URL = "https://app.niio.ai"
        private val UUID = Regex("^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$")
    }
}

/**
 * Gets a Niio session token for the signed-in customer -- from YOUR server,
 * which mints it with `POST /v1/client/session-token/` and your API key.
 * Never put the API key in the app.
 *
 * Called on a background thread: block as long as you need. Called before
 * the chat opens and again shortly before each token expires. Throw if no
 * token can be had.
 */
fun interface NiioTokenProvider {
    @Throws(Exception::class)
    fun fetchToken(): String
}

/** Something that happened in the chat, for logging or analytics. */
fun interface NiioChatListener {
    fun onEvent(event: NiioChatEvent)
}

sealed class NiioChatEvent {
    /** The chat screen opened. */
    object Opened : NiioChatEvent()

    /** The customer closed the chat (the widget's X or Back). */
    object Closed : NiioChatEvent()

    /** A token came from the [NiioTokenProvider]; [refresh] for a later one. */
    data class TokenReceived(val refresh: Boolean) : NiioChatEvent()

    /** The [NiioTokenProvider] failed. The first time, the chat closes. */
    data class TokenFailed(val refresh: Boolean, val error: Throwable) : NiioChatEvent()

    /**
     * A new chat was started, by your [NiioChatOptions], by the chat's own "New
     * chat" button, or because the customer had none. Keep [chatId] with your
     * order or ticket if you want to open that chat again by its id.
     * [source] and [context] are the ones the chat was opened with.
     */
    data class ChatStarted(
        val chatId: String,
        val source: String?,
        val context: Map<String, String>,
    ) : NiioChatEvent()

    /**
     * The customer tapped something in the chat that your app handles, such as
     * a product: open the screen [name] stands for, with [data] (its id...).
     * Which cards do this, their names and their data are set in the Niio
     * portal, on the agent. [chatId] is the chat it was tapped in.
     *
     * The chat has closed by now, and your own screen is back in front, unless
     * the portal says to leave it open. [NiioChat.open] with this [chatId]
     * brings the customer back to it as they left it.
     */
    data class Action(
        val name: String,
        val data: Map<String, String>,
        val chatId: String?,
    ) : NiioChatEvent()

    /** The widget page couldn't load. */
    data class PageFailed(val description: String) : NiioChatEvent()

    /** This phone is registered with Niio for push notifications. */
    object PushRegistered : NiioChatEvent()

    /** Registering for push notifications failed (it is tried again on the next configure). */
    data class PushRegistrationFailed(val error: Throwable) : NiioChatEvent()
}
