package com.mizu.nativeapp

import android.app.Application
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions

/**
 * Material You: on Android 12+ Settings and the drive pages take their colours
 * from the wallpaper. The main screen keeps Mizu's own water blue, which is
 * part of the scene.
 */
class MizuApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this,
            DynamicColorsOptions.Builder().setPrecondition { activity, _ -> activity !is MainActivity }.build())
    }
}
