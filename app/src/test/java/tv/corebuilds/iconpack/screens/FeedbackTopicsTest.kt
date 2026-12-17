package tv.corebuilds.iconpack.screens

import android.app.Application
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.corebuilds.iconpack.FeedbackActivity
import tv.corebuilds.iconpack.FeedbackSender
import tv.corebuilds.iconpack.R

/**
 * About > Send feedback's one-press topics: one row per FeedbackSender topic,
 * in that order, the first holding focus, on a build that sends them; the QR
 * alone on one that does not. Runs on both builds: the Play build carries the
 * request service (src/play/res/values/request_service.xml), the GitHub build
 * does not (tests/test_feedback_route.py holds the strings and the broker).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = ScreenHarness.TV)
class FeedbackTopicsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun tv() = ScreenHarness.prepareTv()

    @Test
    fun `topics show exactly where the build sends them`() {
        ActivityScenario.launch<FeedbackActivity>(Intent(app, FeedbackActivity::class.java)).use { scenario ->
            scenario.onActivity { a ->
                ScreenHarness.idle()
                val column = a.findViewById<View>(R.id.feedback_press_column)
                val rows = a.findViewById<ViewGroup>(R.id.feedback_rows)
                if (!FeedbackActivity.sendsTopics(a)) {
                    assertEquals(View.GONE, column.visibility)
                    assertEquals(0, rows.childCount)
                    assertSame(a.findViewById<View>(R.id.feedback_back), ScreenHarness.focused(a))
                    return@onActivity
                }
                assertEquals(View.VISIBLE, column.visibility)
                assertEquals(FeedbackSender.TOPICS.size, rows.childCount)
                val titles = (0 until rows.childCount).map {
                    rows.getChildAt(it).findViewById<TextView>(R.id.feedback_topic_title).text.toString()
                }
                assertEquals(a.getString(R.string.feedback_topic_works), titles.first())
                assertEquals(a.getString(R.string.feedback_topic_other), titles.last())
                for (i in 0 until rows.childCount) {
                    val row = rows.getChildAt(i)
                    assertTrue("row $i is focusable", row.isFocusable)
                    val status = row.findViewById<TextView>(R.id.feedback_topic_status)
                    assertEquals("nothing is said before a press", View.GONE, status.visibility)
                }
                // The screen exists to be answered: focus starts on the first topic.
                assertSame(rows.getChildAt(0), ScreenHarness.focused(a))
            }
        }
    }

    @Test
    fun `the route sits beside the request route the build carries`() {
        assertEquals("https://x.workers.dev/v1/feedback", FeedbackSender.url("https://x.workers.dev/"))
        assertEquals("https://x.workers.dev/v1/feedback", FeedbackSender.url("https://x.workers.dev/v1/request"))
        val endpoint = app.getString(R.string.audit_request_endpoint)
        if (endpoint.isNotBlank()) assertNotNull(FeedbackSender.url(endpoint))
    }
}
