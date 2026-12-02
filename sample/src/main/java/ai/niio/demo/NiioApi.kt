package ai.niio.demo

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object NiioApi {
    /**
     * POST /v1/client/session-token/ -- what a client's own server does. Blocking:
     * call it off the main thread.
     */
    fun mintSessionToken(s: Settings): String {
        val conn = URL("${s.apiUrl}/v1/client/session-token/").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("X-API-Key", s.apiKey)
            val body = JSONObject()
                .put("clientUserId", s.clientUserId)
                .put("deploymentId", s.deploymentId)
                .put("expiresInMinutes", s.expiresMinutes)
            conn.outputStream.use { it.write(body.toString().toByteArray()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("HTTP $code: ${errorMessage(text) ?: text.take(200)}")
            return JSONObject(text).getString("token")
        } finally {
            conn.disconnect()
        }
    }

    /** The server's own words for a failed request, whichever error shape it used. */
    private fun errorMessage(text: String): String? = try {
        val json = JSONObject(text)
        when (val detail = json.opt("detail")) {
            is String -> detail
            is JSONArray -> detail.optJSONObject(0)?.optString("msg")
            else -> json.optString("message").ifEmpty { null }
        }
    } catch (e: Exception) {
        null
    }
}
