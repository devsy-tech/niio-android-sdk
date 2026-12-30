package ai.niio.chat.flutter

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
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.PluginRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Android side of the `niio_chat` Flutter plugin: forwards calls from Dart
 * to the Niio Android SDK, asks Dart for session tokens, and sends the chat's
 * events back to Dart.
 */
class NiioChatPlugin :
    FlutterPlugin,
    MethodChannel.MethodCallHandler,
    ActivityAware,
    PluginRegistry.NewIntentListener {
    private var channel: MethodChannel? = null
    private var context: Context? = null
    private var activity: Activity? = null
    private var activityBinding: ActivityPluginBinding? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        context = binding.applicationContext
        channel = MethodChannel(binding.binaryMessenger, CHANNEL).also { it.setMethodCallHandler(this) }
        current = this
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
        context = null
        if (current === this) current = null
    }

    // A tapped reply notification opens the app's activity: open its chat
    // (once the app has configured, if it hasn't yet). No Dart code needed.
    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        attach(binding)
        NiioChat.handleIntent(binding.activity, binding.activity.intent)
    }

    override fun onNewIntent(intent: Intent): Boolean {
        val activity = activity ?: return false
        return NiioChat.handleIntent(activity, intent)
    }

    override fun onDetachedFromActivityForConfigChanges() = detach()

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) = attach(binding)

    override fun onDetachedFromActivity() = detach()

    private fun attach(binding: ActivityPluginBinding) {
        activity = binding.activity
        activityBinding = binding
        binding.addOnNewIntentListener(this)
    }

    private fun detach() {
        activityBinding?.removeOnNewIntentListener(this)
        activityBinding = null
        activity = null
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "configure" -> {
                    val config = NiioChatConfig(
                        deploymentId = call.argument<String>("deploymentId") ?: "",
                        widgetUrl = call.argument<String>("widgetUrl") ?: NiioChatConfig.DEFAULT_WIDGET_URL,
                        apiUrl = call.argument<String>("apiUrl"),
                        theme = when (call.argument<String>("theme")) {
                            "light" -> NiioChatTheme.LIGHT
                            "dark" -> NiioChatTheme.DARK
                            else -> NiioChatTheme.SYSTEM
                        },
                    )
                    NiioChat.configure(activity ?: requireNotNull(context), config, DartTokenProvider)
                    NiioChat.listener = NiioChatListener { event -> current?.sendEvent(event) }
                    result.success(null)
                }
                "open", "sendMessage" -> {
                    val options = try {
                        NiioChatOptions(
                            source = call.argument<String>("source"),
                            context = call.argument<Map<String, String>>("context") ?: emptyMap(),
                            newChat = call.argument<Boolean>("newChat") ?: false,
                            initialMessage = call.argument<String>("initialMessage"),
                            chatId = call.argument<String>("chatId"),
                            title = call.argument<String>("title"),
                        )
                    } catch (e: IllegalArgumentException) {
                        return result.error("invalid_options", e.message, null)
                    }
                    val from = activity ?: requireNotNull(context)
                    if (call.method == "open") {
                        NiioChat.open(from, options)
                    } else {
                        NiioChat.sendMessage(from, call.argument<String>("text").orEmpty(), options)
                    }
                    result.success(null)
                }
                "close" -> {
                    NiioChat.close()
                    result.success(null)
                }
                "setPushToken" -> {
                    NiioChat.setPushToken(requireNotNull(context), call.argument<String>("token"))
                    result.success(null)
                }
                "handlePush" -> {
                    val data = (call.argument<Map<String, Any?>>("data") ?: emptyMap())
                        .mapValues { it.value?.toString() }
                    result.success(NiioChat.handlePush(requireNotNull(context), data))
                }
                "reset" -> {
                    NiioChat.reset()
                    result.success(null)
                }
                "isConfigured" -> result.success(NiioChat.isConfigured)
                "version" -> result.success(NiioChat.VERSION)
                else -> result.notImplemented()
            }
        } catch (e: IllegalArgumentException) {
            result.error("invalid_config", e.message, null)
        } catch (e: IllegalStateException) {
            result.error("not_configured", e.message, null)
        } catch (e: Exception) {
            result.error("niio_error", e.message ?: e.toString(), null)
        }
    }

    private fun sendEvent(event: NiioChatEvent) {
        val data: Map<String, Any?> = when (event) {
            NiioChatEvent.Opened -> mapOf("type" to "opened")
            NiioChatEvent.Closed -> mapOf("type" to "closed")
            is NiioChatEvent.TokenReceived -> mapOf("type" to "tokenReceived", "refresh" to event.refresh)
            is NiioChatEvent.TokenFailed -> mapOf(
                "type" to "tokenFailed",
                "refresh" to event.refresh,
                "message" to (event.error.message ?: event.error.toString()),
            )
            is NiioChatEvent.ChatStarted -> mapOf(
                "type" to "chatStarted",
                "chatId" to event.chatId,
                "source" to event.source,
                "context" to event.context,
            )
            is NiioChatEvent.Action -> mapOf(
                "type" to "action",
                "name" to event.name,
                "data" to event.data,
                "chatId" to event.chatId,
            )
            is NiioChatEvent.PageFailed -> mapOf("type" to "pageFailed", "message" to event.description)
            NiioChatEvent.PushRegistered -> mapOf("type" to "pushRegistered")
            is NiioChatEvent.PushRegistrationFailed -> mapOf(
                "type" to "pushRegistrationFailed",
                "message" to (event.error.message ?: event.error.toString()),
            )
        }
        channel?.invokeMethod("onEvent", data)
    }

    /**
     * The SDK asks for a token on a background thread and waits. Ask Dart on
     * the main thread (platform channels live there) and wait for its answer.
     */
    private object DartTokenProvider : NiioTokenProvider {
        private val main = Handler(Looper.getMainLooper())

        override fun fetchToken(): String {
            val done = CountDownLatch(1)
            var token: String? = null
            var failure: String? = null
            main.post {
                val channel = current?.channel
                if (channel == null) {
                    failure = "The Flutter app isn't running"
                    done.countDown()
                    return@post
                }
                channel.invokeMethod("fetchToken", null, object : MethodChannel.Result {
                    override fun success(result: Any?) {
                        token = (result as? String)?.trim()?.takeIf { it.isNotEmpty() }
                        if (token == null) failure = "The token provider returned no token"
                        done.countDown()
                    }

                    override fun error(code: String, message: String?, details: Any?) {
                        failure = message ?: code
                        done.countDown()
                    }

                    override fun notImplemented() {
                        failure = "No token provider in Dart (call NiioChat.configure)"
                        done.countDown()
                    }
                })
            }
            if (!done.await(TOKEN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw IllegalStateException("The token provider took longer than $TOKEN_TIMEOUT_SECONDS seconds")
            }
            return token ?: throw IllegalStateException(failure ?: "No token")
        }
    }

    companion object {
        private const val CHANNEL = "ai.niio.chat"
        private const val TOKEN_TIMEOUT_SECONDS = 60L

        @Volatile
        private var current: NiioChatPlugin? = null
    }
}
