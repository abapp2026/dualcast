package com.abapp.dualcast

import java.nio.ByteBuffer
import kotlin.math.hypot

/** Real (physical) size of a screen in millimetres, as the phone is held right now. */
data class ScreenSize(val wMm: Float, val hMm: Float) {
    /** Diagonal in inches. */
    val inches: Float get() = hypot(wMm, hMm) / 25.4f
}

/**
 * What a phone reports about its screen: the real pixels of its viewer and its pixels-per-inch.
 * Advertised over mDNS by Discovery ("w,h,xdpi,ydpi") and sent to the sender (SCREEN) whenever the size
 * changes, so screens of different sizes and resolutions can be lined up in one wall.
 */
class ScreenReport(val w: Int, val h: Int, val xdpi: Float, val ydpi: Float) {

    /** One dpi for both axes: some phones report xdpi / ydpi swapped when they are held sideways. */
    private val dpi: Float
        get() = when {
            xdpi >= 40f && ydpi >= 40f -> (xdpi + ydpi) / 2f
            xdpi >= 40f -> xdpi
            ydpi >= 40f -> ydpi
            else -> 0f
        }

    /** Physical size derived from pixels and dpi (null when the phone reports no usable dpi). */
    val sizeOrNull: ScreenSize?
        get() = if (w > 0 && h > 0 && dpi >= 40f) ScreenSize(w / dpi * 25.4f, h / dpi * 25.4f) else null

    /** Physical size, 0 x 0 when unknown. */
    val size: ScreenSize
        get() = sizeOrNull ?: ScreenSize(0f, 0f)

    /** The real resolution of the screen as it is held now, e.g. "1080\u00D72400". */
    val label: String get() = "$w\u00D7$h"

    fun toBytes(): ByteArray = ByteBuffer.allocate(16).putInt(w).putInt(h).putFloat(xdpi).putFloat(ydpi).array()

    companion object {
        fun from(b: ByteArray): ScreenReport? {
            if (b.size < 16) return null
            val bb = ByteBuffer.wrap(b)
            val w = bb.getInt()
            val h = bb.getInt()
            val x = bb.getFloat()
            val y = bb.getFloat()
            if (w <= 0 || h <= 0 || !x.isFinite() || !y.isFinite()) return null
            return ScreenReport(w, h, x, y)
        }
    }
}