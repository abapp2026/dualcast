package com.abapp.dualcast

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.net.wifi.WifiManager
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Viewer: opens by itself when another phone starts casting to this one.
 *
 * Tap = show the controls (Fit / Fill, close). These apply to ALL screens.
 * Pinch = resize the picture on all screens, drag = move it, double-tap = reset.
 * The viewer NEVER rotates while casting: it stays in the orientation it opened in (the sender cannot
 * free it either), and the picture is turned only with the rotate button (or the per-screen rotation
 * in the control panel). Only the sending phone is allowed to change its orientation.
 */
private const val AUDIO_LEAD_NS = 60_000_000L // the audio buffer holds the sound about this long before it is heard

class ReceiverActivity : Activity(), TextureView.SurfaceTextureListener {

    private lateinit var root: FrameLayout
    private lateinit var texture: TextureView
    private lateinit var bar: LinearLayout
    private lateinit var fitButton: TextView
    private lateinit var badge: TextView
    private lateinit var holdView: LinearLayout // "sender left the app" over the black picture
    private lateinit var holdTitle: TextView
    private lateinit var holdSub: TextView
    private lateinit var partLabel: TextView
    private var fromHost = ""
    private val ui = Handler(Looper.getMainLooper())

    private var surface: Surface? = null
    private var socket: Socket? = null
    private var readerThread: Thread? = null
    @Volatile private var running = false

    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    @Volatile private var place = Placement.single()
    @Volatile private var geo: WallGeo? = null // this screen's rectangle in the wall (real mm), from the sender
    private var reportedW = 0
    private var reportedH = 0
    @Volatile private var look = ViewState()   // fit/fill, rotation, zoom: shared by all screens
    private var lastLocalChange = 0L
    private var lastSent = 0L

    // Twist with two fingers = turn the whole picture on every screen (snaps to 90 when the fingers lift)
    private val twist = TwistGesture(
        onTurn = { total -> changeLook(look.copy(angle = total)) },
        onEnd = { total ->
            changeLook(look.turnedBy(total))
            sendLook()
        }
    )

    // Requests to the sender go through one thread (no network on the main thread)
    @Volatile private var outStream: DataOutputStream? = null
    private val outLock = Any()
    private val netExec = Executors.newSingleThreadExecutor()

    private var audioTrack: AudioTrack? = null
    private var audioThread: Thread? = null
    private class AudioChunk(val pts: Long, val data: ByteArray)

    private val audioQueue = LinkedBlockingQueue<AudioChunk>()

    // ---- Clock sync with the sender: all screens show a frame at the same moment ----
    @Volatile private var clockOffsetUs = 0L // this phone's clock minus the sender's (microseconds)
    @Volatile private var clockSynced = false
    @Volatile private var syncDelayMs = 0
    private val clockSamples = ArrayList<LongArray>() // rtt, offset (the last few answers)

