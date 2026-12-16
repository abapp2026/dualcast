package com.abapp.dualcast

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Stops the automatic rotation of THIS phone while casting. It is a tiny invisible overlay window
 * that asks for a fixed screen orientation: while it exists the phone stays in the orientation it
 * is in, whatever the sensor or the app (e.g. YouTube) wants. Needs "Display over other apps".
 */
class RotationLock(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var lp: WindowManager.LayoutParams? = null

    /** locked = true: keep the current orientation; false: rotate freely again. */
    fun set(locked: Boolean) {
        main.post { apply(locked) }
    }

    /** Force an exact Android screen orientation (ActivityInfo.SCREEN_ORIENTATION_*) on this phone. */
    fun setOrientation(orientation: Int) {
        main.post { applyRaw(orientation) }
    }

    fun release() {
        main.post {
            try { view?.let { wm.removeView(it) } } catch (_: Exception) {}
            view = null
            lp = null
        }
    }

    private fun apply(locked: Boolean) {
        applyRaw(
            if (locked) ActivityInfo.SCREEN_ORIENTATION_LOCKED else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        )
    }

    private fun applyRaw(orientation: Int) {
        try {
            val v = view
            val p = lp
            if (v != null && p != null) {
                p.screenOrientation = orientation
                wm.updateViewLayout(v, p)
                return
            }
            if (!Settings.canDrawOverlays(context)) return
            val nv = View(context)
            val np = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            np.gravity = Gravity.TOP or Gravity.START
            np.screenOrientation = orientation
            wm.addView(nv, np)
            view = nv
            lp = np
        } catch (_: Exception) {
        }
    }
}