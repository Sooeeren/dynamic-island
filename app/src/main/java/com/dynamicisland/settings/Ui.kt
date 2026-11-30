package com.dynamicisland.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.dynamicisland.R
import com.dynamicisland.ui.Palette
import com.dynamicisland.ui.dp
import com.dynamicisland.ui.dpi
import com.dynamicisland.ui.icon
import com.dynamicisland.ui.oval
import com.dynamicisland.ui.rounded
import com.dynamicisland.ui.text

/** Small view-building kit for the settings pages: grouped cards, rows, chips, colour dots, sliders. */
class Ui(val ctx: Context) {
    companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        val BG = 0xFF0B0B0F.toInt()
        val CARD = 0xFF17171D.toInt()
        val SELECTED = 0xFF0A84FF.toInt()
        val DIVIDER = 0x1FFFFFFF
    }

    fun lp(w: Int = MATCH, h: Int = WRAP, top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0, weight: Float = 0f) =
        LinearLayout.LayoutParams(w, h, weight).apply {
            topMargin = ctx.dpi(top); bottomMargin = ctx.dpi(bottom); marginStart = ctx.dpi(start); marginEnd = ctx.dpi(end)
        }

    fun column() = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    private fun ripple(bg: Drawable?, mask: Drawable? = null) =
        RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), bg, mask ?: rounded(Color.WHITE, ctx.dp(18)))

    fun title(text: String) = ctx.text(32f, Palette.WHITE, 700, lines = 2).apply { this.text = text }
    fun body(text: String) = ctx.text(15f, Palette.SECONDARY, lines = 6).apply { this.text = text }
    fun hint(text: String) = ctx.text(13f, Palette.SECONDARY, lines = 8).apply { this.text = text }

    /** A grouped card with an optional small caps header above it. Add rows with [add]. */
    fun section(parent: LinearLayout, header: String?): LinearLayout {
        if (header != null) {
            parent.addView(ctx.text(13f, Palette.SECONDARY, 600).apply {
                text = header.uppercase(); letterSpacing = 0.06f
            }, lp(top = 26, bottom = 8, start = 6))
        } else parent.addView(View(ctx), lp(h = ctx.dpi(16)))
        val card = column().apply { background = rounded(CARD, ctx.dp(18)); clipToOutline = true }
        parent.addView(card, lp())
        return card
    }

    fun add(card: LinearLayout, row: View) {
        if (card.childCount > 0) {
            card.addView(View(ctx).apply { setBackgroundColor(DIVIDER) }, LinearLayout.LayoutParams(MATCH, 1).apply {
                marginStart = ctx.dpi(18)
            })
        }
        card.addView(row, lp())
    }

    /** Rounded coloured square with a white icon, like iOS settings. */
    fun iconTile(res: Int, color: Int, size: Int = 30) = FrameLayout(ctx).apply {
        background = rounded(color, ctx.dp(size * 0.28f))
        addView(ImageView(ctx).apply { setImageDrawable(ctx.icon(res, Palette.WHITE)) },
            FrameLayout.LayoutParams(ctx.dpi(size * 0.62f), ctx.dpi(size * 0.62f), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(ctx.dpi(size), ctx.dpi(size))
    }

    /** Tappable row: [icon] title / subtitle  [value] › */
    fun navRow(title: String, subtitle: String? = null, icon: View? = null, value: String? = null, onClick: () -> Unit): LinearLayout =
        row().apply {
            setPadding(ctx.dpi(16), ctx.dpi(13), ctx.dpi(14), ctx.dpi(13))
            minimumHeight = ctx.dpi(56)
            background = ripple(null)
            isClickable = true
            setOnClickListener { onClick() }
            if (icon != null) addView(icon, (icon.layoutParams as? LinearLayout.LayoutParams ?: lp(ctx.dpi(30), ctx.dpi(30))).apply { marginEnd = ctx.dpi(14) })
            addView(column().apply {
                addView(ctx.text(16f, Palette.WHITE, 500).apply { text = title })
                if (subtitle != null) addView(ctx.text(13f, Palette.SECONDARY, lines = 3).apply { text = subtitle }, lp(top = 2))
            }, lp(w = 0, weight = 1f, end = 8))
            if (value != null) addView(ctx.text(14f, Palette.SECONDARY).apply { text = value; maxWidth = ctx.dpi(150) }, lp(w = WRAP, end = 6))
            addView(ctx.text(20f, 0x66FFFFFF).apply { text = "›" })
        }

    fun switchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val sw = Switch(ctx).apply {
            isChecked = checked
            thumbTintList = ColorStateList.valueOf(Palette.WHITE)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Palette.GREEN, 0xFF3A3A3F.toInt()),
            )
            setOnCheckedChangeListener { _, on -> onChange(on) }
        }
        return row().apply {
            setPadding(ctx.dpi(18), ctx.dpi(12), ctx.dpi(14), ctx.dpi(12))
            minimumHeight = ctx.dpi(56)
            isClickable = true
            background = ripple(null)
            setOnClickListener { sw.toggle() }
            addView(column().apply {
                addView(ctx.text(16f, Palette.WHITE, 500).apply { text = title })
                if (subtitle != null) addView(ctx.text(13f, Palette.SECONDARY, lines = 3).apply { text = subtitle }, lp(top = 2))
            }, lp(w = 0, weight = 1f, end = 10))
            addView(sw)
        }
    }

    /** Title plus a scrollable row of pill "chips"; exactly one is selected. */
    fun chipsRow(title: String, options: List<String>, selected: Int, subtitle: String? = null, onSelect: (Int) -> Unit): LinearLayout {
        val chips = row()
        val views = ArrayList<TextView>()
        fun paint(sel: Int) = views.forEachIndexed { i, v ->
            val on = i == sel
            v.background = ripple(rounded(if (on) SELECTED else 0x22FFFFFF, ctx.dp(100)), rounded(Color.WHITE, ctx.dp(100)))
            v.setTextColor(if (on) Palette.WHITE else 0xDDFFFFFF.toInt())
        }
        options.forEachIndexed { i, label ->
            val chip = ctx.text(14f, Palette.WHITE, 600).apply {
                text = label
                gravity = Gravity.CENTER
                setPadding(ctx.dpi(14), ctx.dpi(8), ctx.dpi(14), ctx.dpi(8))
                isClickable = true
                setOnClickListener { paint(i); onSelect(i) }
            }
            views += chip
            chips.addView(chip, lp(w = WRAP, end = 8))
        }
        paint(selected)
        return column().apply {
            tag = ::paint // lets a page move the selection without rebuilding itself
            setPadding(ctx.dpi(18), ctx.dpi(13), ctx.dpi(10), ctx.dpi(13))
            addView(ctx.text(16f, Palette.WHITE, 500).apply { text = title })
            if (subtitle != null) addView(ctx.text(13f, Palette.SECONDARY, lines = 3).apply { text = subtitle }, lp(top = 2))
            addView(HorizontalScrollView(ctx).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips)
            }, lp(top = 10))
        }
    }

    /** Title plus colour dots. Colour 0 means "automatic" and is drawn as a split dot. */
    fun colorRow(title: String, colors: List<Int>, selected: Int, subtitle: String? = null, onSelect: (Int) -> Unit): LinearLayout {
        val dots = row()
        val views = ArrayList<View>()
        fun paint(sel: Int) = views.forEachIndexed { i, v ->
            val c = colors[i]
            val fill = if (c == 0) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF5E5CE6.toInt(), 0xFF30D158.toInt()))
                .apply { shape = GradientDrawable.OVAL } else oval(c)
            if (colors[i] == sel) fill.setStroke(ctx.dpi(3), Palette.WHITE) else fill.setStroke(ctx.dpi(1), 0x33FFFFFF)
            v.background = fill
        }
        colors.forEachIndexed { i, c ->
            val dot = FrameLayout(ctx).apply {
                isClickable = true
                setOnClickListener { paint(c); onSelect(c) }
                if (c == 0) addView(ctx.text(11f, Palette.WHITE, 700).apply { text = "A"; gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(MATCH, MATCH))
            }
            views += dot
            dots.addView(dot, lp(w = ctx.dpi(32), h = ctx.dpi(32), end = 10))
        }
        paint(selected)
        return column().apply {
            setPadding(ctx.dpi(18), ctx.dpi(13), ctx.dpi(10), ctx.dpi(13))
            addView(ctx.text(16f, Palette.WHITE, 500).apply { text = title })
            if (subtitle != null) addView(ctx.text(13f, Palette.SECONDARY, lines = 3).apply { text = subtitle }, lp(top = 2))
            addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(dots) }, lp(top = 10))
        }
    }

    fun sliderRow(title: String, min: Int, max: Int, value: Int, unit: String, onChange: (Int) -> Unit): LinearLayout {
        val label = ctx.text(14f, Palette.SECONDARY)
        fun show(v: Int) {
            label.text = when {
                unit == "dp" && min < 0 && v > 0 -> "+$v dp"
                unit == "dp" -> "$v dp"
                else -> "$v$unit"
            }
        }
        val bar = SeekBar(ctx).apply {
            this.min = min; this.max = max; progress = value
            progressTintList = ColorStateList.valueOf(SELECTED)
            thumbTintList = ColorStateList.valueOf(Palette.WHITE)
            progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { show(p); if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        show(value)
        return column().apply {
            setPadding(ctx.dpi(18), ctx.dpi(12), ctx.dpi(10), ctx.dpi(6))
            addView(row().apply {
                addView(ctx.text(16f, Palette.WHITE, 500).apply { text = title }, lp(w = 0, weight = 1f))
                addView(label, lp(w = WRAP, end = 8))
            })
            addView(bar, lp(top = 4))
        }
    }

    /** A full-width filled button. */
    fun button(label: String, color: Int = SELECTED, onClick: () -> Unit) = ctx.text(16f, Palette.WHITE, 600).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(0, ctx.dpi(14), 0, ctx.dpi(14))
        background = ripple(rounded(color, ctx.dp(16)), rounded(Color.WHITE, ctx.dp(16)))
        isClickable = true
        setOnClickListener { onClick() }
    }

    fun smallButton(label: String, onClick: () -> Unit) = ctx.text(14f, Palette.WHITE, 600).apply {
        text = label
        gravity = Gravity.CENTER
        setPadding(ctx.dpi(16), ctx.dpi(9), ctx.dpi(16), ctx.dpi(9))
        background = ripple(rounded(0x2EFFFFFF, ctx.dp(100)), rounded(Color.WHITE, ctx.dp(100)))
        isClickable = true
        setOnClickListener { onClick() }
    }

    /** Back button + page title header. */
    fun header(title: String, onBack: (() -> Unit)?): LinearLayout = column().apply {
        if (onBack != null) {
            addView(row().apply {
                isClickable = true
                background = ripple(null, rounded(Color.WHITE, ctx.dp(100)))
                setPadding(ctx.dpi(2), ctx.dpi(6), ctx.dpi(12), ctx.dpi(6))
                setOnClickListener { onBack() }
                addView(ctx.text(22f, SELECTED, 400).apply { text = "‹" }, lp(w = WRAP, end = 4))
                addView(ctx.text(16f, SELECTED, 500).apply { text = "Back" })
            }, lp(w = WRAP, bottom = 4))
        }
        addView(title(title))
    }
}
