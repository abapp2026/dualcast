package com.abapp.dualcast

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The live layout editor of the control panel.
 *
 * - Every phone is drawn in its REAL shape and relative size (from the real screen it reported), with its
 *   REAL resolution written on it, so a small phone, a big phone and a tablet look different here
 *   exactly as they are on the table. The screens are ATTACHED: they touch each other, row by row, as they lie
 *   on the table (a tablet in the next row does not push the phones above it apart). Each one shows ITS REAL PART of the picture (same math as the real
 *   screens), so what you see here is what the screens show - also while casting (zoom / pan / fit / fill /
 *   rotation done on any phone).
 * - DRAG a phone to another cell (empty = move, occupied = swap). It follows your finger.
 * - ROTATE a phone: tap its round arrow, or twist it with two fingers. It snaps to 90 degrees.
 */
class WallEditorView(context: Context) : View(context) {

    /**
     * [size] = real size in mm as the phone is held (null = unknown: drawn as a typical phone),
     * [res] = its real resolution as text, e.g. "1080x2400".
     */
    class Item(
        val host: String, val name: String, var col: Int, var row: Int, var rot: Int,
        val size: ScreenSize? = null, val res: String = "",
        var va: Int = 0 // height in its row: -1 stuck to the top, 0 centred, 1 stuck to the bottom
    )

    /** Smooth on-screen position (the phone's centre, in pixels) and angle (clockwise degrees, continuous) of one phone. */
    private class Anim(var x: Float, var y: Float, var ang: Float)

    /** Pixel layout: [s] pixels per millimetre, the packed (attached) screens, and where the drawing starts. */
    private class Lay(val s: Float, val ox: Float, val oy: Float, val pk: Wall.Packed, val totalH: Float)

    var cols = 2
    var rows = 1
    var items: List<Item> = emptyList()
    var selectedHost: String? = null
    var onChange: (() -> Unit)? = null

    /** How the picture looks right now (live while casting). */
    var lookSource: (() -> ViewState)? = null

    /** Size of the video (this phone's screen), for the aspect ratio of the preview. */
    var videoSize: (() -> Pair<Int, Int>)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val tmp = RectF()
    private val dst = RectF()
    private val clip = Path()
    private val padX = context.dp(10).toFloat()   // room left and right of the whole wall
    private val padY = context.dp(8).toFloat()    // room above and below it
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val anims = HashMap<String, Anim>()

    /** The area has a fixed height, a bit more with more rows so the screens stay big enough to read. */
    private fun maxH(): Float = (context.dp(330) + (min(rows, 3) - 1).coerceAtLeast(0) * context.dp(70)).toFloat()

    private var sample: Bitmap? = null
    private var sampleKey = 0

    // gesture state
    private var downHost: String? = null
    private var downCell: IntArray? = null
    private var downX = 0f
    private var downY = 0f
    private var downOnHandle = false
    private var grabDx = 0f
    private var grabDy = 0f
    private var dragging = false
    private var dragX = 0f
    private var dragY = 0f
    private var twisting = false
    private var twistBase = 0f
    private var twistDelta = 0f
    private var dead = false

    fun refresh() {
        val hosts = items.map { it.host }.toSet()
        anims.keys.retainAll(hosts)
        for (it in items) {
            if (anims[it.host] == null) anims[it.host] = Anim(Float.NaN, Float.NaN, -it.rot.toFloat())
        }
        requestLayout()
        invalidate()
    }

    // ---- geometry -------------------------------------------------------------------------

    /** A phone whose size we do not know yet is drawn like a typical phone. */
    private fun sizeOf(item: Item): ScreenSize = item.size ?: ScreenSize(70f, 150f)

    private fun cellsMm(): List<Wall.Cell> = items.map {
        val sz = sizeOf(it)
        val sideways = it.rot % 180 != 0
        Wall.Cell(it.col, it.row, if (sideways) sz.hMm else sz.wMm, if (sideways) sz.wMm else sz.hMm, it.va)
    }

