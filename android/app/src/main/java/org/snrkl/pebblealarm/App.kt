package org.snrkl.pebblealarm

import android.app.Application
import com.google.android.material.color.DynamicColors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Apply Material You dynamic colours (wallpaper-based palette) on Android 12+
        DynamicColors.applyToActivitiesIfAvailable(this)
    }
}
