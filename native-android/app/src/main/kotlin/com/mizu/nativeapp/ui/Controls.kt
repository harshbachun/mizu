package com.mizu.nativeapp.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.mizu.nativeapp.R
import com.mizu.nativeapp.engine.FILL_MAX
import com.mizu.nativeapp.engine.FILL_MIN
import com.mizu.nativeapp.engine.FILL_STEP
import com.mizu.nativeapp.engine.Haptics
import com.mizu.nativeapp.engine.snapFill
import kotlin.math.roundToInt
import com.google.android.material.R as M

/**
 * The main screen's Material controls, over the scene: the title button
 * (opens Settings, shows calibration progress), the water and see-through
 * toggle buttons, the refill button on the bottom card, and the water panel
 * with its slider. While driving they dim to 35% and ignore taps.
 *
 * Built from a themed context, so a day/night switch builds a fresh set.
 * Touch them only on the main thread, never under Engine.lock.
 */
@SuppressLint("ClickableViewAccessibility")
class Controls(val context: Context, private val host: Host) {
    interface Host {
        fun openSettings()
        fun fillButton()
        fun clearButton()
        fun refillButton()
        /** The slider moved to `ml` (a multiple of FILL_STEP) under the finger. */
        fun slide(ml: Int)
        fun slideEnded()
    }

    val root = LayoutInflater.from(context).inflate(R.layout.hud_controls, null) as FrameLayout
    private val titleBox: View = root.findViewById(R.id.title_box)
    private val title: MaterialButton = root.findViewById(R.id.title)
    private val calibrating: LinearProgressIndicator = root.findViewById(R.id.calibrating)
    private val fill: MaterialButton = root.findViewById(R.id.fill)
    private val clear: MaterialButton = root.findViewById(R.id.clear)
    private val refill: MaterialButton = root.findViewById(R.id.refill)
    private val panel: MaterialCardView = root.findViewById(R.id.fill_panel)
    private val slider: Slider = root.findViewById(R.id.slider)
    private val fillMl: TextView = root.findViewById(R.id.fill_ml)
    private val caption: TextView = root.findViewById(R.id.fill_caption)
    private val density = context.resources.displayMetrics.density

    /** The theme's colours for what the canvas draws. */
    val colors = HudColors(
        surface = color(M.attr.colorSurfaceContainerHigh),
        onSurface = color(M.attr.colorOnSurface),
        onSurfaceVariant = color(M.attr.colorOnSurfaceVariant),
        outlineVariant = color(M.attr.colorOutlineVariant),
        primary = color(androidx.appcompat.R.attr.colorPrimary),
        tertiary = color(M.attr.colorTertiary),
        errorContainer = color(M.attr.colorErrorContainer),
        onErrorContainer = color(M.attr.colorOnErrorContainer),
        error = color(androidx.appcompat.R.attr.colorError),
    )

    private var driving = false
    private var alpha = 1f
    private var refillOn = false
    private var refillAnimating = false
    var fillOpen = false; private set
    private var dragging = false

