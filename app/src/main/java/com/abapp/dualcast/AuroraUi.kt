package com.abapp.dualcast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import kotlin.math.max
import kotlin.math.min

// Look of the main screen: flat, dark and quiet. One accent colour, thin lines, no glow, no gradients.

val K_BG = Color.parseColor("#0E0F12")
val K_SURFACE = Color.parseColor("#17181C")
val K_RAISED = Color.parseColor("#1F2126")
val K_LINE = Color.parseColor("#2A2C32")
val K_TEXT = Color.parseColor("#ECEDEF")
val K_MUTED = Color.parseColor("#8B8F99")
val K_ACCENT = Color.parseColor("#4F8CFF")
val K_ACCENT_DIM = Color.parseColor("#1A2B4D") // the accent, very dark: the fill of something selected
val K_OK = Color.parseColor("#3DD68C")
val K_DANGER = Color.parseColor("#E5484D")

/** A flat panel: a solid fill and a 1dp line. */
fun Context.panel(radiusDp: Int, fill: Int = K_SURFACE, line: Int = K_LINE): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(maxOf(1, resources.displayMetrics.density.toInt()), line)
    }

/** A panel that is on / selected: dark accent fill and an accent line. */
fun Context.panelOn(radiusDp: Int): GradientDrawable = panel(radiusDp, K_ACCENT_DIM, K_ACCENT)

/** A solid shape without a line (buttons). */
fun Context.solid(color: Int, radiusDp: Int): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

/** Simple line icons drawn on a 24 x 24 grid, so every switch can be a big icon without a text. */
class IconView(context: Context, kind: IconView.Kind) : View(context) {

    enum class Kind { SPLIT, SOUND, SOUND_OFF, LINK, CAST, STOP, COLUMNS, ROWS }

    var kind: Kind = kind
        set(v) {
            field = v
            invalidate()
        }
    var tint: Int = Color.WHITE
        set(v) {
            field = v
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.9f
    }
    private val rect = RectF()
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val s = min(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
        canvas.scale(s, s)
        paint.color = tint
        paint.style = Paint.Style.STROKE
        when (kind) {
            Kind.SPLIT -> {
                rect.set(3f, 4f, 11f, 20f); canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
                rect.set(13f, 4f, 21f, 20f); canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
            }
            Kind.SOUND, Kind.SOUND_OFF -> {
                path.reset()
                path.moveTo(3.5f, 9.5f); path.lineTo(7.5f, 9.5f); path.lineTo(12f, 5.5f)
                path.lineTo(12f, 18.5f); path.lineTo(7.5f, 14.5f); path.lineTo(3.5f, 14.5f); path.close()
                canvas.drawPath(path, paint)
                if (kind == Kind.SOUND) {
                    rect.set(12f - 4.5f, 12f - 4.5f, 12f + 4.5f, 12f + 4.5f)
                    canvas.drawArc(rect, -45f, 90f, false, paint)
                    rect.set(12f - 8.5f, 12f - 8.5f, 12f + 8.5f, 12f + 8.5f)
                    canvas.drawArc(rect, -45f, 90f, false, paint)
                } else {
                    canvas.drawLine(16f, 9.5f, 21f, 14.5f, paint)
                    canvas.drawLine(21f, 9.5f, 16f, 14.5f, paint)
                }
            }
            Kind.LINK -> {
                canvas.rotate(-45f, 12f, 12f)
                rect.set(2f, 8.5f, 13.5f, 15.5f); canvas.drawRoundRect(rect, 3.5f, 3.5f, paint)
                rect.set(10.5f, 8.5f, 22f, 15.5f); canvas.drawRoundRect(rect, 3.5f, 3.5f, paint)
            }
            Kind.CAST -> {
                path.reset()
                path.moveTo(3f, 8f); path.lineTo(3f, 5f); path.lineTo(21f, 5f); path.lineTo(21f, 19f); path.lineTo(14f, 19f)
                canvas.drawPath(path, paint)
                rect.set(3f - 5f, 19f - 5f, 3f + 5f, 19f + 5f); canvas.drawArc(rect, -90f, 90f, false, paint)
                rect.set(3f - 9.5f, 19f - 9.5f, 3f + 9.5f, 19f + 9.5f); canvas.drawArc(rect, -90f, 90f, false, paint)
                paint.style = Paint.Style.FILL
                canvas.drawCircle(3.8f, 18.2f, 1.3f, paint)
            }
            Kind.STOP -> {
                paint.style = Paint.Style.FILL
                rect.set(6f, 6f, 18f, 18f)
                canvas.drawRoundRect(rect, 3f, 3f, paint)
            }
            Kind.COLUMNS -> {
                rect.set(3f, 5f, 21f, 19f); canvas.drawRoundRect(rect, 3f, 3f, paint)
                canvas.drawLine(12f, 5f, 12f, 19f, paint)
            }
            Kind.ROWS -> {
                rect.set(3f, 5f, 21f, 19f); canvas.drawRoundRect(rect, 3f, 3f, paint)
                canvas.drawLine(3f, 12f, 21f, 12f, paint)
            }
        }
        canvas.restore()
    }
}

/** Children flow from left to right and wrap to the next line. A child with MATCH_PARENT width gets a line of its own. */
class FlowLayout(context: Context, private val hGap: Int, private val vGap: Int) : ViewGroup(context) {

    private var xs = IntArray(0)
    private var ys = IntArray(0)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        if (xs.size < childCount) {
            xs = IntArray(childCount)
            ys = IntArray(childCount)
        }
        var x = 0
        var y = 0
        var lineH = 0
        var any = false
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val full = c.layoutParams?.width == LayoutParams.MATCH_PARENT
            c.measure(
                MeasureSpec.makeMeasureSpec(maxW, if (full) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            )
            val w = c.measuredWidth
            val h = c.measuredHeight
            if (any && (full || x + w > maxW)) {
                y += lineH + vGap
                x = 0
                lineH = 0
            }
            xs[i] = x
            ys[i] = y
            x += w + hGap
            lineH = max(lineH, h)
            any = true
            if (full) x = maxW + hGap // the next child starts a new line
        }
        val total = if (any) y + lineH else 0
        setMeasuredDimension(
            resolveSize(maxW + paddingLeft + paddingRight, widthMeasureSpec),
            total + paddingTop + paddingBottom
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val left = paddingLeft + xs[i]
            val top = paddingTop + ys[i]
            c.layout(left, top, left + c.measuredWidth, top + c.measuredHeight)
        }
    }
}