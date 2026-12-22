package ai.niio.demo

import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatButton
import ai.niio.chat.NiioChatOptions
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast

/**
 * The demo store's home screen. Its "Chat with us" button opens the setup
 * screen until the chat is connected, and the chat itself after that.
 */
class HomeActivity : Activity() {
    private lateinit var settings: Settings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        window.statusBarColor = 0xFF0F766E.toInt()
        settings = Settings(this)

        // 3. A tapped reply notification opens its chat.
        NiioChat.handleIntent(this, intent)
        askForNotifications()

        // The SDK's button opens the chat once NiioChat is configured.
        findViewById<NiioChatButton>(R.id.chat_fab).onNotConfigured = {
            startActivity(Intent(this, SetupActivity::class.java))
        }
        findViewById<View>(R.id.details).setOnClickListener {
            startActivity(Intent(this, SetupActivity::class.java))
        }
        findViewById<View>(R.id.disconnect).setOnClickListener { confirmDisconnect() }

        // "Get help" on an order: that order's own chat, answered by the agent
        // set for the source "order" in the widget's settings.
        listOf("1001", "1002").forEach { number ->
            window.decorView.findViewWithTag<View>("order:$number").setOnClickListener { helpWithOrder(number) }
        }

        // The store itself is only scenery.
        val demo = View.OnClickListener {
            Toast.makeText(this, "This is a demo store: try Chat with us", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.shop_now).setOnClickListener(demo)
        forEachTagged(window.decorView, setOf("category", "product")) { it.setOnClickListener(demo) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NiioChat.handleIntent(this, intent)
    }

    private fun helpWithOrder(number: String) {
        if (!NiioChat.isConfigured) {
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        NiioChat.open(
            this,
            NiioChatOptions(
                source = "order",
                context = mapOf("order_id" to number),
                initialMessage = "Hi, I want help with my order #$number",
            ),
        )
    }

    /** Android 13+ asks before an app may show notifications. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        val connected = settings.isConnected()
        findViewById<View>(R.id.disconnect).visibility = if (connected) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.chat_status).apply {
            text = if (connected) "● Chat connected" else "Chat not set up"
            setTextColor(if (connected) 0xFF0F766E.toInt() else 0xFFFFFFFF.toInt())
            setBackgroundResource(if (connected) R.drawable.bg_pill_on else R.drawable.bg_pill_off)
        }
    }

    private fun confirmDisconnect() {
        AlertDialog.Builder(this)
            .setTitle("Disconnect chat support?")
            .setMessage("The app forgets its token and API key. Chat with us will ask you to connect again.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Disconnect") { _, _ ->
                settings.disconnect()
                EventLog.add("Chat disconnected")
                ChatAppWidget.refreshAll(this)
                render()
            }
            .show()
    }

    private fun forEachTagged(view: View, tags: Set<String>, action: (View) -> Unit) {
        if ((view.tag as? String)?.let { it in tags } == true) action(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) forEachTagged(view.getChildAt(i), tags, action)
    }
}
