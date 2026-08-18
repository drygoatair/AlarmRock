package org.snrkl.pebblealarm.ui

import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import org.snrkl.pebblealarm.R

/**
 * Swipe-to-delete (and optional drag-to-reorder) for any list in the app.
 *
 * Lives in one place on purpose. Deleting used to be a swipe on the Alarm list but a trash icon on
 * Timer and World clock; making them consistent by copying the swipe code into three fragments
 * would have left three copies to drift apart again. Every list now gets the identical red reveal
 * panel, trash glyph and swipe threshold from here.
 *
 * @param onDelete   receives the adapter position of the swiped row.
 * @param onMove     supplied only by lists that can be re-ordered; when null, dragging is off.
 */
fun attachRowGestures(
    recycler: RecyclerView,
    onDelete: (position: Int) -> Unit,
    onMove: ((from: Int, to: Int) -> Unit)? = null
) {
    val context = recycler.context
    val bgPaint = Paint().apply { color = 0xFFD32F2F.toInt() }
    val deleteIcon = ContextCompat.getDrawable(context, R.drawable.ic_delete)!!
    val density = context.resources.displayMetrics.density
    val iconSizePx = (28 * density).toInt()
    val iconPadPx = (20 * density).toInt()

    val dragDirs = if (onMove != null) ItemTouchHelper.UP or ItemTouchHelper.DOWN else 0

    val callback = object : ItemTouchHelper.SimpleCallback(dragDirs, ItemTouchHelper.RIGHT) {

        override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder) = 0.6f

        override fun onMove(
            rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder
        ): Boolean {
            val move = onMove ?: return false
            move(vh.bindingAdapterPosition, target.bindingAdapterPosition)
            return true
        }

        override fun isLongPressDragEnabled() = onMove != null

        override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
            val pos = viewHolder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) onDelete(pos)
        }

        override fun onChildDraw(
            c: Canvas, recyclerView: RecyclerView,
            viewHolder: RecyclerView.ViewHolder,
            dX: Float, dY: Float, actionState: Int, isCurrentlyActive: Boolean
        ) {
            if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && dX > 0f) {
                val item = viewHolder.itemView

                // Red background fills the revealed area
                c.drawRect(
                    item.left.toFloat(), item.top.toFloat(),
                    item.left + dX, item.bottom.toFloat(),
                    bgPaint
                )

                // Trash icon — centred vertically, pinned to left with padding
                val iconTop = item.top + (item.height - iconSizePx) / 2
                val iconLeft = item.left + iconPadPx
                if (dX > iconSizePx + iconPadPx) {
                    deleteIcon.setBounds(iconLeft, iconTop, iconLeft + iconSizePx, iconTop + iconSizePx)
                    deleteIcon.draw(c)
                }
            }
            super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
        }
    }
    ItemTouchHelper(callback).attachToRecyclerView(recycler)
}
