package ai.niio.demo

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatConfig
import ai.niio.chat.NiioChatEvent
import ai.niio.chat.NiioChatTheme
import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the test app needs to open a widget, kept on the device. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("niio", Context.MODE_PRIVATE)

    var widgetUrl: String
        get() = prefs.getString("widgetUrl", "")!!
        set(v) = prefs.edit().putString("widgetUrl", v.trim().trimEnd('/')).apply()
    var apiUrl: String
        get() = prefs.getString("apiUrl", DEFAULT_API_URL)!!
        set(v) = prefs.edit().putString("apiUrl", v.trim().trimEnd('/')).apply()
    var deploymentId: String
        get() = prefs.getString("deploymentId", "")!!
        set(v) = prefs.edit().putString("deploymentId", v.trim()).apply()
    var theme: String
        get() = prefs.getString("theme", "system")!!
        set(v) = prefs.edit().putString("theme", v).apply()
    /** true: mint tokens here with the API key. false: use the pasted token. */
    var mintHere: Boolean
        get() = prefs.getBoolean("mintHere", true)
        set(v) = prefs.edit().putBoolean("mintHere", v).apply()
    var apiKey: String
        get() = prefs.getString("apiKey", "")!!
        set(v) = prefs.edit().putString("apiKey", v.trim()).apply()
    var clientUserId: String
        get() = prefs.getString("clientUserId", "")!!
        set(v) = prefs.edit().putString("clientUserId", v.trim()).apply()
    var expiresMinutes: Int
        get() = prefs.getInt("expiresMinutes", 5)
        set(v) = prefs.edit().putInt("expiresMinutes", v.coerceIn(1, 1440)).apply()
    var pastedToken: String
        get() = prefs.getString("pastedToken", "")!!
        set(v) = prefs.edit().putString("pastedToken", v.trim()).apply()

    /** The last chat that was started, to open it again by its id. */
    var lastChatId: String?
        get() = prefs.getString("lastChatId", null)
        set(v) = prefs.edit().putString("lastChatId", v).apply()

    /** Set once the chat is configured (QR, link or by hand); Disconnect clears it. */
    var connected: Boolean
        get() = prefs.getBoolean("connected", false)
        set(v) = prefs.edit().putBoolean("connected", v).apply()

    /** The chat button opens the chat itself, not the setup screen. */
    fun isConnected() = connected && problem() == null

    /** Back to "not set up": forgets the token and API key, keeps the URLs. */
    fun disconnect() {
        // Sign the SDK out first, while it can still get a token to unregister
        // this phone from push notifications.
        NiioChat.reset()
        prefs.edit()
            .putBoolean("connected", false)
            .remove("pastedToken")
            .remove("apiKey")
            .remove("lastChatId")
            .apply()
    }

    /**
     * Hands the connection to the Niio SDK -- what a real app does once its
     * customer signs in. The token provider stands in for the app's server.
     */
    fun configureNiio(context: Context) {
        if (!isConnected()) return
        val config = NiioChatConfig(
            deploymentId = deploymentId,
            widgetUrl = widgetUrl,
            apiUrl = apiUrl.takeIf { it.startsWith("http") },
            theme = NiioChatTheme.valueOf(theme.uppercase()),
        )
        NiioChat.configure(context.applicationContext, config) {
            if (mintHere) {
                // Test only: a real app asks its own server, which holds the API key.
                NiioApi.mintSessionToken(this).also { EventLog.add("Minted token: ${describeToken(it)}") }
            } else {
                // The scanned / pasted token: a day long, never renewed.
                pastedToken
            }
        }
    }

    /** Why the chat can't open yet, or null when it can. */
    fun problem(): String? {
        if (!widgetUrl.startsWith("http")) return "Enter the Niio web app URL"
        if (!UUID.matches(deploymentId)) return "Enter the widget (deployment) ID"
        if (mintHere) {
            if (!apiUrl.startsWith("http")) return "Enter the Niio API URL"
            if (apiKey.isEmpty()) return "Enter the API key"
            if (!UUID.matches(clientUserId)) return "Enter the client user ID"
        } else if (pastedToken.count { it == '.' } != 2) {
            return "Paste a session token"
        }
        return null
    }

    companion object {
        // Scanning the portal's QR code sets the API the portal itself uses.
        const val DEFAULT_API_URL = "https://api.niio.ai"
        private val UUID = Regex("^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$")
    }
}

/** What the SDK reports, in words for the event log. */
fun describe(event: NiioChatEvent): String = when (event) {
    NiioChatEvent.Opened -> "Chat opened"
    NiioChatEvent.Closed -> "Chat closed"
    is NiioChatEvent.TokenReceived -> if (event.refresh) "Widget asked for a new token: sent" else "Token received"
    is NiioChatEvent.TokenFailed ->
        "${if (event.refresh) "Token refresh" else "Token"} failed: ${event.error.message}"
    is NiioChatEvent.ChatStarted ->
        "Chat started: ${event.chatId}, from ${event.source ?: "no source"} ${event.context.ifEmpty { "" }}".trim()
    is NiioChatEvent.Action -> "Tapped: ${event.name} ${event.data.ifEmpty { "" }}".trim()
    is NiioChatEvent.PageFailed -> "Page failed: ${event.description}"
    NiioChatEvent.PushRegistered -> "Registered for push notifications"
    is NiioChatEvent.PushRegistrationFailed -> "Push registration failed: ${event.error.message}"
}

/** The event log shown on the settings screen (and in Logcat, tag NiioDemo). */
object EventLog {
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        Log.i("NiioDemo", message)
        lines.addFirst("${time.format(Date())}  $message")
        while (lines.size > 200) lines.removeLast()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() = lines.clear()
}

/** A JWT's claims, read but not verified (the server verifies). */
fun tokenClaims(token: String): JSONObject? = try {
    val part = token.split('.')[1]
    JSONObject(String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))
} catch (e: Exception) {
    null
}

fun describeToken(token: String): String {
    val claims = tokenClaims(token) ?: return "unreadable token"
    val exp = claims.optLong("exp", 0)
    val until = if (exp > 0) SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(exp * 1000)) else "?"
    val widget = claims.optString("deployment_id", "").ifEmpty { "none (agent-only token)" }
    return "valid until $until, widget $widget"
}
