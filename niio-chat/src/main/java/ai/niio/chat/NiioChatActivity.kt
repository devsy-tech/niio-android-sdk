package ai.niio.chat

import android.Manifest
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
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast

/** The Niio chat, full screen: the widget page ([ChatPage]) and what it needs of an activity. */
class NiioChatActivity : Activity() {
    private lateinit var config: NiioChatConfig
    private lateinit var tokenProvider: NiioTokenProvider
    private lateinit var root: FrameLayout
    private var page: ChatPage? = null
    /** What the customer tapped, told to the app once this screen is out of its way. */
    private var afterClosing: NiioChatEvent.Action? = null
    private var pendingMic: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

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
        root = FrameLayout(this).apply { setBackgroundColor(background(dark)) }
        setContentView(root)
        drawBehindSystemBars(root, dark)

        NiioChat.emit(NiioChatEvent.Opened)
        // Android restored the screen: back to the chat it showed, without
        // starting another or sending the first message again.
        val restored = savedInstanceState?.getString(STATE_CHAT_ID)
        show(
            restored ?: intent.getStringExtra(EXTRA_CHAT_ID),
            intent.getStringExtra(EXTRA_OPTIONS),
            restored = restored != null,
        )
    }

    /** Puts a chat on the screen: as the customer left it if its page was kept, else loaded. */
    private fun show(chatId: String?, options: String?, restored: Boolean) {
        val page = ChatPage.forScreen(this, config, tokenProvider, chatId, options, restored)
        this.page = page
        page.web.setBackgroundColor(background(isDark()))
        page.web.webChromeClient = ChromeClient()
        page.showIn(this, root)
    }

    /** The page's process is gone: load the chat again, unless loading it is what broke it. */
    internal fun pageGone(crashed: Boolean) {
        val chatId = page?.chatId
        val options = page?.options
        page = null
        if (isFinishing || isDestroyed) return
        if (crashed) finish() else show(chatId, options, restored = chatId != null)
    }

    /** No token, so no chat. */
    internal fun unavailable() {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, R.string.niio_chat_unavailable, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        page?.chatId?.let { outState.putString(STATE_CHAT_ID, it) }
    }

    /**
     * Opened again while this screen is open, for another chat (a notification)
     * or from another place in the app: show that one.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val page = page ?: return
        val requested = intent.getStringExtra(EXTRA_CHAT_ID)
        val asked = intent.getStringExtra(EXTRA_OPTIONS)
        if (asked == null && (requested == null || requested == page.chatId)) return
        page.open(requested, asked)
        requested?.let { NiioPush.cancel(this, it) }
    }

    override fun onResume() {
        super.onResume()
        val page = page ?: return
        showing = this
        NiioPush.cancel(this, page.chatId)
    }

    override fun onPause() {
        if (showing === this) showing = null
        super.onPause()
    }

    private fun background(dark: Boolean): Int = if (dark) DARK_BACKGROUND else Color.WHITE

    internal fun isDark(): Boolean = when (config.theme) {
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

    /** The customer tapped something the app handles. */
    internal fun tapped(event: NiioChatEvent.Action, closeChat: Boolean) {
        if (isFinishing || isDestroyed) return
        if (closeChat) closeThen(event) else NiioChat.emit(event)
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
        val web = page?.web
        if (web != null && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun finish() {
        if (::config.isInitialized) NiioChat.emit(NiioChatEvent.Closed)
        super.finish()
    }

    override fun onDestroy() {
        if (current === this) current = null
        // Unanswered, these would block the page from asking again.
        pendingMic?.deny()
        pendingMic = null
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        page?.leave(this)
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
            val onScreen = screen.page?.chatId
            return chatId == null || onScreen == null || onScreen == chatId
        }

        private const val TAG = "NiioChat"
        private const val REQ_MIC = 0x4e01
        private const val REQ_FILE = 0x4e02
        private const val DARK_BACKGROUND = 0xFF09090B.toInt()
    }
}
