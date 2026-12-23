package ai.niio.chat

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import kotlin.concurrent.thread

/**
 * The Niio chat widget, full screen in a WebView.
 *
 * The widget page talks to its host with messages (the web embed script,
 * niio-widget.js, answers them on a site): "niio-widget-token-request" shortly
 * before its token runs out, "niio-widget-close" from its X, "niio-widget-chat"
 * when it shows a chat, "niio-widget-chat-started" when it starts one and
 * "niio-widget-action" when the customer taps something the app handles.
 * Loaded as the top page it posts them to itself, so a listener added to the
 * page passes them to [Bridge]; a fresh token goes back the same way.
 */
class NiioChatActivity : Activity() {
    private lateinit var config: NiioChatConfig
    private lateinit var tokenProvider: NiioTokenProvider
    private lateinit var web: WebView
    private var currentToken: String? = null
    /** The chat the page shows (it says so with "niio-widget-chat"). */
    @Volatile private var chatId: String? = null
    /** What the app asked for ([NiioChatOptions.toJson]), and an id for this one opening. */
    private var options: String? = null
    private var openId = UUID.randomUUID().toString()
    /** The last chat the app was told was started: the page may say it twice. */
    private var startedChatId: String? = null
    /** A new opening replaces the page: Back closes the chat, not returns to the old one. */
    private var forgetHistory = false
    /** What the customer tapped, told to the app once this screen is out of its way. */
    private var afterClosing: NiioChatEvent.Action? = null
    private var pendingMic: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    @Volatile private var refreshing = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = NiioChat.config
        val provider = NiioChat.tokenProvider
        if (config == null || provider == null) {
            // Restored after the process was gone, before the app configured again.
            Log.w(TAG, "NiioChat is not configured: closing the chat")
            finish()
            return
        }
        this.config = config
        this.tokenProvider = provider
        current = this

