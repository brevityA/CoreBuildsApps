package tv.corebuilds.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherLocationTest {
    private fun place(name: String, admin: String, country: String, code: String) =
        mapOf("name" to name, "admin1" to admin, "country" to country, "country_code" to code, "lat" to "1.0", "lon" to "2.0")

    private val springfields = listOf(
        place("Springfield", "Missouri", "United States", "US"),
        place("Springfield", "Illinois", "United States", "US"),
        place("Springfield", "Ohio", "United States", "US"),
    )

    @Test
    fun aCommaSplitsTheNameFromWhatPicksAmongPlacesOfThatName() {
        assertEquals("Springfield" to "OH", WeatherStore.split(" Springfield , OH "))
        assertEquals("90210" to null, WeatherStore.split("90210"))
    }

    @Test
    fun theQualifierPicksByStateTwoLettersOrCountryElseTheFirstResult() {
        assertEquals("Ohio", WeatherStore.pick(springfields, "OH")!!["admin1"])
        assertEquals("Ohio", WeatherStore.pick(springfields, "ohio")!!["admin1"])
        assertEquals("Illinois", WeatherStore.pick(springfields, "Ill")!!["admin1"])
        assertEquals("Missouri", WeatherStore.pick(springfields, null)!!["admin1"])
        assertEquals("Missouri", WeatherStore.pick(springfields, "Narnia")!!["admin1"])
        assertNull(WeatherStore.pick(emptyList(), "OH"))
        assertEquals("Springfield, Ohio, US", WeatherStore.label(springfields[2]))
    }
}

class WeatherZoneCityTest {
    @Test
    fun onlyZonesThatNameACityGiveOne() {
        assertEquals("Los Angeles", WeatherStore.zoneCity("America/Los_Angeles"))
        assertEquals("Indianapolis", WeatherStore.zoneCity("America/Indiana/Indianapolis"))
        assertNull(WeatherStore.zoneCity("GMT"))
        assertNull(WeatherStore.zoneCity("UTC"))
        assertNull(WeatherStore.zoneCity("Etc/GMT+5"))
    }
}
