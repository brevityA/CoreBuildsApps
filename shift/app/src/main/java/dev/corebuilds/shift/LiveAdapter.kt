package dev.corebuilds.shift

import android.graphics.BitmapFactory
import android.graphics.Rect
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Rows of the live-wallpaper browser: bundled poster thumb, title, spec, and
 * [Preview] + [Download] buttons. Per-position state so RecyclerView reuse
 * never mislabels an item.
 *
 * The row has one line under its title: what the loop is, or how its download
 * is going.
 *
 * Focus motion lives in [RowMotion]. Note that the *row* is never focusable —
 * the two buttons are — so the card's focused appearance is driven from the
 * children's focus listeners rather than from a state selector, which would
 * never see `state_focused` on the parent.
 */
class LiveAdapter(
    private var items: List<LiveEntry>,
    private val onDownload: (LiveEntry, Int, QualityTier) -> Unit,
    private val onPreview: (LiveEntry) -> Unit,
    /** Up from the first row. */
    private val onLeaveTop: () -> Unit,
) : RecyclerView.Adapter<LiveAdapter.Holder>() {

    private var quality: QualityTier = QualityTier.HD_1080

    init {
        // The list can be replaced while someone is on a row; ids let the
        // RecyclerView put focus back on the same loop.
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items[position].url1080p.hashCode().toLong()

    private var list: RecyclerView? = null

    private val statuses = HashMap<Int, String>()
    private val saved = HashSet<Int>()
    private val busy = HashSet<Int>()
    private val retrying = HashSet<Int>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val card: View = view.findViewById(R.id.card)
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val title: TextView = view.findViewById(R.id.title)
        val spec: TextView = view.findViewById(R.id.spec)
        val btnPreview: Button = view.findViewById(R.id.btn_preview)
        val btnDownload: Button = view.findViewById(R.id.btn_download)

        val motion = RowMotion(card, thumb)

        init {
            view.findViewById<View>(R.id.thumb_frame).clipToOutline = true
            // Either button holding focus means "this row is the active one".
            // Posting defers the read until focus has actually settled, so
            // moving between the two buttons in a row doesn't flicker the card.
            val listener = View.OnFocusChangeListener { _, hasFocus ->
                view.post {
                    // The list only brings the button into view; bring the row.
                    if (hasFocus) view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height))
                    motion.setFocused(btnPreview.hasFocus() || btnDownload.hasFocus())
                }
            }
            btnPreview.onFocusChangeListener = listener
            btnDownload.onFocusChangeListener = listener
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_live, parent, false)).also { row ->
            row.btnPreview.setOnKeyListener { _, key, event ->
                event.action == KeyEvent.ACTION_DOWN && moveRow(row, download = false, key)
            }
            row.btnDownload.setOnKeyListener { _, key, event ->
                event.action == KeyEvent.ACTION_DOWN && moveRow(row, download = true, key)
            }
        }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val ctx = holder.itemView.context

        holder.title.text = item.displayTitle
        bindState(holder, position)

        holder.thumb.setImageDrawable(null)
        holder.thumb.tag = item.thumbAsset ?: item.thumbUrl
        item.thumbAsset?.let { asset ->
            try {
                ctx.assets.open(asset).use { stream ->
                    holder.thumb.setImageBitmap(BitmapFactory.decodeStream(stream))
                }
            } catch (_: Exception) {
                // Leave the placeholder; the title still identifies the row.
            }
        } ?: item.thumbUrl?.let { url ->
            RemoteThumbLoader.load(ctx, url) { loadedUrl, bitmap ->
                if (holder.thumb.tag == loadedUrl && bitmap != null) {
                    holder.thumb.setImageBitmap(bitmap)
                }
            }
        }

        // Snap, don't animate: a recycled row must not replay a focus enter.
        holder.motion.setFocused(
            holder.btnPreview.hasFocus() || holder.btnDownload.hasFocus(),
            animate = false,
        )

        holder.btnPreview.setOnClickListener { onPreview(item) }

        holder.btnDownload.setOnClickListener {
            if (position !in saved && position !in busy) onDownload(item, position, quality)
        }
    }

    /**
     * The line under the title and the Download button. While a loop is
     * downloading, and once it is saved, the button stays enabled and ignores
     * OK: switching it off under the cursor would throw focus into the menu.
     */
    private fun bindState(holder: Holder, position: Int) {
        val ctx = holder.itemView.context
        val item = items[position]
        val status = statuses[position].orEmpty()
        holder.spec.text = status.ifEmpty { ctx.getString(item.specLabel) }
        holder.spec.setTextColor(
            ctx.getColor(if (status.isEmpty()) R.color.cb_text_secondary else R.color.cb_signal),
        )

        val settled = position in saved || position in busy
        val tierAvailable = item.hasTier(quality)
        holder.btnDownload.isEnabled = settled || (item.mediaAvailable && tierAvailable)
        holder.btnDownload.setTextColor(
            ctx.getColorStateList(if (settled) R.color.btn_text else R.color.download_text),
        )
        holder.btnDownload.setText(
            when {
                position in saved -> R.string.saved
                position in busy -> R.string.downloading
                !item.mediaAvailable -> R.string.preview_only
                !tierAvailable -> R.string.quality_unavailable
                position in retrying -> R.string.retry
                else -> R.string.download
            }.let { if (it == R.string.quality_unavailable) ctx.getString(it, quality.label) else ctx.getString(it) },
        )
    }

    override fun onViewRecycled(holder: Holder) {
        // Animators hold hard references to their targets; a recycled row that
        // is still sweeping will keep painting into whatever it gets rebound to.
        holder.motion.release()
        super.onViewRecycled(holder)
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        list = recyclerView
    }

    /**
     * Up and Down go to the next row, which the list may not have drawn yet
     * while the key is held. Android's own search then finds the nearest button
     * it can see, in the menu, so the next row is looked up by position.
     */
    private fun moveRow(from: Holder, download: Boolean, keyCode: Int): Boolean {
        val step = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> 1
            KeyEvent.KEYCODE_DPAD_UP -> -1
            else -> return false
        }
        val position = from.bindingAdapterPosition
        val target = position + step
        when {
            position == RecyclerView.NO_POSITION || target >= items.size -> Unit
            target < 0 -> onLeaveTop()
            !focusRow(target, download) -> {
                list?.scrollToPosition(target)
                list?.post { focusRow(target, download) }
            }
        }
        return true
    }

    private fun focusRow(position: Int, download: Boolean): Boolean {
        val holder = list?.findViewHolderForAdapterPosition(position) as? Holder ?: return false
        return (download && holder.btnDownload.requestFocus()) || holder.btnPreview.requestFocus()
    }

    /** Replace the visible catalog when a remote content feed arrives. */
    fun submit(next: List<LiveEntry>) {
        if (next == items) return
        items = next
        notifyDataSetChanged()
    }

    fun setQuality(next: QualityTier) {
        if (quality == next) return
        quality = next
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    fun setStatus(position: Int, text: String) {
        statuses[position] = text
        notifyItemChanged(position, PAYLOAD_STATUS)
    }

    fun markBusy(position: Int) {
        busy.add(position)
        retrying.remove(position)
        statuses[position] = ""
        notifyItemChanged(position, PAYLOAD_STATUS)
    }

    fun markSaved(position: Int, text: String) {
        saved.add(position)
        busy.remove(position)
        retrying.remove(position)
        statuses[position] = text
        notifyItemChanged(position, PAYLOAD_STATUS)
    }

    fun markFailed(position: Int, text: String) {
        busy.remove(position)
        retrying.add(position)
        statuses[position] = text
        notifyItemChanged(position, PAYLOAD_STATUS)
    }

    /**
     * Partial rebind for status changes.
     *
     * Without this, a full [onBindViewHolder] during a download tears down and
     * rebuilds the row — which drops focus and kills the focus animation
     * mid-flight, exactly when the user is watching it. Payload binds touch
     * only the text.
     */
    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_STATUS)) {
            bindState(holder, position)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    private companion object {
        const val PAYLOAD_STATUS = "status"
    }
}
