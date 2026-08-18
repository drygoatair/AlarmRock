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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.AlarmViewModel
import org.snrkl.pebblealarm.MainActivity
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.databinding.FragmentAlarmBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The Alarm tab.
 *
 * Extracted wholesale from MainActivity so the activity can host sibling tabs (Clock, Timer,
 * Stopwatch) without the alarm screen having to know about them. Behaviour is unchanged: the
 * list, FAB, swipe-to-delete, toolbar actions and every Snackbar work exactly as before.
 *
 * The ViewModel is scoped to the activity (not the fragment) so alarm state survives tab
 * switching and stays available to anything the host activity needs.
 */
class AlarmFragment : Fragment() {

    private var _binding: FragmentAlarmBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AlarmViewModel by activityViewModels()
    private lateinit var adapter: AlarmAdapter

    private var syncMenuItem: MenuItem? = null
    private var launchWatchMenuItem: MenuItem? = null

    private var pendingRingtoneAlarm: Alarm? = null

    private val ringtoneLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val alarm = pendingRingtoneAlarm ?: return@registerForActivityResult
        pendingRingtoneAlarm = null
        val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        viewModel.updateAlarm(alarm.copy(ringtoneUri = uri?.toString() ?: ""))
    }

    // Export: create a JSON file via the system document picker, write the backup to it.
    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            requireContext().contentResolver.openOutputStream(uri)?.use {
                it.write(viewModel.buildExportJson().toByteArray())
            }
            Snackbar.make(binding.root, "Alarms exported", Snackbar.LENGTH_LONG).show()
        } catch (e: Exception) {
            Snackbar.make(binding.root, "Export failed: ${e.message}", Snackbar.LENGTH_LONG).show()
        }
    }

    // Import: pick a file, read it, confirm, then replace the alarm list.
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val json = try {
            requireContext().contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } catch (e: Exception) {
            Snackbar.make(binding.root, "Couldn't read file: ${e.message}", Snackbar.LENGTH_LONG).show()
            null
        } ?: return@registerForActivityResult
        confirmAndImport(json)
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAlarmBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = AlarmAdapter(
            onUpdate       = { viewModel.updateAlarm(it) },
            onDelete       = { viewModel.deleteAlarm(it) },
            onDuplicate    = { viewModel.duplicateAlarm(it) },
            onPickRingtone = { pickRingtone(it) },
            onExpand       = { pos -> binding.recyclerAlarms.smoothScrollToPosition(pos) }
        )
        binding.recyclerAlarms.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerAlarms.adapter = adapter
        // Allow scrolling 25% of screen height past the last card
        val pad8dp    = (8 * resources.displayMetrics.density).toInt()
        val bottomPad = (resources.displayMetrics.heightPixels * 0.25).toInt()
        binding.recyclerAlarms.setPadding(pad8dp, pad8dp, pad8dp, bottomPad)

        attachSwipeToDelete()

        viewLifecycleOwner.lifecycleScope.launch { viewModel.alarms.collect { adapter.submitList(it) } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.scheduledAt.collect { showScheduledSnackbar(it) } }
        viewLifecycleOwner.lifecycleScope.launch { viewModel.newAlarmId.collect { id ->
            adapter.expandedId = id
        }}
        viewLifecycleOwner.lifecycleScope.launch { viewModel.syncStatus.collect {
            Snackbar.make(binding.root, it, Snackbar.LENGTH_SHORT).show()
        }}
        viewLifecycleOwner.lifecycleScope.launch { viewModel.upgradeDetected.collect {
            viewModel.launchWatchApp()
            Snackbar.make(binding.root,
                "App updated — opening watch app to re-sync alarms",
                Snackbar.LENGTH_LONG).show()
        }}
        viewLifecycleOwner.lifecycleScope.launch {
            var wasUnsynced = false
            viewModel.unsyncedChanges.collect { unsynced ->
                if (wasUnsynced && !unsynced) flashSyncGreen()
                else updateSyncIcon(unsynced)
                wasUnsynced = unsynced
            }
        }

        binding.fabAddAlarm.setOnClickListener {
            val picker = MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setInputMode(MaterialTimePicker.INPUT_MODE_KEYBOARD)
                .setHour(7)
                .setMinute(0)
                .setTitleText("Set alarm time")
                .build()
            picker.show(childFragmentManager, "new_alarm_time_picker")
            picker.addOnPositiveButtonClickListener {
                viewModel.addAlarm(Alarm(hour = picker.hour, minute = picker.minute))
            }
        }

        setUpMenu()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        syncMenuItem = null
        launchWatchMenuItem = null
        _binding = null
    }

    // -------------------------------------------------------------------------
    // Toolbar menu — supplied by the tab, so sibling tabs can offer their own
    // -------------------------------------------------------------------------

    private fun setUpMenu() {
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.main_menu, menu)
                syncMenuItem = menu.findItem(R.id.action_sync)
                launchWatchMenuItem = menu.findItem(R.id.action_launch_watch)
                // The toolbar background is colorPrimary; Material3 tints the overflow (kebab) icon
                // for a surface background, so it renders as low-contrast grey and vanishes. Force
                // white to match the title and the (explicitly tinted) action icons. The toolbar
                // belongs to the host activity now, so ask it to do the tinting.
                (requireActivity() as MainActivity).tintOverflowIconWhite()
                launchWatchMenuItem?.icon?.setTint(Color.WHITE)
                updateSyncIcon(viewModel.unsyncedChanges.value)
            }

            override fun onMenuItemSelected(item: MenuItem): Boolean {
                return when (item.itemId) {
                    R.id.action_sync -> { viewModel.syncNow(); true }
                    R.id.action_launch_watch -> { viewModel.launchWatchApp(); true }
                    R.id.action_export -> { exportLauncher.launch("alarm-rock-alarms.json"); true }
                    R.id.action_import -> { importLauncher.launch(arrayOf("*/*")); true }
                    else -> false
                }
            }
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)
    }

    /** Import replaces the current list, so confirm when there are alarms to lose. */
    private fun confirmAndImport(json: String) {
        if (viewModel.alarmCount() == 0) { viewModel.importAlarms(json); return }
        AlertDialog.Builder(requireContext())
            .setTitle("Import alarms?")
            .setMessage("This replaces your current ${viewModel.alarmCount()} alarm(s) with the ones in the file.")
            .setPositiveButton("Replace") { _, _ -> viewModel.importAlarms(json) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Swipe-to-delete. The drawing and thresholds come from the shared helper so the Alarm, Timer
     * and World clock lists cannot drift apart.
     */
    private fun attachSwipeToDelete() {
        attachRowGestures(
            recycler = binding.recyclerAlarms,
            onDelete = { pos ->
                val alarm = adapter.currentList.getOrNull(pos) ?: return@attachRowGestures
                viewModel.deleteAlarm(alarm)
                Snackbar.make(binding.root, "Alarm deleted", Snackbar.LENGTH_LONG)
                    .setAction("Undo") { viewModel.addAlarm(alarm.copy(id = 0)) }
                    .show()
            }
        )
    }

    // -------------------------------------------------------------------------
    // Ringtone picker
    // -------------------------------------------------------------------------

    private fun pickRingtone(alarm: Alarm) {
        pendingRingtoneAlarm = alarm
        val currentUri = if (alarm.ringtoneUri.isNotBlank()) Uri.parse(alarm.ringtoneUri)
                         else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, currentUri)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select alarm tone")
        }
        ringtoneLauncher.launch(intent)
    }

    // -------------------------------------------------------------------------
    // Snackbar
    // -------------------------------------------------------------------------

    private fun showScheduledSnackbar(triggerMs: Long) {
        val cal      = Calendar.getInstance().apply { timeInMillis = triggerMs }
        val today    = Calendar.getInstance()
        val tomorrow = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
        val timeFmt  = SimpleDateFormat("HH:mm", Locale.getDefault())
        val dateFmt  = SimpleDateFormat("EEE d MMM", Locale.getDefault())

        val sameDay   = cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) && cal.get(Calendar.YEAR) == today.get(Calendar.YEAR)
        val isTomorrow = cal.get(Calendar.DAY_OF_YEAR) == tomorrow.get(Calendar.DAY_OF_YEAR) && cal.get(Calendar.YEAR) == tomorrow.get(Calendar.YEAR)
        val when_ = when {
            sameDay    -> "today at ${timeFmt.format(cal.time)}"
            isTomorrow -> "tomorrow at ${timeFmt.format(cal.time)}"
            else       -> "${dateFmt.format(cal.time)} at ${timeFmt.format(cal.time)}"
        }
        Snackbar.make(binding.root, "Alarm set for $when_", Snackbar.LENGTH_LONG).show()
    }

    // -------------------------------------------------------------------------
    // Sync icon
    // -------------------------------------------------------------------------

    private fun updateSyncIcon(unsynced: Boolean) {
        syncMenuItem?.icon?.setTint(
            if (unsynced) Color.parseColor("#FF9800")  // amber = changes pending
            else Color.WHITE
        )
    }

    private fun flashSyncGreen() {
        syncMenuItem?.icon?.setTint(Color.parseColor("#4CAF50"))
        _binding?.root?.postDelayed({ updateSyncIcon(false) }, 2000L)
    }
}
