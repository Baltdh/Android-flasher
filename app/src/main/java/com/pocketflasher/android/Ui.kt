package com.pocketflasher.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal object Palette {
    const val BACKGROUND = 0xFF10141C.toInt()
    const val SURFACE = 0xFF1B2230.toInt()
    const val FIELD = 0xFF131925.toInt()
    const val OUTLINE = 0xFF3A465C.toInt()
    const val ACCENT = 0xFFFFC857.toInt()
    const val ON_ACCENT = 0xFF10141C.toInt()
    const val TEXT = 0xFFF4F6FA.toInt()
    const val TEXT_MUTED = 0xFFADB7C7.toInt()
    const val SUCCESS = 0xFF6FD69A.toInt()
    const val ERROR = 0xFFFF8A80.toInt()
}

internal enum class Tone(val color: Int) {
    INFO(Palette.TEXT_MUTED), SUCCESS(Palette.SUCCESS), WARNING(Palette.ACCENT), ERROR(Palette.ERROR)
}

/** Componentes visuais do app, construídos só com views do Android. */
internal class Ui(private val context: Context) {
    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun matchWrap(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(top) }

    fun shape(fill: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (outline != null) setStroke(dp(1), outline)
    }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun text(value: String, size: Float = 14f, color: Int = Palette.TEXT_MUTED, bold: Boolean = false) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            setLineSpacing(0f, 1.15f)
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    fun heading(value: String, size: Float) = text(value, size, Palette.TEXT, bold = true).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    /** Cartão com título; [step] numera só as etapas que precisam ser feitas em ordem. */
    fun card(parent: LinearLayout, title: String, step: Int? = null): LinearLayout {
        val card = column().apply {
            background = shape(Palette.SURFACE, 16)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        if (step != null) {
            row.addView(text(step.toString(), 14f, Palette.ACCENT, bold = true).apply {
                gravity = Gravity.CENTER
                background = shape(Palette.SURFACE, 14, Palette.ACCENT)
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) })
        }
        row.addView(heading(title, 18f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row, matchWrap())
        parent.addView(card, matchWrap(12))
        return card
    }

    fun field(view: View) = view.apply {
        background = shape(Palette.FIELD, 10, Palette.OUTLINE)
    }

    fun primaryButton(label: String, onClick: () -> Unit) =
        button(label, Palette.ON_ACCENT, shape(Palette.ACCENT, 12), 0x33000000, onClick)

    fun secondaryButton(label: String, onClick: () -> Unit) =
        button(label, Palette.TEXT, shape(Palette.SURFACE, 12, Palette.OUTLINE), 0x33FFFFFF, onClick)

    private fun button(label: String, color: Int, fill: Drawable, ripple: Int, onClick: () -> Unit) =
        Button(context).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTextColor(color)
            background = RippleDrawable(ColorStateList.valueOf(ripple), fill, null)
            stateListAnimator = null
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener { onClick() }
        }
}
