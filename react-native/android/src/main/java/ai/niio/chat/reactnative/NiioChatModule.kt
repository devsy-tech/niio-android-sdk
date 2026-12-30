package ai.niio.chat.reactnative

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatConfig
import ai.niio.chat.NiioChatEvent
import ai.niio.chat.NiioChatListener
import ai.niio.chat.NiioChatOptions
import ai.niio.chat.NiioChatTheme
import ai.niio.chat.NiioTokenProvider
import android.app.Activity
import android.content.Context
import android.content.Intent
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Android side of `react-native-niio-chat`: forwards calls from JavaScript
 * to the Niio Android SDK, asks JavaScript for session tokens, and sends the
 * chat's events to JavaScript.
 */
class NiioChatModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext),
    ActivityEventListener,
    LifecycleEventListener {

    init {
        current = this
        reactContext.addActivityEventListener(this)
        reactContext.addLifecycleEventListener(this)
    }

    // A tapped reply notification opens the app's activity: open its chat
    // (once the app has configured, if it hasn't yet). No JavaScript needed.
    override fun onNewIntent(intent: Intent) {
        val activity = reactContext.currentActivity ?: return
        NiioChat.handleIntent(activity, intent)
    }

    override fun onHostResume() {
        val activity = reactContext.currentActivity ?: return
        NiioChat.handleIntent(activity, activity.intent)
    }

    override fun onHostPause() = Unit

    override fun onHostDestroy() = Unit

    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) = Unit

    override fun getName() = NAME

    override fun getConstants(): Map<String, Any> = mapOf("nativeVersion" to NiioChat.VERSION)

    override fun invalidate() {
        reactContext.removeActivityEventListener(this)
        reactContext.removeLifecycleEventListener(this)
        if (current === this) current = null
        super.invalidate()
    }

    @ReactMethod
    fun configure(options: ReadableMap, promise: Promise) {
        try {
            val config = NiioChatConfig(
                deploymentId = options.stringOrNull("deploymentId") ?: "",
                widgetUrl = options.stringOrNull("widgetUrl") ?: NiioChatConfig.DEFAULT_WIDGET_URL,
                apiUrl = options.stringOrNull("apiUrl"),
                theme = when (options.stringOrNull("theme")) {
                    "light" -> NiioChatTheme.LIGHT
                    "dark" -> NiioChatTheme.DARK
                    else -> NiioChatTheme.SYSTEM
                },
            )
            NiioChat.configure(
                reactContext.currentActivity ?: reactContext.applicationContext,
                config,
                JsTokenProvider,
            )
            NiioChat.listener = NiioChatListener { event -> current?.sendEvent(event) }
            promise.resolve(null)
        } catch (e: IllegalArgumentException) {
            promise.reject("invalid_config", e.message, e)
        }
    }

    @ReactMethod
    fun open(target: ReadableMap, promise: Promise) = show(target, promise) { from, options ->
        NiioChat.open(from, options)
    }

    @ReactMethod
    fun sendMessage(text: String, target: ReadableMap, promise: Promise) = show(target, promise) { from, options ->
        NiioChat.sendMessage(from, text, options)
    }

    private fun show(target: ReadableMap, promise: Promise, on: (Context, NiioChatOptions) -> Unit) {
        val options = try {
            NiioChatOptions(
                source = target.stringOrNull("source"),
                context = target.getMap("context")?.toHashMap().orEmpty().mapValues { it.value?.toString() },
                newChat = target.hasKey("newChat") && target.getBoolean("newChat"),
                initialMessage = target.stringOrNull("initialMessage"),
                chatId = target.stringOrNull("chatId"),
                title = target.stringOrNull("title"),
            )
        } catch (e: IllegalArgumentException) {
            return promise.reject("invalid_options", e.message, e)
        }
        try {
            on(reactContext.currentActivity ?: reactContext.applicationContext, options)
            promise.resolve(null)
        } catch (e: IllegalStateException) {
            promise.reject("not_configured", e.message, e)
        } catch (e: Exception) {
            promise.reject("niio_error", e.message ?: e.toString(), e)
        }
    }

    @ReactMethod
    fun close(promise: Promise) {
        NiioChat.close()
        promise.resolve(null)
    }

    @ReactMethod
    fun reset(promise: Promise) {
        NiioChat.reset()
        promise.resolve(null)
    }

    @ReactMethod
    fun setPushToken(token: String?, promise: Promise) {
        NiioChat.setPushToken(reactContext.applicationContext, token)
        promise.resolve(null)
    }

    @ReactMethod
    fun handlePush(data: ReadableMap, promise: Promise) {
        val map = data.toHashMap().mapValues { it.value?.toString() }
        promise.resolve(NiioChat.handlePush(reactContext.applicationContext, map))
    }

    @ReactMethod
    fun isConfigured(promise: Promise) {
        promise.resolve(NiioChat.isConfigured)
    }

    /** JavaScript's answer to a token request. */
    @ReactMethod
    fun provideToken(requestId: String, token: String?, error: String?) {
        pending[requestId]?.complete(token, error)
    }

    // NativeEventEmitter needs these two.
    @ReactMethod
    fun addListener(eventName: String) = Unit

    @ReactMethod
    fun removeListeners(count: Double) = Unit

    private fun emit(name: String, data: WritableMap) {
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(name, data)
    }

    private fun sendEvent(event: NiioChatEvent) {
        val data = Arguments.createMap()
        when (event) {
            NiioChatEvent.Opened -> data.putString("type", "opened")
            NiioChatEvent.Closed -> data.putString("type", "closed")
            is NiioChatEvent.TokenReceived -> {
                data.putString("type", "tokenReceived")
                data.putBoolean("refresh", event.refresh)
            }
            is NiioChatEvent.TokenFailed -> {
                data.putString("type", "tokenFailed")
                data.putBoolean("refresh", event.refresh)
                data.putString("message", event.error.message ?: event.error.toString())
            }
            is NiioChatEvent.ChatStarted -> {
                data.putString("type", "chatStarted")
                data.putString("chatId", event.chatId)
                data.putString("source", event.source)
                data.putMap("context", Arguments.createMap().apply { event.context.forEach { (k, v) -> putString(k, v) } })
            }
            is NiioChatEvent.Action -> {
                data.putString("type", "action")
                data.putString("name", event.name)
                data.putMap("data", Arguments.createMap().apply { event.data.forEach { (k, v) -> putString(k, v) } })
                data.putString("chatId", event.chatId)
            }
            is NiioChatEvent.PageFailed -> {
                data.putString("type", "pageFailed")
                data.putString("message", event.description)
            }
            NiioChatEvent.PushRegistered -> data.putString("type", "pushRegistered")
            is NiioChatEvent.PushRegistrationFailed -> {
                data.putString("type", "pushRegistrationFailed")
                data.putString("message", event.error.message ?: event.error.toString())
            }
        }
        if (reactContext.hasActiveReactInstance()) emit(EVENT, data)
    }

    private class Request {
        val done = CountDownLatch(1)

        @Volatile var token: String? = null

        @Volatile var error: String? = null

        fun complete(token: String?, error: String?) {
            this.token = token?.trim()?.takeIf { it.isNotEmpty() }
            this.error = error ?: if (this.token == null) "The token provider returned no token" else null
            done.countDown()
        }
    }

    /**
     * The SDK asks for a token on a background thread and waits. Send
     * JavaScript a request event and wait for [provideToken].
     */
    private object JsTokenProvider : NiioTokenProvider {
        override fun fetchToken(): String {
            val module = current
            if (module == null || !module.reactContext.hasActiveReactInstance()) {
                throw IllegalStateException("The React Native app isn't running")
            }
            val id = UUID.randomUUID().toString()
            val request = Request()
            pending[id] = request
            try {
                module.emit(TOKEN_REQUEST, Arguments.createMap().apply { putString("requestId", id) })
                if (!request.done.await(TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw IllegalStateException(
                        "The token provider took longer than $TOKEN_TIMEOUT_SECONDS seconds",
                    )
                }
            } finally {
                pending.remove(id)
            }
            return request.token ?: throw IllegalStateException(request.error ?: "No token")
        }
    }

    companion object {
        const val NAME = "NiioChat"
        private const val EVENT = "NiioChatEvent"
        private const val TOKEN_REQUEST = "NiioChatTokenRequest"
        private const val TOKEN_TIMEOUT_SECONDS = 60L

        @Volatile
        private var current: NiioChatModule? = null

        private val pending = ConcurrentHashMap<String, Request>()

        private fun ReadableMap.stringOrNull(key: String): String? =
            if (hasKey(key) && !isNull(key)) getString(key) else null
    }
}
