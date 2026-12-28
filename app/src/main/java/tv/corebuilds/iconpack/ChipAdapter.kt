package tv.corebuilds.iconpack

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Horizontal category chips. Activated chip is the current filter.
 *
 * Selection is applied with targeted notifyItemChanged calls rather than
 * notifyDataSetChanged(). A full rebind here cancels the chip row's item
 * animations and drops focus from the chip the user just pressed — on a D-pad
 * that means the highlight vanishes on the press that was supposed to move it.
 */
class ChipAdapter(
    private val labels: List<String>,
    private val keys: List<String>,
    selected: String,
    private val onPick: (String) -> Unit
) : RecyclerView.Adapter<ChipAdapter.VH>() {

    private var selectedKey: String = selected

    // Where UP and DOWN go from a chip. item_chip.xml names the category row's
    // neighbours, the search field and the grid; Home's rail reuses the chip
    // for ALSO APPLIES TO, where those would leap across to the stage, so
    // that row names its own through [setVerticalEdges].
    private var upId = R.id.search
    private var downId = R.id.grid

    /**
     * Routes UP and DOWN from every chip of [list] to [up] and [down]
     * (View.NO_ID: the nearest view that way). Chips already bound take it
     * now, and chips bound later take it in [onBindViewHolder].
     */
    fun setVerticalEdges(list: RecyclerView, up: Int, down: Int) {
        upId = up
        downId = down
        for (i in 0 until list.childCount) {
            list.getChildAt(i).nextFocusUpId = up
            list.getChildAt(i).nextFocusDownId = down
        }
    }

    class VH(val view: TextView) : RecyclerView.ViewHolder(view)

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = keys[position].hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chip, parent, false) as TextView
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val key = keys[position]
        holder.view.text = labels[position]
        val selected = key == selectedKey
        holder.view.isActivated = selected
        holder.view.isSelected = selected
        holder.view.contentDescription = "${labels[position]}, filter${if (selected) ", selected" else ""}"
        holder.view.nextFocusUpId = upId
        holder.view.nextFocusDownId = downId
        holder.view.setOnClickListener { select(key) }
        holder.view.setOnKeyListener { view, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val direction = when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> 0
            }
            if (direction == 0) return@setOnKeyListener false
            val positionNow = holder.bindingAdapterPosition
            if (positionNow == RecyclerView.NO_POSITION) return@setOnKeyListener false
            val target = (view.parent as? RecyclerView)
                ?.layoutManager
                ?.findViewByPosition(positionNow + direction)
            if (target != null) {
                target.requestFocus()
                true
            } else {
                // Let Android handle the edge of the row normally. This keeps
                // the user from getting trapped in the chip strip.
                false
            }
        }
        holder.view.animate().cancel()
        holder.view.scaleX = 1f
        holder.view.scaleY = 1f

        // Read per-bind rather than per-adapter: Settings can flip this while
        // the grid is still in the back stack, and the chips rebind on return.
        val reduceMotion = Prefs.reduceMotion(holder.view.context)

        holder.view.setOnFocusChangeListener { view, focused ->
            val scale = if (focused) 1.04f else 1f
            view.animate().cancel()
            if (reduceMotion) {
                // Same end state, no tween. The focus ring still moves; only
                // the 140ms scale is skipped, which is the part that stutters
                // on a slow box.
                view.scaleX = scale
                view.scaleY = scale
            } else {
                view.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
    }

    override fun getItemCount() = keys.size

    /** Move the filter. Exposed so an empty state can offer "show all". */
    fun select(key: String) {
        if (mark(key)) onPick(key)
    }

    /** Light [key] without filtering; false when it already is. */
    fun mark(key: String): Boolean {
        if (key == selectedKey) return false
        val previous = keys.indexOf(selectedKey)
        selectedKey = key
        val next = keys.indexOf(key)
        if (previous >= 0) notifyItemChanged(previous)
        if (next >= 0) notifyItemChanged(next)
        return true
    }
}