    init {
        // The host decides what a tap does and sets the checked state itself
        fill.isToggleCheckedStateOnClick = false
        clear.isToggleCheckedStateOnClick = false
        tap(title) { host.openSettings() }
        tap(fill) { host.fillButton() }
        tap(clear) { host.clearButton() }
        tap(refill) { host.refillButton() }
        // Mizu's own haptics mark the detents (every 10 ml, the 50 ml marks, the ends)
        slider.isHapticFeedbackEnabled = false
        // 53 steps of 5 ml: dots at every step would be noise
        @Suppress("DEPRECATION")
        slider.isTickVisible = false
        // Drags snap onto the 50 ml marks; keys and TalkBack keep plain 5 ml steps
        slider.addOnChangeListener { s, v, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val ml = if (dragging) snapFill(v) else v.roundToInt()
            if (ml.toFloat() != v) s.value = ml.toFloat()
            host.slide(ml)
        }
        slider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(s: Slider) { dragging = true }
            override fun onStopTrackingTouch(s: Slider) { dragging = false; host.slideEnded() }
        })
        // While driving, taps on the controls do nothing (and don't fall through to the cup)
        for (v in listOf(title, fill, clear, refill, slider)) v.setOnTouchListener { _, _ -> driving }
        for (v in listOf(titleBox, fill, clear, refill)) pin(v)
    }

    private fun color(attr: Int) = MaterialColors.getColor(context, attr, "Mizu HUD")

    private fun tap(v: View, action: () -> Unit) = v.setOnClickListener {
        Haptics.play(Haptics.Kind.TAP)
        action()
    }

    /** Where each control's centre goes, dp; applied whenever it lays out, whatever size its style gives it. */
    private val centres = HashMap<View, Pair<Float, Float>>()

    private fun pin(v: View) = v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
        val (x, y) = centres[view] ?: return@addOnLayoutChangeListener
        if (x >= 0) view.x = x * density - view.width / 2f
        view.y = y * density - view.height / 2f
    }

    /** Put the controls where the HUD's layout says (dp), so they line up with the canvas. */
    fun place(hud: Hud) {
        centres[fill] = hud.fillBtn.centerX() to hud.fillBtn.centerY()
        centres[clear] = hud.clearBtn.centerX() to hud.clearBtn.centerY()
        centres[refill] = hud.refill.centerX() to hud.refill.centerY()
        centres[titleBox] = -1f to hud.top + 24 // x from its margin
        titleBox.layoutParams = (titleBox.layoutParams as FrameLayout.LayoutParams).apply { leftMargin = px(16f) }
        panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).apply {
            width = px(272f)
            leftMargin = px(hud.w - 14 - 272); topMargin = px(hud.top + 48 + 6)
        }
        // The panel grows from under the water button
        panel.pivotX = px(hud.fillBtn.centerX() - (hud.w - 14 - 272)).toFloat()
        panel.pivotY = 0f
        for (v in centres.keys) v.requestLayout()
        root.requestLayout()
    }

    private fun px(dp: Float) = (dp * density).roundToInt()

    // ------------------------------------------------------------------ state from the host

    fun setClear(on: Boolean) {
        clear.isChecked = on
        clear.setIconResource(if (on) R.drawable.ic_cup_on else R.drawable.ic_cup)
    }

    fun setFillOpen(open: Boolean, ml: Int, captionText: String) {
        if (open == fillOpen) return
        fillOpen = open
        fill.isChecked = open
        fill.setIconResource(if (open) R.drawable.ic_drop_on else R.drawable.ic_drop)
        panel.animate().cancel()
        if (open) {
            setFill(ml, captionText)
            panel.visibility = View.VISIBLE
            panel.alpha = 0f; panel.scaleX = 0.94f; panel.scaleY = 0.94f; panel.translationY = -4 * density
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(180).start()
        } else {
            panel.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(-4 * density).setDuration(140)
                .withEndAction { panel.visibility = View.GONE }.start()
        }
    }

    /** The water amount and what it means for the cup. */
    fun setFill(ml: Int, captionText: String) {
        val v = ((ml / FILL_STEP.toFloat()).roundToInt() * FILL_STEP).coerceIn(FILL_MIN, FILL_MAX).toFloat()
        if (slider.value != v) slider.value = v
        fillMl.text = "$ml ml"
        caption.text = captionText
    }

    /** Once a frame, after the engine lock: dim, driving, refill and calibration. Views change only when something did. */
    fun frame(dim: Float, driving: Boolean, refillShown: Boolean, calProgress: Float) {
        this.driving = driving
        val a = 1 - 0.65f * dim
        if (a != alpha) {
            alpha = a
            titleBox.alpha = a; fill.alpha = a; clear.alpha = a
            // Faded, each button would be drawn into a fresh offscreen buffer every frame;
            // a hardware layer keeps it as a texture and only fades that
            val layer = if (a < 1f) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
            if (titleBox.layerType != layer) for (v in arrayOf(titleBox, fill, clear)) v.setLayerType(layer, null)
            if (refillOn && !refillAnimating) refill.alpha = a
        }
        if (refillShown != refillOn) {
            refillOn = refillShown
            refillAnimating = true
            refill.animate().cancel()
            if (refillShown) {
                refill.visibility = View.VISIBLE
                refill.scaleX = 0.6f; refill.scaleY = 0.6f; refill.alpha = 0f
                refill.animate().scaleX(1f).scaleY(1f).alpha(alpha).setDuration(250).withEndAction { refillAnimating = false }.start()
            } else {
                refill.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(200)
                    .withEndAction { refill.visibility = View.INVISIBLE; refillAnimating = false }.start()
            }
        }
        if (calProgress >= 0) {
            if (calibrating.visibility != View.VISIBLE) calibrating.visibility = View.VISIBLE
            val p = (calProgress * 1000).roundToInt()
            if (p != calibrating.progress) calibrating.progress = p
        } else if (calibrating.visibility == View.VISIBLE) calibrating.visibility = View.INVISIBLE
    }

    fun detach() = (root.parent as? ViewGroup)?.removeView(root)
}
