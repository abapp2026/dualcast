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
 *   REAL resolution written under it, so a small phone, a big phone and a tablet look different here
 *   exactly as they are on the table. Each one shows ITS REAL PART of the picture (same math as the real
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
        val size: ScreenSize? = null, val res: String = ""
    )

    /** Smooth on-screen position (in cells) and angle (clockwise degrees, continuous) of one phone. */
    private class Anim(var x: Float, var y: Float, var ang: Float)

    /** Pixel layout of the grid: columns / rows have the width / height of their biggest phone. */
    private class Lay(
        val s: Float,                      // pixels per millimetre
        val colX: FloatArray, val colW: FloatArray,
        val rowY: FloatArray, val rowH: FloatArray,
        val totalW: Float, val totalH: Float
    )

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
    private val dst = RectF()
    private val clip = Path()
    private val gap = context.dp(10).toFloat()
    private val padX = context.dp(10).toFloat()   // room around a phone inside its cell
    private val topM = context.dp(20).toFloat()   // for the number and the turn button
    private val botM = context.dp(20).toFloat()   // for the name (or the resolution of a narrow phone)
    private val maxH = context.dp(330).toFloat()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val anims = HashMap<String, Anim>()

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
            if (anims[it.host] == null) anims[it.host] = Anim(it.col.toFloat(), it.row.toFloat(), -it.rot.toFloat())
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
        Wall.Cell(it.col, it.row, if (sideways) sz.hMm else sz.wMm, if (sideways) sz.wMm else sz.hMm)
    }

    private fun computeLay(w: Float): Lay {
        val g = Wall.grid(cols, rows, cellsMm())
        val nc = g.colW.size
        val nr = g.rowH.size
        val sW = (w - nc * padX * 2 - (nc - 1) * gap) / g.width
        val sH = (maxH - nr * (topM + botM) - (nr - 1) * gap) / g.height
        val s = min(sW, sH).coerceAtLeast(0.2f)
        val colW = FloatArray(nc) { g.colW[it] * s + padX * 2 }
        val rowH = FloatArray(nr) { g.rowH[it] * s + topM + botM }
        val colX = FloatArray(nc)
        val rowY = FloatArray(nr)
        var acc = 0f
        for (i in 0 until nc) { colX[i] = acc; acc += colW[i] + gap }
        val totalW = acc - gap
        // The area has a FIXED height: the phones are centred in it, however many rows there are
        var contentH = -gap
        for (i in 0 until nr) contentH += rowH[i] + gap
        acc = ((maxH - contentH) / 2f).coerceAtLeast(0f)
        for (i in 0 until nr) { rowY[i] = acc; acc += rowH[i] + gap }
        return Lay(s, colX, colW, rowY, rowH, totalW, max(maxH, contentH))
    }

    private fun x0(l: Lay): Float = (width - l.totalW) / 2f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val l = computeLay(w.toFloat())
        setMeasuredDimension(w, ceil(l.totalH).toInt())
    }

    private fun nearestAngle(cur: Float, base: Float): Float = base + 360f * ((cur - base) / 360f).roundToInt()

    private fun colCenter(l: Lay, c: Int): Float = x0(l) + l.colX[c] + l.colW[c] / 2f
    private fun rowCenter(l: Lay, r: Int): Float = l.rowY[r] + l.rowH[r] / 2f

    /** Pixel centre of a (possibly in-between, while it glides) column / row. */
    private fun centerX(l: Lay, f: Float): Float {
        val n = l.colW.size
        val cc = f.coerceIn(0f, (n - 1).toFloat())
        val i = floor(cc).toInt().coerceAtMost(n - 1)
        val a = colCenter(l, i)
        val b = colCenter(l, (i + 1).coerceAtMost(n - 1))
        return a + (b - a) * (cc - i)
    }

    private fun centerY(l: Lay, f: Float): Float {
        val n = l.rowH.size
        val cc = f.coerceIn(0f, (n - 1).toFloat())
        val i = floor(cc).toInt().coerceAtMost(n - 1)
        val a = rowCenter(l, i)
        val b = rowCenter(l, (i + 1).coerceAtMost(n - 1))
        return a + (b - a) * (cc - i)
    }

    /** Inverse of [centerX]: which (fractional) column is this pixel at? */
    private fun fracCol(l: Lay, px: Float): Float {
        val n = l.colW.size
        if (n == 1 || px <= colCenter(l, 0)) return 0f
        for (i in 0 until n - 1) {
            val a = colCenter(l, i)
            val b = colCenter(l, i + 1)
            if (px <= b) return i + (px - a) / (b - a)
        }
        return (n - 1).toFloat()
    }

    private fun fracRow(l: Lay, py: Float): Float {
        val n = l.rowH.size
        if (n == 1 || py <= rowCenter(l, 0)) return 0f
        for (i in 0 until n - 1) {
            val a = rowCenter(l, i)
            val b = rowCenter(l, i + 1)
            if (py <= b) return i + (py - a) / (b - a)
        }
        return (n - 1).toFloat()
    }

    /** Which cell is under (x, y)? Uses the whole cell plus half the gap so it is easy to hit. */
    private fun cellAt(x: Float, y: Float): IntArray? {
        val l = computeLay(width.toFloat())
        var c = -1
        for (i in l.colW.indices) {
            val left = x0(l) + l.colX[i] - gap / 2f
            if (x >= left && x < left + l.colW[i] + gap) c = i
        }
        var r = -1
        for (i in l.rowH.indices) {
            val top = l.rowY[i] - gap / 2f
            if (y >= top && y < top + l.rowH[i] + gap) r = i
        }
        return if (c < 0 || r < 0) null else intArrayOf(c, r)
    }

    private fun itemAtCell(c: Int, r: Int): Item? = items.firstOrNull { it.col == c && it.row == r }

    private fun onHandle(item: Item, x: Float, y: Float): Boolean {
        val l = computeLay(width.toFloat())
        val c = item.col.coerceIn(0, l.colW.size - 1)
        val r = item.row.coerceIn(0, l.rowH.size - 1)
        val hx = x0(l) + l.colX[c] + l.colW[c] - context.dp(17)
        val hy = l.rowY[r] + context.dp(17)
        return hypot(x - hx, y - hy) <= context.dp(26)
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

        // the real-size wall: where every phone sits (millimetres), so each one shows its real part
        val places = HashMap<String, Placement>()
        for ((i, it) in sorted.withIndex()) places[it.host] = Placement(i, sorted.size, it.col, it.row, cols, rows, it.rot)
        val geos = Wall.layoutGeo(sorted.map { it.host }, places, items.associate { it.host to sizeOf(it) })

        // where would a dragged phone land?
        var hoverC = -1
        var hoverR = -1
        if (dragging) {
            hoverC = fracCol(l, dragX).roundToInt().coerceIn(0, l.colW.size - 1)
            hoverR = fracRow(l, dragY).roundToInt().coerceIn(0, l.rowH.size - 1)
        }

        // 1) the cells: the phones float on the glass; only an empty cell, a hover and the selected phone are drawn
        for (r in l.rowH.indices) {
            for (c in l.colW.indices) {
                rect.set(
                    x0(l) + l.colX[c], l.rowY[r],
                    x0(l) + l.colX[c] + l.colW[c], l.rowY[r] + l.rowH[r]
                )
                val item = itemAtCell(c, r)
                val hover = dragging && c == hoverC && r == hoverR
                if (item == null) {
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
                } else if (hover || item.host == selectedHost) {
                    paint.style = Paint.Style.FILL
                    paint.color = K_ACCENT_DIM
                    canvas.drawRoundRect(rect, radius, radius, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = context.dp(1.5f)
                    paint.color = K_ACCENT
                    canvas.drawRoundRect(rect, radius, radius, paint)
                }
            }
        }

        // 2) the phones (the dragged one last, on top)
        val ordered = items.sortedBy { if (dragging && it.host == downHost) 1 else 0 }
        for (item in ordered) {
            val a = anims[item.host] ?: continue
            val isDragged = dragging && item.host == downHost
            val isTwisted = twisting && item.host == downHost

            if (!isDragged) {
                val dx = item.col - a.x
                val dy = item.row - a.y
                if (abs(dx) > 0.002f || abs(dy) > 0.002f) {
                    a.x += dx * 0.35f
                    a.y += dy * 0.35f
                    animating = true
                } else {
                    a.x = item.col.toFloat()
                    a.y = item.row.toFloat()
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

            val cx: Float
            val cy: Float
            if (isDragged) {
                cx = dragX
                cy = dragY
            } else {
                cx = centerX(l, a.x)
                cy = centerY(l, a.y)
            }
            val c = item.col.coerceIn(0, l.colW.size - 1)
            val r = item.row.coerceIn(0, l.rowH.size - 1)
            drawPhone(
                canvas, item, readingNumber(sorted, item), cx, cy, a.ang,
                l.colW[c], l.rowH[r], l.s, look, bmp, isDragged, geos[item.host], sorted.size
            )
        }

        if (animating) postInvalidateOnAnimation()
    }

    private fun drawPhone(
        canvas: Canvas, item: Item, number: Int, cx: Float, cy: Float, ang: Float,
        cw: Float, ch: Float, s: Float, look: ViewState, bmp: Bitmap, lifted: Boolean,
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
        val py = cy + (topM - botM) / 2f // the phone sits between the top row and the text at the bottom

        // the phone itself, turned by its angle
        canvas.save()
        canvas.translate(cx, py)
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
        rect.set(-pw * 0.16f, -ph / 2f + context.dp(4), pw * 0.16f, -ph / 2f + context.dp(7))
        canvas.drawRoundRect(rect, context.dp(2).toFloat(), context.dp(2).toFloat(), paint)
        canvas.restore()

        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER

        // number: inside the phone, top left, always upright
        val br = min(context.dp(11).toFloat(), min(ew, eh) * 0.2f).coerceAtLeast(context.dp(7).toFloat())
        val nx = cx - ew / 2f + br + context.dp(5)
        val ny = py - eh / 2f + br + context.dp(5)
        paint.style = Paint.Style.FILL
        paint.color = if (selected) K_ACCENT else 0xCC0E0F12.toInt()
        canvas.drawCircle(nx, ny, br, paint)
        paint.color = Color.WHITE
        paint.textSize = br * 1.15f
        canvas.drawText(number.toString(), nx, ny + br * 0.4f, paint)

        // rotate handle (top right of the cell): a small glass button
        if (!lifted) {
            val hx = cx + cw / 2f - context.dp(17)
            val hy = cy - ch / 2f + context.dp(17)
            paint.color = K_RAISED
            canvas.drawCircle(hx, hy, context.dp(13).toFloat(), paint)
            paint.color = K_TEXT
            paint.textSize = context.dp(16).toFloat()
            canvas.drawText("\u21BB", hx, hy + context.dp(5.5f), paint)
        }

        // the REAL resolution in a pill at the bottom of the phone; a phone too narrow for it shows it under the phone
        val res = item.res.replace('x', '\u00D7')
        var resInside = false
        if (res.isNotEmpty()) {
            paint.textSize = context.dp(9.5f)
            val tw = paint.measureText(res)
            val pillW = tw + context.dp(12)
            val pillH = context.dp(17).toFloat()
            if (pillW <= ew - context.dp(8)) {
                resInside = true
                val pcy = py + eh / 2f - pillH / 2f - context.dp(7)
                rect.set(cx - pillW / 2f, pcy - pillH / 2f, cx + pillW / 2f, pcy + pillH / 2f)
                paint.color = 0xCC0E0F12.toInt()
                canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, paint)
                paint.color = Color.WHITE
                canvas.drawText(res, cx, pcy + context.dp(3.3f), paint)
            }
        }

        // under the phone: its name (or, when the pill did not fit, its resolution)
        paint.typeface = Typeface.DEFAULT
        paint.textSize = context.dp(10).toFloat()
        val maxChars = if (cw < context.dp(90)) 7 else 14
        val name = if (item.name.length > maxChars) item.name.take(maxChars - 1) + "\u2026" else item.name
        if (!resInside && res.isNotEmpty()) {
            paint.color = K_TEXT
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(res, cx, cy + ch / 2f - context.dp(5), paint)
        } else {
            paint.color = K_MUTED
            canvas.drawText(name, cx, cy + ch / 2f - context.dp(5), paint)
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
                val cell = cellAt(ev.x, ev.y) ?: return false
                val hit = itemAtCell(cell[0], cell[1])
                if (hit == null) {
                    // an empty cell: only ours when a phone is selected (tap = move it here)
                    if (selectedHost == null) return false
                    downCell = cell
                    return true
                }
                downHost = hit.host
                downOnHandle = onHandle(hit, ev.x, ev.y)
                val a = anims[hit.host]
                val lay = computeLay(width.toFloat())
                val ccx = centerX(lay, a?.x ?: hit.col.toFloat())
                val ccy = centerY(lay, a?.y ?: hit.row.toFloat())
                grabDx = ccx - ev.x
                grabDy = ccy - ev.y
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
            val item = items.firstOrNull { it.host == host } ?: return
            when {
                dragging -> drop(item)
                downOnHandle && onHandle(item, ev.x, ev.y) -> {
                    // one tap = turn this phone a quarter clockwise
                    selectedHost = item.host
                    item.rot = normRot(item.rot - 90)
                    onChange?.invoke()
                }
                else -> selectedHost = if (selectedHost == item.host) null else item.host
            }
            return
        }
        // tap on an empty cell with a phone selected: move it there
        val cell = downCell ?: return
        val sel = items.firstOrNull { it.host == selectedHost } ?: return
        if (sel.col != cell[0] || sel.row != cell[1]) {
            sel.col = cell[0]
            sel.row = cell[1]
            onChange?.invoke()
        }
    }

    /** Let go of a dragged phone: it lands in the nearest cell (swaps with whoever is there). */
    private fun drop(item: Item) {
        val lay = computeLay(width.toFloat())
        val fx = fracCol(lay, dragX)
        val fy = fracRow(lay, dragY)
        val c = fx.roundToInt().coerceIn(0, lay.colW.size - 1)
        val r = fy.roundToInt().coerceIn(0, lay.rowH.size - 1)
        anims[item.host]?.let {
            it.x = fx
            it.y = fy
        }
        selectedHost = item.host
        if (c == item.col && r == item.row) return
        val other = items.firstOrNull { it !== item && it.col == c && it.row == r }
        if (other != null) {
            other.col = item.col
            other.row = item.row
        }
        item.col = c
        item.row = r
        onChange?.invoke()
    }
}