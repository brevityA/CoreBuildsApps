package dev.corebuilds.drive

enum class Shade { AUTO, DAY, NIGHT }

object DayNight {
    /** Auto: night from 19:00 to 07:00, by the phone's clock. */
    fun isNight(shade: Shade, hour: Int): Boolean = when (shade) {
        Shade.DAY -> false
        Shade.NIGHT -> true
        Shade.AUTO -> hour < 7 || hour >= 19
    }

    /** One tap on the Home screen: Day and Night swap; from Auto it goes to the opposite of now. */
    fun toggled(shade: Shade, hour: Int): Shade = if (isNight(shade, hour)) Shade.DAY else Shade.NIGHT
}
