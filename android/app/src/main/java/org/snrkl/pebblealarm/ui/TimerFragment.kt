package org.snrkl.pebblealarm.ui

import android.content.Intent
import android.graphics.Color
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.data.AlarmIcons
import org.snrkl.pebblealarm.databinding.FragmentTimerBinding
import org.snrkl.pebblealarm.timer.DurationKeypad
import org.snrkl.pebblealarm.timer.formatRemaining
import org.snrkl.pebblealarm.timer.TimerAdapter
import org.snrkl.pebblealarm.timer.TimerRepository
import org.snrkl.pebblealarm.timer.TimerService
import org.snrkl.pebblealarm.timer.TimerSettings

/**
 * The Timer tab.
 *
 * Holds no timer state: everything lives in [TimerRepository], which is also what the foreground
 * service and the AlarmClock intent handlers write to. This fragment renders the list and drives
 * a redraw tick while visible; timers keep running (and firing) whether or not it exists.
 */
class TimerFragment : Fragment() {

    private var _binding: FragmentTimerBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: TimerAdapter

    /** Non-null while picking a tone for one timer; null means we are setting the app default. */
    private var pendingRingtoneTimerId: String? = null
    private var settingsSoundLabel: TextView? = null

    private val ringtoneLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val ctx = requireContext().applicationContext
        val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        val value = uri?.toString().orEmpty()
        val timerId = pendingRingtoneTimerId
        pendingRingtoneTimerId = null
        if (timerId != null) {
            TimerRepository.setRingtone(ctx, timerId, value)
        } else {
            TimerSettings.setDefaultRingtoneUri(ctx, value)
            settingsSoundLabel?.text = ringtoneLabel(value)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val b = _binding ?: return
            adapter.refreshVisible(b.recyclerTimers)
            b.root.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTimerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext().applicationContext
        TimerRepository.load(ctx)

        adapter = TimerAdapter(
            onToggle    = { TimerRepository.toggle(ctx, it.id); TimerService.sync(ctx) },
            onReset     = { TimerRepository.reset(ctx, it.id); TimerService.sync(ctx) },
            onAddMinute = { TimerRepository.addTime(ctx, it.id, TimerSettings.addMs(ctx)); TimerService.sync(ctx) },
            // Silence and reset — dismissing never deletes; the timer stays in the list ready to
            // run again. Removing one is a deliberate swipe.
            onDismiss   = { TimerService.dismiss(ctx); TimerService.sync(ctx) },
            onPickSound = { timer ->
                pendingRingtoneTimerId = timer.id
                launchRingtonePicker(timer.ringtoneUri)
            },
            onEdit      = { showTimerEditor(it) },
            onPickIcon  = { timer ->
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.timer_icon)
                    .setSingleChoiceItems(
                        AlarmIcons.ALL.map { it.displayLabel }.toTypedArray(), timer.iconIndex
                    ) { dialog, idx ->
                        TimerRepository.edit(ctx, timer.id, timer.durationMs, timer.label, idx)
                        dialog.dismiss()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        )
        binding.recyclerTimers.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerTimers.adapter = adapter

        // Delete by swipe, same gesture and reveal panel as the Alarm list.
        attachRowGestures(
            recycler = binding.recyclerTimers,
            onDelete = { pos ->
                val timer = adapter.currentList.getOrNull(pos) ?: return@attachRowGestures
                TimerRepository.remove(ctx, timer.id)
                TimerService.sync(ctx)
                Snackbar.make(binding.root, R.string.timer_deleted, Snackbar.LENGTH_LONG)
                    .setAction(R.string.undo) {
                        // Restored as a fresh entry: the original id is gone, and nothing outside
                        // this list holds a reference to it.
                        TimerRepository.add(ctx, timer.durationMs, timer.label, autoStart = false)
                        TimerService.sync(ctx)
                    }.show()
            }
        )

        binding.fabAddTimer.setOnClickListener { promptForNewTimer() }
        setUpMenu()

        viewLifecycleOwner.lifecycleScope.launch {
            TimerRepository.timers.collect { timers ->
                adapter.submitList(timers)
                binding.timersEmpty.visibility = if (timers.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val ctx = requireContext().applicationContext
        // The store may have been written by the service or an intent while we were away.
        TimerRepository.reload(ctx)
        // Re-assert the expiry alarm and the service. Pending alarms are normally held by the
        // system across process death, but a force-stop (or "Force stop" in Settings) cancels
        // them, and nothing else would ever re-book: the timer would keep counting down on
        // screen and then silently never fire.
        TimerService.sync(ctx)
        binding.root.postDelayed(tick, TICK_MS)
    }

    override fun onStop() {
        super.onStop()
        _binding?.root?.removeCallbacks(tick)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding?.root?.removeCallbacks(tick)
        _binding = null
    }

    /** Toolbar settings action — app-wide timer defaults. */
    private fun setUpMenu() {
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.timer_menu, menu)
                menu.findItem(R.id.action_timer_settings)?.icon?.setTint(Color.WHITE)
            }

            override fun onMenuItemSelected(item: MenuItem): Boolean =
                if (item.itemId == R.id.action_timer_settings) { showSettings(); true } else false
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    /**
     * App-wide defaults. Changing them never rewrites existing timers — a timer keeps whatever it
     * was created with, and can be overridden individually from its own card.
     */
    private fun showSettings() {
        val ctx = requireContext().applicationContext
        val view = layoutInflater.inflate(R.layout.dialog_timer_settings, null)
        val soundLabel = view.findViewById<TextView>(R.id.current_sound)
        val addDisplay = view.findViewById<TextView>(R.id.add_display)
        settingsSoundLabel = soundLabel
        soundLabel.text = ringtoneLabel(TimerSettings.defaultRingtoneUri(ctx))

        var addMs = TimerSettings.addMs(ctx)
        fun refreshAdd() { addDisplay.text = formatRemaining(addMs) }
        refreshAdd()

        view.findViewById<View>(R.id.btn_pick_sound).setOnClickListener {
            pendingRingtoneTimerId = null
            launchRingtonePicker(TimerSettings.defaultRingtoneUri(ctx))
        }
        // Stepped rather than free text: the add button is a quick nudge, and 30s increments
        // cover every sensible value without another keypad.
        view.findViewById<View>(R.id.add_minus).setOnClickListener {
            addMs = (addMs - 30_000L).coerceAtLeast(30_000L); refreshAdd()
        }
        view.findViewById<View>(R.id.add_plus).setOnClickListener {
            addMs = (addMs + 30_000L).coerceAtMost(3_600_000L); refreshAdd()
        }

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.timer_settings)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                TimerSettings.setAddMs(ctx, addMs)
                settingsSoundLabel = null
                adapter.notifyDataSetChanged()   // "+N" labels follow the new default
            }
            .setOnDismissListener { settingsSoundLabel = null }
            .show()
    }

    /** Human name for a tone uri; empty means the system default. */
    private fun ringtoneLabel(uri: String): String =
        if (uri.isBlank()) getString(R.string.timer_sound_system)
        else runCatching {
            RingtoneManager.getRingtone(requireContext(), Uri.parse(uri))
                ?.getTitle(requireContext()).orEmpty()
        }.getOrDefault("").ifBlank { getString(R.string.timer_sound_system) }

    private fun launchRingtonePicker(current: String) {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(
                RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                if (current.isNotBlank()) Uri.parse(current)
                else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            )
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, getString(R.string.timer_pick_sound))
        }
        ringtoneLauncher.launch(intent)
    }

    /**
     * Edit an existing timer: duration, label and icon.
     *
     * Reuses the same keypad as creation, pre-loaded with the current duration, so there is one
     * way to enter a duration in this app rather than two. Leaving the keypad untouched keeps the
     * existing duration — only a deliberate edit changes it, since changing the duration resets a
     * running countdown.
     */
    private fun showTimerEditor(timer: org.snrkl.pebblealarm.timer.Timer) {
        val ctx = requireContext().applicationContext
        val view = layoutInflater.inflate(R.layout.dialog_timer_keypad, null)
        val display = view.findViewById<TextView>(R.id.keypad_display)
        val label = view.findViewById<EditText>(R.id.input_label)
        val keypad = DurationKeypad()
        label.setText(timer.label)

        fun refresh() {
            display.text = if (keypad.isEmpty) formatKeypadFromMs(timer.durationMs)
                           else keypad.display()
        }

        listOf(
            R.id.key_0 to 0, R.id.key_1 to 1, R.id.key_2 to 2, R.id.key_3 to 3, R.id.key_4 to 4,
            R.id.key_5 to 5, R.id.key_6 to 6, R.id.key_7 to 7, R.id.key_8 to 8, R.id.key_9 to 9
        ).forEach { (id, digit) ->
            view.findViewById<View>(id).setOnClickListener { keypad.append(digit); refresh() }
        }
        view.findViewById<View>(R.id.key_back).setOnClickListener { keypad.backspace(); refresh() }
        view.findViewById<View>(R.id.key_clear).setOnClickListener { keypad.clear(); refresh() }
        refresh()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.timer_edit_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val durationMs = if (keypad.isEmpty) timer.durationMs else keypad.totalMs()
                if (durationMs <= 0L) {
                    Snackbar.make(binding.root, R.string.timer_zero, Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                TimerRepository.edit(
                    ctx, timer.id, durationMs, label.text.toString().trim(), timer.iconIndex
                )
                TimerService.sync(ctx)
            }
            .show()
    }

    /** Render an existing duration in the keypad's HH:MM:SS form. */
    private fun formatKeypadFromMs(ms: Long): String {
        val total = ms / 1000
        return String.format(
            java.util.Locale.US, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60
        )
    }

    /**
     * Duration entry by keypad.
     *
     * Digits fill from the right, so a five-second timer is one keypress and 1m30s is three. The
     * previous h/m/s fields (and the MaterialTimePicker before them) both made the common case —
     * a short, round duration — slower than it needed to be.
     */
    private fun promptForNewTimer() {
        val view = layoutInflater.inflate(R.layout.dialog_timer_keypad, null)
        val display = view.findViewById<TextView>(R.id.keypad_display)
        val label = view.findViewById<EditText>(R.id.input_label)
        val keypad = DurationKeypad()

        fun refresh() { display.text = keypad.display() }

        val digitKeys = listOf(
            R.id.key_0 to 0, R.id.key_1 to 1, R.id.key_2 to 2, R.id.key_3 to 3, R.id.key_4 to 4,
            R.id.key_5 to 5, R.id.key_6 to 6, R.id.key_7 to 7, R.id.key_8 to 8, R.id.key_9 to 9
        )
        digitKeys.forEach { (id, digit) ->
            view.findViewById<View>(id).setOnClickListener { keypad.append(digit); refresh() }
        }
        view.findViewById<View>(R.id.key_back).setOnClickListener { keypad.backspace(); refresh() }
        view.findViewById<View>(R.id.key_clear).setOnClickListener { keypad.clear(); refresh() }
        refresh()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.timer_new_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val durationMs = keypad.totalMs()
                if (durationMs <= 0L) {
                    Snackbar.make(binding.root, R.string.timer_zero, Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val ctx = requireContext().applicationContext
                TimerRepository.add(
                    ctx, durationMs, label.text.toString().trim(),
                    ringtoneUri = TimerSettings.defaultRingtoneUri(ctx)
                )
                TimerService.sync(ctx)
            }
            .show()
    }

    private companion object {
        /** 200ms is plenty: the countdown only shows whole seconds. */
        const val TICK_MS = 200L
    }
}
