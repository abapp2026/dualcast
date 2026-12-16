package com.abapp.dualcast

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin

/**
 * Short feedback sounds for the main buttons, made in code (no sound files).
 * They play as "UI sounds": they follow the phone's system volume and silent mode, and they are not part
 * of the sound that is shared with the other phones.
 */
object UiSounds {
    enum class Kind { SOUND_ON, SOUND_OFF, CAST_START, CAST_STOP }

    private const val RATE = 44_100
    private val main = Handler(Looper.getMainLooper())
    private val cache = HashMap<Kind, ShortArray>()

    /** One glass-like note; the pitch can glide from [f0] to [f1]. Times in milliseconds. */
    private class Note(val f0: Float, val f1: Float, val startMs: Int, val durMs: Int, val vol: Float)

    private fun notes(kind: Kind): List<Note> = when (kind) {
        // two quick rising notes: "on"
        Kind.SOUND_ON -> listOf(
            Note(1318f, 1318f, 0, 120, 0.55f),
            Note(1760f, 1760f, 70, 190, 0.55f)
        )
        // two short falling notes, a bit softer: "off"
        Kind.SOUND_OFF -> listOf(
            Note(988f, 988f, 0, 110, 0.45f),
            Note(659f, 659f, 65, 170, 0.45f)
        )
        // a rising sweep that ends in a bright little chime: "launch"
        Kind.CAST_START -> listOf(
            Note(520f, 1500f, 0, 190, 0.40f),
            Note(1568f, 1568f, 150, 200, 0.45f),
            Note(2093f, 2093f, 215, 300, 0.40f)
        )
        // a falling sweep that settles on a low note: "stopped"
        Kind.CAST_STOP -> listOf(
            Note(1500f, 480f, 0, 200, 0.40f),
            Note(392f, 392f, 170, 240, 0.40f)
        )
    }

    private fun render(kind: Kind): ShortArray {
        val list = notes(kind)
        val totalMs = list.maxOf { it.startMs + it.durMs } + 30
        val out = FloatArray(totalMs * RATE / 1000)
        for (n in list) {
            val start = n.startMs * RATE / 1000
            val len = n.durMs * RATE / 1000
            val attack = max(1, RATE * 4 / 1000)  // 4 ms: no click at the start
            val release = max(1, RATE * 12 / 1000) // 12 ms: no click at the end
            var phase = 0.0
            for (i in 0 until len) {
                val idx = start + i
                if (idx >= out.size) break
                val t = i.toFloat() / len
                // pitch: straight line in "musical" steps between f0 and f1
                val f = if (n.f0 == n.f1) n.f0 else n.f0 * exp(t * ln(n.f1 / n.f0))
                phase += 2.0 * PI * f / RATE
                var env = exp(-3.2f * t) // soft decay, like a struck glass
                if (i < attack) env *= i.toFloat() / attack
                if (i > len - release) env *= (len - i).toFloat() / release
                val s = sin(phase) + 0.22 * sin(2.0 * phase) // a little brightness
                out[idx] += (s * env * n.vol).toFloat()
            }
        }
        val pcm = ShortArray(out.size)
        for (i in out.indices) pcm[i] = (out[i].coerceIn(-1f, 1f) * 30_000f).toInt().toShort()
        return pcm
    }

    /** Play [kind] now. Returns at once; everything else happens on a worker thread. */
    fun play(@Suppress("UNUSED_PARAMETER") context: Context, kind: Kind) {
        Thread({
            try {
                val pcm = synchronized(cache) { cache.getOrPut(kind) { render(kind) } }
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                val ms = pcm.size * 1000L / RATE + 200
                main.postDelayed({ try { track.release() } catch (_: Exception) {} }, ms)
            } catch (_: Exception) {
            }
        }, "dualcast-ui-sound").start()
    }
}
