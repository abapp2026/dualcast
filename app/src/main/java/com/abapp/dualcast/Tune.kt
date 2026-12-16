package com.abapp.dualcast

import android.content.SharedPreferences
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.Window
import android.view.WindowManager
import java.nio.ByteBuffer

/**
 * How ONE screen is corrected so that all the screens of a wall look alike (panels differ in brightness,
 * contrast, colour and warmth). Every value is a whole number, 0 = unchanged.
 *   bright   -40..+40 (%)   picture brightness (more than 0 can clip the lights)
 *   contrast -40..+40 (%)
 *   sat      -50..+50       colour strength (-50 = black and white)
 *   warm     -50..+50       - cooler (bluer), + warmer (redder)
 * It is applied to the picture on the receiving screen itself (a colour filter on the video layer), so it adds no delay.
 */
data class Tune(val bright: Int = 0, val contrast: Int = 0, val sat: Int = 0, val warm: Int = 0) {

    val neutral: Boolean get() = bright == 0 && contrast == 0 && sat == 0 && warm == 0

    fun matrix(): ColorMatrix {
        val b = 1f + bright / 100f
        val c = 1f + contrast / 100f
        val s = 1f + sat / 50f
        val w = warm / 100f
        val m = ColorMatrix()
        m.setSaturation(s)
        val off = 128f * (1f - c) // contrast turns around the middle grey
        m.postConcat(ColorMatrix(floatArrayOf(
            c, 0f, 0f, 0f, off,
            0f, c, 0f, 0f, off,
            0f, 0f, c, 0f, off,
            0f, 0f, 0f, 1f, 0f
        )))
        val r = b * (1f + 0.25f * w)
        val g = b
        val bl = b * (1f - 0.25f * w)
        m.postConcat(ColorMatrix(floatArrayOf(
            r, 0f, 0f, 0f, 0f,
            0f, g, 0f, 0f, 0f,
            0f, 0f, bl, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )))
        return m
    }

    /** The paint for TextureView.setLayerPaint, or null when nothing is changed (no extra work for the GPU). */
    fun paint(): Paint? =
        if (neutral) null else Paint().apply { colorFilter = ColorMatrixColorFilter(matrix()) }

    /** TUNE message: the SAME brightness for every screen (-1 = leave it alone), then this screen's correction. */
    fun toPayload(screenBright: Int): ByteArray =
        ByteBuffer.allocate(20).putInt(screenBright).putInt(bright).putInt(contrast).putInt(sat).putInt(warm).array()

    fun encode(): String = "$bright,$contrast,$sat,$warm"

    companion object {
        const val BRIGHT_MIN = -40
        const val BRIGHT_MAX = 40
        const val CONTRAST_MIN = -40
        const val CONTRAST_MAX = 40
        const val SAT_MIN = -50
        const val SAT_MAX = 50
        const val WARM_MIN = -50
        const val WARM_MAX = 50

        /** Returns (screenBright, tune) or null when the payload is too short. */
        fun fromPayload(p: ByteArray): Pair<Int, Tune>? {
            if (p.size < 20) return null
            val bb = ByteBuffer.wrap(p)
            val sb = bb.getInt()
            return Pair(
                if (sb < 0) -1 else sb.coerceIn(1, 100),
                Tune(
                    bb.getInt().coerceIn(BRIGHT_MIN, BRIGHT_MAX),
                    bb.getInt().coerceIn(CONTRAST_MIN, CONTRAST_MAX),
                    bb.getInt().coerceIn(SAT_MIN, SAT_MAX),
                    bb.getInt().coerceIn(WARM_MIN, WARM_MAX)
                )
            )
        }

        fun decode(s: String?): Tune {
            val v = s?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: return Tune()
            if (v.size < 4) return Tune()
            return Tune(
                v[0].coerceIn(BRIGHT_MIN, BRIGHT_MAX), v[1].coerceIn(CONTRAST_MIN, CONTRAST_MAX),
                v[2].coerceIn(SAT_MIN, SAT_MAX), v[3].coerceIn(WARM_MIN, WARM_MAX)
            )
        }
    }
}

/** Every phone's correction is kept on the SENDER (by the phone's name), so it is the same next time. */
object TuneStore {
    private fun key(name: String) = "tune_$name"
    fun load(p: SharedPreferences, name: String): Tune = Tune.decode(p.getString(key(name), null))
    fun save(p: SharedPreferences, name: String, t: Tune) {
        val e = p.edit()
        if (t.neutral) e.remove(key(name)) else e.putString(key(name), t.encode())
        e.apply()
    }
}

/** [percent] -1 = the phone's own brightness again, otherwise 1..100 for as long as this window is on top. */
fun Window.setScreenBright(percent: Int) {
    val a = attributes
    a.screenBrightness =
        if (percent < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else percent.coerceIn(1, 100) / 100f
    attributes = a
}
