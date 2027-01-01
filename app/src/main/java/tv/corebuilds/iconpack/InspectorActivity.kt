package tv.corebuilds.iconpack

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * One icon, opened from a tile: both shapes, what can be done with it, whether
 * it matches the app on this TV, and a few others from the same filter.
 *
 * **Open** starts the app, and is only offered when the app is here. The
 * manifest's launcher `<queries>` make every launchable package visible, so
 * asking is allowed. **Save as picture** copies the bundled 512px bytes to
 * `Pictures/CoreBuilds/Icons/` through [IconExporter]: no re-encode, same
 * permission contract as the wallpaper export. **Report a problem** goes to
 * Missing icons when the scan says the icon does not match this app, and to the
 * feedback form, with the icon named, for anything else.
 *
 * The match is [AppAudit]'s answer, the same scan as Home's ticks, so the two
 * cannot disagree. Technical details holds every component `appfilter.xml` maps
 * to the icon, read from the asset: what the launcher will match.
 */
class InspectorActivity : TvActivity() {

    private lateinit var drawableName: String
    private var unmatched = false

    private val requestStoragePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) exportNow() else toast(getString(R.string.inspector_storage_denied))
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyChrome(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_inspector)

        drawableName = intent.getStringExtra(EXTRA_DRAWABLE).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val group = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val square = drawableName.removeSuffix("_banner")
        val base = square.replace(IconAdapter.IconItem.ALTERNATE, "")

        findViewById<TextView>(R.id.inspector_title).text = name
        findViewById<TextView>(R.id.inspector_group).text = group
        show(R.id.inspector_banner, "${square}_banner")
        show(R.id.inspector_icon, square)

        val components = componentsFor(drawableName)
        findViewById<TextView>(R.id.inspector_components).text = components.joinToString("\n")
        findViewById<TextView>(R.id.inspector_details_sub).text = resources.getQuantityString(
            R.plurals.inspector_details_fmt, components.size, components.size, square)

        findViewById<View>(R.id.inspector_back).setOnClickListener { finish() }
        findViewById<View>(R.id.inspector_export).setOnClickListener {
            if (IconExporter.hasStoragePermission(this)) exportNow()
            else requestStoragePermission.launch(IconExporter.storagePermission())
        }
        findViewById<View>(R.id.inspector_report).setOnClickListener {
            startActivity(
                if (unmatched) Intent(this, AuditorActivity::class.java)
                else Intent(this, FeedbackActivity::class.java)
                    .putExtra(FeedbackActivity.EXTRA_ICON, name)
            )
        }
        findViewById<View>(R.id.inspector_details).setOnClickListener {
            val list = findViewById<View>(R.id.inspector_components)
            list.visibility = if (list.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        val installed = installedPackage(components)
        val open = findViewById<TextView>(R.id.inspector_launch)
        if (installed != null) {
            open.visibility = View.VISIBLE
            open.text = getString(R.string.inspector_open_fmt, name)
            open.setOnClickListener { launchMapped(name, installed) }
        }
        if (savedInstanceState == null) {
            val first = if (installed != null) open else findViewById(R.id.inspector_export)
            first.post { first.requestFocus() }
        }

        val sameGroup = sameGroup(base)
        showMore(sameGroup, group, emptySet())
        if (installed == null) showStatus(R.string.inspector_absent, matched = false)
        Thread {
            val result = runCatching { AppAudit.scan(applicationContext) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed || result == null) return@runOnUiThread
                if (base in result.icons) {
                    showStatus(R.string.inspector_matched, matched = true)
                } else if (installed != null) {
                    unmatched = true
                    showStatus(R.string.inspector_unmatched, matched = false)
                }
                showMore(sameGroup, group, result.icons)
            }
        }.start()
    }

    private fun show(view: Int, drawable: String) {
        val id = resources.getIdentifier(drawable, "drawable", packageName)
        if (id != 0) findViewById<ImageView>(view).setImageResource(id)
    }

    private fun showStatus(text: Int, matched: Boolean) {
        findViewById<TextView>(R.id.inspector_status).apply {
            setText(text)
            setTextColor(ContextCompat.getColor(context, if (matched) R.color.cb_on_tv else R.color.cb_slate))
        }
    }

    /** The other icons under the same filter, in A to Z order starting after this one. */
    private fun sameGroup(base: String): List<IconAdapter.IconItem> {
        val drawables = resources.getStringArray(R.array.icon_pack)
        val names = resources.getStringArray(R.array.icon_names)
        val groups = resources.getStringArray(R.array.icon_groups)
        val at = drawables.indexOf(base)
        if (at < 0) return emptyList()
        return (1 until drawables.size)
            .map { (at + it) % drawables.size }
            .filter { groups[it] == groups[at] }
            .map { IconAdapter.IconItem(drawables[it], names[it], groups[it]) }
            .filter { !it.alternate && it.app != base }
    }

    /**
     * Five more from the same filter: the ones on this TV first, then the next
     * by name. Filled once before the scan so the row never pops in; the scan
     * only refills it while the cursor is elsewhere.
     */
    private fun showMore(all: List<IconAdapter.IconItem>, group: String, onTv: Set<String>) {
        val row = findViewById<LinearLayout>(R.id.inspector_more)
        val title = findViewById<TextView>(R.id.inspector_more_title)
        if (all.isEmpty()) {
            title.visibility = View.GONE
            row.visibility = View.GONE
            return
        }
        if (row.hasFocus()) return
        title.text = getString(R.string.inspector_more_fmt, group)
        val picks = (all.filter { it.app in onTv } + all).distinct().take(MORE)
        if (row.tag == picks) return
        row.tag = picks
        row.removeAllViews()
        val gap = resources.getDimensionPixelSize(R.dimen.cb_space_xs)
        for ((i, item) in picks.withIndex()) {
            val tile = layoutInflater.inflate(R.layout.item_icon, row, false)
            tile.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (i > 0) marginStart = gap }
            tile.nextFocusUpId = View.NO_ID
            val id = resources.getIdentifier("${item.drawable}_banner", "drawable", packageName)
            if (id != 0) tile.findViewById<ImageView>(R.id.icon_image).setImageResource(id)
            val here = item.app in onTv
            tile.findViewById<View>(R.id.icon_on_tv).visibility = if (here) View.VISIBLE else View.GONE
            tile.contentDescription = item.name
            tile.setOnClickListener {
                startActivity(
                    Intent(this, InspectorActivity::class.java)
                        .putExtra(EXTRA_DRAWABLE, item.drawable)
                        .putExtra(EXTRA_NAME, item.name)
                        .putExtra(EXTRA_CATEGORY, group)
                )
            }
            row.addView(tile)
        }
    }

    /** Every `pkg/activity` appfilter maps to this drawable, in file order. */
    private fun componentsFor(drawable: String): List<String> {
        val xml = assets.open("appfilter.xml").bufferedReader().use { it.readText() }
        // appfilter maps every component to the square glyph or banner drawable;
        // strip any '_banner' suffix so we match whichever form the pack mapped.
        // An alternate (<icon>_alt) is never mapped itself: it is extra art for
        // an app the appfilter maps, so it shows that app's components.
        val base = drawable.removeSuffix("_banner")
            .replace(IconAdapter.IconItem.ALTERNATE, "")
        val pattern = Regex(
            "component=\"ComponentInfo\\{([^}]+)\\}\"\\s+drawable=\"$base(?:_banner)?\""
        )
        return pattern.findAll(xml).map { it.groupValues[1] }.toList()
    }

    private fun exportNow() {
        when (val result = IconExporter.export(this, drawableName)) {
            is IconExporter.Result.Saved ->
                toast(getString(R.string.inspector_exported_fmt, result.displayName))
            is IconExporter.Result.NeedsPermission ->
                requestStoragePermission.launch(result.permission)
            is IconExporter.Result.Failed ->
                toast(getString(R.string.inspector_export_failed_fmt, result.reason))
        }
    }

    /**
     * The first mapped package that is on this TV and can be started. An icon
     * covers every regional and Fire TV variant of its app, so the first one
     * listed is often not the one installed here.
     */
    private fun installedPackage(components: List<String>): String? =
        components.map { it.substringBefore('/') }.distinct().firstOrNull { pkg ->
            with(ApplyIconPack) { isInstalled(pkg) } && launchIntent(pkg) != null
        }

    /** The TV entry when the app has one, as a TV launcher would start it. */
    private fun launchIntent(pkg: String): Intent? =
        packageManager.getLeanbackLaunchIntentForPackage(pkg)
            ?: packageManager.getLaunchIntentForPackage(pkg)

    private fun launchMapped(name: String, pkg: String) {
        try {
            startActivity(launchIntent(pkg)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast(getString(R.string.inspector_not_installed_fmt, name))
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_DRAWABLE = "drawable"
        const val EXTRA_NAME = "name"
        const val EXTRA_CATEGORY = "category"
        private const val MORE = 5
    }
}
