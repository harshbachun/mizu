package com.mizu.nativeapp

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.mizu.nativeapp.ui.Diag

/**
 * Mizu Native: full screen, portrait, screen kept on. Asks for location (GPS
 * speed) once; the accelerometer needs no permission. A game controller's
 * Y or Menu button refills the cup; its A and B answer dialogs, as Android
 * maps them to confirm and back.
 */
class MainActivity : Activity() {
    private lateinit var view: MizuView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setDecorFitsSystemWindows(false)
        view = MizuView(this)
        setContentView(view)
        hideSystemBars()
        view.logStart()
        if (hasLocation()) view.gps.start(true)
        else requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
    }

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_LOCATION) view.gps.start(hasLocation())
    }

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

    override fun onResume() {
        super.onResume()
        view.resume()
        if (hasLocation() && view.gps.status == com.mizu.nativeapp.sensors.GpsSpeed.Status.OFF) view.gps.start(true)
    }

    override fun onPause() {
        view.pause()
        super.onPause()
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
        private const val REQ_LOCATION = 1
        @Suppress("unused") private val TAG = Diag.TAG
    }
}
