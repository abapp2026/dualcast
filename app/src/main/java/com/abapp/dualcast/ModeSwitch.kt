package com.abapp.dualcast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/**
 * Two big choices that explain themselves: MIRROR (every screen shows the same whole picture: the same dot in
 * both phones) or SPLIT (one picture continues from phone to phone: one big dot across both phones).
 * The view only reports a tap ([onChange]); the screen decides and sets [split].
 */
class ModeSwitch(context: Context) : View(context) {

    var split = true
        set(v) {
            field = v
            invalidate()
        }

    var onChange: ((Boolean) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()
    private val pad = context.dp(4).toFloat()

    init {
        contentDescription = "Mirror or split"
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = context.dp(14).toFloat()

        // the track
        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = K_SURFACE
        canvas.drawRoundRect(rect, r, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1).toFloat()
        paint.color = K_LINE
        canvas.drawRoundRect(rect, r, r, paint)

        val segW = (w - 2 * pad) / 2f
        // the chosen half
        val sel = if (split) 1 else 0
        rect.set(pad + sel * segW, pad, pad + (sel + 1) * segW, h - pad)
        paint.style = Paint.Style.FILL
        paint.color = K_ACCENT_DIM
        canvas.drawRoundRect(rect, r - pad, r - pad, paint)
        paint.style = Paint.Style.STROKE
        paint.color = K_ACCENT
        canvas.drawRoundRect(rect, r - pad, r - pad, paint)

        for (i in 0..1) {
            val on = i == sel
            val color = if (on) K_ACCENT else K_MUTED
            val name = if (i == 0) "Mirror" else "Split"
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = context.dp(14).toFloat()
            val textW = paint.measureText(name)
            val iconW = context.dp(30).toFloat()
            val gap = context.dp(10).toFloat()
            val start = pad + i * segW + (segW - (iconW + gap + textW)) / 2f
            drawPhones(canvas, start, h / 2f, i == 1, color)
            paint.style = Paint.Style.FILL
            paint.color = if (on) K_TEXT else K_MUTED
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(name, start + iconW + gap, h / 2f + paint.textSize * 0.35f, paint)
        }
    }

    /** Two little phones. Mirror: the same dot in each. Split: ONE dot that goes across both. */
    private fun drawPhones(canvas: Canvas, left: Float, cy: Float, asSplit: Boolean, color: Int) {
        val pw = context.dp(12).toFloat()
        val ph = context.dp(22).toFloat()
        val gap = context.dp(4).toFloat()
        val rr = context.dp(3).toFloat()
        val top = cy - ph / 2f
        val x1 = left
        val x2 = left + pw + gap

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(1.6f)
        paint.color = color
        rect.set(x1, top, x1 + pw, top + ph)
        canvas.drawRoundRect(rect, rr, rr, paint)
        rect.set(x2, top, x2 + pw, top + ph)
        canvas.drawRoundRect(rect, rr, rr, paint)

        paint.style = Paint.Style.FILL
        if (asSplit) {
            // one big dot, cut by the two phones
            clip.reset()
            rect.set(x1, top, x1 + pw, top + ph)
            clip.addRoundRect(rect, rr, rr, Path.Direction.CW)
            rect.set(x2, top, x2 + pw, top + ph)
            clip.addRoundRect(rect, rr, rr, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawCircle(x1 + pw + gap / 2f, cy, context.dp(9).toFloat(), paint)
            canvas.restore()
        } else {
            canvas.drawCircle(x1 + pw / 2f, cy, context.dp(3.6f), paint)
            canvas.drawCircle(x2 + pw / 2f, cy, context.dp(3.6f), paint)
        }
    }

    private fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                val wantSplit = ev.x >= width / 2f
                performClick()
                if (wantSplit != split) onChange?.invoke(wantSplit)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
