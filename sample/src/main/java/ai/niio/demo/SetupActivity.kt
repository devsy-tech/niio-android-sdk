package ai.niio.demo

import ai.niio.chat.NiioChat
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Connecting the chat: QR code, pasted link or by hand; and the event log. */
class SetupActivity : Activity() {
    private lateinit var settings: Settings
    private val themes by lazy { resources.getStringArray(R.array.themes) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)
        settings = Settings(this)

        fill()
        findViewById<RadioGroup>(R.id.mode).setOnCheckedChangeListener { _, id -> showMode(id == R.id.mode_mint) }

        findViewById<View>(R.id.scan_qr).setOnClickListener { scanQr() }
        findViewById<View>(R.id.paste_link).setOnClickListener {
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
            if (text.isNullOrBlank()) toast("The clipboard is empty: copy the link from the portal first")
            else useWidgetLink(text.trim())
        }

        findViewById<View>(R.id.open_chat).setOnClickListener {
            save()
            val problem = settings.problem()
            if (problem != null) toast(problem) else connectAndOpenChat()
        }
        findViewById<View>(R.id.clear_log).setOnClickListener {
            EventLog.clear()
            showLog()
        }
    }

    override fun onResume() {
        super.onResume()
        showLog()
    }

    override fun onPause() {
        super.onPause()
        save()
    }

    private fun field(id: Int) = findViewById<EditText>(id)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun fill() {
        field(R.id.widget_url).setText(settings.widgetUrl)
        field(R.id.api_url).setText(settings.apiUrl)
        field(R.id.deployment_id).setText(settings.deploymentId)
        field(R.id.api_key).setText(settings.apiKey)
        field(R.id.client_user_id).setText(settings.clientUserId)
        field(R.id.expires).setText(settings.expiresMinutes.toString())
        field(R.id.pasted_token).setText(settings.pastedToken)
        findViewById<Spinner>(R.id.theme).setSelection(themes.indexOf(settings.theme).coerceAtLeast(0))
        findViewById<RadioGroup>(R.id.mode).check(if (settings.mintHere) R.id.mode_mint else R.id.mode_paste)
        showMode(settings.mintHere)
    }

    /** The portal's "Open on phone" QR code, read by Google Play services. */
    private fun scanQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { code ->
                val raw = code.rawValue
                if (raw.isNullOrBlank()) toast("That QR code holds no text") else useWidgetLink(raw)
            }
            .addOnCanceledListener { }
            .addOnFailureListener { e ->
                EventLog.add("QR scanner unavailable: ${e.message}")
                toast("QR scanner unavailable (needs Google Play services): use Paste link")
            }
    }

    /**
     * A widget link from the portal -- <web app>/widget?token=&deployment=&theme=&apiUrl=
     * -- becomes the settings, and the chat opens.
     */
    private fun useWidgetLink(raw: String) {
        val uri = try { Uri.parse(raw) } catch (e: Exception) { null }
        val path = uri?.path.orEmpty().trimEnd('/')
        val token = uri?.getQueryParameter("token")
        val deployment = uri?.getQueryParameter("deployment")
        if (uri?.scheme?.startsWith("http") != true || !path.endsWith("/widget") || token.isNullOrBlank()) {
            toast("Not a Niio widget link")
            EventLog.add("Ignored link: ${raw.take(80)}")
            return
        }
        if (deployment.isNullOrBlank()) {
            toast("This link has no widget (deployment) ID: make it from Deploy → Web")
            return
        }
        settings.widgetUrl = "${uri.scheme}://${uri.encodedAuthority}${path.removeSuffix("/widget")}"
        settings.deploymentId = deployment
        uri.getQueryParameter("apiUrl")?.takeIf { it.isNotBlank() }?.let { settings.apiUrl = it }
        uri.getQueryParameter("theme")?.takeIf { it in themes }?.let { settings.theme = it }
        settings.pastedToken = token
        settings.mintHere = false
        fill()
        EventLog.add("Widget link read: ${describeToken(token)}")

        val problem = settings.problem()
        if (problem != null) toast(problem) else connectAndOpenChat()
    }

    /** Connected from now on: the chat button opens the chat directly. */
    private fun connectAndOpenChat() {
        settings.connected = true
        settings.configureNiio(this)
        EventLog.add("Chat connected")
        ChatAppWidget.refreshAll(this)
        NiioChat.open(this)
        finish()
    }

    private fun showMode(mint: Boolean) {
        findViewById<View>(R.id.mint_group).visibility = if (mint) View.VISIBLE else View.GONE
        findViewById<View>(R.id.paste_group).visibility = if (mint) View.GONE else View.VISIBLE
    }

    private fun showLog() {
        findViewById<TextView>(R.id.log).text = EventLog.text().ifEmpty { "Nothing yet." }
    }

    private fun save() {
        settings.widgetUrl = field(R.id.widget_url).text.toString()
        settings.apiUrl = field(R.id.api_url).text.toString()
        settings.deploymentId = field(R.id.deployment_id).text.toString()
        settings.apiKey = field(R.id.api_key).text.toString()
        settings.clientUserId = field(R.id.client_user_id).text.toString()
        settings.expiresMinutes = field(R.id.expires).text.toString().toIntOrNull() ?: 5
        settings.pastedToken = field(R.id.pasted_token).text.toString()
        settings.theme = themes[findViewById<Spinner>(R.id.theme).selectedItemPosition]
        settings.mintHere = findViewById<RadioGroup>(R.id.mode).checkedRadioButtonId == R.id.mode_mint
        ChatAppWidget.refreshAll(this)
    }
}
