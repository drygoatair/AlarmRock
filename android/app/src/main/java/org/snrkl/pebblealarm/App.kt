package org.snrkl.pebblealarm

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.google.android.material.color.DynamicColors

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        // Apply Material You dynamic colours (wallpaper-based palette) on Android 12+
        DynamicColors.applyToActivitiesIfAvailable(this)
        registerActivityLifecycleCallbacks(ForegroundTracker)
    }

    /**
     * Tracks whether any of our activities is resumed.
     *
     * A background service cannot reliably start an activity on Android 10+, so a firing timer
     * has to choose between launching its full-screen alert itself (only possible while we are in
     * the foreground) and asking the system to surface it via a full-screen intent. Guessing from
     * the keyguard was wrong: with the screen on and the app merely backgrounded, the direct
     * launch is blocked and the notification was posted quietly, leaving the user to hunt for the
     * alert in the drawer.
     */
    object ForegroundTracker : ActivityLifecycleCallbacks {
        @Volatile private var resumedCount = 0

        val isForeground: Boolean get() = resumedCount > 0

        override fun onActivityResumed(activity: Activity) { resumedCount++ }
        override fun onActivityPaused(activity: Activity) {
            if (resumedCount > 0) resumedCount--
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