    private fun computeLay(w: Float): Lay {
        val pk = Wall.pack(cols, rows, cellsMm())
        val mh = maxH()
        val sW = (w - padX * 2) / pk.width
        val sH = (mh - padY * 2) / pk.height
        val s = min(sW, sH).coerceAtLeast(0.2f)
        val contentW = pk.width * s
        val contentH = pk.height * s
        val ox = (w - contentW) / 2f
        val totalH = max(mh, contentH + padY * 2)
        val oy = (totalH - contentH) / 2f
        return Lay(s, ox, oy, pk, totalH)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val l = computeLay(w.toFloat())
        setMeasuredDimension(w, ceil(l.totalH).toInt())
    }

    private fun nearestAngle(cur: Float, base: Float): Float = base + 360f * ((cur - base) / 360f).roundToInt()

    private fun toPx(l: Lay, r: Wall.MmRect, out: RectF) {
        out.set(l.ox + r.x * l.s, l.oy + r.y * l.s, l.ox + (r.x + r.w) * l.s, l.oy + (r.y + r.h) * l.s)
    }

    /** Where item [i] belongs now (pixels), after the layout. */
    private fun targetRect(l: Lay, i: Int, out: RectF) = toPx(l, l.pk.rects[i], out)

    /** Where item [i] is drawn right now: the centre follows its glide / drag, the size is the layout's. */
    private fun currentRect(l: Lay, i: Int, out: RectF) {
        targetRect(l, i, out)
        val a = anims[items[i].host] ?: return
        if (a.x.isNaN() || a.y.isNaN()) return
        val hw = out.width() / 2f
        val hh = out.height() / 2f
        out.set(a.x - hw, a.y - hh, a.x + hw, a.y + hh)
    }

    private fun itemIndexAt(l: Lay, x: Float, y: Float): Int {
        for (i in items.indices.reversed()) {
            currentRect(l, i, tmp)
            if (tmp.contains(x, y)) return i
        }
        return -1
    }

    /** An empty slot (dashed) under (x, y) as (column, row), or null. */
    private fun slotAt(l: Lay, x: Float, y: Float): IntArray? {
        val nc = cols.coerceAtLeast(1)
        for ((key, q) in l.pk.slots) {
            toPx(l, q, tmp)
            if (tmp.contains(x, y)) return intArrayOf(key % nc, key / nc)
        }
        return null
    }

    /** The cell (column, row) whose centre is nearest to (x, y): where a dragged phone would land. */
    private fun nearestCell(l: Lay, x: Float, y: Float): IntArray {
        val nc = cols.coerceAtLeast(1)
        val nr = rows.coerceAtLeast(1)
        var best = intArrayOf(0, 0)
        var bestD = Float.MAX_VALUE
        for (i in items.indices) {
            targetRect(l, i, tmp)
            val d = hypot(tmp.centerX() - x, tmp.centerY() - y)
            if (d < bestD) {
                bestD = d
                best = intArrayOf(items[i].col.coerceIn(0, nc - 1), items[i].row.coerceIn(0, nr - 1))
            }
        }
        for ((key, q) in l.pk.slots) {
            toPx(l, q, tmp)
            val d = hypot(tmp.centerX() - x, tmp.centerY() - y)
            if (d < bestD) {
                bestD = d
                best = intArrayOf(key % nc, key / nc)
            }
        }
        return best
    }

    private fun onHandle(l: Lay, i: Int, x: Float, y: Float): Boolean {
        currentRect(l, i, tmp)
        val hx = tmp.right - context.dp(17f)
        val hy = tmp.top + context.dp(17f)
        return hypot(x - hx, y - hy) <= context.dp(22f)
    }

    // ---- drawing --------------------------------------------------------------------------

