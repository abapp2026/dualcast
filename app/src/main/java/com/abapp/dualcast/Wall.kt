package com.abapp.dualcast

import android.graphics.Matrix
import android.view.MotionEvent
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 0 / 90 / 180 / 270 (clockwise), whatever came in. */
fun normRot(r: Int): Int = ((r % 360) + 360) % 360 / 90 * 90

/**
 * Where ONE screen sits in the "wall" of screens: its number (reading order), its cell in the grid,
 * and how the picture is turned on it (clockwise degrees; e.g. a phone lying on its side).
 */
class Placement(
    val index: Int, val count: Int,
    val col: Int, val row: Int, val cols: Int, val rows: Int,
    val rot: Int
) {
    companion object {
        fun single() = Placement(0, 1, 0, 0, 1, 1, 0)
    }
}

/** First message of a stream (and again whenever the sender's screen changes size). */
class StreamInfo(val w: Int, val h: Int, val place: Placement, val lockRot: Boolean = false) {
    fun toBytes(): ByteArray = ByteBuffer.allocate(40)
        .putInt(w).putInt(h)
        .putInt(place.index).putInt(place.count)
        .putInt(place.col).putInt(place.row).putInt(place.cols).putInt(place.rows)
        .putInt(place.rot)
        .putInt(if (lockRot) 1 else 0)
        .array()

    companion object {
        fun from(b: ByteArray): StreamInfo? {
            if (b.size < 36) return null
            val bb = ByteBuffer.wrap(b)
            val w = bb.getInt()
            val h = bb.getInt()
            val index = bb.getInt()
            val count = bb.getInt()
            val col = bb.getInt()
            val row = bb.getInt()
            val cols = bb.getInt()
            val rows = bb.getInt()
            val rot = bb.getInt()
            val flags = if (b.size >= 40) bb.getInt() else 0
            if (w <= 0 || h <= 0 || cols < 1 || rows < 1 || count < 1) return null
            return StreamInfo(
                w, h,
                Placement(
                    index.coerceIn(0, count - 1), count,
                    col.coerceIn(0, cols - 1), row.coerceIn(0, rows - 1), cols, rows, normRot(rot)
                ),
                (flags and 1) != 0
            )
        }
    }
}

/**
 * How the picture looks. The SAME for every screen: it can be changed from any of them
 * (or from the sender) and everybody follows.
 */
class ViewState(
    val fill: Boolean = false,   // Fit (everything visible) or Fill (no black bars, edges cropped)
    val rot: Int = 0,            // the whole picture turned 0 / 90 / 180 / 270 clockwise
    val zoom: Float = 1f,        // pinch: size of the picture, 1 = as Fit / Fill
    val panX: Float = 0f,        // picture centre moved, as a fraction of the wall's width
    val panY: Float = 0f,
    val angle: Float = 0f        // twist in progress: extra clockwise degrees on top of rot (snaps to 90 when the fingers lift)
) {
    fun copy(
        fill: Boolean = this.fill, rot: Int = this.rot, zoom: Float = this.zoom,
        panX: Float = this.panX, panY: Float = this.panY, angle: Float = this.angle
    ) = ViewState(fill, rot, zoom, panX, panY, angle)

    /** The twist ended after [total] degrees: turn the picture by the nearest quarter turn. */
    fun turnedBy(total: Float): ViewState =
        copy(rot = normRot(rot + (total / 90f).roundToInt() * 90), angle = 0f)

    fun toBytes(): ByteArray = ByteBuffer.allocate(24)
        .putInt(if (fill) 1 else 0).putInt(rot).putFloat(zoom).putFloat(panX).putFloat(panY).putFloat(angle).array()

    companion object {
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 6f

        fun from(b: ByteArray): ViewState? {
            if (b.size < 20) return null
            val bb = ByteBuffer.wrap(b)
            val fill = bb.getInt() != 0
            val rot = normRot(bb.getInt())
            val z = bb.getFloat()
            val px = bb.getFloat()
            val py = bb.getFloat()
            val a = if (b.size >= 24) bb.getFloat() else 0f
            if (!z.isFinite() || !px.isFinite() || !py.isFinite() || !a.isFinite()) return null
            return ViewState(fill, rot, z.coerceIn(MIN_ZOOM, MAX_ZOOM), px.coerceIn(-4f, 4f), py.coerceIn(-4f, 4f), a.coerceIn(-720f, 720f))
        }
    }
}

