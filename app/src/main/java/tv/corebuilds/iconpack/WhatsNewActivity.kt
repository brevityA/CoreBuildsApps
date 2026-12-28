package tv.corebuilds.iconpack

import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import org.json.JSONObject

/**
 * The post-update narrative. The update bar can only afford one line ("what
 * Download does" or the first highlight), so once the APK installs the user
 * knows *that* something changed but never what. This screen is where the
 * rest of the sentence lives: the highlights of the build now running, read
 * from `assets/version.json`, which the release stamper keeps byte-identical
 * to `Latestrelease/version.json` (tools/prepare_release.py, and validate.py
 * keeps the pair honest).
 *
 * Shown once per upgrade by MainActivity's gate (Prefs.whatsNewSeen advances
 * when Done or back closes the screen — relaunch refused even across process
 * deaths mid-smash), and any time from Settings > What's new. Because the
 * source is the APK's own asset, the sheet answers "what changed?" in full
 * for the exact build being run, online or not, UpdateChecker on or off.
 */
class WhatsNewActivity : TvActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.applyChrome(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_whats_new)

        val title = findViewById<TextView>(R.id.whats_new_title)
        val count = findViewById<TextView>(R.id.whats_new_count)
        val list = findViewById<LinearLayout>(R.id.whats_new_list)

        val manifest = try {
            JSONObject(assets.open("version.json").bufferedReader().readText())
        } catch (e: Exception) {
            null
        }
        if (manifest == null) {
            title.setText(R.string.whats_new_title_plain)
            list.addView(bodyRow(getString(R.string.whats_new_missing)))
        } else {
            title.text = getString(
                R.string.whats_new_title_fmt, manifest.optString("versionName")
            )
            count.text = getString(
                R.string.whats_new_count_fmt,
                manifest.optInt("iconCount"), manifest.optInt("componentCount")
            )
            val highlights = manifest.optJSONArray("highlights")
            if (highlights == null || highlights.length() == 0) {
                list.addView(bodyRow(getString(R.string.whats_new_no_highlights)))
            } else {
                for (n in 0 until highlights.length()) {
                    list.addView(
                        bodyRow(getString(R.string.whats_new_item_fmt, highlights.getString(n)))
                    )
                }
                count.visibility = View.VISIBLE
            }
        }

        findViewById<LinearLayout>(R.id.whats_new_done).apply {
            setOnClickListener { finish() }
            // Named, because the icon tiles arrive later and sit above it: the
            // cursor must already have a place or the first tile takes it.
            if (savedInstanceState == null) requestFocus()
        }
        findNews()
    }

    /** The part about this TV: hidden unless the update brought its apps something. */
    private fun findNews() {
        Thread {
            val news = runCatching { IconNews.load(applicationContext) }.getOrDefault(emptySet())
            runOnUiThread { if (!isFinishing && !isDestroyed && news.isNotEmpty()) showNews(news) }
        }.start()
    }

    private fun showNews(news: Set<String>) {
        val drawables = resources.getStringArray(R.array.icon_pack)
        val names = resources.getStringArray(R.array.icon_names)
        val groups = resources.getStringArray(R.array.icon_groups)
        // A remembered icon that has since left the pack is not shown.
        val icons = drawables.indices.filter { drawables[it] in news }
        if (icons.isEmpty()) return

        findViewById<TextView>(R.id.whats_new_icons_title).text =
            resources.getQuantityString(R.plurals.whats_new_icons_fmt, icons.size, icons.size)
        val row = findViewById<LinearLayout>(R.id.whats_new_icons_row)
        val suffix = if (Prefs.pickerPrefersBanners(this)) "_banner" else ""
        val gap = resources.getDimensionPixelSize(R.dimen.cb_space_xs)
        // Always five places, so one icon is a tile and not the whole width.
        for (n in 0 until TILES) {
            val at = icons.getOrNull(n)
            val tile = if (at == null) View(this) else layoutInflater.inflate(R.layout.item_icon, row, false)
            tile.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { if (n > 0) marginStart = gap }
            row.addView(tile)
            if (at == null) continue
            tile.nextFocusUpId = View.NO_ID
            val art = resources.getIdentifier(drawables[at] + suffix, "drawable", packageName)
            if (art != 0) tile.findViewById<ImageView>(R.id.icon_image).setImageResource(art)
            tile.contentDescription = names[at]
            tile.setOnClickListener {
                startActivity(
                    Intent(this, InspectorActivity::class.java)
                        .putExtra(InspectorActivity.EXTRA_DRAWABLE, drawables[at])
                        .putExtra(InspectorActivity.EXTRA_NAME, names[at])
                        .putExtra(InspectorActivity.EXTRA_CATEGORY, groups[at])
                )
            }
        }
        findViewById<TextView>(R.id.whats_new_icons_more).apply {
            val rest = icons.drop(TILES)
            visibility = if (rest.isEmpty()) View.GONE else View.VISIBLE
            text = getString(R.string.whats_new_icons_more_fmt, rest.joinToString { names[it] })
        }
        findViewById<View>(R.id.whats_new_icons).visibility = View.VISIBLE

        val launcher = ApplyIconPack.detectApplyTarget(this) ?: return
        findViewById<View>(R.id.whats_new_icons_help).visibility = View.VISIBLE
        findViewById<TextView>(R.id.whats_new_refresh).apply {
            text = getString(R.string.whats_new_refresh_fmt, launcher.displayName)
            visibility = View.VISIBLE
            setOnClickListener {
                startActivity(
                    Intent(this@WhatsNewActivity, SettingsActivity::class.java)
                        .putExtra(SettingsActivity.EXTRA_REFRESH, true)
                )
                finish()
            }
        }
    }

    /**
     * A body row in Settings' voice: slate, data size, stacked rhythm —
     * written in code because the rows are runtime content off the manifest.
     */
    private fun bodyRow(text: String): TextView {
        val row = TextView(this)
        row.text = text
        row.setTextColor(ContextCompat.getColor(this, R.color.cb_slate))
        row.setTextSize(
            TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.cb_text_data)
        )
        row.setPadding(0, 0, 0, resources.getDimensionPixelSize(R.dimen.cb_space_sm))
        return row
    }

    override fun finish() {
        // Closed is seen, whichever way it closed: a process death between
        // show and dismiss must not re-narrate the same release. The once-
        // per-upgrade guarantee lives here rather than at the show site so
        // the Settings row can still re-open the sheet on purpose.
        Prefs.setWhatsNewSeen(this, BuildConfig.VERSION_CODE)
        super.finish()
    }

    private companion object {
        const val TILES = 5
    }
}
