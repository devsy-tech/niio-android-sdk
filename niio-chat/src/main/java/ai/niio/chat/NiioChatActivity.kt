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
import android.widget.Toast

/**
 * The Niio chat over your app: the widget page ([ChatPage]) on a panel the
 * customer can drag ([ChatSheet]), and what the page needs of an activity.
 */
class NiioChatActivity : Activity() {
    private lateinit var config: NiioChatConfig
    private lateinit var tokenProvider: NiioTokenProvider
    private lateinit var sheet: ChatSheet
    private var page: ChatPage? = null
    /** What the customer tapped, told to the app once this screen is out of its way. */
    private var afterClosing: NiioChatEvent.Action? = null
    private var pendingMic: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** The panel is on its way out; this screen finishes once it is gone. */
    private var closing = false
    private var started = false

    /** Nothing more to show here. */
    internal val isLeaving: Boolean get() = closing || isFinishing || isDestroyed

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        noTransition() // The panel moves, not the screen.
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
        sheet = ChatSheet(
            this, ChatWindow.load(this, config.deploymentId, dark), if (dark) DARK_BACKGROUND else Color.WHITE,
        )
        sheet.onDismiss = { finish() }
        sheet.onCoversTop = { colorBars(it) }
        setContentView(sheet)
        drawBehindSystemBars()
        sheet.open(animate = savedInstanceState == null)

