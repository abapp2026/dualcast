package com.abapp.dualcast

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

/**
 * H.264 decoder that renders straight to a Surface. Used by the viewer and by this phone's own overlay.
 *
 * Synchronised playback: every packet carries the moment the sender made it (the sender's clock). When [delayUs] > 0
 * and the clock difference is known ([synced]), a frame is shown exactly [delayUs] after that moment, converted to this
 * phone's clock. All screens do the same, so they all show the same frame at the same time (no jumps at the seams).
 * With [delayUs] = 0 a frame is shown as soon as it arrives.
 */
class StreamDecoder(w: Int, h: Int, surface: Surface?) {

    private val codec: MediaCodec
    @Volatile private var alive = true
    private val outThread: Thread
    private val inThread: Thread

    /** How long after the sender made a frame it is shown (microseconds). 0 = off. */
    @Volatile var delayUs = 0L

    /** This phone's clock minus the sender's clock (microseconds, both System.nanoTime based). */
    @Volatile var offsetUs = 0L

    /** True once [offsetUs] has been measured. */
    @Volatile var synced = false

    private class Item(val type: Int, val pts: Long, val data: ByteArray)

    private val line = LinkedBlockingQueue<Item>()
    @Volatile private var needKey = false

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        if (Build.VERSION.SDK_INT >= 30) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, surface, null, 0)
        codec.start()

        // Output: show the frame at its moment (or at once when there is no clock sync)
        outThread = Thread({
            val info = MediaCodec.BufferInfo()
            try {
                while (alive) {
                    val i = codec.dequeueOutputBuffer(info, 10_000)
                    if (i < 0) continue
                    if (delayUs > 0 && synced) {
                        val now = System.nanoTime()
                        val target = (info.presentationTimeUs + offsetUs + delayUs) * 1000L
                        // a time in the past shows it at once; one absurdly far ahead (bad clock) is not trusted
                        codec.releaseOutputBuffer(i, if (target - now > MAX_AHEAD_NS) now else target)
                    } else {
                        codec.releaseOutputBuffer(i, true)
                    }
                }
            } catch (_: Exception) {
            }
        }, "dualcast-decoder-out")
        outThread.start()

        // Input: hold every packet until it is time to decode it, a little before it must be shown
        inThread = Thread({
            try {
                while (alive) {
                    val item = line.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    if (delayUs > 0 && synced) {
                        val due = (item.pts + offsetUs + delayUs) * 1000L - LEAD_NS
                        if (due - System.nanoTime() < MAX_HOLD_NS) sleepUntil(due)
                    }
                    decode(item.type, item.pts, item.data)
                }
            } catch (_: Exception) {
            }
        }, "dualcast-decoder-in")
        inThread.start()
    }

    private fun sleepUntil(targetNs: Long) {
        while (alive) {
            val d = targetNs - System.nanoTime()
            if (d <= 1_000_000L) return
            LockSupport.parkNanos(d - 500_000L)
        }
    }

    /** Called by the network thread: never blocks. */
    fun feed(type: Int, pts: Long, data: ByteArray) {
        if (line.size > MAX_LINE) { // far too much waiting (the decoder cannot keep up): start again from the next key frame
            line.clear()
            needKey = true
        }
        if (needKey) {
            if (type == Protocol.KEY) needKey = false else if (type != Protocol.CONFIG) return
        }
        line.offer(Item(type, pts, data))
    }

    private fun decode(type: Int, pts: Long, data: ByteArray) {
        try {
            var idx = -1
            var tries = 0
            while (idx < 0 && alive && tries++ < 50) idx = codec.dequeueInputBuffer(10_000)
            if (idx < 0) return
            val buf = codec.getInputBuffer(idx) ?: return
            buf.clear()
            buf.put(data)
            val flags = when (type) {
                Protocol.CONFIG -> MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                Protocol.KEY -> MediaCodec.BUFFER_FLAG_KEY_FRAME
                else -> 0
            }
            codec.queueInputBuffer(idx, 0, data.size, pts, flags)
        } catch (_: Exception) {
        }
    }

    fun stop() {
        alive = false
        line.clear()
        try { inThread.join(300) } catch (_: Exception) {}
        try { outThread.join(300) } catch (_: Exception) {}
        try { codec.stop() } catch (_: Exception) {}
        try { codec.release() } catch (_: Exception) {}
    }

    private companion object {
        const val LEAD_NS = 50_000_000L       // decode this long before the frame must be shown
        const val MAX_HOLD_NS = 3_000_000_000L // never hold a packet longer than this (a bad clock must not freeze the picture)
        const val MAX_AHEAD_NS = 1_000_000_000L
        const val MAX_LINE = 240               // ~4 s of packets
    }
}