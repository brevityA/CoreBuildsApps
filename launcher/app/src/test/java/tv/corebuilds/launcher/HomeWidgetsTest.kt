package tv.corebuilds.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeWidgetsTest {
    @Test
    fun widgetListRoundTripsAndDropsUnknownNames() {
        val list = listOf(WidgetKind.UP_NEXT, WidgetKind.CLOCK)
        assertEquals(list, WidgetKind.parse(WidgetKind.stored(list)))
        assertEquals(listOf(WidgetKind.STATS), WidgetKind.parse("GONE,STATS,STATS"))
        assertEquals(emptyList<WidgetKind>(), WidgetKind.parse(""))
    }

    @Test
    fun widgetsRowIsOnForNewInstallsAndKeepsItsPlaceForOldOrders() {
        // 0.7.0: a new install opens on the dashboard; an install that stored it off keeps it off.
        assertEquals(true, HomeSettings().showWidgets)
        assertEquals(WidgetKind.DEFAULTS, HomeSettings().widgets)
        // An order saved before 0.6.0 gets the Widgets row at the top, where a switched-on row would want it.
        assertEquals(RowKind.WIDGETS, parseRowOrder("FAVOURITES,CONTINUE,INPUTS,RECENT,CHANNELS,ALL_APPS").first())
    }

    @Test
    fun nextHoursSkipTheCurrentHour() {
        val hours = listOf(14 to 20.0, 15 to 21.0, 16 to 22.0, 17 to 21.5)
        assertEquals(listOf(15 to 21.0, 16 to 22.0, 17 to 21.5), Widgets.nextHours(hours, 14))
        assertEquals(hours.take(3), Widgets.nextHours(hours, 13))
    }

    @Test
    fun outlookParsesOpenMeteoAndSurvivesStorage() {
        val json = JSONObject("""{"hourly":{"time":["2026-12-12T01:00","2026-12-12T02:00"],"temperature_2m":[1.9,1.6]},
            "daily":{"temperature_2m_max":[10.6],"temperature_2m_min":[1.2]}}""")
        val o = WeatherStore.outlookOf(json)!!
        assertEquals(10.6, o.highC, 0.001)
        assertEquals(listOf(1 to 1.9, 2 to 1.6), o.hours)
        assertEquals(o, WeatherStore.Outlook.parse(o.stored()))
        assertNull(WeatherStore.outlookOf(JSONObject("""{"current":{}}""")))
        assertNull(WeatherStore.Outlook.parse("bad"))
    }

    @Test
    fun upNextPutsLiveFirstThenSoonestAndSkipsThePast() {
        fun item(id: Long, title: String, start: Long, live: Boolean = false) =
            WatchItem(id, title, null, null, null, 0, 0, "pkg", null, null, live = live, startMs = start)
        val now = 1_000_000L
        val channel = AppChannel(1, "pkg", "Feed", listOf(
            item(1, "Later", now + 7_200_000),
            item(2, "Done", now - 60_000),
            item(3, "Live", now - 600_000, live = true),
            item(4, "Soon", now + 600_000),
            item(5, "On demand", 0),
        ))
        assertEquals(listOf("Live", "Soon", "Later"), Widgets.upcoming(listOf(channel), now).map { it.title })
        assertEquals(listOf("Live"), Widgets.upcoming(listOf(channel), now, max = 1).map { it.title })
    }

    @Test
    fun emptyWidgetsSayWhy() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(context.getString(R.string.widget_up_next_none), Widgets.upNext(context, emptyList()).headline)
        assertEquals(context.getString(R.string.widget_needs_media), Widgets.nowPlaying(context, null, allowed = false) { null }.lines.first())
    }
}
