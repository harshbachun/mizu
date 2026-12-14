package com.mizu.nativeapp

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.mizu.nativeapp.engine.Engine

/**
 * Mizu Native: full screen, portrait only (phone mounts are portrait), screen
 * kept on. Asks once for location (GPS speed) and notifications (the
 * background tracking notice); the accelerometer needs no permission. The
 * simulation lives in [Engine]; with background tracking on, [DriveService]
 * keeps it going when this screen closes. A game controller's Y or Menu
 * button refills the cup and X asks to calibrate.
 */
class MainActivity : Activity() {
    private lateinit var view: MizuView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        view = MizuView(this)
        setContentView(view)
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