/**
 * Where ONE screen sits in the wall, in real units (millimetres): the size of the whole wall and the
 * rectangle of this screen inside it (after the screen's own rotation). Screens of different sizes and
 * resolutions line up because everybody uses the same physical wall.
 */
class WallGeo(val wallW: Float, val wallH: Float, val x: Float, val y: Float, val w: Float, val h: Float) {
    fun toBytes(): ByteArray = ByteBuffer.allocate(24)
        .putFloat(wallW).putFloat(wallH).putFloat(x).putFloat(y).putFloat(w).putFloat(h).array()

    fun near(o: WallGeo): Boolean =
        abs(wallW - o.wallW) < 0.3f && abs(wallH - o.wallH) < 0.3f && abs(x - o.x) < 0.3f &&
                abs(y - o.y) < 0.3f && abs(w - o.w) < 0.3f && abs(h - o.h) < 0.3f

    companion object {
        fun from(b: ByteArray): WallGeo? {
            if (b.size < 24) return null
            val bb = ByteBuffer.wrap(b)
            val v = FloatArray(6) { bb.getFloat() }
            if (v.any { !it.isFinite() } || v[0] <= 0f || v[1] <= 0f || v[4] <= 0f || v[5] <= 0f) return null
            return WallGeo(v[0], v[1], v[2], v[3], v[4], v[5])
        }
    }
}

object Wall {

    /** A screen in the grid: its cell and its size in the wall (after its own rotation), millimetres. */
    class Cell(val col: Int, val row: Int, val w: Float, val h: Float, val va: Int = 0) // va: -1 stuck to the top of its row, 0 centred, 1 stuck to the bottom

    /** The grid of cells: every column is as wide as its widest screen, every row as tall as its tallest. */
    class Grid(val colX: FloatArray, val colW: FloatArray, val rowY: FloatArray, val rowH: FloatArray) {
        val width: Float get() = colX[colX.size - 1] + colW[colW.size - 1]
        val height: Float get() = rowY[rowY.size - 1] + rowH[rowH.size - 1]
    }

    /** A rectangle in the wall, millimetres. */
    class MmRect(val x: Float, val y: Float, val w: Float, val h: Float)

    /**
     * The screens ATTACHED to each other, the way they lie on the table. [rects] has one rectangle per input cell
     * (same order); [slots] the empty cells (key = row * cols + col) as a typical-size slot; [width] / [height] is the
     * whole area including the empty slots (what the editor draws); [boxX].. is the box around the SCREENS only
     * (the picture is laid over that box).
     */
    class Packed(
        val rects: List<MmRect>, val slots: Map<Int, MmRect>,
        val width: Float, val height: Float,
        val boxX: Float, val boxY: Float, val boxW: Float, val boxH: Float
    )