    /**
     * The picture every phone shows a part of: ONE gradient (deep blue -> blue -> light blue) that continues from phone to
     * phone, so a split is obvious at a glance. The ring and the arrow (which way is up) help to see turns.
     */
    private fun sampleFor(vw: Int, vh: Int): Bitmap {
        val key = vw * 31 + vh
        sample?.let { if (sampleKey == key) return it }
        val bw = 360
        val bh = (bw.toFloat() * vh / vw.coerceAtLeast(1)).toInt().coerceIn(120, 1400)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val w = bw.toFloat()
        val h = bh.toFloat()
        p.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xFF1E2A5A.toInt(), 0xFF3B6BE0.toInt(), 0xFF7CC4FF.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
        // ring in the middle
        val s = min(bw, bh).toFloat()
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.025f
        p.color = 0x99FFFFFF.toInt()
        c.drawCircle(w / 2f, h / 2f, s * 0.26f, p)
        // arrow up: shows which way is up
        p.style = Paint.Style.FILL
        val ap = Path()
        val ax = w / 2f
        val top = h * 0.08f
        val k = 0.8f
        ap.moveTo(ax, top)
        ap.lineTo(ax - s * 0.2f * k, top + s * 0.28f * k)
        ap.lineTo(ax - s * 0.07f * k, top + s * 0.28f * k)
        ap.lineTo(ax - s * 0.07f * k, top + s * 0.48f * k)
        ap.lineTo(ax + s * 0.07f * k, top + s * 0.48f * k)
        ap.lineTo(ax + s * 0.07f * k, top + s * 0.28f * k)
        ap.lineTo(ax + s * 0.2f * k, top + s * 0.28f * k)
        ap.close()
        p.color = 0xB3FFFFFF.toInt()
        c.drawPath(ap, p)
        // edge of the video
        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.color = 0x99FFFFFF.toInt()
        c.drawRect(2.5f, 2.5f, w - 2.5f, h - 2.5f, p)
        sample = bmp
        sampleKey = key
        return bmp
    }

    private fun readingNumber(sorted: List<Item>, item: Item): Int = sorted.indexOfFirst { it.host == item.host } + 1

