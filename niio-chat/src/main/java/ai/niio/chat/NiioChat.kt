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

    @Volatile
    private var appContext: Context? = null

    /**
     * The small icon of reply notifications shown while the app is open (a
     * white-on-transparent drawable). 0: the app's icon. While the app is in
     * the background Firebase shows them, with its own default icon
     * (`com.google.firebase.messaging.default_notification_icon`).
     */
    @JvmStatic
    @Volatile
    var notificationIcon: Int = 0

    @JvmStatic
    fun configure(context: Context, config: NiioChatConfig, tokenProvider: NiioTokenProvider) {
        this.config = config.copy(
            deploymentId = config.deploymentId.trim(),
            widgetUrl = config.widgetUrl.trim().trimEnd('/'),
            apiUrl = config.apiUrl?.trim()?.trimEnd('/'),
        )
        this.tokenProvider = tokenProvider
        val app = context.applicationContext
        appContext = app
        onMain { ChatPage.forget() }
        NiioPush.ensureChannel(app)
        NiioPush.registerAsync(app)
        // A notification was tapped before the app configured: open it now.
        NiioPush.openPending(context)
    }

    /**
     * Opens the chat: [chatId] (from a notification), or the customer's newest.
     * [configure] first.
     *
     * A chat that closed in the last ten minutes comes back as the customer
     * left it, without loading again: with its [chatId], or opened the way it
     * was then.
     */
    @JvmStatic
    @JvmOverloads
    fun open(context: Context, chatId: String? = null) {
        context.startActivity(intent(context, chatId))
    }

    /**
     * Opens the chat from a place in your app: an order, a ticket, search... See
     * [NiioChatOptions]. While the chat is on screen it moves to that chat.
     * [configure] first.
     */
    @JvmStatic
    fun open(context: Context, options: NiioChatOptions) {
        context.startActivity(intent(context, options))
    }

    /**
     * Says [text] in the chat as the customer, and shows the chat: after they
     * changed their address on your screen, for example, so the agent goes on
     * from there. The agent answers it like any other message.
     *
     * Without [options] it is said in the chat on screen, or in the
     * customer's newest; with them, in the chat they lead to: pass the
     * [NiioChatEvent.Action.chatId] a tapped card came with. Unlike
     * [NiioChatOptions.initialMessage] it is said however long the chat is. It
     * waits for a chat that is loading and for a reply that is being written.
     * Up to 4000 characters; a blank text only opens the chat. [configure] first.
     */
    @JvmStatic
    @JvmOverloads
    fun sendMessage(context: Context, text: String, options: NiioChatOptions = NiioChatOptions()) {
        context.startActivity(
            intent(context, options).apply {
                NiioChatOptions.message(text)?.let { putExtra(NiioChatActivity.EXTRA_MESSAGE, it) }
            },
        )
    }

    /** Closes the chat if it is open. */
    @JvmStatic
    fun close() {
        main.post { NiioChatActivity.closeOpen() }
    }

    /** The chat screen's intent: for a notification, a home-screen widget, ... */
    @JvmStatic
    @JvmOverloads
    fun intent(context: Context, chatId: String? = null): Intent {
        check(isConfigured) { "Call NiioChat.configure(...) before opening the chat" }
        return Intent(context, NiioChatActivity::class.java).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // One chat screen: a notification for another chat reuses it.
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            chatId?.takeIf { it.isNotBlank() }?.let { putExtra(NiioChatActivity.EXTRA_CHAT_ID, it.trim()) }
        }
    }

    /** The same, opened with [options]. */
    @JvmStatic
    fun intent(context: Context, options: NiioChatOptions): Intent =
        intent(context, options.chatId).apply {
            options.toJson()?.let { putExtra(NiioChatActivity.EXTRA_OPTIONS, it) }
        }

    // -- Push notifications ----------------------------------------------------

    /**
     * The phone's Firebase Cloud Messaging token. Pass it at start-up and from
     * `onNewToken`; it is kept, and registered with Niio for the configured
     * widget and customer (again after each [configure]).
     */
    @JvmStatic
    fun setPushToken(context: Context, token: String?) {
        val app = context.applicationContext
        appContext = app
        NiioPush.storeToken(app, token)
        if (!token.isNullOrBlank() && isConfigured) NiioPush.registerAsync(app)
    }

    /** Whether a Firebase message (its data) is a Niio reply notification. */
    @JvmStatic
    fun isNiioPush(data: Map<String, String?>?): Boolean = NiioPush.isNiio(data)

    /**
     * A Firebase message that arrived while the app is open (Firebase shows
     * them itself only in the background). Shows it, unless its chat is on
     * screen. Returns false for messages that aren't Niio's, for you to handle.
     */
    @JvmStatic
    fun handlePush(context: Context, data: Map<String, String?>?): Boolean {
        if (!NiioPush.isNiio(data)) return false
        NiioPush.show(context.applicationContext, data!!)
        return true
    }

    /**
     * Opens the chat a tapped notification is for. Call it from your launcher
     * activity's `onCreate` and `onNewIntent`. Before [configure] it waits, and
     * the chat opens once you configure. Returns false if the intent isn't a
     * Niio notification's.
     */
    @JvmStatic
    fun handleIntent(context: Context, intent: Intent?): Boolean {
        val chatId = NiioPush.chatFromIntent(intent) ?: return false
        NiioPush.openChat(context, chatId)
        return true
    }

    /**
     * Forgets the configuration and what the widget stored on the phone, and
     * stops push notifications to this phone for the customer. Call it when
     * the customer signs out, so the next one starts afresh.
     */
    @JvmStatic
    fun reset() {
        val widgetUrl = config?.widgetUrl
        val oldConfig = config
        val oldProvider = tokenProvider
        val app = appContext
        if (app != null && oldConfig != null && oldProvider != null) {
            NiioPush.unregisterAsync(app, oldConfig, oldProvider)
        }
        NiioPush.pendingChatId = null
        config = null
        tokenProvider = null
        onMain { ChatPage.forget() }
        if (widgetUrl != null) {
            val origin = Uri.parse(widgetUrl).let { "${it.scheme}://${it.encodedAuthority}" }
            WebStorage.getInstance().deleteOrigin(origin)
        }
    }

    private val main = Handler(Looper.getMainLooper())

    internal fun emit(event: NiioChatEvent) {
        val target = listener ?: return
        onMain { target.onEvent(event) }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
