package tv.corebuilds.iconpack

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView

/**
 * One glyph tile in the in-app browser: the card carries the mark, and the
 * name lives in the inspector and the content description.
 *
 * Updates go through DiffUtil. The grid holds the whole catalogue — 943 icons
 * at 1.8.20 — and every search keystroke used to rebind all of them, which also
 * dropped focus from any tile inside the grid and cancelled in-flight item
 * animations.
 */
class IconAdapter(
    private var items: List<IconItem>,
    private var showBanners: Boolean = false,
    private val onActivate: (IconItem) -> Unit
) : RecyclerView.Adapter<IconAdapter.VH>() {

    // Resource lookup is relatively expensive on lower-memory TV sticks. The
    // grid rebinds frequently while filtering, so resolve each drawable once.
    private val resourceIds = HashMap<String, Int>()

    data class IconItem(
        val drawable: String,
        val name: String,
        val category: String,
        /** The Home filter it sits under: R.array.icon_groups. */
        val group: String = category,
        /** Added or redrawn recently: what the New filter lists. */
        val fresh: Boolean = false,
        /** Other names the search answers to, joined with "|": R.array.icon_aliases. */
        val aliases: String = ""
    ) {
        /** Its names as the search compares them, worked out on the first search. */
        val searchKey by lazy(LazyThreadSafetyMode.NONE) { IconSearch.Key(name, aliases) }

        /**
         * An alternate (`<icon>_alt`, tools/alternates.py): extra art for an
         * app the grid already counts, listed straight after it so a launcher
         * picker offers both. A tile, never a count.
         */
        val alternate: Boolean get() = ALTERNATE.containsMatchIn(drawable)

        /** The app this tile is art for: itself, or an alternate's icon. */
        val app: String get() = drawable.replace(ALTERNATE, "")

        companion object {
            /** `<icon>_alt`, `<icon>_alt2`, ... — tools/alternates.ALT_RE. */
            val ALTERNATE = Regex("_alt\\d*$")
        }
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.icon_image)
        val onTv: View = view.findViewById(R.id.icon_on_tv)
    }

    /** The list currently on screen, filtered. The bumper skips walk this. */
    fun current(): List<IconItem> = items

    init {
        // Stable ids let RecyclerView keep the focused view across a diff,
        // which is what stops the D-pad highlight jumping on filter.
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items[position].drawable.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_icon, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val ctx = holder.image.context
        val drawableName = if (showBanners) "${item.drawable}_banner" else item.drawable
        val id = resourceIds.getOrPut(drawableName) {
            ctx.resources.getIdentifier(drawableName, "drawable", ctx.packageName)
        }
        if (id != 0) holder.image.setImageResource(id)
        // The tile is glyph-only by design; the name is spoken, not printed.
        // Recycled views carry the previous row's tick, so this is set on every
        // bind rather than only when true.
        val matched = item.app in onTv
        holder.onTv.visibility = if (matched) View.VISIBLE else View.GONE
        // The tick is decorative in the tree (importantForAccessibility=no), so
        // what it says is spoken here instead.
        val shape = if (showBanners) "banner" else "glyph"
        holder.itemView.contentDescription =
            "${item.name}, $shape${if (matched) ", on this TV" else ""}"
        holder.itemView.isFocusable = true
        holder.itemView.setOnClickListener { onActivate(item) }

        // A TV cursor should feel attached to the tile, not blink between
        // positions. Reset recycled views first, then use a short scale and
        // elevation lift that is easy to track with peripheral vision.
        holder.itemView.animate().cancel()
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.itemView.elevation = 0f
        holder.itemView.setOnFocusChangeListener { view, focused ->
            view.animate().cancel()
            view.animate()
                .scaleX(if (focused) 1.035f else 1f)
                .scaleY(if (focused) 1.035f else 1f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            view.animate()
                .translationZ(if (focused) 8f else 0f)
                .setDuration(160L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    override fun getItemCount() = items.size

    /** Used by the activity to restore the focused icon after filtering. */
    fun itemAt(position: Int): IconItem? = items.getOrNull(position)

    fun setShowBanners(show: Boolean) {
        if (showBanners != show) {
            showBanners = show
            notifyItemRangeChanged(0, items.size)
        }
    }

    /** Apps on this TV whose icon applies, by drawable: their tiles carry a tick. */
    private var onTv: Set<String> = emptySet()

    fun setOnTv(apps: Set<String>) {
        if (onTv == apps) return
        val changed = (onTv - apps) + (apps - onTv)
        onTv = apps
        items.forEachIndexed { i, item -> if (item.app in changed) notifyItemChanged(i) }
    }

    fun submit(next: List<IconItem>) {
        val previous = items
        // detectMoves = false, and it is not a shortcut: a filter is an
        // order-preserving subset of the catalogue, so no item ever changes
        // position relative to another and a move can never be reported. The
        // single-argument overload turns move detection on, which costs a
        // second pass over the matched items on every keystroke of a 943 icon
        // search to compute something that is always empty.
        val result = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = previous.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(old: Int, new: Int) =
                previous[old].drawable == next[new].drawable
            override fun areContentsTheSame(old: Int, new: Int) =
                previous[old] == next[new]
        }, false)
        items = next
        result.dispatchUpdatesTo(this)
    }
}
