package org.snrkl.pebblealarm.clock

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import org.snrkl.pebblealarm.databinding.ItemWorldClockBinding
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * World-clock rows.
 *
 * Like the timer list, the live figures are refreshed by [refreshVisible] on the fragment's tick
 * rather than by re-submitting the list, so a ticking clock does not churn the RecyclerView.
 */
class WorldClockAdapter : ListAdapter<String, WorldClockAdapter.VH>(DIFF) {

    class VH(val binding: ItemWorldClockBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemWorldClockBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val zoneId = getItem(position)
        holder.binding.clockCity.text = zoneDisplayName(zoneId)
        bindLive(holder, zoneId)
    }

    fun refreshVisible(recycler: RecyclerView) {
        for (i in 0 until recycler.childCount) {
            val holder = recycler.getChildViewHolder(recycler.getChildAt(i)) as? VH ?: continue
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION || pos >= itemCount) continue
            bindLive(holder, getItem(pos))
        }
    }

    private fun bindLive(holder: VH, zoneId: String) {
        val zone = runCatching { ZoneId.of(zoneId) }.getOrNull() ?: return
        val now = ZonedDateTime.now(zone)
        val here = ZonedDateTime.now()
        holder.binding.clockTime.text = formatClock(now.hour, now.minute)
        // Offsets are read at the current instant for both zones, so DST on either side is
        // already reflected — deriving this from a zone's raw offset would be wrong half the year.
        val relative = offsetDescription(
            localOffsetSeconds = here.offset.totalSeconds,
            zoneOffsetSeconds = now.offset.totalSeconds
        )
        // Absolute offset first because that is how people quote a zone ("Brisbane is GMT+10"),
        // then how it relates to where the user actually is.
        holder.binding.clockOffset.text =
            "${gmtOffsetLabel(now.offset.totalSeconds)} · $relative"
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<String>() {
            override fun areItemsTheSame(a: String, b: String) = a == b
            override fun areContentsTheSame(a: String, b: String) = a == b
        }
    }
}
