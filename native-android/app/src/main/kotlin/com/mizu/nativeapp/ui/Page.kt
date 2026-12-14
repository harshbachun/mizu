package com.mizu.nativeapp.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * A settings-style page built from plain Android views (no libraries): a
 * large title, grouped rounded sections of rows, and footnotes, in the
 * system's light or dark look. Used by Settings and the drive pages.
 */
class Page(val activity: Activity, title: String, back: String) {
    val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val bg = if (night) Color.BLACK else 0xFFF2F2F7.toInt()
    val card = if (night) 0xFF1C1C1E.toInt() else Color.WHITE
    val fg = if (night) Color.WHITE else Color.BLACK
    val fg2 = if (night) 0xFF8E8E93.toInt() else 0xFF6C6C70.toInt()
    val line = if (night) 0xFF38383A.toInt() else 0xFFC6C6C8.toInt()
    val accent = if (night) 0xFF5AC8FA.toInt() else 0xFF0A84FF.toInt()
    val red = 0xFFFF453A.toInt()
    private val d = activity.resources.displayMetrics.density
    fun dp(v: Float) = (v * d).toInt()
    fun dp(v: Int) = dp(v.toFloat())

    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(activity).apply {
        setBackgroundColor(bg)
        isFillViewport = true
        addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    init {
        activity.window.setBackgroundDrawable(ColorDrawable(bg))
        // Edge to edge: keep the content clear of the status and navigation bars
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            body.setPadding(b.left, b.top, b.right, b.bottom + dp(24))
            insets
        }
        // Back, top left, in the accent colour
        body.addView(TextView(activity).apply {
            text = "‹ $back"
            setTextColor(accent)
            textSize = 17f
            setPadding(dp(16), dp(12), dp(16), dp(4))
            background = ripple(Color.TRANSPARENT, 0f)
            setOnClickListener { activity.finish() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(TextView(activity).apply {
            text = title
            setTextColor(fg)
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, 700, false)
            setPadding(dp(20), dp(2), dp(20), dp(6))
        })
        activity.setContentView(scroll)
        // Dark status bar icons on the light page (the window has a view only after setContentView)
        activity.window.insetsController?.setSystemBarsAppearance(
            if (night) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
    }

    fun ripple(base: Int, radius: Float): RippleDrawable {
        val shape = GradientDrawable().apply { setColor(base); cornerRadius = radius }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = radius }
        return RippleDrawable(ColorStateList.valueOf(if (night) 0x33FFFFFF else 0x1F000000), shape, mask)
    }

    /** A section: its small header, a rounded card to put rows in, and the card returned. */
    fun section(header: String?): LinearLayout {
        if (header != null) body.addView(TextView(activity).apply {
            text = header.uppercase()
            setTextColor(fg2)
            textSize = 13f
            letterSpacing = 0.02f
            setPadding(dp(36), dp(22), dp(36), dp(7))
        })
        val c = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(card); cornerRadius = dp(12).toFloat() }
            clipToOutline = true
        }
        body.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(16); rightMargin = dp(16)
            if (header == null) topMargin = dp(20)
        })
        return c
    }

    fun footer(text: String) = TextView(activity).apply {
        this.text = text
        setTextColor(fg2)
        textSize = 13f
        setLineSpacing(0f, 1.15f)
        setPadding(dp(36), dp(7), dp(36), dp(0))
    }.also { body.addView(it) }

    /** A hairline between rows, inset like iOS. */
    private fun divider(card: LinearLayout) {
        if (card.childCount == 0) return
        card.addView(View(activity).apply { setBackgroundColor(line) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(0.5f))).apply { leftMargin = dp(16) })
    }

    /** A row: title, optional subtitle, optional value at the right, chevron when it opens something. */
    fun row(card: LinearLayout, title: String, subtitle: String? = null, value: String? = null,
            color: Int = fg, onClick: (() -> Unit)? = null): Row {
        divider(card)
        val r = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), dp(10), dp(14), dp(10))
            if (onClick != null) { background = ripple(Color.TRANSPARENT, 0f); setOnClickListener { onClick() } }
        }
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val t = TextView(activity).apply { text = title; setTextColor(color); textSize = 17f; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        texts.addView(t)
        val s = TextView(activity).apply {
            setTextColor(fg2); textSize = 14f; setPadding(0, dp(2), 0, 0)
            visibility = if (subtitle == null) View.GONE else View.VISIBLE
            text = subtitle
        }
        texts.addView(s)
        r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = TextView(activity).apply {
            setTextColor(fg2); textSize = 17f; setPadding(dp(8), 0, 0, 0)
            visibility = if (value == null) View.GONE else View.VISIBLE
            text = value
        }
        r.addView(v)
        if (onClick != null && color == fg) r.addView(TextView(activity).apply {
            text = "›"; setTextColor(fg2.withAlphaInt(0.7)); textSize = 22f; setPadding(dp(10), 0, 0, dp(2))
        })
        card.addView(r)
        return Row(t, s, v)
    }

    class Row(val title: TextView, val subtitle: TextView, val value: TextView) {
        fun set(title: String? = null, subtitle: String? = null, value: String? = null) {
            title?.let { this.title.text = it }
            subtitle?.let { this.subtitle.text = it; this.subtitle.visibility = View.VISIBLE }
            value?.let { this.value.text = it; this.value.visibility = View.VISIBLE }
        }
    }

    fun switchRow(card: LinearLayout, title: String, on: Boolean, changed: (Boolean) -> Unit): Switch {
        divider(card)
        val sw = Switch(activity).apply {
            text = title
            textSize = 17f
            setTextColor(fg)
            isChecked = on
            minimumHeight = dp(48)
            setPadding(dp(16), dp(6), dp(14), dp(6))
            setOnCheckedChangeListener { _, b -> changed(b) }
        }
        card.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return sw
    }

    /** A row of pill buttons under a section, e.g. Share · Save · Delete. */
    fun buttons(vararg items: Triple<String, Int, () -> Unit>) {
        val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(16), dp(14), dp(16), 0) }
        for ((i, b) in items.withIndex()) {
            r.addView(TextView(activity).apply {
                text = b.first
                setTextColor(b.second)
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, 600, false)
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                background = ripple(card, dp(22).toFloat())
                setOnClickListener { b.third() }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(10) })
        }
        body.addView(r)
    }

    /** Monospace text in a card, selectable: the log. */
    fun mono(card: LinearLayout): TextView = TextView(activity).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(fg)
        setLineSpacing(0f, 1.1f)
        setTextIsSelectable(true)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }.also { card.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }

    private fun Int.withAlphaInt(a: Double) = (this and 0xFFFFFF) or ((a * 255).toInt() shl 24)
}
