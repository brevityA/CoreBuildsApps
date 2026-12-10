package tv.corebuilds.iconpack

import android.os.Handler
import android.os.Looper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONObject

/**
 * About → Send feedback, one press (Google Play build): POSTs one topic id,
 * the build line and the device line to the request broker's feedback route
 * (tools/icon_request_broker, /v1/feedback), which files the report as a
 * public GitHub issue the way .github/ISSUE_TEMPLATE/3.feedback.yml would,
 * or adds a +1 to that topic's open issue. No GitHub account on the tester's
 * side, and no words of the tester's own: the broker accepts only [TOPICS],
 * so the only text it can file is that topic's. The QR form beside the rows
 * stays the route for anything in a tester's own words.
 *
 * The payload is exactly three fields, and docs/privacy.html and the Play
 * Data safety answers name them (tests/test_privacy_policy.py and
 * tests/test_play_listing.py read them from [post]).
 */
object FeedbackSender {

    /**
     * The topics the broker files, in the order the screen lists them. Each
     * id is a key of FEEDBACK_TOPICS in tools/icon_request_broker/constants.mjs
     * and names its two strings, `feedback_topic_<id>` and
     * `feedback_topic_<id>_sub`; tests/test_feedback_route.py holds all three
     * lists equal.
     */
    val TOPICS = listOf("works", "icons", "requests", "wallpapers", "premium", "hard_to_use", "other")

    private val IO = Executors.newSingleThreadExecutor()
    private val MAIN = Handler(Looper.getMainLooper())

    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 10_000

    /** The feedback route beside the request route the build carries. */
    fun url(endpoint: String): String =
        endpoint.trim().removeSuffix("/").removeSuffix("/v1/request").removeSuffix("/") + "/v1/feedback"

    /**
     * Sends [topic] with [build] and [device]. Answers on the main thread
     * with the issue number, or <=0 when nothing was filed (offline, an older
     * broker without the route, the hourly limit): the caller then points at
     * the QR form.
     */
    fun send(url: String, topic: String, build: String, device: String, onResult: (Int) -> Unit) {
        IO.execute {
            val issue = post(url, topic, build, device)
            MAIN.post { onResult(issue) }
        }
    }

    /** Worker thread only. Returns the issue number, or <=0 on any failure. */
    private fun post(url: String, topic: String, build: String, device: String): Int {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
            }
            val body = JSONObject()
                .put("topic", topic)
                .put("build", build)
                .put("device", device)
                .toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val text = stream?.let { input ->
                BufferedReader(InputStreamReader(input)).use { it.readText() }
            }.orEmpty()
            if (code in 200..299) {
                runCatching { JSONObject(text).optInt("issue", 0) }.getOrDefault(0)
            } else {
                0
            }
        } catch (_: Exception) {
            0
        } finally {
            conn?.disconnect()
        }
    }
}