    override fun onDraw(canvas: Canvas) {
        val l = computeLay(width.toFloat())
        val look = lookSource?.invoke() ?: ViewState()
        val vs = videoSize?.invoke() ?: Pair(1080, 2400)
        val bmp = sampleFor(vs.first, vs.second)
        val sorted = items.sortedWith(compareBy({ it.row }, { it.col }))
        val radius = context.dp(12).toFloat()
        var animating = false
        val nc = cols.coerceAtLeast(1)

        // the real-size wall: where every phone sits (millimetres, attached), so each one shows its real part
        val places = HashMap<String, Placement>()
        for ((i, it) in sorted.withIndex()) places[it.host] = Placement(i, sorted.size, it.col, it.row, cols, rows, it.rot)
        val geos = Wall.layoutGeo(sorted.map { it.host }, places, items.associate { it.host to sizeOf(it) }, items.associate { it.host to it.va })

        // where would a dragged phone land?
        var hoverC = -1
        var hoverR = -1
        if (dragging) {
            val h = nearestCell(l, dragX, dragY)
            hoverC = h[0]
            hoverR = h[1]
        }

        // 1) the empty slots (dashed); a hover shows where the dragged phone would go
        for ((key, q) in l.pk.slots) {
            toPx(l, q, rect)
            rect.inset(context.dp(2f), context.dp(2f))
            val hover = dragging && key % nc == hoverC && key / nc == hoverR
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(1.5f)
            paint.color = if (hover) K_ACCENT else K_LINE
            paint.pathEffect = DashPathEffect(floatArrayOf(context.dp(6).toFloat(), context.dp(6).toFloat()), 0f)
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.pathEffect = null
            if (hover) {
                paint.style = Paint.Style.FILL
                paint.color = K_ACCENT_DIM
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }

        // 2) the phones, attached (the dragged one last, on top)
        val order = items.indices.sortedBy { if (dragging && items[it].host == downHost) 1 else 0 }
        for (i in order) {
            val item = items[i]
            val a = anims[item.host] ?: continue
            val isDragged = dragging && item.host == downHost
            val isTwisted = twisting && item.host == downHost
            targetRect(l, i, tmp)
            val tx = tmp.centerX()
            val ty = tmp.centerY()

            if (a.x.isNaN() || a.y.isNaN()) {
                a.x = tx
                a.y = ty
            }
            if (!isDragged) {
                val dx = tx - a.x
                val dy = ty - a.y
                if (abs(dx) > 0.5f || abs(dy) > 0.5f) {
                    a.x += dx * 0.35f
                    a.y += dy * 0.35f
                    animating = true
                } else {
                    a.x = tx
                    a.y = ty
                }
            }
            if (!isTwisted) {
                val target = nearestAngle(a.ang, -item.rot.toFloat())
                if (abs(target - a.ang) > 0.5f) {
                    a.ang += (target - a.ang) * 0.35f
                    animating = true
                } else {
                    a.ang = target
                }
            }

            val cx = if (isDragged) dragX else a.x
            val cy = if (isDragged) dragY else a.y
            drawPhone(canvas, item, readingNumber(sorted, item), cx, cy, a.ang, l.s, look, bmp, isDragged, geos[item.host], sorted.size)
        }

        // 3) a phone that would be swapped with the dragged one: a frame around it
        if (dragging) {
            for (i in items.indices) {
                val it = items[i]
                if (it.host == downHost) continue
                if (it.col.coerceIn(0, nc - 1) == hoverC && it.row.coerceIn(0, rows.coerceAtLeast(1) - 1) == hoverR) {
                    targetRect(l, i, rect)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = context.dp(3).toFloat()
                    paint.color = K_ACCENT
                    canvas.drawRoundRect(rect, context.dp(8).toFloat(), context.dp(8).toFloat(), paint)
                }
            }
        }

        if (animating) postInvalidateOnAnimation()
    }

    private fun drawPhone(
        canvas: Canvas, item: Item, number: Int, cx: Float, cy: Float, ang: Float,
        s: Float, look: ViewState, bmp: Bitmap, lifted: Boolean,
        geo: WallGeo?, count: Int
    ) {
        val sz = sizeOf(item)
        val pw = sz.wMm * s // the phone as it is held, before it is turned: its REAL shape and size
        val ph = sz.hMm * s
        val sideways = item.rot % 180 != 0
        val ew = (if (sideways) ph else pw).roundToInt().coerceAtLeast(2) // after the turn, as the wall sees it
        val eh = (if (sideways) pw else ph).roundToInt().coerceAtLeast(2)
        val selected = item.host == selectedHost
        val rr = context.dp(7).toFloat()

        // the phone itself, turned by its angle
        canvas.save()
        canvas.translate(cx, cy)
        if (lifted) canvas.scale(1.07f, 1.07f)
        canvas.rotate(ang)

        paint.style = Paint.Style.FILL
        rect.set(-pw / 2f, -ph / 2f, pw / 2f, ph / 2f)
        paint.color = 0xFF050608.toInt()
        canvas.drawRoundRect(rect, rr, rr, paint)

        // its real part of the picture: drawn upright in "wall space", clipped to the turned phone
        canvas.save()
        clip.reset()
        clip.addRoundRect(rect, rr, rr, Path.Direction.CW)
        canvas.clipPath(clip)
        canvas.rotate(-ang)
        canvas.translate(-ew / 2f, -eh / 2f)
        val pl = Placement(0, count.coerceAtLeast(1), item.col, item.row, cols, rows, 0)
        val m: Matrix = Wall.matrix(ew, eh, bmp.width, bmp.height, pl, look, geo)
        canvas.concat(m)
        dst.set(0f, 0f, ew.toFloat(), eh.toFloat())
        canvas.drawBitmap(bmp, null, dst, paint)
        canvas.restore()

        // frame + the "top" of the phone (little speaker)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.dp(2).toFloat()
        paint.color = if (selected || lifted) K_ACCENT else 0xFF4A4D55.toInt()
        canvas.drawRoundRect(rect, rr, rr, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF4A4D55.toInt()
        rect.set(-pw * 0.16f, -ph / 2f + context.dp(4f), pw * 0.16f, -ph / 2f + context.dp(7f))
        canvas.drawRoundRect(rect, context.dp(2).toFloat(), context.dp(2).toFloat(), paint)
        canvas.restore()

        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER

        // number: inside the phone, top left, always upright
        val br = min(context.dp(11).toFloat(), min(ew, eh) * 0.2f).coerceAtLeast(context.dp(7).toFloat())
        val nx = cx - ew / 2f + br + context.dp(5f)
        val ny = cy - eh / 2f + br + context.dp(5f)
        paint.style = Paint.Style.FILL
        paint.color = if (selected) K_ACCENT else 0xCC0E0F12.toInt()
        canvas.drawCircle(nx, ny, br, paint)
        paint.color = Color.WHITE
        paint.textSize = br * 1.15f
        canvas.drawText(number.toString(), nx, ny + br * 0.4f, paint)

        // rotate handle (top right, inside the phone): a small glass button
        if (!lifted) {
            val hx = cx + ew / 2f - context.dp(17f)
            val hy = cy - eh / 2f + context.dp(17f)
            paint.color = K_RAISED
            canvas.drawCircle(hx, hy, context.dp(13).toFloat(), paint)
            paint.color = K_TEXT
            paint.textSize = context.dp(16).toFloat()
            canvas.drawText("\u21BB", hx, hy + context.dp(5.5f), paint)
        }

        // the REAL resolution (and the name above it) in small pills at the bottom of the phone: the screens touch each
        // other, so there is no room outside. A phone too narrow for a label shows none.
        var bottom = cy + eh / 2f - context.dp(6f)
        val res = item.res.replace('x', '\u00D7')
        if (res.isNotEmpty()) {
            var size = context.dp(9.5f)
            paint.textSize = size
            var tw = paint.measureText(res)
            var pillW = tw + context.dp(12f)
            var pillH = context.dp(17).toFloat()
            if (pillW > ew - context.dp(6f)) { // a narrow phone: smaller text
                size = context.dp(8f)
                paint.textSize = size
                tw = paint.measureText(res)
                pillW = tw + context.dp(8f)
                pillH = context.dp(14).toFloat()
            }
            if (pillW <= ew - context.dp(4f)) {
                val pcy = bottom - pillH / 2f
                rect.set(cx - pillW / 2f, pcy - pillH / 2f, cx + pillW / 2f, pcy + pillH / 2f)
                paint.color = 0xCC0E0F12.toInt()
                canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint)
                paint.color = Color.WHITE
                canvas.drawText(res, cx, pcy + size * 0.34f, paint)
                bottom = pcy - pillH / 2f - context.dp(3f)
            }
        }
        if (ew >= context.dp(64) && item.name.isNotEmpty()) {
            paint.typeface = Typeface.DEFAULT
            val size = context.dp(9f)
            paint.textSize = size
            val room = ew - context.dp(24f)
            val fit = paint.breakText(item.name, true, room, null)
            val label = if (fit >= item.name.length) item.name else item.name.take((fit - 1).coerceAtLeast(1)) + "\u2026"
            val pillW = paint.measureText(label) + context.dp(10f)
            val pillH = context.dp(15).toFloat()
            val pcy = bottom - pillH / 2f
            rect.set(cx - pillW / 2f, pcy - pillH / 2f, cx + pillW / 2f, pcy + pillH / 2f)
            paint.color = 0x990E0F12.toInt()
            canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint)
            paint.color = 0xFFD7DAE0.toInt()
            canvas.drawText(label, cx, pcy + size * 0.34f, paint)
        }
    }

