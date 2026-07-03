package org.snrkl.pebblealarm

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Intent
import android.graphics.Color
import android.view.Menu
import android.view.MenuItem
import android.content.pm.PackageManager
import androidx.appcompat.app.AlertDialog
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import android.graphics.Canvas
import android.graphics.Paint
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.data.Alarm
import org.snrkl.pebblealarm.databinding.ActivityMainBinding
import org.snrkl.pebblealarm.ui.AlarmAdapter
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: AlarmViewModel by viewModels()
    private lateinit var adapter: AlarmAdapter
    private var syncMenuItem: MenuItem? = null
    private var launchWatchMenuItem: MenuItem? = null

    private var pendingRingtoneAlarm: Alarm? = null
    private var exactAlarmWarning: Snackbar? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Snackbar.make(binding.root,
            "Notification permission needed to show alarm alerts", Snackbar.LENGTH_LONG).show()
    }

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
            contentResolver.openOutputStream(uri)?.use { it.write(viewModel.buildExportJson().toByteArray()) }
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
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        } catch (e: Exception) {
            Snackbar.make(binding.root, "Couldn't read file: ${e.message}", Snackbar.LENGTH_LONG).show()
            null
        } ?: return@registerForActivityResult
        confirmAndImport(json)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        adapter = AlarmAdapter(
            onUpdate       = { viewModel.updateAlarm(it) },
            onDelete       = { viewModel.deleteAlarm(it) },
            onDuplicate    = { viewModel.duplicateAlarm(it) },
            onPickRingtone = { pickRingtone(it) },
            onExpand       = { pos -> binding.recyclerAlarms.smoothScrollToPosition(pos) }
        )
        binding.recyclerAlarms.layoutManager = LinearLayoutManager(this)
        binding.recyclerAlarms.adapter = adapter
        // Allow scrolling 25% of screen height past the last card
        val pad8dp    = (8 * resources.displayMetrics.density).toInt()
        val bottomPad = (resources.displayMetrics.heightPixels * 0.25).toInt()
        binding.recyclerAlarms.setPadding(pad8dp, pad8dp, pad8dp, bottomPad)

        attachSwipeToDelete()

        lifecycleScope.launch { viewModel.alarms.collect { adapter.submitList(it) } }
        lifecycleScope.launch { viewModel.scheduledAt.collect { showScheduledSnackbar(it) } }
        lifecycleScope.launch { viewModel.newAlarmId.collect { id ->
            adapter.expandedId = id
        }}
        lifecycleScope.launch { viewModel.syncStatus.collect {
            Snackbar.make(binding.root, it, Snackbar.LENGTH_SHORT).show()
        }}
        lifecycleScope.launch { viewModel.upgradeDetected.collect {
            viewModel.launchWatchApp()
            Snackbar.make(binding.root,
                "App updated — opening watch app to re-sync alarms",
                Snackbar.LENGTH_LONG).show()
        }}
        lifecycleScope.launch {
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
            picker.show(supportFragmentManager, "new_alarm_time_picker")
            picker.addOnPositiveButtonClickListener {
                viewModel.addAlarm(Alarm(hour = picker.hour, minute = picker.minute))
            }
        }

        requestNotificationPermissionIfNeeded()
        requestExactAlarmPermissionIfNeeded()
        requestFullScreenIntentPermissionIfNeeded()
        requestBatteryOptimizationExemptionIfNeeded()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        syncMenuItem = menu.findItem(R.id.action_sync)
        launchWatchMenuItem = menu.findItem(R.id.action_launch_watch)
        // The toolbar background is colorPrimary; Material3 tints the overflow (kebab) icon
        // for a surface background, so it renders as low-contrast grey and vanishes. Force
        // white to match the title and the (explicitly tinted) action icons.
        binding.toolbar.overflowIcon?.setTint(Color.WHITE)
        launchWatchMenuItem?.icon?.setTint(Color.WHITE)
        updateSyncIcon(viewModel.unsyncedChanges.value)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_sync -> { viewModel.syncNow(); true }
            R.id.action_launch_watch -> { viewModel.launchWatchApp(); true }
            R.id.action_export -> { exportLauncher.launch("alarm-rock-alarms.json"); true }
            R.id.action_import -> { importLauncher.launch(arrayOf("*/*")); true }
            else -> super.onOptionsItemSelected(item)
        }
    }

    /** Import replaces the current list, so confirm when there are alarms to lose. */
    private fun confirmAndImport(json: String) {
        if (viewModel.alarmCount() == 0) { viewModel.importAlarms(json); return }
        AlertDialog.Builder(this)
            .setTitle("Import alarms?")
            .setMessage("This replaces your current ${viewModel.alarmCount()} alarm(s) with the ones in the file.")
            .setPositiveButton("Replace") { _, _ -> viewModel.importAlarms(json) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        // Surface the silent-failure case: if exact-alarm permission is revoked, alarms never fire
        // (AlarmScheduler.schedule logs and returns null with no UI). Show a persistent warning.
        warnIfExactAlarmsBlocked()
    }

    // -------------------------------------------------------------------------
    // Swipe-to-delete with red reveal panel
    // -------------------------------------------------------------------------

    private fun attachSwipeToDelete() {
        val deleteColor  = 0xFFD32F2F.toInt()
        val bgPaint      = Paint().apply { color = deleteColor }
        val deleteIcon   = ContextCompat.getDrawable(this, R.drawable.ic_delete)!!
        val iconSizePx   = (28 * resources.displayMetrics.density).toInt()
        val iconPadPx    = (20 * resources.displayMetrics.density).toInt()

        val helper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.RIGHT) {

            override fun getSwipeThreshold(viewHolder: RecyclerView.ViewHolder) = 0.6f

            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, t: RecyclerView.ViewHolder) = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val pos   = viewHolder.adapterPosition
                val alarm = adapter.currentList.getOrNull(pos) ?: return
                viewModel.deleteAlarm(alarm)
                Snackbar.make(binding.root, "Alarm deleted", Snackbar.LENGTH_LONG)
                    .setAction("Undo") { viewModel.addAlarm(alarm.copy(id = 0)) }
                    .show()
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
                    val iconTop  = item.top + (item.height - iconSizePx) / 2
                    val iconLeft = item.left + iconPadPx
                    if (dX > iconSizePx + iconPadPx) {
                        deleteIcon.setBounds(iconLeft, iconTop, iconLeft + iconSizePx, iconTop + iconSizePx)
                        deleteIcon.draw(c)
                    }
                }
                super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            }
        })
        helper.attachToRecyclerView(binding.recyclerAlarms)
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
    // Permissions
    // -------------------------------------------------------------------------

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestFullScreenIntentPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            if (nm.canUseFullScreenIntent()) return
            AlertDialog.Builder(this)
                .setTitle("Full-screen alarm permission")
                .setMessage("To show the alarm screen when your phone is locked, Alarm Rock needs the full-screen intent permission.")
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    private fun requestExactAlarmPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(AlarmManager::class.java)
            if (am.canScheduleExactAlarms()) return
            AlertDialog.Builder(this)
                .setTitle("Exact alarm permission")
                .setMessage("Alarm Rock needs the exact alarm permission to fire alarms at the correct time. Please grant it in the next screen.")
                .setPositiveButton("Open Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    /**
     * Prompt the user to exempt the app from battery optimisation so the OS doesn't defer or kill
     * the alarm foreground service. ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS shows the system
     * dialog directly; it requires the REQUEST_IGNORE_BATTERY_OPTIMIZATIONS manifest permission.
     */
    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemptionIfNeeded() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        AlertDialog.Builder(this)
            .setTitle("Allow background operation")
            .setMessage("To make sure alarms fire reliably, allow Alarm Rock to ignore battery optimisation.")
            .setPositiveButton("Allow") { _, _ ->
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    /** Persistent warning shown while exact-alarm permission is missing — otherwise alarms fail silently. */
    private fun warnIfExactAlarmsBlocked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val am = getSystemService(AlarmManager::class.java)
        if (am.canScheduleExactAlarms()) {
            exactAlarmWarning?.dismiss()
            exactAlarmWarning = null
            return
        }
        if (exactAlarmWarning?.isShown == true) return
        exactAlarmWarning = Snackbar.make(
            binding.root,
            "Alarms can't fire — exact alarm permission is off",
            Snackbar.LENGTH_INDEFINITE
        ).setAction("Grant") {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:$packageName")
            })
        }
        exactAlarmWarning!!.show()
    }

    private fun updateSyncIcon(unsynced: Boolean) {
        syncMenuItem?.icon?.setTint(
            if (unsynced) Color.parseColor("#FF9800")  // amber = changes pending
            else Color.WHITE
        )
    }

    private fun flashSyncGreen() {
        syncMenuItem?.icon?.setTint(Color.parseColor("#4CAF50"))
        binding.root.postDelayed({ updateSyncIcon(false) }, 2000L)
    }
}
