package org.snrkl.pebblealarm.stopwatch

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.databinding.ItemLapBinding

/**
 * Lap table rows, newest first.
 *
 * The fastest and slowest laps are highlighted, which is only meaningful once there is something
 * to compare: with fewer than two laps every row renders in the default colour.
 */
class LapAdapter : ListAdapter<Lap, LapAdapter.VH>(DIFF) {

    class VH(val binding: ItemLapBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemLapBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    /**
     * Submit laps with their standings resolved.
     *
     * Ranking happens here, once per list, rather than in onBindViewHolder: a new split can change
     * an older row's standing, and a row whose data looks unchanged is never rebound.
     */
    fun submitLaps(laps: List<Lap>) {
        // Highlighting a single lap as both best and worst tells the user nothing.
        if (laps.size < 2) {
            submitList(laps.map { it.copy(rank = LapRank.NONE) })
            return
        }
        val fastest = laps.minOf { it.split }
        val slowest = laps.maxOf { it.split }
        submitList(laps.map {
            it.copy(
                rank = when {
                    it.split == fastest -> LapRank.FASTEST
                    it.split == slowest -> LapRank.SLOWEST
                    else                -> LapRank.NONE
                }
            )
        })
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val lap = getItem(position)
        val ctx = holder.itemView.context

        val colour = when (lap.rank) {
            LapRank.FASTEST -> ContextCompat.getColor(ctx, R.color.lap_fastest)
            LapRank.SLOWEST -> ContextCompat.getColor(ctx, R.color.lap_slowest)
            LapRank.NONE    -> ContextCompat.getColor(ctx, R.color.alarm_time)
        }

        with(holder.binding) {
            lapIndex.text = ctx.getString(R.string.stopwatch_lap_index, lap.index)
            lapSplit.text = formatLapTime(lap.split)
            lapTotal.text = formatLapTime(lap.total)
            lapIndex.setTextColor(colour)
            lapSplit.setTextColor(colour)
            lapTotal.setTextColor(colour)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Lap>() {
            override fun areItemsTheSame(a: Lap, b: Lap) = a.index == b.index
            override fun areContentsTheSame(a: Lap, b: Lap) = a == b
        }
    }
}
