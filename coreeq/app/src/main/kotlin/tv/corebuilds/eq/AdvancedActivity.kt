package tv.corebuilds.eq

import android.content.Intent
import android.os.Bundle
import android.view.View
import tv.corebuilds.eq.display.DisplayCalibrationActivity

/** The screens nobody needs from day to day. They open on top, so Back returns here. */
class AdvancedActivity : TvActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_advanced)
        for ((id, screen) in ROWS) {
            findViewById<View>(id).setOnClickListener { startActivity(Intent(this, screen)) }
        }
        focusOnOpen(findViewById(R.id.btn_nav_capability))
    }

    private companion object {
        val ROWS = listOf(
            R.id.btn_nav_capability to CapabilityActivity::class.java,
            R.id.btn_nav_setup to SetupActivity::class.java,
            R.id.btn_nav_display_calibration to DisplayCalibrationActivity::class.java
        )
    }
}
