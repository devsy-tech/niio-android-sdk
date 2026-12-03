package ai.niio.chat.flutter

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatConfig
import ai.niio.chat.NiioChatEvent
import ai.niio.chat.NiioChatListener
import ai.niio.chat.NiioChatTheme
import ai.niio.chat.NiioTokenProvider
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Android side of the `niio_chat` Flutter plugin: forwards calls from Dart
 * to the Niio Android SDK, asks Dart for session tokens, and sends the chat's
 * events back to Dart.
 */
class NiioChatPlugin : FlutterPlugin, MethodChannel.MethodCallHandler, ActivityAware {
    private var channel: MethodChannel? = null
    private var context: Context? = null
    private var activity: Activity? = null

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

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activity = binding.activity
    }

    override fun onDetachedFromActivityForConfigChanges() {
        activity = null
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        activity = binding.activity
    }

    override fun onDetachedFromActivity() {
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
                    NiioChat.configure(requireNotNull(context), config, DartTokenProvider)
                    NiioChat.listener = NiioChatListener { event -> current?.sendEvent(event) }
                    result.success(null)
                }
                "open" -> {
                    NiioChat.open(activity ?: requireNotNull(context))
                    result.success(null)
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
            is NiioChatEvent.PageFailed -> mapOf("type" to "pageFailed", "message" to event.description)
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
