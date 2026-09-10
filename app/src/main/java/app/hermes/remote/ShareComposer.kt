package app.hermes.remote

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Server-side half of "share an image into a conversation". Replicates exactly
 * what the dashboard SPA does, using the same authenticated endpoints the page
 * uses (the `X-Hermes-Session-Token` injected into the page, plus the session
 * cookie), so the app needs no special server permissions:
 *
 *  - list sessions:   GET  /api/sessions?limit=&offset=&order=latest
 *  - upload an image: POST /api/chat/image-upload  { data_url, filename }
 *                     → { path }   (an absolute path under HERMES_HOME/images)
 *
 * The returned {path} is then handed to the TUI's `/image` command inside the
 * chosen conversation — see MainActivity.sendImage / injectTerminalText.
 */
object ShareComposer {

    data class Session(val id: String, val title: String)

    data class UploadedImage(val path: String)

    /** Recent sessions for the conversation picker (most recently started first). */
    fun fetchSessions(
        baseUrl: String,
        token: String,
        cookie: String?,
        limit: Int = 50,
    ): List<Session> {
        val url = baseUrl.trimEnd('/') + "/api/sessions?limit=$limit&offset=0&order=recent"
        val conn = open(url, token, cookie)
        try {
            conn.requestMethod = "GET"
            val code = conn.responseCode
            if (code !in 200..299) {
                throw RuntimeException("list conversations failed (HTTP $code)")
            }
            val root = JSONObject(conn.inputStream.bufferedReader().readText())
            val arr = root.optJSONArray("sessions") ?: JSONArray()
            val out = ArrayList<Session>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isBlank()) continue
                val title = o.optString("title").ifBlank { o.optString("id").take(28) }
                out.add(Session(id, title))
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Upload a shared image (content:// or file:// Uri) to HERMES_HOME/images and
     * return its gateway path, to feed to the `/image` TUI command.
     */
    fun uploadImage(
        baseUrl: String,
        token: String,
        cookie: String?,
        imageUri: Uri,
        context: Context,
    ): String {
        val bytes = context.contentResolver.openInputStream(imageUri)
            ?.use { it.readBytes() }
            ?: throw RuntimeException("could not read the shared image")
        if (bytes.isEmpty()) throw RuntimeException("shared image is empty")

        val mime = context.contentResolver.getType(imageUri) ?: "image/png"
        val ext = mime.substringAfter('/', "png").ifBlank { "png" }
        val dataUrl = "data:$mime;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

        val body = JSONObject()
            .put("data_url", dataUrl)
            .put("filename", "shared.$ext")
            .toString()

        val url = baseUrl.trimEnd('/') + "/api/chat/image-upload"
        val conn = open(url, token, cookie)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(body.toByteArray().size)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText() ?: ""
            if (code !in 200..299) {
                throw RuntimeException("image upload failed (HTTP $code): ${resp.take(200)}")
            }
            val path = JSONObject(resp).optString("path")
            if (path.isBlank()) throw RuntimeException("image upload returned no path")
            return path
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, token: String, cookie: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 20_000
        if (token.isNotBlank()) {
            conn.setRequestProperty("X-Hermes-Session-Token", token)
        }
        val c = cookie?.takeIf { it.isNotBlank() }
        if (c != null) conn.setRequestProperty("Cookie", c)
        return conn
    }
}
