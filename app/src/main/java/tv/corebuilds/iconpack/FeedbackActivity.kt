package tv.corebuilds.iconpack

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.URLEncoder

/**
 * About → Send feedback (Google Play build), two routes side by side.
 *
 * One press: a row per [FeedbackSender.TOPICS] topic. A press sends that
 * topic, the build line and the device line to the request broker, which
 * files a public GitHub issue (or a +1 on that topic's open one). No GitHub
 * account and no typing on a remote: the two closed tests of November 2026
 * filed nothing through the QR alone, because it needed a GitHub account on
 * the tester's phone. Shown only when the build carries the request service
 * ([sendsTopics]); otherwise the QR is the whole screen, as it was.
 *
 * In your own words: the GitHub feedback form as a QR for a phone, with this
 * build and this TV already filled in. A TV often has no browser, which is
 * why the form is a code to scan, not a link to open; the phone opens it.
 *
 * The link is the generated `feedback_url_fmt` (tools/build_issue_prefills.py,
 * from .github/ISSUE_TEMPLATE/3.feedback.yml), never a hand-written URL.
 */
class FeedbackActivity : TvActivity() {

    /** Topics already filed from this screen: a second press says so instead of sending again. */
    private val sent = mutableMapOf<String, Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyChrome(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_feedback)

        val back = findViewById<View>(R.id.feedback_back)
        back.setOnClickListener { finish() }

        val link = url(this)
        // Typed by hand: the short form address and the two lines the QR
        // fills in. The prefilled link is about 250 characters, too long to
        // type, and at large text sizes it ran past the screen.
        findViewById<TextView>(R.id.feedback_url).text = getString(R.string.feedback_form_url)
        findViewById<TextView>(R.id.feedback_details).text =
            getString(R.string.feedback_details_fmt, buildLine(), deviceLine())
        // Drawn at the view's own pixel size, as Support's codes are.
        val side = resources.getDimensionPixelSize(R.dimen.cb_support_qr)
        findViewById<ImageView>(R.id.feedback_qr).setImageBitmap(QrBitmap.render(link, side))

        if (sendsTopics(this)) {
            bindTopics(FeedbackSender.url(getString(R.string.audit_request_endpoint)))
        } else {
            findViewById<View>(R.id.feedback_press_column).visibility = View.GONE
            back.requestFocus()
        }
    }

    private fun bindTopics(url: String) {
        val column = findViewById<LinearLayout>(R.id.feedback_rows)
        val inflater = LayoutInflater.from(this)
        var first: View? = null
        for (topic in FeedbackSender.TOPICS) {
            val row = TvActivity.honourReduceMotion(
                inflater.inflate(R.layout.item_feedback_topic, column, false))
            val (titleRes, subRes) = TOPIC_STRINGS.getValue(topic)
            val title = getString(titleRes)
            row.findViewById<TextView>(R.id.feedback_topic_title).text = title
            row.findViewById<TextView>(R.id.feedback_topic_sub).text = getString(subRes)
            val status = row.findViewById<TextView>(R.id.feedback_topic_status)
            row.contentDescription = title
            row.setOnClickListener { press(url, topic, row, status) }
            column.addView(row)
            if (first == null) first = row
        }
        // The first topic, not Back: this screen exists to be answered. Posted,
        // as the auditor's first row is: in onCreate the rows are not attached
        // yet, and the window's first focus would settle on Back after it.
        first?.let { row -> column.post { row.requestFocus() } }
    }

    private fun press(url: String, topic: String, row: View, status: TextView) {
        sent[topic]?.let { issue ->
            show(status, getString(R.string.feedback_sent_fmt, issue))
            return
        }
        if (!row.isEnabled) return
        row.isEnabled = false
        show(status, getString(R.string.feedback_sending))
        FeedbackSender.send(url, topic, buildLine(), deviceLine()) { issue ->
            if (isFinishing || isDestroyed) return@send
            row.isEnabled = true
            if (issue > 0) {
                sent[topic] = issue
                show(status, getString(R.string.feedback_sent_fmt, issue))
            } else {
                show(status, getString(R.string.feedback_not_sent))
            }
        }
    }

    /** The status line is a polite live region (item_feedback_topic), so TalkBack reads each change. */
    private fun show(status: TextView, text: String) {
        status.text = text
        status.visibility = View.VISIBLE
    }

    companion object {
        /**
         * Each topic's title and what pressing it reports, keyed by
         * [FeedbackSender.TOPICS]; tests/test_feedback_route.py holds the keys
         * equal to that list and to the broker's.
         */
        private val TOPIC_STRINGS = mapOf(
            "works" to (R.string.feedback_topic_works to R.string.feedback_topic_works_sub),
            "icons" to (R.string.feedback_topic_icons to R.string.feedback_topic_icons_sub),
            "requests" to (R.string.feedback_topic_requests to R.string.feedback_topic_requests_sub),
            "wallpapers" to (R.string.feedback_topic_wallpapers to R.string.feedback_topic_wallpapers_sub),
            "premium" to (R.string.feedback_topic_premium to R.string.feedback_topic_premium_sub),
            "hard_to_use" to (R.string.feedback_topic_hard_to_use to R.string.feedback_topic_hard_to_use_sub),
            "other" to (R.string.feedback_topic_other to R.string.feedback_topic_other_sub),
        )

        /**
         * Whether this build sends one-press topics: the Play build with the
         * request service baked in (app/src/play/res/values/request_service.xml).
         * About lists the request under the same condition.
         */
        fun sendsTopics(context: Context): Boolean =
            Distribution.PLAY && context.getString(R.string.audit_request_endpoint).isNotBlank()

        /** "2.7.0 (64) · Google Play": what the form's build field asks for. */
        fun buildLine(): String =
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
                if (Distribution.PLAY) "Google Play" else "GitHub"

        /** The model and Android version, as the auditor's device note names them. */
        fun deviceLine(): String = "${Build.MODEL} · Android ${Build.VERSION.RELEASE}"

        fun url(context: Context): String =
            context.getString(R.string.feedback_url_fmt, enc(buildLine()), enc(deviceLine()))

        private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    }
}