        NiioChat.emit(NiioChatEvent.Opened)
        // Android restored the screen: back to the chat it showed, without
        // starting another or sending the first message again.
        val restored = savedInstanceState?.getString(STATE_CHAT_ID)
        show(
            restored ?: intent.getStringExtra(EXTRA_CHAT_ID),
            intent.getStringExtra(EXTRA_OPTIONS),
            restored = restored != null,
        )
        // One of a screen Android restores on its chat was said already.
        val message = takeMessage(intent)
        if (restored == null) say(message)
    }

    /** Puts a chat on the screen: as the customer left it if its page was kept, else loaded. */
    private fun show(chatId: String?, options: String?, restored: Boolean) {
        val page = ChatPage.forScreen(this, config, tokenProvider, chatId, options, restored)
        this.page = page
        page.web.setBackgroundColor(sheet.paint)
        page.web.webChromeClient = ChromeClient()
        page.showIn(this, sheet.content)
        sheet.waiting(!page.painted)
    }

    /** The page has something to show. */
    internal fun pageShown() = sheet.waiting(false)

    /** How the portal says the panel looks and opens. */
    internal fun look(look: ChatWindow) {
        if (isLeaving) return // Kept for the next time.
        sheet.update(look)
        page?.web?.setBackgroundColor(sheet.paint)
        colorBars(coversTop)
    }

    /** The page's process is gone: load the chat again, unless loading it is what broke it. */
    internal fun pageGone(crashed: Boolean) {
        val chatId = page?.chatId
        val options = page?.options
        page = null
        if (isLeaving) return
        if (crashed) finish() else show(chatId, options, restored = chatId != null)
    }

    /** No token, so no chat. */
    internal fun unavailable() {
        if (isLeaving) return
        Toast.makeText(this, R.string.niio_chat_unavailable, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        page?.chatId?.let { outState.putString(STATE_CHAT_ID, it) }
    }

    /**
     * Opened again while this screen is open, for another chat (a notification)
     * or from another place in the app: show that one. Opened as it was
     * closing, it stays.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!::config.isInitialized || isFinishing) return
        if (closing) {
            closing = false
            tellAfterClosing()
            NiioChat.emit(NiioChatEvent.Opened)
            sheet.stay()
        }
        val requested = intent.getStringExtra(EXTRA_CHAT_ID)
        val asked = intent.getStringExtra(EXTRA_OPTIONS)
        val message = takeMessage(intent)
        val page = page
        if (page == null) {
            show(requested, asked, restored = false)
            return say(message)
        }
        // The chat as it is, or the one it shows already.
        val stays = NiioChatOptions.withoutTitle(asked) == null && (requested == null || requested == page.chatId)
        if (stays) page.retitle(requested, asked) else page.open(requested, asked)
        say(message)
        requested?.let { NiioPush.cancel(this, it) }
    }

    /** What the app says for the customer: once, so not again when this screen is turned. */
    private fun takeMessage(intent: Intent): String? =
        intent.getStringExtra(EXTRA_MESSAGE).also { intent.removeExtra(EXTRA_MESSAGE) }

    private fun say(message: String?) {
        if (message != null) page?.say(message)
    }

    override fun onStart() {
        super.onStart()
        started = true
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

    internal fun isDark(): Boolean = when (config.theme) {
        NiioChatTheme.DARK -> true
        NiioChatTheme.LIGHT -> false
        NiioChatTheme.SYSTEM ->
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * The panel may cover the whole screen, and keeps the page clear of the
     * status bar, navigation bar and keyboard. Done the same way on every
     * Android version (15 draws apps edge to edge whatever they ask).
     */
    @Suppress("DEPRECATION")
    private fun drawBehindSystemBars() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        colorBars(coversTop = false)
        sheet.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                val keyboard = insets.isVisible(WindowInsets.Type.ime())
                sheet.setInsets(bars.left, bars.top, bars.right, bars.bottom, keyboard)
            } else {
                val bottom = insets.systemWindowInsetBottom
                val keyboard = bottom - insets.stableInsetBottom > KEYBOARD_DP * resources.displayMetrics.density
                sheet.setInsets(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, bottom, keyboard,
                )
            }
            insets
        }
        sheet.requestApplyInsets()
    }

    private var coversTop = false

    /**
     * Dark icons on a light panel, light ones on a dark panel. While the panel
     * leaves the top of the screen free the status bar is on your app, dimmed:
     * light ones.
     */
    @Suppress("DEPRECATION")
    private fun colorBars(coversTop: Boolean) {
        this.coversTop = coversTop
        val status = sheet.isLight && coversTop
        val navigation = sheet.isLight
        if (Build.VERSION.SDK_INT >= 30) {
            val forStatus = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            val forNavigation = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(
                (if (status) forStatus else 0) or (if (navigation) forNavigation else 0),
                forStatus or forNavigation,
            )
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (status) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (navigation) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = flags
        }
    }

    /** Android 8.0 stops an app that turns a see-through screen. */
    override fun setRequestedOrientation(requestedOrientation: Int) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.O) super.setRequestedOrientation(requestedOrientation)
    }

    /** The customer tapped something the app handles. */
    internal fun tapped(event: NiioChatEvent.Action, closeChat: Boolean) {
        if (isLeaving) return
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
        started = false
        if (closing && !isFinishing) super.finish() // Nobody watches it leave.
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

    /** Closes the chat: the panel slides away, then the screen is gone. */
    override fun finish() {
        if (!::sheet.isInitialized) return super.finish()
        if (isLeaving) return
        closing = true
        ChatPage.forgetUnsaid()
        NiioChat.emit(NiioChatEvent.Closed)
        if (started) sheet.close { leave() } else leave()
    }

    private fun leave() {
        if (!closing || isFinishing) return // Opened again meanwhile.
        super.finish()
        noTransition()
    }

    @Suppress("DEPRECATION")
    private fun noTransition() = overridePendingTransition(0, 0)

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
        internal const val EXTRA_MESSAGE = "ai.niio.chat.MESSAGE"
        private const val STATE_CHAT_ID = "ai.niio.chat.SHOWN_CHAT_ID"

        /** The chat screen, in front or under another. */
        private var current: NiioChatActivity? = null

        internal fun closeOpen() {
            current?.finish()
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

        /** The widget page's own dark background (niio-frontend, src/lib/web-widget-theme.js). */
        private const val DARK_BACKGROUND = 0xFF202123.toInt()
        private const val KEYBOARD_DP = 120
    }
}
