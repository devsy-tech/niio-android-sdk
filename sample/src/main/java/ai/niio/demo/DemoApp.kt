package ai.niio.demo

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatEvent
import ai.niio.chat.NiioChatListener
import android.app.Application

/**
 * Configures the Niio SDK at start-up when the demo is connected, the way an
 * app does for a signed-in customer: so the chat button, the home-screen
 * widget and a chat Android restores all work straight away.
 */
class DemoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NiioChat.listener = NiioChatListener(::onChatEvent)
        NiioChat.notificationIcon = R.drawable.ic_chat
        Settings(this).configureNiio(this)
        DemoPush.start(this)
    }

    private fun onChatEvent(event: NiioChatEvent) {
        EventLog.add(describe(event))
        when (event) {
            // An app keeps this with its order or ticket, to open that chat again.
            is NiioChatEvent.ChatStarted -> Settings(this).lastChatId = event.chatId
            // A tapped card: open the screen its name stands for.
            is NiioChatEvent.Action -> startActivity(TappedActivity.intent(this, event))
            else -> Unit
        }
    }
}