    private val hideBar = Runnable {
        bar.animate().alpha(0f).setDuration(250).withEndAction { bar.visibility = View.GONE }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Listener.takePending()
        if (s == null) {
            finish()
            return
        }
        socket = s
        applyOrientation()

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        acquireWifiLocks()
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
        }
        texture = TextureView(this).apply { surfaceTextureListener = this@ReceiverActivity }
        root.addView(
            texture,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Shown while the sender is out of the shared app (Home, another app): the picture is black then,
        // so say why. Opaque, so a stale last frame never shows through. Touches pass through it.
        holdView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
        }
        holdTitle = label("Sender left the app", 20f, C_TEXT, true).apply { gravity = Gravity.CENTER }
        holdSub = label("The picture comes back as soon as they return", 14f, C_MUTED).apply { gravity = Gravity.CENTER }
        holdView.addView(holdTitle)
        holdView.addView(
            holdSub,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) }
        )
        root.addView(holdView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        // "1 / 3" for a moment: which part of the picture this screen shows
        badge = partBadge()
        root.addView(badge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))

        // Floating control bar: label | Fit/Fill | close
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.parseColor("#E614161B"), 28)
            setPadding(dp(16), dp(8), dp(8), dp(8))
        }
        fromHost = s.inetAddress?.hostAddress ?: "another phone"
        partLabel = label("Casting", 13f, C_TEXT, true)
        bar.addView(partLabel)
        fitButton = chip("Fit") { changeLook(look.copy(fill = !look.fill)); showBar() }
        bar.addView(fitButton, chipParams(12))
        val close = label("\u2715", 15f, C_TEXT, true).apply {
            gravity = Gravity.CENTER
            background = oval(C_RED)
            setOnClickListener { finish() }
        }
        bar.addView(close, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(8) })

        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(36) })

        // Pinch = resize on every screen, drag = move, double tap = reset, tap = show the controls
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val z = (look.zoom * detector.scaleFactor).coerceIn(ViewState.MIN_ZOOM, ViewState.MAX_ZOOM)
                changeLook(look.copy(zoom = z))
                return true
            }
        })
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                showBar()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                changeLook(look.copy(zoom = 1f, panX = 0f, panY = 0f))
                return true
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                val d = Wall.panDelta(root.width, root.height, place, -distanceX, -distanceY, wallGeo())
                changeLook(look.copy(panX = look.panX + d.first, panY = look.panY + d.second))
                return true
            }
        })
        root.setOnTouchListener { _, ev ->
            twist.onTouch(ev)
            scale.onTouchEvent(ev)
            gestures.onTouchEvent(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                sendLook() // make sure the sender gets the final value
            }
            true
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            reportScreen()
            applyLayout()
        }

        setContentView(root)
        updateChips()
        showBar()
    }

    private fun chip(text: String, onClick: () -> Unit): TextView = label(text, 13f, C_TEXT, true).apply {
        gravity = Gravity.CENTER
        background = rounded(C_CHIP, 20)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        setOnClickListener { onClick() }
    }

    private fun chipParams(leftDp: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { leftMargin = dp(leftDp) }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) {
            val controller = WindowInsetsControllerCompat(window, root)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStop() {
        // Leaving the viewer ends it; the sender simply drops this phone.
        if (!isFinishing) finish()
        super.onStop()
    }

    // Keep this phone's Wi-Fi radio awake while it shows the wall: Wi-Fi power saving makes the picture stall for seconds.
    private val wifiLocks = ArrayList<WifiManager.WifiLock>()

    private fun acquireWifiLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val modes = ArrayList<Int>()
            if (Build.VERSION.SDK_INT >= 29) modes.add(WifiManager.WIFI_MODE_FULL_LOW_LATENCY)
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 34) modes.add(WifiManager.WIFI_MODE_FULL_HIGH_PERF)
            for (m in modes) {
                try {
                    wifiLocks.add(wm.createWifiLock(m, "DualCast").apply { setReferenceCounted(false); acquire() })
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWifiLocks() {
        for (l in wifiLocks) try { if (l.isHeld) l.release() } catch (_: Exception) {}
        wifiLocks.clear()
    }

    override fun onDestroy() {
        releaseWifiLocks()
        shutdown()
        netExec.shutdownNow()
        super.onDestroy()
    }

    private fun showBar() {
        ui.removeCallbacks(hideBar)
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        bar.animate().alpha(1f).setDuration(150).start()
        ui.postDelayed(hideBar, 3500)
    }

    // ---- Shared view (fit/fill, rotation, zoom) --------------------------------------------

    /** A change made on THIS screen: apply here at once, and ask the sender to tell everybody. */
    private fun changeLook(v: ViewState) {
        look = v
        lastLocalChange = SystemClock.uptimeMillis()
        applyLayout()
        applyOrientation()
        updateChips()
        val now = SystemClock.uptimeMillis()
        if (now - lastSent >= 40) {
            lastSent = now
            sendLook()
        }
    }

    private fun sendLook() {
        val bytes = look.toBytes()
        netExec.execute {
            val out = outStream ?: return@execute
            try {
                synchronized(outLock) {
                    Protocol.write(out, Protocol.VIEW_REQ, 0, bytes)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun updateChips() {
        fitButton.text = if (look.fill) "Fill" else "Fit"
    }

    // ---- TextureView callbacks -------------------------------------------------------------

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(st)
        val s = socket ?: return
        if (running) return
        running = true
        readerThread = Thread({ readerLoop(s) }, "dualcast-viewer").also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        shutdown()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun shutdown() {
        running = false
        try { socket?.close() } catch (_: Exception) {}
        try { readerThread?.join(500) } catch (_: Exception) {}
        readerThread = null
        try { audioTrack?.stop() } catch (_: Exception) {}
        try { audioTrack?.release() } catch (_: Exception) {}
        audioTrack = null
        try { audioThread?.join(300) } catch (_: Exception) {}
        audioThread = null
        surface?.release()
        surface = null
    }

    // ---- Network + decoding ----------------------------------------------------------------

    private fun readerLoop(s: Socket) {
        var decoder: StreamDecoder? = null
        try {
            outStream = DataOutputStream(BufferedOutputStream(s.getOutputStream()))
            clockSynced = false
            synchronized(clockSamples) { clockSamples.clear() }
            startClockPing()
            ui.post { reportScreen(force = true) } // tell the sender how big this screen really is
            val input = DataInputStream(BufferedInputStream(s.getInputStream(), 1 shl 16))
            while (running) {
                val type = input.readUnsignedByte()
                val pts = input.readLong()
                val len = input.readInt()
                if (len < 0 || len > 8_000_000) throw IOException("Bad message length: $len")
                val payload = ByteArray(len)
                input.readFully(payload)

                when (type) {
                    Protocol.INFO -> {
                        val info = StreamInfo.from(payload)
                        if (info != null) {
                            // same video, only the layout changed (a screen was moved / turned): keep decoding
                            val sameVideo = decoder != null && info.w == videoW && info.h == videoH
                            val moved = place.index != info.place.index || place.count != info.place.count
                            place = info.place
                            if (!sameVideo) {
                                decoder?.stop()
                                decoder = StreamDecoder(info.w, info.h, surface)
                                applySync(decoder)
                            }
                            videoW = info.w
                            videoH = info.h
                            ui.post {
                                applyOrientation()
                                if (place.count > 1 && (!sameVideo || moved)) badge.flash("${place.index + 1} / ${place.count}")
                                partLabel.text = if (place.count > 1) {
                                    "Screen ${place.index + 1} of ${place.count}"
                                } else {
                                    "Casting"
                                }
                                applyLayout()
                            }
                        }
                    }
                    Protocol.VIEW -> {
                        val v = ViewState.from(payload)
                        if (v != null) {
                            ui.post {
                                // ignore echoes of what we are changing right now (pinching)
                                if (SystemClock.uptimeMillis() - lastLocalChange > 400) {
                                    look = v
                                    updateChips()
                                    applyLayout()
                                    applyOrientation()
                                }
                            }
                        }
                    }
                    Protocol.LOCK -> {
                        // ignored: a receiver is always locked, whatever an (older) sender says
                    }
                    Protocol.WALL -> onWall(payload)
                    Protocol.GEO -> {
                        val g = WallGeo.from(payload)
                        if (g != null) {
                            geo = g
                            ui.post { applyLayout() }
                        }
                    }
                    Protocol.PONG -> if (payload.size >= 16) {
                        val bb = ByteBuffer.wrap(payload)
                        val t0 = bb.getLong()
                        val senderNow = bb.getLong()
                        onClockSample(t0, senderNow, decoder)
                    }
                    Protocol.HOLD -> if (payload.size >= 4) {
                        val state = ByteBuffer.wrap(payload).getInt() // 1 = out of sight, 2 = small floating window
                        val hold = state > 0
                        ui.post {
                            holdView.animate().cancel()
                            if (hold) {
                                if (state == 2) {
                                    holdTitle.text = "Sender is in a floating window"
                                    holdSub.text = "The picture comes back when they open the app in full"
                                } else if (state == 3) {
                                    holdTitle.text = "Waiting for the sender's video"
                                    holdSub.text = "Paused, or the sender is in a floating window"
                                } else {
                                    holdTitle.text = "Sender left the app"
                                    holdSub.text = "The picture comes back as soon as they return"
                                }
                                holdView.alpha = 0f
                                holdView.visibility = View.VISIBLE
                                holdView.animate().alpha(1f).setDuration(200).start()
                            } else {
                                holdView.visibility = View.GONE
                            }
                        }
                    }
                    Protocol.TUNE -> Tune.fromPayload(payload)?.let { (sb, t) ->
                        ui.post { applyTune(sb, t) }
                    }
                    Protocol.SYNC_CFG -> if (payload.size >= 4) {
                        syncDelayMs = ByteBuffer.wrap(payload).getInt().coerceIn(0, 1000)
                        applySync(decoder)
                    }
                    Protocol.CONFIG, Protocol.KEY, Protocol.DELTA -> decoder?.feed(type, pts, payload)
                    Protocol.AUDIO -> playAudio(pts, payload)
                }
            }
        } catch (_: Exception) {
            // connection lost / sender stopped
        } finally {
            outStream = null
            decoder?.stop()
            try { s.close() } catch (_: Exception) {}
            if (running) ui.post { if (!isFinishing) finish() }
        }
    }

    // ---- "Where is this screen?" (shown when this phone joins a cast that is already running) ----

    private class WallCell(val col: Int, val row: Int, val you: Boolean, var name: String = "")

    private var picker: FrameLayout? = null

    private fun onWall(payload: ByteArray) {
        if (payload.size < 16) return
        val bb = ByteBuffer.wrap(payload)
        val pick = bb.getInt()
        val cols = bb.getInt()
        val rows = bb.getInt()
        val n = bb.getInt()
        if (n < 0 || n > 16 || payload.size < 16 + n * 12) return
        val cells = ArrayList<WallCell>()
        repeat(n) { cells.add(WallCell(bb.getInt(), bb.getInt(), bb.getInt() == 1)) }
        // the name of every screen follows the cells (an older sender does not send it)
        for (cell in cells) {
            if (bb.remaining() < 2) break
            val len = bb.getShort().toInt()
            if (len < 0 || len > bb.remaining()) break
            val nb = ByteArray(len)
            bb.get(nb)
            cell.name = String(nb, Charsets.UTF_8)
        }
        ui.post {
            if (pick == 1 || (pick == 2 && picker != null)) showPicker(cols, rows, cells)
        }
    }

    private fun showPicker(cols: Int, rows: Int, cells: List<WallCell>) {
        picker?.let { root.removeView(it) }
        // one extra column and row, so this phone can go beside or below the others
        val shownCols = (cols + 1).coerceIn(1, 4)
        val shownRows = (rows + 1).coerceIn(1, 4)

        // Never wider than the real screen: the squares shrink to fit, and the box scrolls when it is too tall
        val screenW = minOf(root.width.takeIf { it > 0 } ?: Int.MAX_VALUE, resources.displayMetrics.widthPixels)
        val boxW = minOf(screenW - dp(48), dp(340)).coerceAtLeast(dp(160))
        val inner = boxW - dp(32)                       // box padding
        val cellW = ((inner / shownCols) - dp(8)).coerceIn(dp(36), dp(64))

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#E60E1014"))
            isClickable = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(20), dp(16), dp(20))
        }
        box.addView(label("Where is this screen?", 18f, C_TEXT, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(label(
            "Tap a square to put this phone there. Tap another screen to swap places.", 12f, C_MUTED
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(14))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        for (r in 0 until shownRows) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            for (c in 0 until shownCols) {
                val cell = cells.firstOrNull { it.col == c && it.row == r }
                val text = when {
                    cell == null -> "+"
                    cell.you -> if (cell.name.isBlank()) "You" else "You\n${cell.name}"
                    else -> cell.name.ifBlank { "Screen" }
                }
                val tv = label(text, 11f, if (cell == null) C_MUTED else C_TEXT, true).apply {
                    gravity = Gravity.CENTER
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(3), 0, dp(3), 0)
                    background = when {
                        cell == null -> rounded(C_CHIP, 12)
                        cell.you -> gradient(C_ACCENT, C_ACCENT2, 12)
                        else -> rounded(C_CARD, 12, C_MUTED, 1)
                    }
                    setOnClickListener { if (cell == null || !cell.you) requestPlace(c, r) }
                }
                line.addView(tv, LinearLayout.LayoutParams(cellW, minOf(cellW, dp(64))).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            box.addView(line, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        box.addView(chip("Done") { dismissPicker() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        val scroll = android.widget.ScrollView(this).apply { isFillViewport = false }
        scroll.addView(box, FrameLayout.LayoutParams(boxW, ViewGroup.LayoutParams.WRAP_CONTENT))
        overlay.addView(scroll, FrameLayout.LayoutParams(
            boxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        root.addView(overlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        picker = overlay
    }

    private fun dismissPicker() {
        picker?.let { root.removeView(it) }
        picker = null
    }

    private fun requestPlace(col: Int, row: Int) {
        val bytes = ByteBuffer.allocate(8).putInt(col).putInt(row).array()
        netExec.execute {
            val out = outStream ?: return@execute
            try {
                synchronized(outLock) {
                    Protocol.write(out, Protocol.PLACE_REQ, 0, bytes)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    // ---- Sound -----------------------------------------------------------------------------

    private fun playAudio(pts: Long, data: ByteArray) {
        if (audioThread == null) startAudioPlayback()
        if (audioQueue.size > 120) audioQueue.clear() // up to ~2.4 s: the largest Sync delay is 1 s
        audioQueue.offer(AudioChunk(pts, data))
    }

    // ---- Clock sync -------------------------------------------------------------------------

    /** Ask the sender for its clock a few times a second at first, then every few seconds. */
    private fun startClockPing() {
        Thread({
            var n = 0
            try {
                while (running) {
                    val out = outStream ?: break
                    val bytes = ByteBuffer.allocate(8).putLong(System.nanoTime() / 1000).array()
                    synchronized(outLock) {
                        Protocol.write(out, Protocol.PING, 0, bytes)
                        out.flush()
                    }
                    n++
                    Thread.sleep(if (n < 16) 250L else 2000L)
                }
            } catch (_: Exception) {
            }
        }, "dualcast-clock-sync").start()
    }

    /**
     * One answer from the sender. The sender's clock was [senderNow] when it answered, about half the round trip ago,
     * so this phone's clock minus the sender's is (now - (senderNow + rtt / 2)). The answers that came back fastest are
     * the most accurate (the least waiting in queues), so the best of the last few is used.
     */
    private fun onClockSample(t0: Long, senderNow: Long, decoder: StreamDecoder?) {
        val t3 = System.nanoTime() / 1000
        val rtt = t3 - t0
        if (rtt < 0 || rtt > 2_000_000) return
        val offset = t3 - (senderNow + rtt / 2)
        val best: LongArray
        synchronized(clockSamples) {
            clockSamples.add(longArrayOf(rtt, offset))
            while (clockSamples.size > 12) clockSamples.removeAt(0)
            best = clockSamples.minByOrNull { it[0] }!!
        }
        clockOffsetUs = if (!clockSynced) best[1] else clockOffsetUs + (best[1] - clockOffsetUs) * 3 / 10
        clockSynced = true
        applySync(decoder)
    }

    /** The same brightness as every other screen, and this screen's colour correction (a colour filter on the video). */
    private fun applyTune(screenBright: Int, t: Tune) {
        window.setScreenBright(screenBright)
        texture.setLayerPaint(t.paint())
    }

    private fun applySync(d: StreamDecoder?) {
        if (d == null) return
        d.offsetUs = clockOffsetUs
        d.synced = clockSynced
        d.delayUs = syncDelayMs * 1000L
    }

    private fun sleepUntilNs(targetNs: Long) {
        while (running) {
            val d = targetNs - System.nanoTime()
            if (d <= 1_000_000L) return
            java.util.concurrent.locks.LockSupport.parkNanos(d - 500_000L)
        }
    }

    private fun startAudioPlayback() {
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                Protocol.AUDIO_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Protocol.AUDIO_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, Protocol.AUDIO_CHUNK * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track.play()
            audioTrack = track
            audioThread = Thread({
                try {
                    while (running) {
                        val chunk = audioQueue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                        if (syncDelayMs > 0 && clockSynced) {
                            // play it with the picture of the same moment (the sound buffer adds a little by itself)
                            val due = (chunk.pts + clockOffsetUs + syncDelayMs * 1000L) * 1000L - AUDIO_LEAD_NS
                            if (due - System.nanoTime() < 3_000_000_000L) sleepUntilNs(due)
                        }
                        track.write(chunk.data, 0, chunk.data.size)
                    }
                } catch (_: Exception) {
                }
            }, "dualcast-audio-out").also { it.start() }
        } catch (_: Exception) {
            // no sound on this phone
        }
    }

    // ---- Orientation + layout --------------------------------------------------------------

    /**
     * Always locked: the viewer keeps the orientation it opened in and never rotates (not by the sensor,
     * not by the video, not by any message from the sender); the picture is turned only with the rotate button.
     */
    private fun applyOrientation() {
        val target = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        if (requestedOrientation != target) requestedOrientation = target
    }

    private fun applyLayout() {
        if (!::root.isInitialized) return
        val vw = root.width
        val vh = root.height
        if (videoW == 0 || videoH == 0 || vw == 0 || vh == 0) return
        texture.setTransform(Wall.matrix(vw, vh, videoW, videoH, place, look, wallGeo()))
    }

    /** The sender's real-size wall only matters when the picture is split across several screens. */
    private fun wallGeo(): WallGeo? = if (place.count > 1) geo else null

    /**
     * Tell the sender how big this screen really is (pixels of the viewer + dpi). It is sent when the
     * viewer opens and again whenever the size changes, so screens of different sizes line up.
     */
    private fun reportScreen(force: Boolean = false) {
        if (!::root.isInitialized) return
        val w = root.width
        val h = root.height
        if (w <= 0 || h <= 0) return
        if (!force && w == reportedW && h == reportedH) return
        val out = outStream ?: return
        reportedW = w
        reportedH = h
        val dm = resources.displayMetrics
        val bytes = ScreenReport(w, h, dm.xdpi, dm.ydpi).toBytes()
        netExec.execute {
            try {
                synchronized(outLock) {
                    Protocol.write(out, Protocol.SCREEN, 0, bytes)
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }
}