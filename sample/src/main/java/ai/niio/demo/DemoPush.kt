package ai.niio.demo

import ai.niio.chat.NiioChat
import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Push notifications, wired the way the SDK's README says. A build without
 * sample/google-services.json has no Firebase app, and push is simply off.
 */
object DemoPush {
    fun start(context: Context) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            EventLog.add("Push notifications off: this build has no Firebase project")
            return
        }
        // 1. The phone's Firebase token, at start-up (and in onNewToken below).
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { NiioChat.setPushToken(context, it) }
            .addOnFailureListener { EventLog.add("Couldn't get a Firebase token: ${it.message}") }
    }
}

class DemoMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = NiioChat.setPushToken(this, token)

    // 2. While the app is open, Firebase hands messages to the app.
    override fun onMessageReceived(message: RemoteMessage) {
        NiioChat.handlePush(this, message.data)
    }
}
