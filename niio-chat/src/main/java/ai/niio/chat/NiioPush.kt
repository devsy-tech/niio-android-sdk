package ai.niio.chat

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Push notifications: registering the phone's Firebase token with Niio,
 * showing a reply while the app is open, and opening the chat from a tap.
 *
 * Niio sends with the app's own Firebase project (its key is uploaded in the
 * portal). While the app is in the background Android shows the notification
 * itself; tapping it opens the app's launcher activity with the message's data
 * as extras, which [NiioChat.handleIntent] turns into the chat.
 */
internal object NiioPush {
    private const val TAG = "NiioChat"
    private const val PREFS = "ai.niio.chat"
    private const val KEY_TOKEN = "push_token"

    const val CHANNEL_ID = "niio_chat"
    private const val NOTIFICATION_ID = 0 // what Firebase uses, so the two replace each other
    const val EXTRA_FLAG = "niio"
    const val EXTRA_CHAT = "niioChatId"
    private const val DATA_TITLE = "niioTitle"
    private const val DATA_BODY = "niioBody"

    const val DEFAULT_API_URL = "https://api.niio.ai"

    /** What was last registered this process: token|widget|customer. */
    @Volatile private var registered: String? = null

    /**
     * The session token last used to register. Signing out unregisters with a
     * fresh token from the app, or with this one if the app has already
     * forgotten the customer and can't give one.
     */
    @Volatile private var lastSession: String? = null

    /** A chat a tap asked for before the app had configured the SDK. */
    @Volatile var pendingChatId: String? = null

    fun tag(chatId: String?) = "niio-${chatId.orEmpty()}"

    fun isNiio(data: Map<String, String?>?): Boolean = data?.get(EXTRA_FLAG) == "1"

    fun storedToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TOKEN, null)

    fun storeToken(context: Context, token: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (token.isNullOrBlank()) remove(KEY_TOKEN) else putString(KEY_TOKEN, token.trim())
        }.apply()
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.niio_notification_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.niio_notification_channel_description) },
        )
    }

    // -- registering with Niio ---------------------------------------------

    /** Registers the stored Firebase token for the configured widget and customer, once per process. */
    fun registerAsync(context: Context) {
        val config = NiioChat.config ?: return
        val provider = NiioChat.tokenProvider ?: return
        val fcmToken = storedToken(context) ?: return
        thread(name = "niio-push") {
            try {
                val session = provider.fetchToken().trim()
                lastSession = session
                val key = "$fcmToken|${config.deploymentId}|${customerOf(session)}"
                if (key == registered) return@thread
                post(config, session, "/v1/web-deployments/push-devices/", JSONObject()
                    .put("token", fcmToken).put("platform", "android"))
                registered = key
                NiioChat.emit(NiioChatEvent.PushRegistered)
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't register for push notifications", e)
                NiioChat.emit(NiioChatEvent.PushRegistrationFailed(e))
            }
        }
    }

    /** The customer signed out: stop notifying this phone for them. Best effort. */
    fun unregisterAsync(context: Context, config: NiioChatConfig, provider: NiioTokenProvider) {
        val fcmToken = storedToken(context) ?: return
        registered = null
        val cached = lastSession
        lastSession = null
        thread(name = "niio-push") {
            val fresh = try {
                provider.fetchToken().trim()
            } catch (e: Exception) {
                null
            }
            var failure: Exception? = null
            for (session in listOfNotNull(fresh, cached).filter { it.isNotEmpty() }.distinct()) {
                try {
                    post(config, session, "/v1/web-deployments/push-devices/remove/", JSONObject().put("token", fcmToken))
                    return@thread
                } catch (e: Exception) {
                    failure = e
                }
            }
            Log.w(TAG, "Couldn't unregister from push notifications", failure)
        }
    }

    private fun post(config: NiioChatConfig, session: String, path: String, body: JSONObject) {
        val url = URL((config.apiUrl ?: DEFAULT_API_URL).trimEnd('/') + path)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $session")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }?.take(300)
                throw IllegalStateException("Niio answered $code: $detail")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** The session token's customer (from its claims), to notice a sign-in as someone else. */
    private fun customerOf(session: String): String = try {
        val payload = session.split('.')[1]
        val json = String(Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
        JSONObject(json).optString("client_user_id")
    } catch (e: Exception) {
        ""
    }

    // -- showing -------------------------------------------------------------

    /** A Niio message while the app is open: show it unless its chat is on screen. */
    fun show(context: Context, data: Map<String, String?>) {
        val chatId = data[EXTRA_CHAT]?.takeIf { it.isNotBlank() }
        if (NiioChatActivity.isShowing(chatId)) return
        ensureChannel(context)
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply {
                // As Firebase does for its own notifications: without CLEAR_TOP,
                // a running app (say, on the chat screen) is only brought to the
                // front and its launcher activity never sees the tap.
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                putExtra(EXTRA_FLAG, "1")
                chatId?.let { putExtra(EXTRA_CHAT, it) }
            }
        val tap = launch?.let {
            PendingIntent.getActivity(
                context, (chatId ?: "").hashCode(), it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val icon = NiioChat.notificationIcon.takeIf { it != 0 } ?: context.applicationInfo.icon
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(data[DATA_TITLE] ?: "")
            .setContentText(data[DATA_BODY] ?: "")
            .setStyle(Notification.BigTextStyle().bigText(data[DATA_BODY] ?: ""))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .apply { tap?.let { setContentIntent(it) } }
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)
                ?.notify(tag(chatId), NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // Android 13+: the app hasn't been allowed to post notifications.
            Log.w(TAG, "Notifications aren't allowed for this app", e)
        }
    }

    fun cancel(context: Context, chatId: String?) {
        if (chatId.isNullOrBlank()) return
        context.getSystemService(NotificationManager::class.java)?.cancel(tag(chatId), NOTIFICATION_ID)
    }

    // -- opening from a tap --------------------------------------------------

    /** The chat a launch intent asks for ("" for the latest), or null if it isn't a Niio tap. */
    fun chatFromIntent(intent: Intent?): String? {
        val extras: Bundle = intent?.extras ?: return null
        if (extras.getString(EXTRA_FLAG) != "1") return null
        val chatId = extras.getString(EXTRA_CHAT).orEmpty()
        // Once: not again on rotation or when the activity comes back.
        intent.removeExtra(EXTRA_FLAG)
        intent.removeExtra(EXTRA_CHAT)
        return chatId
    }

    fun openChat(context: Context, chatId: String) {
        if (NiioChat.isConfigured) {
            pendingChatId = null
            NiioChat.open(context, chatId.ifBlank { null })
        } else {
            // Before sign-in / configure: open once the app configures.
            pendingChatId = chatId
        }
    }

    fun openPending(context: Context) {
        val chatId = pendingChatId ?: return
        pendingChatId = null
        val starter = (context as? Activity) ?: context.applicationContext
        try {
            NiioChat.open(starter, chatId.ifBlank { null })
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open the chat from a notification", e)
        }
    }
}
