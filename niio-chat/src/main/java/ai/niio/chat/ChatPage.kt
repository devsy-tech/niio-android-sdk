package ai.niio.chat

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.content.res.Configuration
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import kotlin.concurrent.thread

/**
 * The widget page in its WebView. The chat screen shows it, and it is kept for
 * [KEEP_MS] after that screen closes: a customer who comes back from a product
 * to the same chat finds it as they left it, without loading it again.
 *
 * The widget page talks to its host with messages (the web embed script,
 * niio-widget.js, answers them on a site): "niio-widget-token-request" shortly
 * before its token runs out, "niio-widget-close" from its X, "niio-widget-chat"
 * when it shows a chat, "niio-widget-chat-started" when it starts one,
 * "niio-widget-window" with how the portal says the chat's panel looks and
 * opens, and "niio-widget-action" when the customer taps something the app
 * handles.
 * Loaded as the top page it posts them to itself, so a listener added to the
 * page passes them to [Bridge]; a fresh token goes back the same way.
 *
 * Used on the main thread only.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class ChatPage private constructor(
    activity: NiioChatActivity,
    private val config: NiioChatConfig,
    private val tokenProvider: NiioTokenProvider,
) {
    private val app: Context = activity.applicationContext

    /** A WebView holds on to its context: through this it lets go of a closed screen. */
    private val context = MutableContextWrapper(activity)
    val web = WebView(context)

    /** The screen it is on, or null while it is kept. */
    private var screen: NiioChatActivity? = null

    /** The chat the page shows (it says so with "niio-widget-chat"). */
    @Volatile var chatId: String? = null
        private set

    /** What the app asked for ([NiioChatOptions.toJson]), and an id for this one opening. */
    var options: String? = null
        private set
    private var askedChatId: String? = null
    private var openId = ""

    /** The chat that opening led to, once the page shows it: the customer may have moved to another since. */
    private var openedOn: String? = null

    /** The last chat the app was told was started: the page may say it twice. */
    private var startedChatId: String? = null
    private var token: String? = null
    private var fetchingFirstToken = false
    private var refreshing = false
    private var failed = false

    /** There is something to look at. */
    var painted = false
        private set

    /** A new opening replaces the page: Back closes the chat, not returns to the old one. */
    private var forgetHistory = false
    private var gone = false
    private var keptDark = false

    init {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
        }
        web.addJavascriptInterface(Bridge(), "NiioAndroid")
        web.webViewClient = PageClient()
    }

    // -- opening -------------------------------------------------------------

    /**
     * Goes to [chatId], or to the chat that [options] lead to. A page that is
     * there already only looks up that chat; otherwise it is loaded.
     */
    fun open(chatId: String?, options: String?) {
        val ready = isReady
        askedChatId = chatId
        this.chatId = chatId
        this.options = options
        openId = UUID.randomUUID().toString()
        openedOn = null
        failed = false
        val token = token
        if (token != null && ready) {
            val asked = JSONObject()
                .put("chatId", chatId ?: JSONObject.NULL)
                .put("openId", openId)
                .put("options", options?.let { JSONObject(it) } ?: JSONObject.NULL)
            val opening = openId
            web.evaluateJavascript(openJs(asked)) { answer ->
                // An older page, or one that can't: load it.
                if (answer != "true" && !gone && openId == opening) reload(token)
            }
        } else if (token != null) {
            reload(token)
        } else if (!fetchingFirstToken) {
            // Asked for something else meanwhile: the page loads with that.
            fetchingFirstToken = true
            fetchToken(refresh = false) {
                fetchingFirstToken = false
                this.token = it
                web.loadUrl(widgetUrl(it))
            }
        }
    }

    private fun reload(token: String) {
        forgetHistory = true
        web.loadUrl(widgetUrl(token))
    }

    /** It loaded, and shows the chat it was opened on. */
    private val isReady get() = !gone && !failed && openedOn != null

    /**
     * The heading asked for with a chat that is there already. One opened by
     * its id alone (a notification) keeps the heading it has.
     */
    fun retitle(chatId: String?, options: String?) {
        val title = NiioChatOptions.titleOf(options)
        if (title == null && chatId != null) return
        this.options = NiioChatOptions.withTitle(this.options, title)
        web.evaluateJavascript(titleJs(title), null)
    }

    /**
     * Says [text] as the customer, in the chat asked for: now, or once the page
     * shows it. From there the page waits for the chat's messages and for a
     * reply being written.
     */
    fun say(text: String) {
        unsaid += text
        sayUnsaid()
    }

    private fun sayUnsaid() {
        if (!isReady) return
        while (unsaid.isNotEmpty()) {
            web.evaluateJavascript(sayJs(unsaid.removeAt(0))) { answer ->
                if (answer != "true") Log.w(TAG, "The chat page couldn't send the app's message")
            }
        }
    }

    /**
     * The options go in the fragment, which browsers don't send: the customer's
     * words and your ids stay out of server logs. `open` differs each time, so
     * the page loads afresh; a reload keeps it, and stays on the same chat.
     */
    private fun widgetUrl(token: String): String =
        Uri.parse("${config.widgetUrl}/widget").buildUpon()
            .appendQueryParameter("token", token)
            .appendQueryParameter("deployment", config.deploymentId)
            .appendQueryParameter("theme", config.theme.value)
            // This SDK hears taps on cards ("niio-widget-action").
            .appendQueryParameter("actions", "1")
            // And its panel has a bar to drag it away by.
            .appendQueryParameter("drag", "1")
            .apply { config.apiUrl?.let { appendQueryParameter("apiUrl", it) } }
            .apply { chatId?.let { appendQueryParameter("chat", it) } }
            .apply {
                options?.let {
                    appendQueryParameter("open", openId)
                    encodedFragment("open=" + Uri.encode(it))
                }
            }
            .build().toString()

    /**
     * Whether the page already shows what is asked for: that chat, or the one
     * the same options led to. Never for options that start a new chat.
     */
    private fun shows(askedChatId: String?, askedOptions: String?): Boolean {
        val onPage = chatId
        if (!isReady || onPage == null) return false
        val asked = NiioChatOptions.withoutTitle(askedOptions)
        val before = NiioChatOptions.withoutTitle(options)
        if (asked != null && (asked != before || JSONObject(asked).optBoolean("newChat"))) return false
        if (askedChatId != null) return askedChatId == onPage
        return this.askedChatId == null && asked == before && openedOn == onPage
    }

    // -- on a screen, and kept after it ----------------------------------------

    fun showIn(activity: NiioChatActivity, parent: ViewGroup) {
        stopKeeping()
        (web.parent as? ViewGroup)?.removeView(web)
        context.baseContext = activity
        screen = activity
        parent.addView(web, ViewGroup.LayoutParams(-1, -1))
    }

    /** Its screen is gone. The page stays for a while if it can (not during a call or a recording). */
    fun leave(from: NiioChatActivity) {
        if (screen !== from) return // Already on the next screen.
        screen = null
        (web.parent as? ViewGroup)?.removeView(web)
        web.webChromeClient = null
        context.baseContext = ContextThemeWrapper(app, R.style.niio_ChatTheme)
        val current = page === this && NiioChat.tokenProvider === tokenProvider
        if (!current || failed || openedOn == null) return drop()
        keptDark = from.isDark()
        main.postDelayed(dropLater, KEEP_MS)
        app.registerComponentCallbacks(memoryWatch)
        web.evaluateJavascript(SLEEP_JS) { answer -> if (answer != "true" && screen == null) drop() }
    }

    private fun stopKeeping() {
        main.removeCallbacks(dropLater)
        app.unregisterComponentCallbacks(memoryWatch)
    }

    private fun drop() {
        if (gone) return
        gone = true
        stopKeeping()
        if (page === this) page = null
        screen = null
        (web.parent as? ViewGroup)?.removeView(web)
        web.destroy()
    }

    private val dropLater = Runnable { drop() }

    /** A kept page is the first thing to give back when memory runs short. */
    private val memoryWatch = object : ComponentCallbacks2 {
        @Suppress("DEPRECATION")
        override fun onTrimMemory(level: Int) {
            // Not when the app is only hidden (TRIM_MEMORY_UI_HIDDEN): often a moment.
            if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            ) drop()
        }

        @Deprecated("ComponentCallbacks")
        override fun onLowMemory() = drop()
        override fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    // -- tokens --------------------------------------------------------------

    /** A token from the app's [NiioTokenProvider], off the main thread. */
    private fun fetchToken(refresh: Boolean, onToken: (String) -> Unit) {
        thread(name = "niio-token") {
            val result = runCatching { tokenProvider.fetchToken().trim() }
                .mapCatching { require(it.count { c -> c == '.' } == 2) { "Not a session token" }; it }
            main.post {
                if (gone) return@post
                result.onSuccess { token ->
                    NiioChat.emit(NiioChatEvent.TokenReceived(refresh))
                    onToken(token)
                }.onFailure { error ->
                    Log.w(TAG, "Token provider failed", error)
                    NiioChat.emit(NiioChatEvent.TokenFailed(refresh, error))
                    if (!refresh) screen?.unavailable()
                }
            }
        }
    }

    private fun refreshToken() {
        if (refreshing || gone) return
        refreshing = true
        fetchToken(refresh = true) { fresh ->
            refreshing = false
            if (fresh == token) return@fetchToken
            token = fresh
            web.evaluateJavascript(
                "window.postMessage({type:'niio-widget-token',token:${JSONObject.quote(fresh)}},'*')",
                null,
            )
        }
        // A failed refresh: let the widget ask again.
        main.postDelayed({ refreshing = false }, 15_000)
    }

    // -- messages from the page ------------------------------------------------

    /** Called by the page, on a thread of the WebView's own. */
    inner class Bridge {
        @JavascriptInterface
        fun requestToken() {
            main.post { refreshToken() }
        }

        @JavascriptInterface
        fun close() {
            main.post { screen?.finish() }
        }

        @JavascriptInterface
        fun window(json: String?) {
            val look = ChatWindow.parse(json ?: return) ?: return
            main.post {
                if (gone) return@post
                ChatWindow.save(app, config.deploymentId, screen?.isDark() ?: keptDark, json)
                screen?.look(look)
            }
        }

        @JavascriptInterface
        fun chatChanged(id: String?) {
            main.post {
                chatId = id?.takeIf { it.isNotBlank() }
                if (openedOn == null) openedOn = chatId
                sayUnsaid()
                screen?.let { NiioPush.cancel(it, chatId) }
            }
        }

        @JavascriptInterface
        fun chatStarted(id: String?, source: String?, context: String?) {
            if (id.isNullOrBlank()) return
            val details = textMap(context)
            main.post {
                if (id == startedChatId) return@post
                startedChatId = id
                NiioChat.emit(NiioChatEvent.ChatStarted(id, source?.takeIf { it.isNotBlank() }, details))
            }
        }

        @JavascriptInterface
        fun action(name: String?, data: String?, closeChat: Boolean) {
            if (name.isNullOrBlank()) return
            val details = textMap(data)
            main.post { screen?.tapped(NiioChatEvent.Action(name, details, chatId), closeChat) }
        }
    }

    private fun textMap(json: String?): Map<String, String> = try {
        JSONObject(json.orEmpty()).let { all -> all.keys().asSequence().associateWith(all::getString) }
    } catch (e: JSONException) {
        emptyMap()
    }

    private inner class PageClient : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String) {
            view.evaluateJavascript(LISTENER_JS, null)
            shown()
            if (forgetHistory) {
                forgetHistory = false
                view.clearHistory()
            }
        }

        override fun onPageCommitVisible(view: WebView, url: String) = shown()

        private fun shown() {
            painted = true
            screen?.pageShown()
        }

        // Links in replies open in the browser, not in place of the chat.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            val widget = Uri.parse(config.widgetUrl)
            if (url.scheme in listOf("http", "https") && url.host == widget.host && url.port == widget.port) {
                return false
            }
            try {
                screen?.startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No app opens $url")
            }
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                failed = true
                NiioChat.emit(NiioChatEvent.PageFailed("${error.description} (${request.url.host})"))
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame) failed = true
        }

        /**
         * Android ended the page to free memory (or it crashed), which takes the
         * app with it unless this says it is dealt with.
         */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            val shownOn = screen
            drop()
            shownOn?.pageGone(crashed = detail.didCrash())
            return true
        }
    }

    companion object {
        /** How long a page is kept after its screen closed. */
        private const val KEEP_MS = 10 * 60_000L
        private const val TAG = "NiioChat"
        private val main = Handler(Looper.getMainLooper())

        /** The latest page: on screen, or kept. */
        private var page: ChatPage? = null

        /**
         * The page for a screen that is opening: the one kept from the last
         * screen, moved to the chat asked for if it is another one, else a new
         * one, loading.
         * [options] are the app's; [restored] when Android brings a screen back
         * on the chat it showed, whose options were acted on already.
         */
        fun forScreen(
            activity: NiioChatActivity,
            config: NiioChatConfig,
            tokenProvider: NiioTokenProvider,
            chatId: String?,
            options: String?,
            restored: Boolean = false,
        ): ChatPage {
            page?.let { last ->
                val on = last.screen
                // A closing screen is destroyed only later: its page can move on now.
                val free = if (on == null) last.keptDark == activity.isDark() else on !== activity && on.isLeaving
                val same = last.config == config && last.tokenProvider === tokenProvider
                if (free && same && last.isReady) {
                    if (last.shows(chatId, if (restored) null else options)) {
                        last.web.evaluateJavascript(WAKE_JS, null)
                        if (!restored) last.retitle(chatId, options)
                    } else {
                        last.open(chatId, if (restored) NiioChatOptions.afterOpening(options) else options)
                    }
                    return last
                }
                if (on == null) last.drop()
            }
            return ChatPage(activity, config, tokenProvider).also {
                page = it
                it.open(chatId, if (restored) NiioChatOptions.afterOpening(options) else options)
            }
        }

        /**
         * What the app says for the customer, until the page shows the chat it
         * is for. It outlives the page: Android may end that one, and the chat
         * loads again.
         */
        private val unsaid = mutableListOf<String>()

        /** The customer left before it could be said. */
        fun forgetUnsaid() = unsaid.clear()

        /** Another customer or widget: a kept page is not theirs. */
        fun forget() {
            forgetUnsaid()
            val last = page ?: return
            if (last.screen == null) last.drop()
        }

        // The page says whether it can be kept (niio-frontend,
        // src/app/widget/page.jsx). One that doesn't know how can't be.
        private const val SLEEP_JS = "!!(window.niioWidgetPage && window.niioWidgetPage.sleep())"
        private const val WAKE_JS = "window.niioWidgetPage && window.niioWidgetPage.wake(); null"

        // Both since the page can change chats by itself; false or nothing from an older one.
        private fun openJs(asked: JSONObject) =
            "!!(window.niioWidgetPage && window.niioWidgetPage.open && window.niioWidgetPage.open($asked))"

        private fun titleJs(title: String?) =
            "window.niioWidgetPage && window.niioWidgetPage.title && " +
                "window.niioWidgetPage.title(${if (title == null) "null" else JSONObject.quote(title)}); null"

        // False or nothing from a page that can't.
        private fun sayJs(text: String) =
            "!!(window.niioWidgetPage && window.niioWidgetPage.send && " +
                "window.niioWidgetPage.send(${JSONObject.quote(text)}))"

        private val LISTENER_JS = """
            (function () {
              if (window.__niioAndroid) return;
              window.__niioAndroid = true;
              function started(m) {
                NiioAndroid.chatStarted(String(m.chatId || ''), String(m.source || ''), JSON.stringify(m.context || {}));
              }
              // Said before this listener was added: the page keeps the last one.
              if (window.__niioChatShown) NiioAndroid.chatChanged(String(window.__niioChatShown));
              if (window.__niioChatStarted) started(window.__niioChatStarted);
              if (window.__niioWindow) NiioAndroid.window(JSON.stringify(window.__niioWindow));
              window.addEventListener('message', function (e) {
                var type = e.data && e.data.type;
                if (type === 'niio-widget-token-request') NiioAndroid.requestToken();
                else if (type === 'niio-widget-close') NiioAndroid.close();
                else if (type === 'niio-widget-chat') NiioAndroid.chatChanged(String(e.data.chatId || ''));
                else if (type === 'niio-widget-chat-started') started(e.data);
                else if (type === 'niio-widget-window') NiioAndroid.window(JSON.stringify(e.data));
                else if (type === 'niio-widget-action') {
                  NiioAndroid.action(String(e.data.name || ''), JSON.stringify(e.data.data || {}), e.data.closeChat !== false);
                }
              });
            })();
        """.trimIndent()
    }
}
