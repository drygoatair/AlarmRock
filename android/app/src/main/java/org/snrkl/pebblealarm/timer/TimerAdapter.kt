package org.snrkl.pebblealarm.timer

import android.graphics.Color
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.data.AlarmIcons
import org.snrkl.pebblealarm.databinding.ItemTimerBinding

/**
 * Timer cards.
 *
 * The countdown text and ring are refreshed by [refreshVisible] on the fragment's redraw tick
 * rather than by re-submitting the list: rebinding every frame would fight the RecyclerView and
 * interrupt button ripples. The list itself only changes when a timer is added, removed, or
 * changes state.
 */
class TimerAdapter(
    private val onToggle: (Timer) -> Unit,
    private val onReset: (Timer) -> Unit,
    private val onAddMinute: (Timer) -> Unit,
    private val onDismiss: (Timer) -> Unit,
    private val onPickSound: (Timer) -> Unit,
    private val onEdit: (Timer) -> Unit,
    private val onPickIcon: (Timer) -> Unit
) : ListAdapter<Timer, TimerAdapter.VH>(DIFF) {

    class VH(val binding: ItemTimerBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemTimerBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val timer = getItem(position)
        with(holder.binding) {
            timerLabel.text = timer.label.ifBlank { defaultTimerLabel(timer.durationMs) }
            timerIcon.text = AlarmIcons.forIndex(timer.iconIndex).emoji
            // Tapping the icon changes just the icon; tapping the label opens the full editor —
            // the same split the alarm cards use, so the two lists behave alike.
            timerIcon.setOnClickListener { onPickIcon(timer) }
            timerLabel.setOnClickListener { onEdit(timer) }

            // While a timer is going off, the big button must be the one that silences it.
            // Offering only pause/reset left the user with nothing that reads as "stop this".
            val firing = timer.state == TimerState.EXPIRED
            btnToggle.setImageResource(
                when {
                    firing -> R.drawable.ic_timer_dismiss
                    timer.state == TimerState.RUNNING -> R.drawable.ic_stopwatch_pause
                    else -> R.drawable.ic_stopwatch_play
                }
            )
            btnToggle.contentDescription = root.context.getString(
                when {
                    firing -> R.string.timer_dismiss
                    timer.state == TimerState.RUNNING -> R.string.timer_pause
                    else -> R.string.timer_start
                }
            )

            // Green while counting, amber when held, red once it has gone off.
            timerDot.background.setTint(
                when (timer.state) {
                    TimerState.RUNNING -> Color.parseColor("#4CAF50")
                    TimerState.PAUSED  -> Color.parseColor("#FF9800")
                    TimerState.EXPIRED -> Color.parseColor("#D32F2F")
                }
            )

            btnToggle.setOnClickListener { if (firing) onDismiss(timer) else onToggle(timer) }
            btnReset.setOnClickListener { onReset(timer) }
            // Label follows the configured default so the button never lies about what it adds.
            btnAddMinute.text = root.context.getString(
                R.string.timer_add_time, formatRemaining(TimerSettings.addMs(root.context))
            )
            btnAddMinute.setOnClickListener { onAddMinute(timer) }
            btnSound.setOnClickListener { onPickSound(timer) }
            // Filled icon when this timer overrides the app default, outline when it inherits.
            btnSound.alpha = if (timer.ringtoneUri.isNotBlank()) 1f else 0.45f

            bindCountdown(holder, timer)
        }
    }

    /** Update just the live figures on every attached card. */
    fun refreshVisible(recycler: RecyclerView) {
        for (i in 0 until recycler.childCount) {
            val holder = recycler.getChildViewHolder(recycler.getChildAt(i)) as? VH ?: continue
            val pos = holder.bindingAdapterPosition
            if (pos == RecyclerView.NO_POSITION || pos >= itemCount) continue
            bindCountdown(holder, getItem(pos))
        }
    }

    private fun bindCountdown(holder: VH, timer: Timer) {
        val now = SystemClock.elapsedRealtime()
        with(holder.binding) {
            timerRemaining.text =
                if (timer.state == TimerState.EXPIRED) root.context.getString(R.string.timer_expired)
                else formatRemaining(timer.remainingAt(now))
            timerRing.remaining = timer.remainingFractionAt(now)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<Timer>() {
            override fun areItemsTheSame(a: Timer, b: Timer) = a.id == b.id
            // Deliberately ignores the live countdown — only structural changes rebind.
            override fun areContentsTheSame(a: Timer, b: Timer) =
                a.label == b.label && a.state == b.state &&
                a.durationMs == b.durationMs && a.colourIndex == b.colourIndex &&
                a.ringtoneUri == b.ringtoneUri && a.iconIndex == b.iconIndex
        }
    }
}
