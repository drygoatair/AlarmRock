package org.snrkl.pebblealarm.ui

import android.content.res.ColorStateList
import android.media.RingtoneManager
import android.net.Uri
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import org.snrkl.pebblealarm.alarm.AlarmScheduler
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.data.AlarmIcons
import org.snrkl.pebblealarm.data.RepeatFrequency
import org.snrkl.pebblealarm.data.VibrationPattern
import org.snrkl.pebblealarm.databinding.ItemAlarmBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class AlarmAdapter(
    private val onUpdate: (Alarm) -> Unit,
    private val onDelete: (Alarm) -> Unit,
    private val onDuplicate: (Alarm) -> Unit,
    private val onPickRingtone: (Alarm) -> Unit,
    private val onExpand: (position: Int) -> Unit = {}
) : ListAdapter<Alarm, AlarmAdapter.ViewHolder>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<Alarm>() {
            override fun areItemsTheSame(a: Alarm, b: Alarm) = a.id == b.id
            override fun areContentsTheSame(a: Alarm, b: Alarm) = a == b
        }
        private val DAY_BITS = intArrayOf(Alarm.MON, Alarm.TUE, Alarm.WED, Alarm.THU, Alarm.FRI, Alarm.SAT, Alarm.SUN)
    }

    var expandedId: Int? = null

    /** Remembers the last non-ONCE (frequency, parity) per alarm so repeat toggle can restore it. */
    private val lastNonOnceFrequency = mutableMapOf<Int, Pair<RepeatFrequency, Int>>()

    inner class ViewHolder(private val binding: ItemAlarmBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private val dayViews: List<TextView> = listOf(
            binding.dayMon, binding.dayTue, binding.dayWed, binding.dayThu,
            binding.dayFri, binding.daySat, binding.daySun
        )
        private val dayDots: List<View> = listOf(
            binding.dotMon, binding.dotTue, binding.dotWed, binding.dotThu,
            binding.dotFri, binding.dotSat, binding.dotSun
        )

        fun bind(alarm: Alarm) {
            bindCollapsed(alarm)
            bindExpandedSection(alarm)
            setExpanded(alarm.id == expandedId, animate = false)
        }

        private fun bindCollapsed(alarm: Alarm) {
            // Card background using M3 colour roles
            val enabledBg = MaterialColors.getColor(
                binding.root, com.google.android.material.R.attr.colorPrimaryContainer, 0)
            val disabledBg = MaterialColors.getColor(
                binding.root, com.google.android.material.R.attr.colorSurfaceVariant, 0)
            binding.cardAlarm.setCardBackgroundColor(if (alarm.enabled) enabledBg else disabledBg)

            val icon = AlarmIcons.forIndex(alarm.iconIndex)
            binding.textIconHeader.text = icon.emoji
            binding.textIconHeader.setOnClickListener {
                showSingleChoice("Alarm icon", AlarmIcons.ALL.map { it.displayLabel }, alarm.iconIndex) { idx ->
                    onUpdate(alarm.copy(iconIndex = idx))
                }
            }
            binding.textLabel.text = alarm.label.ifBlank { "" }
            binding.textLabel.setOnClickListener { showLabelDialog(alarm) }

            binding.textTime.text = alarm.displayTime()
            binding.textTime.setOnClickListener { showTimePicker(alarm) }

            binding.switchEnabled.setOnCheckedChangeListener(null)
            binding.switchEnabled.isChecked = alarm.enabled
            binding.switchEnabled.setOnCheckedChangeListener { _, checked ->
                onUpdate(alarm.copy(enabled = checked))
            }

            binding.rowHeader.setOnClickListener { toggleExpand(alarm) }
            binding.imgChevron.setOnClickListener { toggleExpand(alarm) }
            // Tapping blank card area collapses (but doesn't expand — expansion is via header)
            binding.cardAlarm.setOnClickListener { if (alarm.id == expandedId) toggleExpand(alarm) }

            val primaryColor = MaterialColors.getColor(
                binding.root, com.google.android.material.R.attr.colorPrimary, 0)

            dayViews.forEachIndexed { i, tv ->
                val bit = DAY_BITS[i]
                setDayCircle(tv, (alarm.activeDays and bit) != 0)
                tv.setOnClickListener {
                    val newDays = alarm.activeDays xor bit
                    if (newDays == 0 && alarm.repeatFrequency != RepeatFrequency.ONCE) {
                        Toast.makeText(tv.context, "Select at least one day", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    onUpdate(alarm.copy(activeDays = newDays))
                }
            }

            // Fortnightly dots: show below active day chips; gravity encodes this-week vs next-week
            val isFortnightly = alarm.repeatFrequency == RepeatFrequency.FORTNIGHTLY
            if (isFortnightly) {
                val nextTrigger = AlarmScheduler.nextTriggerTime(alarm)
                val daysAway = (nextTrigger - System.currentTimeMillis()) / (24 * 60 * 60 * 1000L)
                val dotGravity = if (daysAway <= 7) Gravity.START else Gravity.END
                dayDots.forEachIndexed { i, dot ->
                    val active = (alarm.activeDays and DAY_BITS[i]) != 0
                    dot.visibility = if (active) View.VISIBLE else View.GONE
                    if (active) {
                        dot.backgroundTintList = ColorStateList.valueOf(primaryColor)
                        val lp = dot.layoutParams as LinearLayout.LayoutParams
                        lp.gravity = dotGravity
                        dot.layoutParams = lp
                    }
                }
            } else {
                dayDots.forEach { it.visibility = View.GONE }
            }

            // Track last non-ONCE (frequency, parity) for the repeat toggle
            if (alarm.repeatFrequency != RepeatFrequency.ONCE) {
                lastNonOnceFrequency[alarm.id] = Pair(alarm.repeatFrequency, alarm.fortnightlyParity)
            }

            // Repeat toggle button
            val isRepeating = alarm.repeatFrequency != RepeatFrequency.ONCE
            binding.btnRepeat.imageTintList = ColorStateList.valueOf(
                if (isRepeating) primaryColor else 0xFF888888.toInt())
            binding.btnRepeat.alpha = if (isRepeating) 1.0f else 0.38f
            binding.btnRepeat.setOnClickListener {
                if (alarm.repeatFrequency == RepeatFrequency.ONCE) {
                    val (restoredFreq, restoredParity) = lastNonOnceFrequency[alarm.id]
                        ?: Pair(RepeatFrequency.WEEKLY, 0)
                    onUpdate(alarm.copy(repeatFrequency = restoredFreq, fortnightlyParity = restoredParity))
                } else {
                    lastNonOnceFrequency[alarm.id] = Pair(alarm.repeatFrequency, alarm.fortnightlyParity)
                    onUpdate(alarm.copy(repeatFrequency = RepeatFrequency.ONCE))
                }
            }

            // Next-fire text
            binding.textNextFire.text = formatNextFire(alarm)
        }

        private fun bindExpandedSection(alarm: Alarm) {
            // Sound row
            binding.switchSound.setOnCheckedChangeListener(null)
            binding.switchSound.isChecked = alarm.soundEnabled
            binding.switchSound.setOnCheckedChangeListener { _, checked ->
                if (!checked && !alarm.phoneVibrateEnabled && !alarm.watchVibrateEnabled && !alarm.watchSoundEnabled) {
                    Toast.makeText(binding.root.context,
                        "At least one alert (phone or watch) must be on", Toast.LENGTH_SHORT).show()
                    binding.switchSound.isChecked = true
                    return@setOnCheckedChangeListener
                }
                onUpdate(alarm.copy(soundEnabled = checked))
            }
            binding.textRingtone.text = if (alarm.ringtoneUri.isBlank()) "Default alarm"
            else try {
                val uri = Uri.parse(alarm.ringtoneUri)
                RingtoneManager.getRingtone(binding.root.context, uri)?.getTitle(binding.root.context) ?: "Custom"
            } catch (_: Exception) { "Custom" }
            binding.textRingtone.isSelected = true   // enables marquee scrolling
            binding.textRingtone.setOnClickListener { onPickRingtone(alarm) }

            // Phone vibrate row
            binding.switchPhoneVibrate.setOnCheckedChangeListener(null)
            binding.switchPhoneVibrate.isChecked = alarm.phoneVibrateEnabled
            binding.switchPhoneVibrate.setOnCheckedChangeListener { _, checked ->
                if (!checked && !alarm.soundEnabled && !alarm.watchVibrateEnabled && !alarm.watchSoundEnabled) {
                    Toast.makeText(binding.root.context,
                        "At least one alert (phone or watch) must be on", Toast.LENGTH_SHORT).show()
                    binding.switchPhoneVibrate.isChecked = true
                    return@setOnCheckedChangeListener
                }
                onUpdate(alarm.copy(phoneVibrateEnabled = checked))
            }
            binding.textPhonePattern.text = alarm.phoneVibratePattern.displayName
            binding.textPhonePattern.setOnClickListener {
                showSingleChoice("Phone vibrate pattern",
                    VibrationPattern.entries.map { it.displayName },
                    alarm.phoneVibratePattern.ordinal) { idx ->
                    onUpdate(alarm.copy(phoneVibratePattern = VibrationPattern.entries[idx]))
                }
            }

            // Watch vibrate row
            binding.switchWatchVibrate.setOnCheckedChangeListener(null)
            binding.switchWatchVibrate.isChecked = alarm.watchVibrateEnabled
            binding.switchWatchVibrate.setOnCheckedChangeListener { _, checked ->
                if (!checked && !alarm.soundEnabled && !alarm.phoneVibrateEnabled && !alarm.watchSoundEnabled) {
                    Toast.makeText(binding.root.context,
                        "At least one alert (phone or watch) must be on", Toast.LENGTH_SHORT).show()
                    binding.switchWatchVibrate.isChecked = true
                    return@setOnCheckedChangeListener
                }
                onUpdate(alarm.copy(watchVibrateEnabled = checked))
            }
            binding.textWatchPattern.text = alarm.watchVibratePattern.displayName
            binding.textWatchPattern.setOnClickListener {
                showSingleChoice("Watch vibrate pattern",
                    VibrationPattern.entries.map { it.displayName },
                    alarm.watchVibratePattern.ordinal) { idx ->
                    onUpdate(alarm.copy(watchVibratePattern = VibrationPattern.entries[idx]))
                }
            }

            // Watch sound row (Casio-style beep)
            binding.switchWatchSound.setOnCheckedChangeListener(null)
            binding.switchWatchSound.isChecked = alarm.watchSoundEnabled
            binding.switchWatchSound.setOnCheckedChangeListener { _, checked ->
                if (!checked && !alarm.soundEnabled && !alarm.phoneVibrateEnabled && !alarm.watchVibrateEnabled) {
                    Toast.makeText(binding.root.context,
                        "At least one alert (phone or watch) must be on", Toast.LENGTH_SHORT).show()
                    binding.switchWatchSound.isChecked = true
                    return@setOnCheckedChangeListener
                }
                onUpdate(alarm.copy(watchSoundEnabled = checked))
            }

            // Watch can stop row
            binding.switchWatchCanStop.setOnCheckedChangeListener(null)
            binding.switchWatchCanStop.isChecked = alarm.watchCanStop
            binding.switchWatchCanStop.setOnCheckedChangeListener { _, checked ->
                onUpdate(alarm.copy(watchCanStop = checked))
            }

            // Icon row
            val currentIcon = AlarmIcons.forIndex(alarm.iconIndex)
            binding.textIconPreview.text = currentIcon.emoji
            binding.textIconName.text = currentIcon.name
            binding.textIconName.setOnClickListener {
                showSingleChoice(
                    "Alarm icon",
                    AlarmIcons.ALL.map { it.displayLabel },
                    alarm.iconIndex
                ) { idx -> onUpdate(alarm.copy(iconIndex = idx)) }
            }

            // Repeat frequency
            binding.textRepeatFrequency.text = fortnightlyLabel(alarm)
            binding.textRepeatFrequency.setOnClickListener { showRepeatPicker(alarm) }

            // Snooze duration — NumberPicker roller
            binding.textSnoozeDuration.text = "${alarm.snoozeDuration} min"
            binding.textSnoozeDuration.setOnClickListener { showSnoozePicker(alarm) }

            // Action buttons
            binding.btnDelete.setOnClickListener { onDelete(alarm) }
            binding.btnDuplicate.setOnClickListener { onDuplicate(alarm) }
        }

        private fun toggleExpand(alarm: Alarm) {
            val expand = alarm.id != expandedId
            if (expand) {
                // Collapse the previously expanded card (without animation — it may be off-screen)
                val prevId = expandedId
                expandedId = alarm.id
                if (prevId != null) {
                    val prevPos = currentList.indexOfFirst { it.id == prevId }
                    if (prevPos >= 0) notifyItemChanged(prevPos)
                }
                val pos = currentList.indexOfFirst { it.id == alarm.id }
                if (pos >= 0) onExpand(pos)
            } else {
                expandedId = null
            }
            setExpanded(expand, animate = true)
        }

        private fun setExpanded(expanded: Boolean, animate: Boolean) {
            binding.sectionExpanded.visibility = if (expanded) View.VISIBLE else View.GONE
            val rot = if (expanded) 180f else 0f
            if (animate) binding.imgChevron.animate().rotation(rot).setDuration(200).start()
            else binding.imgChevron.rotation = rot
        }

        private fun setDayCircle(tv: TextView, active: Boolean) {
            tv.setBackgroundResource(
                if (active) org.snrkl.pebblealarm.R.drawable.day_circle_selected
                else org.snrkl.pebblealarm.R.drawable.day_circle_unselected
            )
            if (active) {
                val primaryColor = MaterialColors.getColor(
                    tv, com.google.android.material.R.attr.colorPrimary, 0)
                tv.backgroundTintList = ColorStateList.valueOf(primaryColor)
                tv.setTextColor(0xFFFFFFFF.toInt())
            } else {
                tv.backgroundTintList = null
                tv.setTextColor(0xFFAAAAAA.toInt())
            }
        }

        private fun formatNextFire(alarm: Alarm): String {
            val triggerMs = AlarmScheduler.nextTriggerTime(alarm)
            val cal = Calendar.getInstance().apply { timeInMillis = triggerMs }
            val today = Calendar.getInstance()
            val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
            val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            val dateFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
            val sameDay = cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) &&
                          cal.get(Calendar.YEAR) == today.get(Calendar.YEAR)
            val isTomorrow = cal.get(Calendar.DAY_OF_YEAR) == tomorrow.get(Calendar.DAY_OF_YEAR) &&
                             cal.get(Calendar.YEAR) == tomorrow.get(Calendar.YEAR)
            val when_ = when {
                sameDay    -> "today at ${timeFmt.format(cal.time)}"
                isTomorrow -> "tomorrow at ${timeFmt.format(cal.time)}"
                else       -> "${dateFmt.format(cal.time)} at ${timeFmt.format(cal.time)}"
            }
            return "Next: $when_"
        }

        private fun fortnightlyLabel(alarm: Alarm): String {
            if (alarm.repeatFrequency != RepeatFrequency.FORTNIGHTLY) return alarm.repeatFrequency.displayName
            val triggerMs = AlarmScheduler.nextTriggerTime(alarm)
            val daysAway = (triggerMs - System.currentTimeMillis()) / (24 * 60 * 60 * 1000L)
            return if (daysAway <= 7) "Fortnightly (this week)" else "Fortnightly (next week)"
        }

        private fun showRepeatPicker(alarm: Alarm) {
            // Determine which parity fires sooner given the alarm's current day/time settings.
            // This is NOT the parity of the current calendar week — it's whichever parity
            // produces the nearest nextTriggerTime. That is "this week" from the user's view.
            val baseFortnightly = alarm.copy(repeatFrequency = RepeatFrequency.FORTNIGHTLY)
            val t0 = AlarmScheduler.nextTriggerTime(baseFortnightly.copy(fortnightlyParity = 0))
            val t1 = AlarmScheduler.nextTriggerTime(baseFortnightly.copy(fortnightlyParity = 1))
            val thisWeekParity = if (t0 <= t1) 0 else 1

            val options = listOf("Once", "Weekly", "Fortnightly (this week)", "Fortnightly (next week)")
            val currentIdx = when (alarm.repeatFrequency) {
                RepeatFrequency.ONCE        -> 0
                RepeatFrequency.WEEKLY      -> 1
                RepeatFrequency.FORTNIGHTLY -> if (alarm.fortnightlyParity == thisWeekParity) 2 else 3
            }
            showSingleChoice("Repeat", options, currentIdx) { idx ->
                val updated = when (idx) {
                    0 -> alarm.copy(repeatFrequency = RepeatFrequency.ONCE)
                    1 -> alarm.copy(repeatFrequency = RepeatFrequency.WEEKLY)
                    2 -> alarm.copy(repeatFrequency = RepeatFrequency.FORTNIGHTLY, fortnightlyParity = thisWeekParity)
                    3 -> alarm.copy(repeatFrequency = RepeatFrequency.FORTNIGHTLY, fortnightlyParity = 1 - thisWeekParity)
                    else -> alarm
                }
                onUpdate(updated)
            }
        }

        private fun showLabelDialog(alarm: Alarm) {
            val ctx = binding.root.context
            val layout = TextInputLayout(ctx).apply {
                hint = "Label (optional)"
                val px = (20 * ctx.resources.displayMetrics.density).toInt()
                setPadding(px, 0, px, 0)
            }
            val input = TextInputEditText(layout.context).apply {
                setText(alarm.label)
                setSingleLine()
                setSelection(alarm.label.length)
            }
            layout.addView(input)

            MaterialAlertDialogBuilder(ctx)
                .setTitle("Alarm label")
                .setView(layout)
                .setPositiveButton("Save") { _, _ ->
                    onUpdate(alarm.copy(label = input.text.toString().trim()))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        private fun showTimePicker(alarm: Alarm) {
            val activity = binding.root.context as? FragmentActivity ?: return
            val picker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setInputMode(MaterialTimePicker.INPUT_MODE_KEYBOARD)
                .setHour(alarm.hour)
                .setMinute(alarm.minute)
                .setTitleText("Set alarm time")
                .build()
            picker.show(activity.supportFragmentManager, "alarm_time_picker")
            picker.addOnPositiveButtonClickListener {
                onUpdate(alarm.copy(hour = picker.hour, minute = picker.minute))
            }
        }

        private fun showSnoozePicker(alarm: Alarm) {
            val ctx = binding.root.context
            val picker = NumberPicker(ctx).apply {
                minValue = 1
                maxValue = 60
                value = alarm.snoozeDuration
                wrapSelectorWheel = false
            }
            val container = FrameLayout(ctx).apply {
                val p = (16 * ctx.resources.displayMetrics.density).toInt()
                setPadding(p, p / 2, p, p / 2)
                addView(picker, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                ).also { it.gravity = android.view.Gravity.CENTER })
            }
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Snooze duration (minutes)")
                .setView(container)
                .setPositiveButton("OK") { _, _ ->
                    onUpdate(alarm.copy(snoozeDuration = picker.value))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        private fun showSingleChoice(title: String, options: List<String>, current: Int, onPick: (Int) -> Unit) {
            MaterialAlertDialogBuilder(binding.root.context)
                .setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), current) { dialog, idx ->
                    onPick(idx)
                    dialog.dismiss()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onCurrentListChanged(previousList: List<Alarm>, currentList: List<Alarm>) {
        val id = expandedId ?: return
        if (previousList.none { it.id == id } && currentList.any { it.id == id }) {
            val pos = currentList.indexOfFirst { it.id == id }
            if (pos >= 0) onExpand(pos)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemAlarmBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }
}
