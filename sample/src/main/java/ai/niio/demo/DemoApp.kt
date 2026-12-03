package ai.niio.demo

import ai.niio.chat.NiioChat
import android.app.Application

/**
 * Configures the Niio SDK at start-up when the demo is connected, the way an
 * app does for a signed-in customer: so the chat button, the home-screen
 * widget and a chat Android restores all work straight away.
 */
class DemoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NiioChat.listener = ai.niio.chat.NiioChatListener { EventLog.add(describe(it)) }
        NiioChat.notificationIcon = R.drawable.ic_chat
        Settings(this).configureNiio(this)
        DemoPush.start(this)
    }
}
