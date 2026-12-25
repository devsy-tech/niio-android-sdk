package ai.niio.demo

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatEvent
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView

/**
 * What the demo opens when a customer taps a card in the chat. A real app opens
 * its product, restaurant or order screen here, by the event's name; this one
 * shows the name and the data that arrived.
 */
class TappedActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tapped)

        val data = intent.getBundleExtra(DATA) ?: Bundle.EMPTY
        findViewById<TextView>(R.id.tapped_name).text = intent.getStringExtra(NAME)
        findViewById<TextView>(R.id.tapped_data).text =
            data.keySet().sorted().joinToString("\n") { "$it: ${data.getString(it)}" }.ifEmpty { "None" }
        findViewById<View>(R.id.back_to_chat).setOnClickListener {
            if (NiioChat.isConfigured) NiioChat.open(this, intent.getStringExtra(CHAT_ID))
            finish()
        }
    }

    companion object {
        private const val NAME = "name"
        private const val DATA = "data"
        private const val CHAT_ID = "chatId"

        fun intent(context: Context, event: NiioChatEvent.Action): Intent {
            val data = Bundle()
            event.data.forEach { (key, value) -> data.putString(key, value) }
            return Intent(context, TappedActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(NAME, event.name)
                .putExtra(DATA, data)
                .putExtra(CHAT_ID, event.chatId)
        }
    }
}
