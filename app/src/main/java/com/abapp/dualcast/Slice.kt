package com.abapp.dualcast

/**
 * Where to put the video on ONE screen of a "wall" of [count] equal screens, placed either side by side
 * (index runs left to right) or one above the other ([vertical], index runs top to bottom).
 * With count = 1 this is a normal Fit / Fill.
 */
object Slice {
    class Box(val w: Int, val h: Int, val tx: Float, val ty: Float)

    fun layout(
        viewW: Int, viewH: Int, videoW: Int, videoH: Int,
        index: Int, count: Int, fill: Boolean, vertical: Boolean = false
    ): Box {
        val n = count.coerceAtLeast(1)
        val i = index.coerceIn(0, n - 1)
        val combinedW = if (vertical) viewW else viewW * n   // all screens together
        val combinedH = if (vertical) viewH * n else viewH
        val aspect = videoW.toFloat() / videoH
        val wider = combinedW.toFloat() / combinedH > aspect
        val dw: Int
        val dh: Int
        if (fill == wider) {
            dw = combinedW
            dh = (combinedW / aspect).toInt()
        } else {
            dh = combinedH
            dw = (combinedH * aspect).toInt()
        }
        val offX = if (vertical) 0f else (i * viewW).toFloat()
        val offY = if (vertical) (i * viewH).toFloat() else 0f
        val tx = (combinedW - dw) / 2f - offX
        val ty = (combinedH - dh) / 2f - offY
        return Box(dw, dh, tx, ty)
    }
}