        val dark = isDark()
        val background = if (dark) DARK_BACKGROUND else Color.WHITE
        web = WebView(this).apply {
            setBackgroundColor(background)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.setSupportMultipleWindows(false)
            addJavascriptInterface(Bridge(), "NiioAndroid")
            webViewClient = PageClient()
            webChromeClient = ChromeClient()
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(background)
            addView(web, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(root)
        drawBehindSystemBars(root, dark)

        NiioChat.emit(NiioChatEvent.Opened)
        chatId = intent.getStringExtra(EXTRA_CHAT_ID)
        options = intent.getStringExtra(EXTRA_OPTIONS)
        // Android restored the screen: back to the chat it showed, without
        // starting another or sending the first message again.
        savedInstanceState?.getString(STATE_CHAT_ID)?.let {
            chatId = it
            options = NiioChatOptions.afterOpening(options)
        }
        fetchToken(refresh = false) { token ->
            currentToken = token
            web.loadUrl(widgetUrl(token))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        chatId?.let { outState.putString(STATE_CHAT_ID, it) }
    }

    /**
     * Opened again while this screen is open, for another chat (a notification)
     * or from another place in the app: show that one.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requested = intent.getStringExtra(EXTRA_CHAT_ID)
        val asked = intent.getStringExtra(EXTRA_OPTIONS)
        if (!::web.isInitialized || (asked == null && (requested == null || requested == chatId))) return
        chatId = requested
        options = asked
        openId = UUID.randomUUID().toString()
        // Without a token yet, the page loads with these once it comes.
        currentToken?.let {
            forgetHistory = true
            web.loadUrl(widgetUrl(it))
        }
        requested?.let { NiioPush.cancel(this, it) }
    }

    override fun onResume() {
        super.onResume()
        if (!::config.isInitialized) return
        showing = this
        NiioPush.cancel(this, chatId)
    }

    override fun onPause() {
        if (showing === this) showing = null
        super.onPause()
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
            .apply { config.apiUrl?.let { appendQueryParameter("apiUrl", it) } }
            .apply { chatId?.let { appendQueryParameter("chat", it) } }
            .apply {
                options?.let {
                    appendQueryParameter("open", openId)
                    encodedFragment("open=" + Uri.encode(it))
                }
            }
            .build().toString()

    private fun isDark(): Boolean = when (config.theme) {
        NiioChatTheme.DARK -> true
        NiioChatTheme.LIGHT -> false
        NiioChatTheme.SYSTEM ->
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * The page fills the screen and is padded clear of the status bar,
     * navigation bar and keyboard. Done the same way on every Android version
     * (15 draws apps edge to edge whatever they ask).
     */
    @Suppress("DEPRECATION")
    private fun drawBehindSystemBars(root: View, dark: Boolean) {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (!dark) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = flags
        }
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                view.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        root.requestApplyInsets()
    }

    /** A token from the app's [NiioTokenProvider], off the main thread. */
    private fun fetchToken(refresh: Boolean, onToken: (String) -> Unit) {
        thread(name = "niio-token") {
            val result = runCatching { tokenProvider.fetchToken().trim() }
                .mapCatching { require(it.count { c -> c == '.' } == 2) { "Not a session token" }; it }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { token ->
                    NiioChat.emit(NiioChatEvent.TokenReceived(refresh))
                    onToken(token)
                }.onFailure { error ->
                    Log.w(TAG, "Token provider failed", error)
                    NiioChat.emit(NiioChatEvent.TokenFailed(refresh, error))
                    if (!refresh) {
                        Toast.makeText(this, R.string.niio_chat_unavailable, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            }
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun requestToken() {
            runOnUiThread {
                if (refreshing || isDestroyed) return@runOnUiThread
                refreshing = true
                fetchToken(refresh = true) { token ->
                    refreshing = false
                    if (token == currentToken) return@fetchToken
                    currentToken = token
                    web.evaluateJavascript(
                        "window.postMessage({type:'niio-widget-token',token:${JSONObject.quote(token)}},'*')",
                        null,
                    )
                }
                // A failed refresh: let the widget ask again.
                web.postDelayed({ refreshing = false }, 15_000)
            }
        }

        @JavascriptInterface
        fun close() {
            runOnUiThread { finish() }
        }

        @JavascriptInterface
        fun chatChanged(id: String?) {
            chatId = id?.takeIf { it.isNotBlank() }
            runOnUiThread { NiioPush.cancel(this@NiioChatActivity, chatId) }
        }

        @JavascriptInterface
        fun chatStarted(id: String?, source: String?, context: String?) {
            if (id.isNullOrBlank()) return
            val details = textMap(context)
            runOnUiThread {
                if (id == startedChatId) return@runOnUiThread
                startedChatId = id
                NiioChat.emit(NiioChatEvent.ChatStarted(id, source?.takeIf { it.isNotBlank() }, details))
            }
        }

        @JavascriptInterface
        fun action(name: String?, data: String?, closeChat: Boolean) {
            if (name.isNullOrBlank()) return
            val event = NiioChatEvent.Action(name, textMap(data), chatId)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (closeChat) closeThen(event) else NiioChat.emit(event)
            }
        }
    }

    private fun textMap(json: String?): Map<String, String> = try {
        JSONObject(json.orEmpty()).let { all -> all.keys().asSequence().associateWith(all::getString) }
    } catch (e: JSONException) {
        emptyMap()
    }

    /**
     * Closes the chat, and tells the app once its own screen is in front again:
     * until then Android refuses it a change of fragment. If no screen of the
     * app is underneath, it hears as this one leaves ([onStop]).
     */
    private fun closeThen(event: NiioChatEvent.Action) {
        afterClosing = event
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (activity === this@NiioChatActivity) return
                application.unregisterActivityLifecycleCallbacks(this)
                // After the rest of its own onResume.
                activity.window.decorView.post { tellAfterClosing() }
            }
            override fun onActivityDestroyed(activity: Activity) {
                if (activity === this@NiioChatActivity) application.unregisterActivityLifecycleCallbacks(this)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
        finish()
    }

    private fun tellAfterClosing() {
        val event = afterClosing ?: return
        afterClosing = null
        NiioChat.emit(event)
    }

    override fun onStop() {
        super.onStop()
        if (isFinishing) tellAfterClosing()
    }

    private inner class PageClient : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String) {
            view.evaluateJavascript(LISTENER_JS, null)
            if (forgetHistory) {
                forgetHistory = false
                view.clearHistory()
            }
        }

        // Links in replies open in the browser, not in place of the chat.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            val widget = Uri.parse(config.widgetUrl)
            if (url.scheme in listOf("http", "https") && url.host == widget.host && url.port == widget.port) {
                return false
            }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No app opens $url")
            }
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                NiioChat.emit(NiioChatEvent.PageFailed("${error.description} (${request.url.host})"))
            }
        }
    }

    private inner class ChromeClient : WebChromeClient() {
        // Voice notes and calls: grant the microphone once Android has.
        override fun onPermissionRequest(request: PermissionRequest) = runOnUiThread {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE !in request.resources) {
                request.deny()
            } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            } else {
                pendingMic?.deny()
                pendingMic = request
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
        }

        // Attachments.
        override fun onShowFileChooser(
            view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams,
        ): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            return try {
                val intent = params.createIntent()
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                startActivityForResult(intent, REQ_FILE)
                true
            } catch (e: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        if (code != REQ_MIC) return
        val request = pendingMic ?: return
        pendingMic = null
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
        } else {
            request.deny()
        }
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(code: Int, resultCode: Int, data: Intent?) {
        if (code != REQ_FILE) return super.onActivityResult(code, resultCode, data)
        val callback = fileCallback ?: return
        fileCallback = null
        val clip = data?.clipData
        val uris = if (resultCode == RESULT_OK && clip != null) {
            Array(clip.itemCount) { clip.getItemAt(it).uri }
        } else {
            WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        }
        callback.onReceiveValue(uris)
    }

    @Deprecated("Back handling")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun finish() {
        if (::config.isInitialized) NiioChat.emit(NiioChatEvent.Closed)
        super.finish()
    }

    override fun onDestroy() {
        if (current === this) current = null
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_CHAT_ID = "ai.niio.chat.CHAT_ID"
        internal const val EXTRA_OPTIONS = "ai.niio.chat.OPTIONS"
        private const val STATE_CHAT_ID = "ai.niio.chat.SHOWN_CHAT_ID"

        /** The chat screen, in front or under another. */
        private var current: NiioChatActivity? = null

        internal fun closeOpen() {
            current?.takeUnless { it.isFinishing }?.finish()
        }

        /** The chat screen while it is in front. */
        @Volatile private var showing: NiioChatActivity? = null

        /**
         * Whether the customer is looking at [chatId] now (any chat, if the
         * page hasn't said which yet or the message names none).
         */
        internal fun isShowing(chatId: String?): Boolean {
            val screen = showing ?: return false
            val onScreen = screen.chatId
            return chatId == null || onScreen == null || onScreen == chatId
        }

        private const val TAG = "NiioChat"
        private const val REQ_MIC = 0x4e01
        private const val REQ_FILE = 0x4e02
        private const val DARK_BACKGROUND = 0xFF09090B.toInt()

        private val LISTENER_JS = """
            (function () {
              if (window.__niioAndroid) return;
              window.__niioAndroid = true;
              function started(m) {
                NiioAndroid.chatStarted(String(m.chatId || ''), String(m.source || ''), JSON.stringify(m.context || {}));
              }
              // Started before this listener was added: the page keeps the last one.
              if (window.__niioChatStarted) started(window.__niioChatStarted);
              window.addEventListener('message', function (e) {
                var type = e.data && e.data.type;
                if (type === 'niio-widget-token-request') NiioAndroid.requestToken();
                else if (type === 'niio-widget-close') NiioAndroid.close();
                else if (type === 'niio-widget-chat') NiioAndroid.chatChanged(String(e.data.chatId || ''));
                else if (type === 'niio-widget-chat-started') started(e.data);
                else if (type === 'niio-widget-action') {
                  NiioAndroid.action(String(e.data.name || ''), JSON.stringify(e.data.data || {}), e.data.closeChat !== false);
                }
              });
            })();
        """.trimIndent()
    }
}
