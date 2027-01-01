package tv.corebuilds.iconpack

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView

/**
 * Two ways to support Core Builds, as codes a phone camera reads off the TV.
 *
 * Codes rather than buttons: plenty of Android TV boxes ship without a
 * browser, and nobody wants to fill in a payment page with a remote. The
 * codes are drawn here from the URLs in strings.xml and nothing is fetched,
 * so About's list of everything this app sends stays the whole list.
 *
 * Nothing in the app depends on this screen, and every feature ships
 * whether anyone gives or not; the screen says so rather than leaving a
 * reader to wonder.
 *
 * The Google Play build shows Core Premium (Plus in code, [PremiumPage]) in
 * the codes' place: Play's Payments policy keeps a Play app's payments inside
 * Play Billing. Premium is sold only once the request broker is baked in
 * (audit_request_endpoint), because priority requests are part of what it
 * sells.
 */
class SupportActivity : TvActivity() {

    private var plus: PlusSession? = null
    private var page: PremiumPage? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyChrome(this)
        super.onCreate(savedInstanceState)
        setContentView(if (PlusStore.AVAILABLE) R.layout.activity_premium else R.layout.activity_support)

        val back = findViewById<View>(R.id.support_back)
        back.setOnClickListener { finish() }
        back.requestFocus()

        if (PlusStore.AVAILABLE) {
            page = PremiumPage(this, Plus.Extra.byKey(intent.getStringExtra(EXTRA_FOR)),
                               buy = { plus?.buy() }, retry = { plus?.recheck() })
            if (getString(R.string.audit_request_endpoint).isBlank()) {
                render(null)
            } else {
                render(PlusState.Loading)
                plus = PlusStore.session(this) { render(it) }
            }
            return
        }

        // Drawn at the view's own pixel size: QrBitmap rounds down to whole
        // pixels per module, so the scale-up to fit is a few percent at most.
        val side = resources.getDimensionPixelSize(R.dimen.cb_support_qr)
        show(R.id.support_sponsors_qr, R.id.support_sponsors_url,
             getString(R.string.support_sponsors_url), side)
        show(R.id.support_kofi_qr, R.id.support_kofi_url,
             getString(R.string.support_kofi_url), side)
    }

    override fun onResume() {
        super.onResume()
        page?.refresh()
        // Back from redeeming a code in Google Play (or on a phone): ask again.
        plus?.recheck()
    }

    override fun onDestroy() {
        plus?.close()
        plus = null
        page?.close()
        page = null
        super.onDestroy()
    }

    /** One Plus state on the page; null means Plus is not on sale in this build yet. */
    private fun render(state: PlusState?) {
        page?.render(state)
    }

    private fun show(qrId: Int, urlId: Int, url: String, side: Int) {
        findViewById<ImageView>(qrId).setImageBitmap(QrBitmap.render(url, side))
        // The address under each code, for a phone whose camera does not read
        // QR codes: short enough to type, so the scheme is left off.
        findViewById<TextView>(urlId).text = url.removePrefix("https://")
    }

    companion object {
        /** The [Plus.Extra.key] of the locked control that opened the Premium page. */
        const val EXTRA_FOR = "for"
    }
}