    private fun Context.dp(v: Float): Float = v * resources.displayMetrics.density

    // ---- touch ----------------------------------------------------------------------------

    private fun pointerAngle(ev: MotionEvent): Float =
        Math.toDegrees(atan2((ev.getY(1) - ev.getY(0)).toDouble(), (ev.getX(1) - ev.getX(0)).toDouble())).toFloat()

    private fun resetGesture() {
        downHost = null
        downCell = null
        dragging = false
        twisting = false
        twistDelta = 0f
        downOnHandle = false
        dead = false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                downX = ev.x
                downY = ev.y
                val l = computeLay(width.toFloat())
                val idx = itemIndexAt(l, ev.x, ev.y)
                if (idx < 0) {
                    // an empty slot: only ours when a phone is selected (tap = move it here)
                    val cell = slotAt(l, ev.x, ev.y) ?: return false
                    if (selectedHost == null) return false
                    downCell = cell
                    return true
                }
                val hit = items[idx]
                downHost = hit.host
                downOnHandle = onHandle(l, idx, ev.x, ev.y)
                currentRect(l, idx, tmp)
                grabDx = tmp.centerX() - ev.x
                grabDy = tmp.centerY() - ev.y
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val host = downHost
                if (host != null && ev.pointerCount == 2 && !dead) {
                    dragging = false
                    downOnHandle = false
                    twisting = true
                    twistBase = pointerAngle(ev)
                    twistDelta = 0f
                    selectedHost = host
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dead) return true
                val host = downHost ?: return true
                val item = items.firstOrNull { it.host == host } ?: return true
                if (twisting && ev.pointerCount >= 2) {
                    var d = pointerAngle(ev) - twistBase
                    while (d > 180f) d -= 360f
                    while (d < -180f) d += 360f
                    twistDelta = d
                    anims[host]?.ang = -item.rot.toFloat() + d
                    invalidate()
                    return true
                }
                if (ev.pointerCount == 1) {
                    if (!dragging && !downOnHandle && hypot(ev.x - downX, ev.y - downY) > slop) {
                        dragging = true
                        selectedHost = host
                    }
                    if (dragging) {
                        dragX = ev.x + grabDx
                        dragY = ev.y + grabDy
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (twisting) {
                    val host = downHost
                    val item = items.firstOrNull { it.host == host }
                    if (item != null) {
                        val steps = (twistDelta / 90f).roundToInt()
                        if (steps != 0) {
                            // clockwise twist = the phone is turned clockwise = the picture turns back
                            item.rot = normRot(item.rot - steps * 90)
                            anims[item.host]?.ang = -item.rot.toFloat() + (twistDelta - steps * 90f)
                            twisting = false
                            dead = true
                            onChange?.invoke()
                            invalidate()
                            return true
                        }
                    }
                    twisting = false
                    dead = true
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!dead) finishTouch(ev)
                resetGesture()
                invalidate()
                performClick()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                resetGesture()
                invalidate()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun finishTouch(ev: MotionEvent) {
        val host = downHost
        if (host != null) {
            val idx = items.indexOfFirst { it.host == host }
            if (idx < 0) return
            val item = items[idx]
            when {
                dragging -> drop(item)
                downOnHandle && onHandle(computeLay(width.toFloat()), idx, ev.x, ev.y) -> {
                    // one tap = turn this phone a quarter clockwise
                    selectedHost = item.host
                    item.rot = normRot(item.rot - 90)
                    onChange?.invoke()
                }
                else -> selectedHost = if (selectedHost == item.host) null else item.host
            }
            return
        }
        // tap on an empty slot with a phone selected: move it there
        val cell = downCell ?: return
        val sel = items.firstOrNull { it.host == selectedHost } ?: return
        if (sel.col != cell[0] || sel.row != cell[1]) {
            sel.col = cell[0]
            sel.row = cell[1]
            onChange?.invoke()
        }
    }

    /** Top and bottom (pixels) of row [r] without [skip]: the phones in it and its empty slots. Null when nothing else is in it. */
    private fun rowSpan(l: Lay, r: Int, skip: Item): FloatArray? {
        val nc = cols.coerceAtLeast(1)
        val nr = rows.coerceAtLeast(1)
        var top = Float.MAX_VALUE
        var bot = -Float.MAX_VALUE
        for (i in items.indices) {
            if (items[i] === skip || items[i].row.coerceIn(0, nr - 1) != r) continue
            targetRect(l, i, tmp)
            top = min(top, tmp.top)
            bot = max(bot, tmp.bottom)
        }
        for ((key, q) in l.pk.slots) if (key / nc == r) {
            toPx(l, q, tmp)
            top = min(top, tmp.top)
            bot = max(bot, tmp.bottom)
        }
        return if (top > bot) null else floatArrayOf(top, bot)
    }

    /** Let go of a dragged phone: it lands in the nearest cell (swaps with whoever is there). */
    private fun drop(item: Item) {
        val lay = computeLay(width.toFloat())
        val cell = nearestCell(lay, dragX, dragY)
        val c = cell[0]
        val r = cell[1]
        // height inside the row: let go near the top of the row = stuck to the top, near the bottom = stuck to the bottom, else centred
        var va = 0
        val idx = items.indexOf(item)
        if (idx >= 0) {
            targetRect(lay, idx, tmp)
            val ph = tmp.height()
            val span = rowSpan(lay, r, item)
            if (span != null) {
                val free = (span[1] - span[0]) - ph
                if (free > context.dp(6f)) {
                    val t = (dragY - ph / 2f - span[0]) / free
                    va = when { t < 0.33f -> -1; t > 0.67f -> 1; else -> 0 }
                }
            }
        }
        anims[item.host]?.let {
            it.x = dragX
            it.y = dragY
        }
        selectedHost = item.host
        if (c == item.col && r == item.row && va == item.va) return
        val other = items.firstOrNull { it !== item && it.col == c && it.row == r }
        if (other != null && (c != item.col || r != item.row)) {
            other.col = item.col
            other.row = item.row
        }
        item.col = c
        item.row = r
        item.va = va
        onChange?.invoke()
    }
}