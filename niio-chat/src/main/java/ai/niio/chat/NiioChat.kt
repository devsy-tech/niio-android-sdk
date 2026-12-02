package ai.niio.chat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebStorage

/**
 * Niio chat support in an Android app.
 *
 * ```
 * NiioChat.configure(context, NiioChatConfig(deploymentId = "...")) {
 *     myBackend.fetchNiioSessionToken()   // runs off the main thread
 * }
 * NiioChat.open(context)
 * ```
 *
 * Configure once the customer is known -- in `Application.onCreate` if they
 * stay signed in, so a chat Android restores after the app was in the
 * background still has its settings. Call [reset] when they sign out.
 */
object NiioChat {
    /** This SDK's version. */
    @JvmField
    val VERSION: String = BuildConfig.SDK_VERSION

    @Volatile
    internal var config: NiioChatConfig? = null
        private set

    @Volatile
    internal var tokenProvider: NiioTokenProvider? = null
        private set

    /** Hears what happens in the chat (always on the main thread). */
    @JvmStatic
    @Volatile
    var listener: NiioChatListener? = null

    @JvmStatic
    val isConfigured: Boolean
        get() = config != null && tokenProvider != null

    @JvmStatic
    fun configure(context: Context, config: NiioChatConfig, tokenProvider: NiioTokenProvider) {
        this.config = config.copy(
            deploymentId = config.deploymentId.trim(),
            widgetUrl = config.widgetUrl.trim().trimEnd('/'),
            apiUrl = config.apiUrl?.trim()?.trimEnd('/'),
        )
        this.tokenProvider = tokenProvider
    }

    /** Opens the chat. [configure] first. */
    @JvmStatic
    fun open(context: Context) {
        context.startActivity(intent(context))
    }

    /** The chat screen's intent: for a notification, a home-screen widget, ... */
    @JvmStatic
    fun intent(context: Context): Intent {
        check(isConfigured) { "Call NiioChat.configure(...) before opening the chat" }
        return Intent(context, NiioChatActivity::class.java).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Forgets the configuration and what the widget stored on the phone. Call
     * it when the customer signs out, so the next one starts afresh.
     */
    @JvmStatic
    fun reset() {
        val widgetUrl = config?.widgetUrl
        config = null
        tokenProvider = null
        if (widgetUrl != null) {
            val origin = Uri.parse(widgetUrl).let { "${it.scheme}://${it.encodedAuthority}" }
            WebStorage.getInstance().deleteOrigin(origin)
        }
    }

    private val main = Handler(Looper.getMainLooper())

    internal fun emit(event: NiioChatEvent) {
        val target = listener ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) target.onEvent(event)
        else main.post { target.onEvent(event) }
    }
}
