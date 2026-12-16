package com.abapp.dualcast

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.TextView

// Shared look & feel (dark theme)
val C_BG = Color.parseColor("#0E1014")
val C_CARD = Color.parseColor("#181B22")
val C_CARD_SEL = Color.parseColor("#1B2845")
val C_CHIP = Color.parseColor("#262B36")
val C_ACCENT = Color.parseColor("#4C8DFF")
val C_ACCENT2 = Color.parseColor("#7B61FF")
val C_TEXT = Color.parseColor("#F2F4F8")
val C_MUTED = Color.parseColor("#8A91A0")
val C_GREEN = Color.parseColor("#3DDC84")
val C_RED = Color.parseColor("#FF5C5C")
val C_ORANGE = Color.parseColor("#FF8A5C")

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(
    color: Int,
    radiusDp: Int,
    strokeColor: Int = Color.TRANSPARENT,
    strokeDp: Int = 0
): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radiusDp).toFloat()
    if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
}

fun Context.gradient(c1: Int, c2: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
        cornerRadius = dp(radiusDp).toFloat()
    }

fun Context.oval(color: Int, strokeColor: Int = Color.TRANSPARENT, strokeDp: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
    }

fun Context.label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

/** Big "1 / 3" badge: tells the user which part of the picture a screen shows. Hidden until [flash]. */
fun Context.partBadge(): TextView = label("", 44f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER
    background = rounded(Color.parseColor("#B314161B"), 28)
    setPadding(dp(28), dp(14), dp(28), dp(14))
    alpha = 0f
    visibility = View.GONE
}

fun TextView.flash(message: String, holdMs: Long = 2500) {
    text = message
    animate().cancel()
    visibility = View.VISIBLE
    alpha = 1f
    animate().alpha(0f).setStartDelay(holdMs).setDuration(400)
        .withEndAction { visibility = View.GONE }.start()
}