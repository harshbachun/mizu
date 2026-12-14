package com.mizu.nativeapp.ui

import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.listitem.ListItemLayout
import com.google.android.material.materialswitch.MaterialSwitch
import com.mizu.nativeapp.R

/**
 * A Material 3 page: a large top app bar that collapses as you scroll, then
 * sections of segmented list rows (rounded as a group, the Android 16
 * settings look), with notes under them. Used by Settings and the drive pages.
 */
class Page(val activity: AppCompatActivity, title: String) {
    private val inflater = activity.layoutInflater
    private val d = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()

    val root: View = inflater.inflate(R.layout.page, null)
    val toolbar: MaterialToolbar = root.findViewById(R.id.toolbar)
    val body: LinearLayout = root.findViewById(R.id.body)
    val primary = MaterialColors.getColor(root, androidx.appcompat.R.attr.colorPrimary)

    init {
        activity.enableEdgeToEdge()
        root.findViewById<CollapsingToolbarLayout>(R.id.collapsing).title = title
        toolbar.setNavigationOnClickListener { activity.finish() }
        // The app bar handles the status bar itself; the list keeps clear of the navigation bar
        val scroll = root.findViewById<NestedScrollView>(R.id.scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, 0, b.right, b.bottom + dp(24))
            insets
        }
        activity.setContentView(root)
    }

    /** A group of rows under a small header; rows are rounded together as one segmented list. */
    inner class Section(val list: LinearLayout) {
        private val items = mutableListOf<ListItemLayout>()
        fun add(item: ListItemLayout) {
            list.addView(item, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (items.isNotEmpty()) topMargin = dp(2)
            })
            items.add(item)
            for ((i, it) in items.withIndex()) it.updateAppearance(i, items.size)
        }
    }

    fun section(header: String?): Section {
        if (header != null) body.addView(TextView(activity).apply {
            text = header
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setTextColor(primary)
            setPadding(dp(32), dp(20), dp(32), dp(8))
        })
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(16); rightMargin = dp(16)
            if (header == null) topMargin = dp(8)
        })
        return Section(list)
    }

    fun footer(text: String) = TextView(activity).apply {
        this.text = text
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        setTextColor(MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnSurfaceVariant))
        setPadding(dp(32), dp(8), dp(32), 0)
    }.also { body.addView(it) }

    /**
     * A row: headline, optional supporting text and value at the end; a
     * chevron when it opens a page. `accent` colours the headline and icon
     * in the primary colour, for rows that ask for something.
     */
    fun row(section: Section, title: String, subtitle: String? = null, value: String? = null,
            @DrawableRes icon: Int = 0, accent: Boolean = false, onClick: (() -> Unit)? = null): Row {
        val item = inflater.inflate(R.layout.list_row, section.list, false) as ListItemLayout
        val r = Row(item)
        r.title.text = title
        r.set(subtitle = subtitle, value = value)
        if (icon != 0) r.icon.apply { setImageResource(icon); visibility = View.VISIBLE }
        if (accent) {
            r.title.setTextColor(primary)
            r.icon.imageTintList = android.content.res.ColorStateList.valueOf(primary)
        }
        if (onClick != null) {
            item.setOnClickListener { onClick() }
            if (!accent) item.findViewById<ImageView>(R.id.chevron).visibility = View.VISIBLE
        }
        section.add(item)
        return r
    }

    class Row(val item: View) {
        val icon: ImageView = item.findViewById(R.id.icon)
        val title: TextView = item.findViewById(R.id.title)
        val subtitle: TextView = item.findViewById(R.id.subtitle)
        val value: TextView = item.findViewById(R.id.value)
        val toggle: MaterialSwitch = item.findViewById(R.id.toggle)
        fun set(title: String? = null, subtitle: String? = null, value: String? = null) {
            title?.let { this.title.text = it }
            subtitle?.let { this.subtitle.text = it; this.subtitle.visibility = View.VISIBLE }
            value?.let { this.value.text = it; this.value.visibility = View.VISIBLE }
        }
    }

    /** A row with a switch at the end; tapping anywhere on the row flips it. */
    fun switchRow(section: Section, title: String, subtitle: String?, @DrawableRes icon: Int, on: Boolean, changed: (Boolean) -> Unit): MaterialSwitch {
        val r = row(section, title, subtitle, icon = icon)
        val sw = r.toggle
        sw.visibility = View.VISIBLE
        sw.isChecked = on
        // Listen only after the first state is set, or building the page would flip the setting
        sw.setOnCheckedChangeListener { _, b -> changed(b) }
        r.item.setOnClickListener { sw.toggle() }
        return sw
    }

    /** Share · Save file · Delete (Delete only when `delete` is given). */
    fun actions(share: () -> Unit, save: () -> Unit, delete: (() -> Unit)?) {
        val v = inflater.inflate(R.layout.drive_actions, body, false)
        v.findViewById<MaterialButton>(R.id.share).setOnClickListener { share() }
        v.findViewById<MaterialButton>(R.id.save).setOnClickListener { save() }
        v.findViewById<MaterialButton>(R.id.delete).apply {
            if (delete == null) visibility = View.GONE else setOnClickListener { delete() }
        }
        body.addView(v)
    }

    /** The log: monospace and selectable, in its own card. */
    fun log(header: String): TextView {
        body.addView(TextView(activity).apply {
            text = header
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setTextColor(primary)
            setPadding(dp(32), dp(20), dp(32), dp(8))
        })
        val card = inflater.inflate(R.layout.log_card, body, false)
        body.addView(card)
        return card.findViewById(R.id.log)
    }
}
