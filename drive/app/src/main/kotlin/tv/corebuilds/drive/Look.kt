package tv.corebuilds.drive

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** Core Builds colours: Core's night and cyan, and a day set with the contrast for sunlight. */
data class Palette(
    val night: Boolean,
    val bg: Color,
    val surface: Color,
    val raised: Color,
    val text: Color,
    val text2: Color,
    val accent: Color,
    val onAccent: Color,
    val ember: Color,
    /** Answer a call. */
    val go: Color,
)

object Looks {
    val NIGHT = Palette(
        night = true,
        bg = Color(0xFF0A0D10), surface = Color(0xFF121820), raised = Color(0xFF1A222C),
        text = Color(0xFFE6EDF3), text2 = Color(0xFF8B949E),
        accent = Color(0xFF22D3EE), onAccent = Color(0xFF051014), ember = Color(0xFFC03A20), go = Color(0xFF16A34A),
    )
    val DAY = Palette(
        night = false,
        bg = Color(0xFFF2F5F8), surface = Color(0xFFFFFFFF), raised = Color(0xFFE3E9EF),
        text = Color(0xFF0D1117), text2 = Color(0xFF4B5563),
        accent = Color(0xFF0E7490), onAccent = Color(0xFFFFFFFF), ember = Color(0xFFB42318), go = Color(0xFF15803D),
    )

    val outfit = FontFamily(
        Font(R.font.outfit_regular, FontWeight.Normal),
        Font(R.font.outfit_semibold, FontWeight.SemiBold),
        Font(R.font.outfit_bold, FontWeight.Bold),
    )
}

val LocalPalette = staticCompositionLocalOf { Looks.NIGHT }
