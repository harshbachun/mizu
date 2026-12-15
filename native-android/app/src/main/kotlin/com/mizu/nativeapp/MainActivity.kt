package com.mizu.nativeapp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.mizu.nativeapp.engine.Engine

/**
 * Mizu: full screen, portrait only (phone mounts are portrait), screen
 * kept on. Asks once for location (GPS speed) and notifications (the
 * background tracking notice); the accelerometer needs no permission. The
 * simulation lives in [Engine]; with background tracking on, [DriveService]
 * keeps it going when this screen closes. A game controller's Y or Menu
 * button refills the cup and X asks to calibrate.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var view: MizuView
    private lateinit var root: FrameLayout
    private var night = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        view = MizuView(this)
        root = FrameLayout(this)
        root.addView(view)
        setContentView(root)
        night = isNight(resources.configuration)
        view.buildControls(root, themed(resources.configuration))
        // Back closes the water panel first; only with it closed does Back leave the app
        val closeFill = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = view.closeFill()
        }
        onBackPressedDispatcher.addCallback(this, closeFill)
        view.onFillOpenChanged = { open -> closeFill.isEnabled = open }
        hideSystemBars()
        view.logScreen()
        val want = buildList {
            if (!Engine.hasLocation(this@MainActivity)) {
                add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !Engine.prefs.getBoolean("askedNotifications", false)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (want.isNotEmpty()) {
            Engine.prefs.edit().putBoolean("askedNotifications", true).apply()
            requestPermissions(want.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMISSIONS) return
        Engine.locationChanged()
        DriveService.startIfWanted(this)
    }

    fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    fun hideSystemBars() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        Engine.uiStarted()
    }

    override fun onResume() {
        super.onResume()
        view.resume()
        DriveService.startIfWanted(this)
    }

    override fun onPause() {
        view.pause()
        super.onPause()
    }

    override fun onStop() {
        Engine.uiStopped(tracking = DriveService.running)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        view.applyTheme(newConfig)
        // Light ↔ dark: the Material controls are rebuilt in the new colours (this screen isn't recreated)
        val n = isNight(newConfig)
        if (n != night) {
            night = n
            view.buildControls(root, themed(newConfig))
        }
    }

    private fun isNight(c: Configuration) = (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** The main theme for this configuration, so day or night colours come from the right resources. */
    private fun themed(c: Configuration) = ContextThemeWrapper(this, R.style.Theme_Mizu_Main).apply {
        applyOverrideConfiguration(Configuration(c))
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) when (keyCode) {
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_START -> {
                view.refill(); return true
            }
            KeyEvent.KEYCODE_BUTTON_X -> {
                view.askToCalibrate(); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    companion object {
        private const val REQ_PERMISSIONS = 1
    }
}
