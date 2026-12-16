package com.abapp.dualcast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.abs

/**
 * Lets the user drag a floating window (overlay) anywhere on the screen and remembers where it was left.
 * The place is saved as a fraction of the free space (0 = left / top edge, 1 = right / bottom edge),
 * so it stays sensible when the display turns or the control gets wider or narrower.
 * The window must use gravity TOP | LEFT (NOT START: on a right-to-left phone START means the right edge
 * and the drag would go the wrong way): its x / y are then plain offsets from the top-left corner.
 */
object FloatDrag {
    private const val PREFS = "dualcast"

    /** Real size of the display, in pixels, the way it is held right now. */
    fun screen(context: Context, wm: WindowManager): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels, dm.heightPixels)
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Put [view] where the user left it ([key]), or at the default place the first time:
     * [defFx] of the way across, [defTopPx] from the top. Always keeps it fully on screen.
     * Returns false when the view has no size yet.
     */
    fun restore(context: Context, wm: WindowManager, view: View, lp: WindowManager.LayoutParams, key: String, defFx: Float, defTopPx: Int): Boolean {
        val (sw, sh) = screen(context, wm)
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return false
        val maxX = (sw - w).coerceAtLeast(0)
        val maxY = (sh - h).coerceAtLeast(0)
        val fx = prefs(context).getFloat("float_${key}_x", defFx).coerceIn(0f, 1f)
        val fy = prefs(context).getFloat("float_${key}_y", -1f)
        val x = (fx * maxX).toInt()
        val y = if (fy < 0f) defTopPx.coerceIn(0, maxY) else (fy.coerceIn(0f, 1f) * maxY).toInt()
        apply(wm, view, lp, x, y)
        return true
    }

    /** Keep [view] fully on screen where it is now (its size may have changed). */
    fun clamp(context: Context, wm: WindowManager, view: View, lp: WindowManager.LayoutParams) {
        val (sw, sh) = screen(context, wm)
        if (view.width <= 0 || view.height <= 0) return
        val x = lp.x.coerceIn(0, (sw - view.width).coerceAtLeast(0))
        val y = lp.y.coerceIn(0, (sh - view.height).coerceAtLeast(0))
        apply(wm, view, lp, x, y)
    }

    private fun apply(wm: WindowManager, view: View, lp: WindowManager.LayoutParams, x: Int, y: Int) {
        if (x == lp.x && y == lp.y) return
        lp.x = x
        lp.y = y
        try { wm.updateViewLayout(view, lp) } catch (_: Exception) {}
    }

    /** Forget the saved place: the next [restore] uses the default again. */
    fun reset(context: Context, key: String) {
        prefs(context).edit().remove("float_${key}_x").remove("float_${key}_y").apply()
    }

    /**
     * Moves the window [view] while a finger drags on it. The caller feeds it the touch events of the
     * view (see LocalViewer: onInterceptTouchEvent / onTouchEvent of the control), so a press on ANY part
     * of the control can start a drag, while a plain tap still reaches the buttons.
     */
    class Dragger(
        private val context: Context,
        private val wm: WindowManager,
        private val view: View,
        private val lp: WindowManager.LayoutParams,
        private val key: String
    ) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0

        /** True from the moment the finger moved far enough until it lifts. */
        var dragging = false
            private set

        fun down(ev: MotionEvent) {
            downX = ev.rawX
            downY = ev.rawY
            startX = lp.x
            startY = lp.y
            dragging = false
        }

        /** Has the finger moved far enough to count as a drag (and not as a tap)? */
        fun exceeded(ev: MotionEvent): Boolean =
            dragging || abs(ev.rawX - downX) > slop || abs(ev.rawY - downY) > slop

        fun move(ev: MotionEvent) {
            if (!exceeded(ev)) return
            dragging = true
            val (sw, sh) = screen(context, wm)
            val x = (startX + (ev.rawX - downX)).toInt().coerceIn(0, (sw - view.width).coerceAtLeast(0))
            val y = (startY + (ev.rawY - downY)).toInt().coerceIn(0, (sh - view.height).coerceAtLeast(0))
            apply(wm, view, lp, x, y)
        }

        /** The finger lifted: remember the place. */
        fun up() {
            if (dragging) {
                val (sw, sh) = screen(context, wm)
                val maxX = (sw - view.width).coerceAtLeast(0)
                val maxY = (sh - view.height).coerceAtLeast(0)
                prefs(context).edit()
                    .putFloat("float_${key}_x", if (maxX > 0) lp.x.toFloat() / maxX else 0.5f)
                    .putFloat("float_${key}_y", if (maxY > 0) lp.y.toFloat() / maxY else 0f)
                    .apply()
            }
            dragging = false
        }
    }

    /** Six little dots: "you can grab and move this". */
    fun grip(context: Context): View = object : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A93A3.toInt() }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val gx = width / 2f
            val gy = height / 2f
            for (i in -1..1) for (j in -1..0) c.drawCircle(gx + (j + 0.5f) * 6f * d, gy + i * 6f * d, 1.7f * d, p)
        }
    }
}