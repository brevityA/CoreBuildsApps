package tv.corebuilds.launcher

import android.view.accessibility.AccessibilityEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Core closing a panel as it goes to the background sends a pane event after the next app's
 * window. Only a window coming forward may say which app is in front, or that app's own button
 * mappings and scene are skipped.
 */
class CoreKeysPaneTest {
    @Test fun windowComingForwardCounts() {
        assertFalse(CoreKeysService.isPaneChange(AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED))
    }

    @Test fun paneEventsDoNotCount() {
        assertTrue(CoreKeysService.isPaneChange(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED))
        assertTrue(CoreKeysService.isPaneChange(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED))
        assertTrue(CoreKeysService.isPaneChange(AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE))
        assertTrue(CoreKeysService.isPaneChange(
            AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE or AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE))
    }

    @Test fun otherContentChangesStillCount() {
        assertFalse(CoreKeysService.isPaneChange(AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE))
    }
}
