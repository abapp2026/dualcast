package com.abapp.dualcast

import android.content.Context
import android.media.AudioManager
import android.os.Build

/**
 * Is the phone ringing or in a call right now? Read from the audio mode, which needs no permission:
 * RINGTONE while it rings, IN_CALL on a normal call, IN_COMMUNICATION on VoIP calls (WhatsApp etc.).
 */
object CallState {
    fun active(context: Context): Boolean = try {
        val m = context.getSystemService(AudioManager::class.java).mode
        m == AudioManager.MODE_RINGTONE ||
            m == AudioManager.MODE_IN_CALL ||
            m == AudioManager.MODE_IN_COMMUNICATION ||
            (Build.VERSION.SDK_INT >= 29 && m == AudioManager.MODE_CALL_SCREENING)
    } catch (_: Exception) {
        false
    }
}