    /**
     * Every row is packed flush, left to right, with NO gap between screens: a tablet in the next row no longer pushes the
     * phones above it apart (the old "every column is as wide as its widest screen" grid did). An empty cell counts as one
     * typical screen (the median width), so a cell left empty on one side shifts the row to the other side, and a gap in
     * the middle stays a gap. Rows are centred on one line and stacked flush; screens are centred inside their row
     * unless a screen is stuck to the top or the bottom of it (Cell.va), so it lines up with the screen next to it.
     */
    fun pack(cols: Int, rows: Int, cells: List<Cell>): Packed {
        val nc = cols.coerceAtLeast(1)
        val nr = rows.coerceAtLeast(1)
        val ws = cells.map { it.w }.filter { it > 0f }.sorted()
        val hs = cells.map { it.h }.filter { it > 0f }.sorted()
        val medW = if (ws.isEmpty()) 70f else ws[(ws.size - 1) / 2]
        val medH = if (hs.isEmpty()) 150f else hs[(hs.size - 1) / 2]
        val rowOf = IntArray(cells.size) { cells[it].row.coerceIn(0, nr - 1) }
        val colOf = IntArray(cells.size) { cells[it].col.coerceIn(0, nc - 1) }
        val rowH = FloatArray(nr)
        for (r in 0 until nr) {
            var m = 0f
            for (i in cells.indices) if (rowOf[i] == r) m = max(m, cells[i].h)
            rowH[r] = if (m > 0f) m else medH
        }
        // one entry per cell of the row: the screen(s) in it, or an empty slot (dev = -1)
        class Ent(val dev: Int, val col: Int, val w: Float)
        val ents = Array(nr) { ArrayList<Ent>() }
        val total = FloatArray(nr)
        for (r in 0 until nr) {
            for (c in 0 until nc) {
                var any = false
                for (i in cells.indices) if (rowOf[i] == r && colOf[i] == c) {
                    ents[r].add(Ent(i, c, cells[i].w))
                    any = true
                }
                if (!any) ents[r].add(Ent(-1, c, medW))
            }
            total[r] = ents[r].sumOf { it.w.toDouble() }.toFloat()
        }
        val width = total.maxOrNull() ?: medW
        val rects = arrayOfNulls<MmRect>(cells.size)
        val slots = HashMap<Int, MmRect>()
        var y = 0f
        for (r in 0 until nr) {
            var x = (width - total[r]) / 2f
            for (e in ents[r]) {
                if (e.dev >= 0) {
                    val h = cells[e.dev].h
                    val dy = when (cells[e.dev].va) { -1 -> 0f; 1 -> rowH[r] - h; else -> (rowH[r] - h) / 2f }
                    rects[e.dev] = MmRect(x, y + dy, e.w, h)
                } else {
                    slots[r * nc + e.col] = MmRect(x, y, e.w, rowH[r])
                }
                x += e.w
            }
            y += rowH[r]
        }
        val list = rects.map { it!! }
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (q in list) {
            minX = min(minX, q.x)
            minY = min(minY, q.y)
            maxX = max(maxX, q.x + q.w)
            maxY = max(maxY, q.y + q.h)
        }
        if (list.isEmpty()) {
            minX = 0f
            minY = 0f
            maxX = width
            maxY = y
        }
        return Packed(list, slots, width, y, minX, minY, maxX - minX, maxY - minY)
    }

    fun grid(cols: Int, rows: Int, cells: List<Cell>): Grid {
        val nc = cols.coerceAtLeast(1)
        val nr = rows.coerceAtLeast(1)
        val colW = FloatArray(nc)
        val rowH = FloatArray(nr)
        for (c in cells) {
            if (c.col in 0 until nc) colW[c.col] = max(colW[c.col], c.w)
            if (c.row in 0 until nr) rowH[c.row] = max(rowH[c.row], c.h)
        }
        // an empty column / row keeps a typical size, so a gap you left on purpose stays a gap
        val usedW = colW.filter { it > 0f }
        val usedH = rowH.filter { it > 0f }
        val avgW = if (usedW.isEmpty()) 70f else usedW.average().toFloat()
        val avgH = if (usedH.isEmpty()) 150f else usedH.average().toFloat()
        for (i in colW.indices) if (colW[i] <= 0f) colW[i] = avgW
        for (i in rowH.indices) if (rowH[i] <= 0f) rowH[i] = avgH
        val colX = FloatArray(nc)
        val rowY = FloatArray(nr)
        var acc = 0f
        for (i in 0 until nc) { colX[i] = acc; acc += colW[i] }
        acc = 0f
        for (i in 0 until nr) { rowY[i] = acc; acc += rowH[i] }
        return Grid(colX, colW, rowY, rowH)
    }

