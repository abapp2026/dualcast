package com.abapp.dualcast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * Sender: mirrors this phone's screen (any app, e.g. YouTube) to one or more phones.
 * Screen -> MediaProjection -> H.264 -> one TCP connection per receiver (+ optional sound).
 */
class CastService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
        const val EXTRA_MEMBERS = "members" // screens in order, left to right; Protocol.LOCAL = this phone
        const val EXTRA_SPLIT = "split"     // true: one picture split across the screens; false: everyone sees it all
        const val EXTRA_AUDIO = "audio"
        const val EXTRA_GRID = "grid"       // int[]: cols, rows of the screen layout
        const val EXTRA_LAYOUT = "layout"   // int[]: col, row, rot for every member, same order as EXTRA_MEMBERS
        const val EXTRA_FILL = "fill"       // start with Fill (true) or Fit (false)
        const val EXTRA_WALL_ROT = "wall_rot" // start with the picture turned 0 / 90 / 180 / 270
        const val EXTRA_RES = "res"         // capture resolution: short side in pixels (480 / 720 / 1080)
        const val ACTION_STOP = "com.abapp.dualcast.STOP"
        const val ACTION_ROT = "com.abapp.dualcast.ROT" // lock / unlock the rotation of THIS (sending) phone only
        const val ACTION_TOGGLE = "com.abapp.dualcast.TOGGLE" // show / hide this phone's part of the picture
        const val ACTION_LIVE = "com.abapp.dualcast.LIVE" // new layout / picture settings while casting (EXTRA_MEMBERS, LAYOUT, GRID, FILL, WALL_ROT)
        const val ACTION_JOIN = "com.abapp.dualcast.JOIN" // a new screen joins while casting (EXTRA_JOIN + EXTRA_MEMBERS, LAYOUT, GRID)
        const val EXTRA_JOIN = "join"       // host of the screen that joins
        const val EXTRA_EXCLUDE = "exclude" // hosts that were visible but left unticked at the start: never auto-joined

        private const val CHANNEL_ID = "cast"
        private const val TAG = "DualCast"
        private const val NOTIF_ID = 1
        private const val FRAME_RATE = 60
        private const val MAX_QUEUE = 60 // ~0.5 s of packets per receiver before we drop and ask for a fresh key frame

        // Shared state, polled by MainActivity
        @Volatile var running = false
        @Volatile var status = "Idle"
        @Volatile var fps = 0
        @Volatile var kbps = 0
        @Volatile var devices = 0
        @Volatile var resolution = 720 // short side of the captured picture
        @Volatile var rotLocked = false // the SENDING phone's own rotation is locked (default: free). Receivers are always locked.
        @Volatile var videoW = 0        // size of the video being sent (0 = not casting)
        @Volatile var videoH = 0
        @Volatile var liveLook = ViewState() // how the picture looks right now (any screen may change it)
        @Volatile var screenReports: Map<String, ScreenReport> = emptyMap() // real screen of every phone (live), for the control panel
        /** Screen correction for every screen, by host (Protocol.LOCAL = this phone). Set by the control panel, sent live. */
        val tunes = java.util.concurrent.ConcurrentHashMap<String, Tune>()
        @Volatile var screenBright = 100 // the same brightness (%) on every screen while casting (100 by default); -1 = each phone keeps its own
        @Volatile var names: Map<String, String> = emptyMap() // host -> the name that phone gave itself (set by the control panel)
        @Volatile var vAlign: Map<String, Int> = emptyMap() // host -> -1 / 0 / 1: stuck to the top / centred / stuck to the bottom of its row (set by the control panel)
        @Volatile var tuneVersion = 0   // +1 for every change: the cast loop sends the new values within a moment
        @Volatile var syncMs = 150 // every screen shows a frame this long after the sender made it (0 = off): the screens stay in step

        /** The choices of the Sync button (milliseconds); the large ones are for a weak or crowded Wi-Fi. */
        val SYNC_STEPS = intArrayOf(0, 100, 150, 250, 400, 600, 1000)

        /** The next larger choice, and back to "off" after the largest. */
        fun nextSyncMs(cur: Int): Int = SYNC_STEPS.firstOrNull { it > cur } ?: SYNC_STEPS[0]
        @Volatile var autoJoin = true // a phone that opens DualCast while we cast joins by itself (no need to open this app)
        @Volatile var liveWall: Map<String, Placement> = emptyMap() // wall as the service changed it (a screen joined / chose its place)
        @Volatile var wallVersion = 0 // +1 whenever the service itself changed the wall: the control panel then takes it over
        @Volatile var joinFailed: String? = null // host of a screen that could not join (MainActivity takes it back out of the wall)
    }

    /** A running encoder. [w] x [h] is the size it really encodes (it can be smaller than the one we asked for). */
    private class Enc(val codec: MediaCodec, val surface: Surface, val w: Int, val h: Int)

    /** One way to start the encoder: which H.264 encoder, what percent of the size, how many options. */
    private data class EncTry(val name: String?, val pct: Int, val level: Int)

    @Volatile private var goodTry: EncTry? = null // what worked last time: tried first when the size changes

    /** One receiver. Has its own queue + writer thread, so a slow phone never blocks the others. */
    private class Conn(val host: String, val socket: Socket, place0: Placement) {
        @Volatile var place: Placement = place0 // can change while casting (the layout is edited live)
        private val queue = LinkedBlockingDeque<Packet>()
        private val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 1 shl 16))
        @Volatile var alive = true
        private var needKey = false

        /** A screen that joins in the middle of the cast: drop delta frames until the next key frame arrives. */
        @Synchronized
        fun waitForKey() { needKey = true }

        /** Returns true when this receiver fell behind and needs a fresh key frame. */
        @Synchronized
        fun enqueue(p: Packet): Boolean {
            if (!alive) return false
            val video = p.type == Protocol.KEY || p.type == Protocol.DELTA
            if (video) {
                if (needKey) {
                    if (p.type != Protocol.KEY) return false
                    needKey = false
                }
                if (queue.size > MAX_QUEUE) {
                    queue.removeIf { it.type == Protocol.KEY || it.type == Protocol.DELTA }
                    if (p.type != Protocol.KEY) {
                        needKey = true
                        return true
                    }
                }
            } else if (p.type == Protocol.AUDIO && queue.size > MAX_QUEUE * 2) {
                return false
            }
            queue.offer(p)
            return false
        }

        /** A screen can ask for a different view (fit/fill, rotation, zoom): pass it on. */
        fun startReader(
            onLook: (ViewState) -> Unit, onScreen: (ScreenReport) -> Unit,
            onPlace: (Int, Int) -> Unit = { _, _ -> }
        ) {
            Thread({
                try {
                    val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                    while (alive) {
                        val type = input.readUnsignedByte()
                        input.readLong()
                        val len = input.readInt()
                        if (len < 0 || len > 4096) break
                        val payload = ByteArray(len)
                        input.readFully(payload)
                        if (type == Protocol.PING && payload.size >= 8) {
                            // clock sync: answer at once, ahead of the video that is waiting in the queue
                            val t0 = ByteBuffer.wrap(payload).getLong()
                            val pong = ByteBuffer.allocate(16).putLong(t0).putLong(System.nanoTime() / 1000).array()
                            queue.offerFirst(Packet(Protocol.PONG, 0, pong))
                        }
                        if (type == Protocol.VIEW_REQ) ViewState.from(payload)?.let(onLook)
                        if (type == Protocol.SCREEN) ScreenReport.from(payload)?.let(onScreen)
                        if (type == Protocol.PLACE_REQ && payload.size >= 8) {
                            val bb = ByteBuffer.wrap(payload)
                            onPlace(bb.getInt(), bb.getInt())
                        }
                    }
                } catch (_: Exception) {
                }
            }, "dualcast-reader-$host").start()
        }

        fun startWriter(onDead: () -> Unit) {
            Thread({
                try {
                    while (alive) {
                        val p = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                        Protocol.write(out, p.type, p.pts, p.data)
                        if (queue.isEmpty()) out.flush()
                    }
                } catch (_: Exception) {
                }
                close()
                onDead()
            }, "dualcast-writer-$host").start()
        }

        fun close() {
            alive = false
            try { socket.close() } catch (_: Exception) {}
        }
    }

    @Volatile private var stopping = false
    @Volatile private var look = ViewState()
    @Volatile private var lastConfig: Packet? = null // latest H.264 SPS/PPS: a screen that joins late needs it
    @Volatile private var wantKey = false            // a joiner is waiting: ask the encoder for a key frame
    private var wifiLocks = ArrayList<WifiManager.WifiLock>() // keep the Wi-Fi radio awake: its power saving causes multi-second stalls
    @Volatile private var rateScale = 1f             // < 1 after a receiver fell behind: the encoder is slowed down, then recovers
    private var lastLag = 0L
    private var sentSync = -1 // the sync delay the screens know about
    private var lastRateStep = 0L
    private var finder: Discovery.Finder? = null     // runs inside the service: finds phones that open the app during the cast
    private var lastFound: List<Discovery.Device> = emptyList()
    private val excluded = HashSet<String>()         // seen at the start but not ticked: not pulled in while it just sits there
    private val excludedSeen = HashSet<String>()     // ... of those, the ones the finder has listed since the start
    private var castStartedAt = 0L
    private val left = HashMap<String, Long>()       // when a screen left (closed its viewer): no instant auto-rejoin
    private val tried = HashSet<String>()            // auto-join already attempted (cleared when the phone disappears)
    private val joining = HashSet<String>()          // hosts that are connecting right now (main thread only)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var placeOf: Map<String, Placement> = emptyMap()
    @Volatile private var splitMode = false
    @Volatile private var screenSizes: Map<String, ScreenSize> = emptyMap() // real size (mm) of every screen as held now
    @Volatile private var geoOf: Map<String, WallGeo> = emptyMap()          // each screen's rectangle in the wall (mm)
    private var worker: Thread? = null
    private val conns = CopyOnWriteArrayList<Conn>()
    @Volatile private var local: LocalViewer? = null
    private var rotLock: RotationLock? = null
    // Android 14+, one shared app: 0 = shown normally, 1 = out of sight (Home / another app), 2 = only a small floating
    // window (picture-in-picture). The screens get a message for 1 and 2 instead of a black or frozen picture.
    @Volatile private var holdState = 0
    private var sentTune = -1
    private var appVisible = true
    private var appSmall = false
    @Volatile private var appStatic = false // 3: a video that was playing stopped changing (paused, or a floating window the capture cannot see)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_STOP) {
            requestStop()
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_TOGGLE) {
            local?.toggle()
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_ROT) {
            if (running) setRotationLocked(!rotLocked)
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_LIVE) {
            if (running) applyLive(intent)
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_JOIN) {
            if (running) joinLive(intent)
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        }
        val members = intent.getStringArrayExtra(EXTRA_MEMBERS)?.toList().orEmpty()
        val split = intent.getBooleanExtra(EXTRA_SPLIT, false)
        val audio = intent.getBooleanExtra(EXTRA_AUDIO, false)
        val grid = intent.getIntArrayExtra(EXTRA_GRID)
        val lay = intent.getIntArrayExtra(EXTRA_LAYOUT)
        splitMode = split
        placeOf = buildPlaces(members, split, grid, lay)
        screenSizes = emptyMap()
        screenReports = emptyMap()
        geoOf = emptyMap()
        look = ViewState(intent.getBooleanExtra(EXTRA_FILL, false), normRot(intent.getIntExtra(EXTRA_WALL_ROT, 0)))
        liveLook = look
        resolution = intent.getIntExtra(EXTRA_RES, 720).let { if (it == 480 || it == 1080) it else 720 }
        if (data == null || members.none { it != Protocol.LOCAL }) {
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundNotification(split && Protocol.LOCAL in members)

        rateScale = 1f; lastLag = 0L; lastRateStep = 0L
        acquireWifiLocks()
        excluded.clear(); excludedSeen.clear(); tried.clear(); joining.clear(); left.clear()
        castStartedAt = SystemClock.elapsedRealtime()
        excluded.addAll(intent.getStringArrayExtra(EXTRA_EXCLUDE)?.toList().orEmpty())
        liveWall = emptyMap()
        wallVersion = 0
        joinFailed = null
        lastFound = emptyList()
        finder = if (autoJoin) Discovery.Finder(this) { list -> lastFound = list; autoJoinCheck() }.also { it.start() } else null
        main.postDelayed(rescan, 2000)

        // The sending phone may rotate freely (it can be locked later from the floating control /
        // notification). The receivers never rotate while casting: every INFO tells them to stay locked.
        rotLocked = false

        running = true
        stopping = false
        status = "Connecting..."
        fps = 0; kbps = 0; devices = 0
        worker = Thread({ runCast(resultCode, data, members, split, audio) }, "dualcast-sender").also { it.start() }
        return START_NOT_STICKY
    }

    private fun startForegroundNotification(withToggle: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Screen cast", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, CastService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_delete), "Stop", stopIntent
        ).build()
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("DualCast")
            .setContentText("Sharing your screen")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentIntent(openIntent)
            .setOngoing(true)
        if (withToggle) {
            val toggleIntent = PendingIntent.getService(
                this, 2,
                Intent(this, CastService::class.java).setAction(ACTION_TOGGLE),
                PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_menu_view), "Hide/show my part", toggleIntent
                ).build()
            )
        }
        val rotIntent = PendingIntent.getService(
            this, 3,
            Intent(this, CastService::class.java).setAction(ACTION_ROT),
            PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_lock_lock), "Lock/unlock my rotation", rotIntent
            ).build()
        )
        val notification = builder.addAction(stopAction).build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    /** Lock (or free) the rotation of THIS (sending) phone only. The receivers stay locked in any case. */
    private fun setRotationLocked(locked: Boolean) {
        rotLocked = locked
        if (rotLock == null) rotLock = RotationLock(this)
        rotLock?.set(locked)
    }

    private fun requestStop() {
        stopping = true
        for (c in conns) c.close()
        if (worker?.isAlive != true) stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        main.removeCallbacks(rescan)
        try { finder?.stop() } catch (_: Exception) {}
        finder = null
        releaseWifiLocks()
        for (c in conns) c.close()
        rotLock?.release()
        rotLock = null
        rotLocked = false
        super.onDestroy()
    }

    // ---- Helpers -----------------------------------------------------------------------------

    private fun readMetrics(dmgr: DisplayManager, dm: DisplayMetrics) {
        val display = dmgr.getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION")
        display.getRealMetrics(dm)
    }

    /** Downscale so the short side is ~720 px; multiples of 16 for the encoder. */
    private fun captureSize(dm: DisplayMetrics): Pair<Int, Int> {
        val shortSide = min(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val scale = min(1f, resolution.toFloat() / shortSide)
        val w = ((dm.widthPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
        val h = ((dm.heightPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
        return Pair(w, h)
    }

    /** More receivers share the same Wi-Fi, so use less bandwidth per stream. */
    private fun bitrate(): Int {
        val base = when (conns.size) {
            0, 1 -> 8_000_000
            2 -> 5_000_000
            3 -> 4_000_000
            else -> 3_000_000
        }
        val factor = when {
            resolution <= 480 -> 0.6f
            resolution >= 1080 -> 1.6f
            else -> 1f
        }
        return (base * factor * rateScale).toInt().coerceAtLeast(1_000_000)
    }

    private fun applyBitrate(codec: MediaCodec) {
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate()) })
        } catch (_: Exception) {
        }
    }

    private fun acquireWifiLocks() {
        releaseWifiLocks()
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

    /** Every H.264 encoder of this phone: hardware first, the software one (if any) last. */
    private fun avcEncoderNames(): List<String> {
        return try {
            val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
                info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
            }
            val (soft, hard) = infos.partition { it.name.startsWith("OMX.google.") || it.name.startsWith("c2.android.") }
            (hard + soft).map { it.name }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Start an H.264 encoder for about [reqW] x [reqH]. Older phones refuse some options (CBR, 60 fps,
     * low latency) or big sizes, and then MediaCodec only throws a message-less IllegalArgumentException.
     * So we try from the best to the plainest: every encoder of the phone, at 100% / 75% / 50% of the size,
     * with three levels of options. The first one that starts wins; its real size is in [Enc.w] / [Enc.h].
     */
    private fun createEncoder(reqW: Int, reqH: Int, bitrate: Int): Enc {
        val names: List<String?> = avcEncoderNames().ifEmpty { listOf<String?>(null) }
        val tries = ArrayList<EncTry>()
        goodTry?.let { tries.add(it) }
        for (pct in intArrayOf(100, 75, 50)) {
            for (level in 0..2) {
                for (n in names) tries.add(EncTry(n, pct, level))
            }
        }
        val failures = ArrayList<String>()
        for (t in tries.distinct()) {
            val w = (reqW * t.pct / 100 / 16 * 16).coerceAtLeast(16)
            val h = (reqH * t.pct / 100 / 16 * 16).coerceAtLeast(16)
            try {
                val enc = tryEncoder(t, w, h, bitrate)
                goodTry = t
                return enc
            } catch (e: Exception) {
                Log.w(TAG, "encoder ${t.name ?: "default"} ${w}x$h level ${t.level} failed: $e")
                if (failures.size < 3) {
                    failures.add(
                        "${t.name ?: "default"} ${w}x$h L${t.level}: ${e.javaClass.simpleName}" +
                                (e.message?.let { " (${it.take(60)})" } ?: "")
                    )
                }
            }
        }
        throw IllegalStateException("No H.264 encoder accepted the settings: " + failures.joinToString("; "))
    }

    private fun tryEncoder(t: EncTry, w: Int, h: Int, bitrate: Int): Enc {
        val avc = MediaFormat.MIMETYPE_VIDEO_AVC
        val codec = if (t.name != null) MediaCodec.createByCodecName(t.name) else MediaCodec.createEncoderByType(avc)
        try {
            var rate = if (t.level >= 2) 30 else FRAME_RATE
            var br = bitrate
            var cbrOk = false
            val caps = try { codec.codecInfo.getCapabilitiesForType(avc) } catch (_: Exception) { null }
            val vc = caps?.videoCapabilities
            if (vc != null) {
                if (!vc.isSizeSupported(w, h)) throw IllegalArgumentException("size not supported")
                try { rate = min(rate, vc.getSupportedFrameRatesFor(w, h).upper.toInt()).coerceAtLeast(1) } catch (_: Exception) {}
                try { br = br.coerceIn(vc.bitrateRange.lower, vc.bitrateRange.upper) } catch (_: Exception) {}
            }
            try {
                cbrOk = caps?.encoderCapabilities?.isBitrateModeSupported(
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                ) == true
            } catch (_: Exception) {}

            val format = MediaFormat.createVideoFormat(avc, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, br)
                setInteger(MediaFormat.KEY_FRAME_RATE, rate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (t.level == 0) {
                    if (cbrOk) setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                // Repeat the last frame so a static screen still produces output
                if (t.level <= 1) setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            return Enc(codec, surface, w, h)
        } catch (e: Exception) {
            try { codec.release() } catch (_: Exception) {}
            throw e
        }
    }

    /** The capture display. Some phones refuse AUTO_MIRROR (or a dpi of 0): retry plainly before giving up. */
    private fun createDisplay(proj: MediaProjection, w: Int, h: Int, dpi: Int, surface: Surface): VirtualDisplay {
        val d = if (dpi > 0) dpi else 320
        try {
            return proj.createVirtualDisplay(
                "DualCast", w, h, d, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null
            ) ?: throw IllegalStateException("createVirtualDisplay returned null")
        } catch (e: Exception) {
            Log.w(TAG, "createVirtualDisplay with AUTO_MIRROR failed: $e")
        }
        return proj.createVirtualDisplay("DualCast", w, h, d, 0, surface, null, null)
            ?: throw IllegalStateException("createVirtualDisplay returned null")
    }

    private fun releaseEncoder(e: Enc?) {
        if (e == null) return
        try { e.codec.stop() } catch (_: Exception) {}
        try { e.codec.release() } catch (_: Exception) {}
        try { e.surface.release() } catch (_: Exception) {}
    }

    private fun requestKeyFrame(codec: MediaCodec) {
        try {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Exception) {
        }
    }

    /** Where every screen sits in the wall, computed from the screens in order + col/row/rot for each. */
    private fun buildPlaces(members: List<String>, split: Boolean, grid: IntArray?, lay: IntArray?): Map<String, Placement> {
        val cols = (grid?.getOrNull(0) ?: members.size).coerceAtLeast(1)
        val rows = (grid?.getOrNull(1) ?: 1).coerceAtLeast(1)
        val places = HashMap<String, Placement>()
        for ((i, m) in members.withIndex()) {
            places[m] = when {
                !split -> Placement.single()
                lay != null && lay.size >= members.size * 3 -> Placement(
                    i, members.size,
                    lay[i * 3].coerceIn(0, cols - 1), lay[i * 3 + 1].coerceIn(0, rows - 1),
                    cols, rows, normRot(lay[i * 3 + 2])
                )
                else -> Placement(i, members.size, i, 0, members.size, 1, 0)
            }
        }
        return places
    }

    /** The control panel changed the layout / fit / fill / picture rotation while casting: every screen follows. */
    private fun applyLive(intent: Intent) {
        val members = intent.getStringArrayExtra(EXTRA_MEMBERS)?.toList().orEmpty()
        if (members.isEmpty()) return
        val places = buildPlaces(members, splitMode, intent.getIntArrayExtra(EXTRA_GRID), intent.getIntArrayExtra(EXTRA_LAYOUT))
        placeOf = places
        for (c in conns) places[c.host]?.let { c.place = it }
        recomputeGeo() // sizes may sit in other cells now; broadcastInfo below sends the result
        look = look.copy(
            fill = intent.getBooleanExtra(EXTRA_FILL, look.fill),
            rot = normRot(intent.getIntExtra(EXTRA_WALL_ROT, look.rot))
        )
        liveLook = look
        if (videoW > 0) broadcastInfo(videoW, videoH)
    }

    /**
     * A new screen joins while we are casting. The others are not touched: no one disconnects.
     * Connect in the background, send the newcomer INFO + the stored SPS/PPS, let it wait for the
     * next key frame, then re-lay the wall with the new screen included.
     */
    private fun joinLive(intent: Intent) {
        val host = intent.getStringExtra(EXTRA_JOIN) ?: return
        startJoin(
            host, null,
            intent.getStringArrayExtra(EXTRA_MEMBERS)?.toList().orEmpty(),
            intent.getIntArrayExtra(EXTRA_GRID), intent.getIntArrayExtra(EXTRA_LAYOUT)
        )
    }

    private fun startJoin(host: String, name: String?, members: List<String>, grid: IntArray?, lay: IntArray?) {
        if (host == Protocol.LOCAL || conns.any { it.host == host } || !joining.add(host)) return
        Thread({
            var sock: Socket? = null
            try {
                val s = Socket()
                sock = s
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host, Protocol.PORT), 4000)
                main.post { finishJoin(host, name, s, members, grid, lay) }
            } catch (_: Exception) {
                try { sock?.close() } catch (_: Exception) {}
                main.post {
                    joining.remove(host)
                    joinFailed = host
                    Toast.makeText(this, "Could not connect to $host", Toast.LENGTH_SHORT).show()
                }
            }
        }, "dualcast-join-$host").start()
    }

    private fun finishJoin(host: String, name: String?, s: Socket, members: List<String>, grid: IntArray?, lay: IntArray?) {
        joining.remove(host)
        if (!running || stopping || videoW <= 0) {
            try { s.close() } catch (_: Exception) {}
            joinFailed = host
            return
        }
        val places = buildPlaces(members, splitMode, grid, lay)
        placeOf = places
        for (c in conns) places[c.host]?.let { c.place = it }
        val c = Conn(host, s, places[host] ?: Placement.single())
        c.waitForKey()
        // Order matters for the newcomer: INFO (creates its decoder), then SPS/PPS, then (later) a key frame.
        c.enqueue(Packet(Protocol.INFO, 0, StreamInfo(videoW, videoH, c.place, true).toBytes()))
        sendSync(c)
        sendTune(c)
        if (holdState != 0) sendHold(c) // joined while the sender is out of the app
        val cfg = lastConfig
        cfg?.let { c.enqueue(it) }
        conns.add(c)
        devices = conns.size
        // The encoder may have produced a new SPS/PPS between reading it and adding the screen to the list.
        val cfg2 = lastConfig
        if (cfg2 != null && cfg2 !== cfg) c.enqueue(cfg2)
        c.startWriter { onConnDead(c) }
        c.startReader(
            { v -> setLook(v) }, { r -> onScreenReport(host, r) },
            { col, row -> main.post { onPlaceRequest(host, col, row) } }
        )
        recomputeGeo()
        broadcastInfo(videoW, videoH) // every screen learns the new grid / its cell (the newcomer gets VIEW + GEO too)
        wantKey = true
        liveWall = places
        wallVersion++
        if (splitMode && places.size > 1) sendWall(c, 1) // the newcomer chooses where it sits
        Toast.makeText(this, "${name ?: host} joined", Toast.LENGTH_SHORT).show()
    }

    /** The shared app is shown, out of sight, or only a small floating window: tell everybody when that changes. */
    private fun updateHold() {
        val st = if (!appVisible) 1 else if (appSmall) 2 else if (appStatic) 3 else 0
        if (st == holdState) return
        holdState = st
        sendHold(null) // every other screen: a message instead of a black / frozen picture
        local?.setContentVisible(st == 0 || st == 3) // this phone's own layer must not cover the home screen or the floating window
    }

    /** Tell the screens (one, or all when [c] is null) whether the shared app is out of sight right now. */
    private fun sendHold(c: Conn?) {
        val p = Packet(Protocol.HOLD, 0, ByteBuffer.allocate(4).putInt(holdState).array())
        if (c != null) c.enqueue(p) else for (x in conns) x.enqueue(p)
    }

    /** The same brightness for all, and each screen's colour correction ([c] only, or every screen and this phone's own layer). */
    private fun sendTune(c: Conn?) {
        val sb = screenBright
        if (c != null) {
            c.enqueue(Packet(Protocol.TUNE, 0, (tunes[c.host] ?: Tune()).toPayload(sb)))
            return
        }
        sentTune = tuneVersion
        for (x in conns) x.enqueue(Packet(Protocol.TUNE, 0, (tunes[x.host] ?: Tune()).toPayload(sb)))
        local?.setTune(sb, tunes[Protocol.LOCAL] ?: Tune())
    }

    /** Tell the screens (one, or all when [c] is null) how long after the sender a frame is shown. */
    private fun sendSync(c: Conn?) {
        val ms = syncMs.coerceIn(0, 1000)
        val p = Packet(Protocol.SYNC_CFG, 0, ByteBuffer.allocate(4).putInt(ms).array())
        if (c != null) {
            c.enqueue(p)
        } else {
            sentSync = syncMs
            for (x in conns) x.enqueue(p)
            local?.setSyncDelay(ms)
        }
    }

    /** The wall as it is now, for the screen [c]: cols, rows and every screen's cell ("you" = [c] itself). */
    private fun sendWall(c: Conn, pick: Int) {
        val cur = placeOf
        val list = cur.entries.sortedBy { it.value.index }
        // after the cells: the name of every screen (2-byte length + UTF-8), so a phone can show who is who. Older phones ignore it.
        val nameBytes = list.map { (h, p) -> nameOfHost(h, p.index).toByteArray(Charsets.UTF_8).let { if (it.size > 60) it.copyOf(60) else it } }
        val bb = ByteBuffer.allocate(16 + list.size * 12 + nameBytes.sumOf { 2 + it.size })
        val any = list.firstOrNull()?.value
        bb.putInt(pick).putInt(any?.cols ?: 1).putInt(any?.rows ?: 1).putInt(list.size)
        for ((h, p) in list) bb.putInt(p.col).putInt(p.row).putInt(if (h == c.host) 1 else 0)
        for (nb in nameBytes) bb.putShort(nb.size.toShort()).put(nb)
        c.enqueue(Packet(Protocol.WALL, 0, bb.array()))
    }

    /** The name of a screen of the wall: what that phone calls itself, "Screen N" when it has not told. */
    private fun nameOfHost(h: String, index: Int): String = when {
        h == Protocol.LOCAL -> Discovery.deviceName(this)
        else -> names[h] ?: lastFound.firstOrNull { it.host == h }?.name ?: "Screen ${index + 1}"
    }

    /** The sender turned one screen a quarter clockwise (the same as the turn arrow of the control panel). */
    private fun onRotateRequest(member: String) {
        if (!running || stopping || !splitMode) return
        val cur = placeOf
        val mine = cur[member] ?: return
        val order = cur.keys.sortedBy { cur[it]?.index ?: 0 }
        val lay = IntArray(order.size * 3)
        for ((i, h) in order.withIndex()) {
            val p = cur[h] ?: continue
            lay[i * 3] = p.col
            lay[i * 3 + 1] = p.row
            lay[i * 3 + 2] = if (h == member) normRot(p.rot - 90) else p.rot
        }
        val places = buildPlaces(order, splitMode, intArrayOf(mine.cols, mine.rows), lay)
        placeOf = places
        for (c in conns) places[c.host]?.let { c.place = it }
        recomputeGeo()
        if (videoW > 0) broadcastInfo(videoW, videoH)
        liveWall = places
        wallVersion++
    }

    /** The wall as it is now, for the "change places" window of this (sending) phone. Null when nothing is split. */
    private fun pickWall(): PickWall? {
        val cur = placeOf
        if (!running || stopping || !splitMode || cur.isEmpty()) return null
        val any = cur.values.first()
        val cells = cur.entries.sortedBy { it.value.index }.map { (h, p) ->
            val name = nameOfHost(h, p.index)
            PickCell(h, p.index + 1, name, p.col, p.row, p.rot)
        }
        return PickWall(any.cols, any.rows, cells)
    }

    /** A screen asked for another cell of the wall: put it there; whoever sits there takes its old cell. */
    private fun onPlaceRequest(member: String, col0: Int, row0: Int) {
        if (!running || stopping || !splitMode) return
        val cur = placeOf
        val mine = cur[member] ?: return
        val col = col0.coerceIn(0, 3)
        val row = row0.coerceIn(0, 3)
        val hosts = cur.keys.sortedBy { cur[it]?.index ?: 0 }
        val cell = HashMap<String, IntArray>()
        for (h in hosts) cur[h]?.let { cell[h] = intArrayOf(it.col, it.row, it.rot) }
        val other = hosts.firstOrNull { it != member && cell[it]?.get(0) == col && cell[it]?.get(1) == row }
        if (other != null) { cell[other]!![0] = mine.col; cell[other]!![1] = mine.row }
        cell[member]!![0] = col
        cell[member]!![1] = row
        val cols = cell.values.maxOf { it[0] } + 1 // an emptied column / row disappears, a new one appears
        val rows = cell.values.maxOf { it[1] } + 1
        val order = hosts.sortedWith(compareBy({ cell[it]!![1] }, { cell[it]!![0] }))
        val lay = IntArray(order.size * 3)
        for ((i, h) in order.withIndex()) { lay[i * 3] = cell[h]!![0]; lay[i * 3 + 1] = cell[h]!![1]; lay[i * 3 + 2] = cell[h]!![2] }
        val places = buildPlaces(order, splitMode, intArrayOf(cols, rows), lay)
        placeOf = places
        for (c in conns) places[c.host]?.let { c.place = it }
        recomputeGeo()
        if (videoW > 0) broadcastInfo(videoW, videoH)
        liveWall = places
        wallVersion++
        conns.firstOrNull { it.host == member }?.let { sendWall(it, 2) }
    }

    // ---- A phone that opens DualCast during the cast joins by itself ----------------------------

    private val rescan = object : Runnable {
        override fun run() {
            if (!running || stopping) return
            // no discovery at all while Auto-join is off (it keeps the Wi-Fi quieter)
            if (!autoJoin && finder != null) {
                finder?.stop(); finder = null; lastFound = emptyList()
            } else if (autoJoin && finder == null) {
                finder = Discovery.Finder(this@CastService) { list -> lastFound = list; autoJoinCheck() }.also { it.start() }
            }
            autoJoinCheck()
            main.postDelayed(this, 2000)
        }
    }

    private fun autoJoinCheck() {
        if (!running || stopping || !autoJoin || videoW <= 0) return
        val list = lastFound
        val own = Discovery.localIps().toSet()
        val visible = list.map { it.host }.toSet()
        tried.retainAll(visible) // a phone that went away and came back may try again
        // A phone that was left out at the start is only skipped while it stays as it was. Once it closes DualCast and opens it
        // again (or leaves the network and returns) it wants in, so it can join like any other phone.
        val iter = excluded.iterator()
        while (iter.hasNext()) {
            val h = iter.next()
            if (h in visible) excludedSeen.add(h)
            else if (h in excludedSeen || SystemClock.elapsedRealtime() - castStartedAt > 15_000) iter.remove()
        }
        for (d in list) {
            val h = d.host
            if (h in own || h in excluded || h in tried || h in joining || conns.any { it.host == h }) continue
            val gone = left[h]
            if (gone != null && SystemClock.elapsedRealtime() - gone < 20_000) continue // it just left on purpose
            tried.add(h)
            autoJoinHost(d)
        }
    }

    /** Next free cell of the wall for [d], then the same join as a tap on its card. */
    private fun autoJoinHost(d: Discovery.Device) {
        val cur = placeOf
        val items = ArrayList<IntArray>() // col, row, rot
        val hosts = ArrayList<String>()
        for (h in cur.keys.sortedBy { cur[it]?.index ?: 0 }) {
            val p = cur[h] ?: continue
            hosts.add(h); items.add(intArrayOf(p.col, p.row, p.rot))
        }
        var cols = cur.values.firstOrNull()?.cols ?: 1
        var rows = cur.values.firstOrNull()?.rows ?: 1
        if (splitMode) {
            val n = hosts.size + 1
            while (cols * rows < n && (cols < 4 || rows < 4)) {
                if (cols <= rows && cols < 4) cols++ else if (rows < 4) rows++ else cols++
            }
            val taken = items.map { it[1] * 10 + it[0] }.toHashSet()
            var cell = intArrayOf(0, 0)
            loop@ for (r in 0 until rows) for (c in 0 until cols) {
                if (r * 10 + c !in taken) { cell = intArrayOf(c, r); break@loop }
            }
            hosts.add(d.host); items.add(intArrayOf(cell[0], cell[1], 0))
        } else {
            hosts.add(d.host); items.add(intArrayOf(0, 0, 0))
        }
        val order = hosts.indices.sortedWith(compareBy({ items[it][1] }, { items[it][0] }))
        val members = order.map { hosts[it] }
        val lay = IntArray(order.size * 3)
        for ((i, k) in order.withIndex()) { lay[i * 3] = items[k][0]; lay[i * 3 + 1] = items[k][1]; lay[i * 3 + 2] = items[k][2] }
        startJoin(d.host, d.name, members, intArrayOf(cols, rows), lay)
    }

    /** Tell every screen the video size and where it sits in the wall, then the shared view. */
    private fun broadcastInfo(w: Int, h: Int) {
        val localPlace = if (splitMode) placeOf[Protocol.LOCAL] else null
        for (c in conns) c.enqueue(Packet(Protocol.INFO, 0, StreamInfo(w, h, c.place, true).toBytes()))
        if (localPlace != null) local?.offer(Packet(Protocol.INFO, 0, StreamInfo(w, h, localPlace, true).toBytes()))
        broadcastView()
        sendGeo()
    }

    private fun broadcastView() {
        val pk = Packet(Protocol.VIEW, 0, look.toBytes())
        for (c in conns) c.enqueue(pk)
        local?.offer(pk)
    }

    /** A screen told us its real size (and again after a rotation): line the whole wall up again. */
    @Synchronized
    private fun onScreenReport(member: String, r: ScreenReport) {
        screenReports = screenReports + (member to r)
        val size = r.sizeOrNull ?: return
        screenSizes = screenSizes + (member to size)
        if (recomputeGeo()) sendGeo()
    }

    /** The wall in real units (mm): every screen's rectangle, whatever its size, resolution or orientation. */
    private fun recomputeGeo(): Boolean {
        if (!splitMode) return false
        val places = placeOf
        val members = places.keys.sortedBy { places[it]?.index ?: 0 }
        val g = Wall.layoutGeo(members, places, screenSizes, vAlign)
        val old = geoOf
        val same = g.size == old.size && g.all { (k, v) -> old[k]?.near(v) == true }
        if (same) return false
        geoOf = g
        return true
    }

    /** Tell every screen where it sits in the wall, so screens of any size line up. */
    private fun sendGeo() {
        val g = geoOf
        if (g.isEmpty()) return
        for (c in conns) g[c.host]?.let { c.enqueue(Packet(Protocol.GEO, 0, it.toBytes())) }
        g[Protocol.LOCAL]?.let { local?.offer(Packet(Protocol.GEO, 0, it.toBytes())) }
    }

    /** Some screen changed fit/fill, rotation or zoom: everybody follows. */
    private fun setLook(v: ViewState) {
        look = v
        liveLook = v
        broadcastView()
    }

    /** 480p -> 720p -> 1080p -> 480p. The capture is rebuilt by the main loop within half a second. */
    private fun cycleResolution(): Int {
        val next = when (resolution) {
            480 -> 720
            720 -> 1080
            else -> 480
        }
        resolution = next
        return next
    }

    /** Queue a packet for every screen. Returns true if some screen needs a key frame. */
    private fun broadcast(p: Packet): Boolean {
        var needKey = false
        for (c in conns) if (c.enqueue(p)) needKey = true
        if (local?.offer(p) == true) needKey = true
        return needKey
    }

    private fun onConnDead(c: Conn) {
        main.post { left[c.host] = SystemClock.elapsedRealtime() }
        conns.remove(c)
        devices = conns.size
        if (conns.isEmpty()) stopping = true
    }

    /** Captures the sound other apps play (Android 10+) and sends it as raw PCM. */
    private fun startAudio(proj: MediaProjection): AudioRecord? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(Protocol.AUDIO_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val rec = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(Protocol.AUDIO_CHUNK * 8)
                .setAudioPlaybackCaptureConfig(cfg)
                .build()
            rec.startRecording()
            Thread({
                val buf = ByteArray(Protocol.AUDIO_CHUNK)
                try {
                    while (!stopping) {
                        val n = rec.read(buf, 0, buf.size)
                        if (n > 0) broadcast(Packet(Protocol.AUDIO, System.nanoTime() / 1000 - 20_000, buf.copyOf(n)))
                        else if (n < 0) break
                    }
                } catch (_: Exception) {
                }
            }, "dualcast-audio").start()
            rec
        } catch (_: Exception) {
            null
        }
    }

    // ---- Main loop ---------------------------------------------------------------------------

    private fun runCast(resultCode: Int, data: Intent, members: List<String>, split: Boolean, withAudio: Boolean) {
        var projection: MediaProjection? = null
        var display: VirtualDisplay? = null
        var encRef: Enc? = null
        var rec: AudioRecord? = null
        try {
            // 1) Connect to every selected phone (the ones that fail are skipped)
            val count = if (split) members.size else 1
            val localPlace: Placement? = if (split && Protocol.LOCAL in members) placeOf[Protocol.LOCAL] else null
            for ((i, h) in members.withIndex()) {
                if (stopping) break
                if (h == Protocol.LOCAL) continue
                try {
                    val s = Socket()
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(h, Protocol.PORT), 4000)
                    conns.add(Conn(h, s, placeOf[h] ?: Placement.single()))
                } catch (_: Exception) {
                }
            }
            if (conns.isEmpty()) throw IllegalStateException("Could not connect to the selected devices")
            devices = conns.size

            // 2) Screen capture
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("Screen capture was denied")
            projection = proj
            // Android 14+ needs a callback registered before creating the VirtualDisplay
            holdState = 0
            appVisible = true
            appSmall = false
            appStatic = false
            proj.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopping = true }

                // Android 14+, sharing ONE app: called when that app goes out of sight (Home pressed, another app
                // opened) and when it comes back. This phone's own part of the picture must then get out of the way.
                override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                    appVisible = isVisible
                    updateHold()
                }

                // Android 14+: the size of the captured region. When the shared app goes into a floating window
                // (picture-in-picture, e.g. YouTube) the region shrinks to that small window, although the app still
                // counts as "visible": there is no real picture to show, and the screens would freeze on the last frame.
                override fun onCapturedContentResize(width: Int, height: Int) {
                    val (sw, sh) = FloatDrag.screen(this@CastService, getSystemService(WindowManager::class.java))
                    val screenArea = sw.toLong() * sh
                    appSmall = width > 0 && height > 0 && screenArea > 0 && width.toLong() * height < screenArea / 4
                    Log.i("DualCast", "captured region ${width}x$height of screen ${sw}x$sh -> small window: $appSmall")
                    updateHold()
                }
            }, Handler(Looper.getMainLooper()))

            val dmgr = getSystemService(DisplayManager::class.java)
            val dm = DisplayMetrics()
            readMetrics(dmgr, dm)
            val size = captureSize(dm)
            var reqW = size.first // the size we ask for; the encoder may need a smaller one
            var reqH = size.second

            // 3) Encoder + virtual display that mirrors the screen into it
            val first = createEncoder(reqW, reqH, bitrate())
            encRef = first
            var curW = first.w
            var curH = first.h
            val vd = createDisplay(proj, curW, curH, dm.densityDpi, first.surface)
            display = vd

            // 4) This phone's own part of the picture (overlay), then the size to everyone, writers, sound
            if (localPlace != null) {
                local = LocalViewer(
                    this,
                    onError = { msg ->
                        status = "Error: $msg"
                        stopping = true
                    },
                    onStop = { requestStop() },
                    onLook = { v -> setLook(v) },
                    onResolution = { cycleResolution() },
                    onToggleRot = { setRotationLocked(!rotLocked) },
                    onScreen = { r -> onScreenReport(Protocol.LOCAL, r) },
                    onPickWall = { pickWall() },
                    onRotate = { h -> main.post { onRotateRequest(h) } },
                    onPlace = { h, c, r -> main.post { onPlaceRequest(h, c, r) } } // same as a screen asking for a cell, for any screen
                ).also { it.start() }
            }
            videoW = curW
            videoH = curH
            broadcastInfo(curW, curH)
            sendSync(null)
            sendTune(null)
            for (c in conns) {
                c.startWriter { onConnDead(c) }
                c.startReader({ v -> setLook(v) }, { r -> onScreenReport(c.host, r) })
            }
            // Sound is shared in a split as well as in plain mirroring
            if (withAudio) rec = startAudio(proj)

            status = if (split) "Live \u00B7 split across $count screens" else "Live"

            // 5) Drain encoder -> receivers
            val info = MediaCodec.BufferInfo()
            var lastStat = SystemClock.elapsedRealtime()
            var lastSizeCheck = lastStat
            var lastKeyReq = 0L
            var frames = 0
            var bytes = 0L

            // A video that plays in a floating window (picture-in-picture) is NOT reported to us by Android: the
            // capture simply stops changing and the screens freeze on the last frame. So watch the picture itself:
            // continuous motion (big delta frames for 1.5 s+) that then stops for 3 s = tell the screens (HOLD 3).
            // A page / photo / map that never moved is not "armed", so it never triggers this.
            val motionBytes = 400
            val motionMs = 1500L
            val stillMs = 3000L
            var lastChange = SystemClock.elapsedRealtime()
            var streak = 0L
            var armed = false

            while (!stopping) {
                val e = encRef!!
                val idx = e.codec.dequeueOutputBuffer(info, 10_000)
                if (idx >= 0) {
                    if (info.size > 0) {
                        val buf = e.codec.getOutputBuffer(idx)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val arr = ByteArray(info.size)
                        buf.get(arr)

                        val type = when {
                            info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 -> Protocol.CONFIG
                            info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 -> Protocol.KEY
                            else -> Protocol.DELTA
                        }
                        val pkt = Packet(type, System.nanoTime() / 1000, arr) // the moment it was made, on the sender's clock
                        if (type == Protocol.CONFIG) lastConfig = pkt
                        if (type == Protocol.DELTA && arr.size > motionBytes) {
                            val tm = SystemClock.elapsedRealtime()
                            streak = if (tm - lastChange < 500) streak + (tm - lastChange) else 0L
                            lastChange = tm
                            armed = streak >= motionMs
                            if (appStatic) {
                                appStatic = false
                                updateHold()
                            }
                        }
                        val needKey = broadcast(pkt)
                        if (type != Protocol.CONFIG) {
                            frames++
                            bytes += arr.size
                        }
                        val t = SystemClock.elapsedRealtime()
                        if (needKey && t - lastKeyReq > 500) {
                            lastKeyReq = t
                            requestKeyFrame(e.codec)
                            // a receiver could not keep up (Wi-Fi hiccup): send less data for a while, so the stall does not repeat
                            lastLag = t
                            if (rateScale > 0.4f) {
                                rateScale = (rateScale * 0.75f).coerceAtLeast(0.4f)
                                applyBitrate(e.codec)
                            }
                        }
                    }
                    e.codec.releaseOutputBuffer(idx, false)
                }

                if (rateScale < 1f) { // calm for 8 s: step the bitrate back up
                    val tn = SystemClock.elapsedRealtime()
                    if (tn - lastLag > 8000 && tn - lastRateStep > 8000) {
                        lastRateStep = tn
                        rateScale = (rateScale * 1.2f).coerceAtMost(1f)
                        applyBitrate(e.codec)
                    }
                }

                if (syncMs != sentSync) sendSync(null) // the delay was changed in the control panel
                if (tuneVersion != sentTune) sendTune(null) // brightness / colour of the screens was changed

                if (wantKey) { // a screen joined: give it a key frame as soon as possible
                    wantKey = false
                    requestKeyFrame(e.codec)
                }

                val now = SystemClock.elapsedRealtime()

                if (armed && !appStatic && now - lastChange > stillMs) {
                    appStatic = true
                    Log.i(TAG, "picture stopped changing after motion -> HOLD 3")
                    updateHold()
                }

                // Screen rotated (e.g. YouTube full screen)? Switch to the new size.
                if (now - lastSizeCheck >= 500) {
                    lastSizeCheck = now
                    readMetrics(dmgr, dm)
                    val ns = captureSize(dm)
                    if (ns.first != reqW || ns.second != reqH) {
                        reqW = ns.first
                        reqH = ns.second
                        try {
                            val newEnc = createEncoder(reqW, reqH, bitrate())
                            curW = newEnc.w
                            curH = newEnc.h
                            vd.resize(curW, curH, if (dm.densityDpi > 0) dm.densityDpi else 320)
                            vd.setSurface(newEnc.surface)
                            val old = encRef
                            encRef = newEnc
                            releaseEncoder(old)
                            videoW = curW
                            videoH = curH
                            broadcastInfo(curW, curH)
                        } catch (e: Exception) {
                            // keep casting with the encoder we have; it is not tried again until the size changes
                            Log.w(TAG, "could not switch to $reqW x $reqH: $e")
                        }
                    }
                }

                if (now - lastStat >= 1000) {
                    fps = frames
                    kbps = (bytes * 8 / 1000).toInt()
                    frames = 0
                    bytes = 0
                    lastStat = now
                }
            }
            status = "Stopped"
        } catch (e: Exception) {
            Log.e(TAG, "cast failed", e)
            val at = e.stackTrace.firstOrNull { it.className.startsWith("com.abapp.dualcast") }
                ?.let { " @${it.fileName}:${it.lineNumber}" } ?: ""
            status = "Error: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}$at"
        } finally {
            try { local?.stop() } catch (_: Exception) {}
            local = null
            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
            try { display?.release() } catch (_: Exception) {}
            releaseEncoder(encRef)
            try { projection?.stop() } catch (_: Exception) {}
            for (c in conns) c.close()
            conns.clear()
            lastConfig = null
            wantKey = false
            main.post { main.removeCallbacks(rescan); finder?.stop(); finder = null; releaseWifiLocks() }
            rotLock?.release()
            rotLock = null
            rotLocked = false
            videoW = 0
            videoH = 0
            screenSizes = emptyMap()
            screenReports = emptyMap()
            geoOf = emptyMap()
            running = false
            devices = 0
            fps = 0
            kbps = 0
            stopSelf()
        }
    }
}