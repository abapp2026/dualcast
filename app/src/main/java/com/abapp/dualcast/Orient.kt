package com.abapp.dualcast

import android.content.pm.ActivityInfo

/**
 * The orientation of the SCREENS (not of the picture): one button turns every device - the receivers and
 * the sender itself - to portrait or landscape together, so they all show the same angle.
 */
object Orient {
    const val FREE = 0       // nobody is forced: every phone follows its own sensor / lock
    const val PORTRAIT = 1
    const val LANDSCAPE = 2

    /**
     * Landscape is the REVERSE landscape on every device: the side that looked best for full-screen
     * YouTube (it is what turning the picture by 270 degrees used to give). If your phones end up upside
     * down, use SCREEN_ORIENTATION_LANDSCAPE here instead.
     */
    fun android(mode: Int): Int = when (mode) {
        PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    fun label(mode: Int): String = if (mode == LANDSCAPE) "\u25AD Landscape" else "\u25AF Portrait"
}