    /**
     * The sender knows the real size of every screen: where does each one sit in the wall?
     * The screens are attached to each other (see [pack]). Empty map = not enough information (every screen is
     * then assumed to be as big as the others).
     */
    fun layoutGeo(
        members: List<String>, places: Map<String, Placement>, sizes: Map<String, ScreenSize>,
        aligns: Map<String, Int> = emptyMap() // host -> -1 top / 0 centre / 1 bottom of its row
    ): Map<String, WallGeo> {
        if (members.size < 2) return emptyMap()
        val known = members.mapNotNull { sizes[it] }
        if (known.isEmpty()) return emptyMap()
        val fallback = known[0] // a screen that has not reported yet is assumed to be like the first known one
        class E(val m: String, val p: Placement, val w: Float, val h: Float)
        val list = members.mapNotNull { m ->
            val p = places[m] ?: return@mapNotNull null
            val s = sizes[m] ?: fallback
            val sideways = p.rot % 180 != 0
            E(m, p, if (sideways) s.hMm else s.wMm, if (sideways) s.wMm else s.hMm)
        }
        if (list.isEmpty()) return emptyMap()
        val pk = pack(list[0].p.cols, list[0].p.rows, list.map { Cell(it.p.col, it.p.row, it.w, it.h, aligns[it.m] ?: 0) })
        val out = HashMap<String, WallGeo>()
        for ((i, e) in list.withIndex()) {
            val q = pk.rects[i]
            // the wall is the box around the screens themselves; the screens touch each other inside it
            out[e.m] = WallGeo(pk.boxW, pk.boxH, q.x - pk.boxX, q.y - pk.boxY, e.w, e.h)
        }
        return out
    }

