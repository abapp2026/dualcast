package com.abapp.dualcast

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * A small "Portrait / Landscape" button on top of every app (YouTube full screen too), for a phone that
 * only SHARES its screen (it is not part of the wall, so it has no floating control of its own).
 * One tap turns every device (this one too) to portrait / landscape. Needs "Display over other apps".
 */
class OrientBubble(
    private val context: Context,
    private val current: () -> Int,   // Orient.* shown now
    private val onToggle: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var view: TextView? = null

    private fun text() = Orient.label(current())

    fun show() {
        main.post { add() }
    }

    fun refresh() {
        main.post { view?.text = text() }
    }

    fun hide() {
        main.post {
            try { view?.let { wm.removeView(it) } } catch (_: Exception) {}
            view = null
        }
    }

    private fun add() {
        try {
            val v = context.label(text(), 13f, C_TEXT, true)
            v.gravity = Gravity.CENTER
            v.background = context.rounded(Color.parseColor("#CC14161B"), 22)
            v.setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
            v.setOnClickListener {
                onToggle()
                refresh()
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.END
            lp.x = context.dp(12)
            lp.y = context.dp(80)
            wm.addView(v, lp)
            view = v
        } catch (_: Exception) {
        }
    }
}