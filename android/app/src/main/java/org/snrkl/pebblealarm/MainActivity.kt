package org.snrkl.pebblealarm

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.commit
import com.google.android.material.snackbar.Snackbar
import org.snrkl.pebblealarm.databinding.ActivityMainBinding
import org.snrkl.pebblealarm.timer.TimerRepository
import org.snrkl.pebblealarm.timer.TimerService
import org.snrkl.pebblealarm.ui.AlarmFragment
import org.snrkl.pebblealarm.ui.ClockFragment
import org.snrkl.pebblealarm.ui.StopwatchFragment
import org.snrkl.pebblealarm.ui.TimerFragment

/**
 * Shell activity.
 *
 * Owns the toolbar, the tab container and the app-level permission prompts. All alarm UI lives
 * in [AlarmFragment]; the toolbar menu is supplied by whichever tab is showing (via MenuProvider),
 * so sibling tabs — Clock, Timer, Stopwatch — can be added without touching this class.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var exactAlarmWarning: Snackbar? = null

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) Snackbar.make(binding.root,
            "Notification permission needed to show alarm alerts", Snackbar.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        binding.bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }
        if (savedInstanceState == null) {
            binding.bottomNav.selectedItemId = tabFromIntent(intent) ?: R.id.tab_alarm
        }

        // Re-assert timer scheduling on every app open, not just from the Timer tab: a force-stop
        // cancels the app's pending alarms, so without this a running timer would keep counting
        // down on screen and then never fire.
        TimerRepository.load(applicationContext)
        TimerService.sync(applicationContext)

        requestNotificationPermissionIfNeeded()
        requestExactAlarmPermissionIfNeeded()
        requestFullScreenIntentPermissionIfNeeded()
        requestBatteryOptimizationExemptionIfNeeded()
    }

    /**
     * The activity is singleTop, so a second SHOW_TIMERS while it is already open arrives here
     * rather than through onCreate. Without this the intent would be silently ignored and the
     * user would be left looking at whatever tab they had open.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        tabFromIntent(intent)?.let { binding.bottomNav.selectedItemId = it }
    }

    /** Maps the caller's requested tab name onto a nav item, or null when none was asked for. */
    private fun tabFromIntent(intent: Intent?): Int? = when (intent?.getStringExtra(EXTRA_OPEN_TAB)) {
        TAB_TIMER     -> R.id.tab_timer
        TAB_CLOCK     -> R.id.tab_clock
        TAB_STOPWATCH -> R.id.tab_stopwatch
        TAB_ALARM     -> R.id.tab_alarm
        else          -> null
    }

    override fun onResume() {
        super.onResume()
        // Surface the silent-failure case: if exact-alarm permission is revoked, alarms never fire
        // (AlarmScheduler.schedule logs and returns null with no UI). Show a persistent warning.
        warnIfExactAlarmsBlocked()
    }

    /**
     * The toolbar is owned here but its menu is inflated by the visible tab, so the tab asks the
     * activity to re-apply the white overflow tint after inflation. Material3 would otherwise tint
     * the kebab for a surface background, rendering it near-invisible on the coloured app bar.
     */
    fun tintOverflowIconWhite() {
        binding.toolbar.overflowIcon?.setTint(Color.WHITE)
    }

    // -------------------------------------------------------------------------
    // Tabs
    // -------------------------------------------------------------------------

    /**
     * Swap in the selected tab, reusing the existing instance when we already have one so a tab's
     * scroll position and transient view state survive switching away and back.
     *
     * Each tab supplies its own toolbar menu via MenuProvider (scoped to its view lifecycle), so
     * the app bar actions follow the visible tab with no bookkeeping here.
     */
    private fun showTab(itemId: Int) {
        val tag = tagFor(itemId)
        if (supportFragmentManager.findFragmentById(R.id.tab_container)?.tag == tag) return

        val fragment = supportFragmentManager.findFragmentByTag(tag) ?: when (itemId) {
            R.id.tab_alarm     -> AlarmFragment()
            R.id.tab_clock     -> ClockFragment()
            R.id.tab_timer     -> TimerFragment()
            R.id.tab_stopwatch -> StopwatchFragment()
            else               -> return
        }

        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.tab_container, fragment, tag)
        }
    }

    private fun tagFor(itemId: Int): String = when (itemId) {
        R.id.tab_alarm     -> TAG_ALARM
        R.id.tab_clock     -> TAG_CLOCK
        R.id.tab_timer     -> TAG_TIMER
        R.id.tab_stopwatch -> TAG_STOPWATCH
        else               -> TAG_ALARM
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

    companion object {
        /** Ask MainActivity to open a particular tab, e.g. from the AlarmClock intent handlers. */
        const val EXTRA_OPEN_TAB = "org.snrkl.pebblealarm.OPEN_TAB"
        const val TAB_ALARM     = "alarm"
        const val TAB_CLOCK     = "clock"
        const val TAB_TIMER     = "timer"
        const val TAB_STOPWATCH = "stopwatch"

        private const val TAG_ALARM     = "tab_alarm"
        private const val TAG_CLOCK     = "tab_clock"
        private const val TAG_TIMER     = "tab_timer"
        private const val TAG_STOPWATCH = "tab_stopwatch"
    }
}