    /** Where the picture sits in the wall (wall units): left, top, right, bottom. Fit / Fill, zoom and pan applied. */
    fun pictureBox(wallW: Float, wallH: Float, videoW: Int, videoH: Int, v: ViewState): FloatArray {
        val picSideways = v.rot % 180 != 0
        val picW = (if (picSideways) videoH else videoW).toFloat()
        val picH = (if (picSideways) videoW else videoH).toFloat()
        val aspect = picW / picH
        val wider = wallW / wallH > aspect
        var bw: Float
        var bh: Float
        if (v.fill == wider) {
            bw = wallW
            bh = wallW / aspect
        } else {
            bh = wallH
            bw = wallH * aspect
        }
        bw *= v.zoom
        bh *= v.zoom
        val cx = wallW / 2f + v.panX * wallW
        val cy = wallH / 2f + v.panY * wallH
        return floatArrayOf(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
    }

    /**
     * Matrix for a full-screen TextureView (the video is stretched over the whole view) that puts the
     * picture where THIS screen has to show it.
     *
     * "Wall space" = all screens together. With [g] (the sender knows every screen's real size) it is
     * measured in millimetres and each screen has its own rectangle in it, so phones and tablets of any
     * size, resolution or orientation show the picture at the same real size. Without [g] every screen is
     * assumed to be as big as this one (cols x rows cells). The picture is placed in the wall (Fit / Fill,
     * zoom, pan, turned by view.rot), then this screen's rectangle is cut out and turned by place.rot.
     */
    fun matrix(
        viewW: Int, viewH: Int, videoW: Int, videoH: Int, p: Placement, v: ViewState, g: WallGeo? = null
    ): Matrix {
        val sideways = p.rot % 180 != 0
        val ew = (if (sideways) viewH else viewW).toFloat() // this screen in pixels, after its own rotation
        val eh = (if (sideways) viewW else viewH).toFloat()
        val gx = g?.x ?: (p.col * ew)
        val gy = g?.y ?: (p.row * eh)
        val gw = g?.w ?: ew
        val gh = g?.h ?: eh
        val wallW = g?.wallW ?: (p.cols * ew)
        val wallH = g?.wallH ?: (p.rows * eh)
        val kx = ew / gw // wall units -> pixels of this screen
        val ky = eh / gh

        val pb = pictureBox(wallW, wallH, videoW, videoH, v)
        val l = pb[0]
        val t = pb[1]
        val r = pb[2]
        val b = pb[3]
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        val box = floatArrayOf(l, t, r, t, r, b, l, b) // TL, TR, BR, BL in wall space
        if (v.angle != 0f) { // a twist in progress: turn the whole picture around its centre
            val rad = Math.toRadians(v.angle.toDouble())
            val cs = cos(rad).toFloat()
            val sn = sin(rad).toFloat()
            for (i in 0 until 4) {
                val x = box[i * 2] - cx
                val y = box[i * 2 + 1] - cy
                box[i * 2] = cx + x * cs - y * sn
                box[i * 2 + 1] = cy + x * sn + y * cs
            }
        }

        val shift = v.rot / 90
        val dst = FloatArray(8)
        for (k in 0 until 4) {
            val bi = (k + shift) % 4 // the video's corner k lands on this corner of the box
            val x = (box[bi * 2] - gx) * kx
            val y = (box[bi * 2 + 1] - gy) * ky
            val px: Float
            val py: Float
            when (p.rot) {
                90 -> { px = eh - y; py = x }
                180 -> { px = ew - x; py = eh - y }
                270 -> { px = y; py = ew - x }
                else -> { px = x; py = y }
            }
            dst[k * 2] = px
            dst[k * 2 + 1] = py
        }
        val src = floatArrayOf(
            0f, 0f, viewW.toFloat(), 0f, viewW.toFloat(), viewH.toFloat(), 0f, viewH.toFloat()
        )
        val m = Matrix()
        m.setPolyToPoly(src, 0, dst, 0, 4)
        return m
    }

    /** A finger moved (dX, dY) pixels on this screen: how much the picture's pan changes (fractions of the wall). */
    fun panDelta(
        viewW: Int, viewH: Int, p: Placement, dX: Float, dY: Float, g: WallGeo? = null
    ): Pair<Float, Float> {
        val sideways = p.rot % 180 != 0
        val ew = (if (sideways) viewH else viewW).toFloat()
        val eh = (if (sideways) viewW else viewH).toFloat()
        val dx: Float
        val dy: Float
        when (p.rot) {
            90 -> { dx = dY; dy = -dX }
            180 -> { dx = -dX; dy = -dY }
            270 -> { dx = -dY; dy = dX }
            else -> { dx = dX; dy = dY }
        }
        val kx = ew / (g?.w ?: ew)
        val ky = eh / (g?.h ?: eh)
        val wallW = g?.wallW ?: (p.cols * ew)
        val wallH = g?.wallH ?: (p.rows * eh)
        return Pair(dx / kx / wallW, dy / ky / wallH)
    }
}


/**
 * Two fingers twisting = turn the whole picture on EVERY screen. [onTurn] gets the total clockwise
 * degrees so far (live), [onEnd] the final total when the fingers lift (the picture then snaps to 90).
 */
class TwistGesture(private val onTurn: (Float) -> Unit, private val onEnd: (Float) -> Unit) {
    private var active = false
    private var last = 0f
    private var total = 0f

    private fun angle(ev: MotionEvent): Float =
        Math.toDegrees(atan2((ev.getY(1) - ev.getY(0)).toDouble(), (ev.getX(1) - ev.getX(0)).toDouble())).toFloat()

    fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (!active && ev.pointerCount == 2) {
                active = true
                last = angle(ev)
                total = 0f
            }
            MotionEvent.ACTION_MOVE -> if (active && ev.pointerCount >= 2) {
                val a = angle(ev)
                var d = a - last
                while (d > 180f) d -= 360f
                while (d < -180f) d += 360f
                last = a
                total += d
                onTurn(total)
            }
            MotionEvent.ACTION_POINTER_UP -> if (active && ev.pointerCount == 2) finish()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (active) finish()
        }
    }

    private fun finish() {
        active = false
        onEnd(total)
        total = 0f
    }
}