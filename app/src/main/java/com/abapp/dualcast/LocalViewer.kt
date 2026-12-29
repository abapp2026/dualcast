package com.abapp.dualcast

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Path
import android.graphics.Typeface
import android.hardware.display.DisplayManager
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.GestureDetector
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.text.TextPaint
import android.text.TextUtils
import android.widget.TextView
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * THIS phone as a member of the wall: a full-screen, fully opaque overlay on top of the app
 * (e.g. YouTube) that shows this phone's part of the picture.
 *
 * It works because the sender shares a SINGLE APP (Android 14+): the overlay belongs to DualCast,
 * so it is not part of the captured picture. Needs "Display over other apps".
 *
 * Touch: pinch = resize the picture on ALL screens, drag = move it, double-tap = reset,
 * tap = peek at the real app; then 3 s without any touch brings the picture back (every touch restarts the wait).
 */
class LocalViewer(
    private val context: Context,
    private val onError: (String) -> Unit,
    private val onStop: () -> Unit,
    private val onLook: (ViewState) -> Unit,   // fit/fill, rotation, zoom changed here -> everybody
    private val onResolution: () -> Int,       // next capture resolution
    private val onToggleRot: () -> Unit,       // lock / unlock the rotation of this (sending) phone only
    private val onScreen: (ScreenReport) -> Unit, // real size of this screen -> the sender builds the wall from it
    private val onPickWall: () -> PickWall? = { null },            // the wall as it is now, for the "change places" window
    private val onRotate: (String) -> Unit = {},                     // turn this screen a quarter clockwise
    private val onPlace: (String, Int, Int) -> Unit = { _, _, _ -> } // put this screen into this cell (swaps with whoever is there)
) {

    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private val queue = LinkedBlockingQueue<Packet>()

    @Volatile private var alive = false
    @Volatile private var surface: Surface? = null
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    @Volatile private var place = Placement.single()
    @Volatile private var geo: WallGeo? = null // this screen's rectangle in the wall (real mm), from the sender
    private var reportedW = 0
    private var reportedH = 0
    private var look = ViewState()
    private var lastLocalChange = 0L

    // The display can turn by itself (YouTube full screen asks for landscape) while the phone lies the
    // same way on the table. This overlay lives in the display's frame, so it has to undo that turn to
    // stay aligned with the other screens. Baseline = the display rotation when casting started.
    private var baseDisplayRot = 0
    private var lastDisplayRot = 0
    // While the phone rings or is in a call, this phone's part of the wall must get out of the way:
    // it is a full-screen opaque layer, and it would cover the call screen (and the Answer button).
    private var callHold = false
    private var shownBeforeCall = true
    private val callPoll = object : Runnable {
        override fun run() {
            val inCall = CallState.active(context)
            if (inCall && !callHold) {
                callHold = true
                shownBeforeCall = shown
                setShown(false)              // invisible and touch-through
                pill?.visibility = View.GONE // the floating control too
            } else if (!inCall && callHold) {
                callHold = false
                if (shownBeforeCall) setShown(true) else showPill()
            }
            main.postDelayed(this, 300)
        }
    }

    private val rotPoll = object : Runnable {
        override fun run() {
            val d = displayRot()
            if (d != lastDisplayRot) {
                lastDisplayRot = d
                applyLayout()
            }
            main.postDelayed(this, 250)
        }
    }

    // Twist with two fingers = turn the whole picture on every screen (snaps to 90 when the fingers lift)
    private val twist = TwistGesture(
        onTurn = { total -> changeLook(look.copy(angle = total)) },
        onEnd = { total -> changeLook(look.turnedBy(total)) }
    )

    private fun displayRot(): Int = try {
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: 0
    } catch (_: Exception) {
        0
    }

    /** [place] seen from the overlay's own (possibly turned) frame. */
    private fun effPlace(): Placement {
        val d = ((displayRot() - baseDisplayRot) % 4 + 4) % 4
        val p = place
        if (d == 0) return p
        return Placement(p.index, p.count, p.col, p.row, p.cols, p.rows, normRot(p.rot - 90 * d))
    }

    private var needKey = false
    private var root: FrameLayout? = null
    private var texture: TextureView? = null
    private var tuneBright = -1 // the same brightness on every screen (%), -1 = this phone's own
    private var tune = Tune()    // this screen's colour correction
    private var thread: Thread? = null
    private var shown = true
    @Volatile private var syncDelayMs = 0
    @Volatile private var dec: StreamDecoder? = null // the running decoder (its sync delay can change)
    private var autoHidden = false // hidden by itself because the shared app is out of sight
    private val restore = Runnable { if (!shown && picker == null && confirm == null) setShown(true) }

    // Peek: a tap on the picture switches to the real app. While peeking, every touch (on the real app, or on the floating
    // control) restarts a wait of PEEK_IDLE_MS; with no touch for that long the picture comes back by itself.
    private var peekIdle = false     // this peek is the timed kind (started by a tap), not one the user chose with the button
    private var watcher: View? = null // 1 px window that is told about every touch outside it, so touches on the real app count

    /** A touch happened while peeking: wait PEEK_IDLE_MS again. */
    private fun bumpPeek() {
        if (shown || !peekIdle) return
        main.removeCallbacks(restore)
        main.postDelayed(restore, PEEK_IDLE_MS)
    }

    private fun addWatcher() {
        if (watcher != null) return
        try {
            val v = object : View(context) {
                override fun onTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_OUTSIDE) bumpPeek()
                    return false
                }
            }
            val lp = WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.LEFT
            wm.addView(v, lp)
            watcher = v
        } catch (_: Exception) {
        }
    }

    private fun removeWatcher() {
        try { watcher?.let { wm.removeView(it) } } catch (_: Exception) {}
        watcher = null
    }
    private var overlayLp: WindowManager.LayoutParams? = null
    private var badge: TextView? = null
    private var pill: View? = null
    private var pillLabel: TextView? = null
    private var pillLp: WindowManager.LayoutParams? = null
    private var pillDrag: FloatDrag.Dragger? = null
    private var pillPlaced = false      // already put where the user left it
    private var pillScreen = Pair(0, 0) // display size the place was computed for

    // The floating control fades away after a few seconds without a touch, and comes back on a touch
    private val hidePill = Runnable {
        val p = pill ?: return@Runnable
        if (shown) p.animate().alpha(0f).setDuration(250).withEndAction { if (shown) p.visibility = View.GONE }.start()
    }
    private var fitChip: TextView? = null
    private var turnChip: TextView? = null
    private var resChip: TextView? = null
    private var syncChip: TextView? = null
    private var lockChip: TextView? = null

    fun start() {
        alive = true
        main.post { addOverlay() }
        thread = Thread({ loop() }, "dualcast-local").also { it.start() }
    }

    fun stop() {
        alive = false
        try { thread?.join(500) } catch (_: Exception) {}
        main.post { removeOverlay() }
    }

    /** Every screen shows a frame this long after the sender made it. This phone shares the sender's clock. */
    /** Same brightness for all screens and this screen's colour correction (see [Tune]). */
    fun setTune(screenBright: Int, t: Tune) {
        main.post {
            tuneBright = screenBright
            tune = t
            texture?.setLayerPaint(t.paint())
            val r = root
            val lp = overlayLp
            if (r != null && lp != null) {
                lp.screenBrightness = brightnessFor(shown)
                try { wm.updateViewLayout(r, lp) } catch (_: Exception) {}
            }
        }
    }

    /** Only while the picture is shown: when it peeks (invisible) the real app must keep the phone's own brightness. */
    private fun brightnessFor(visible: Boolean): Float =
        if (visible && tuneBright >= 0) tuneBright.coerceIn(1, 100) / 100f
        else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE

    fun setSyncDelay(ms: Int) {
        syncDelayMs = ms
        dec?.delayUs = ms * 1000L
    }

    /** Show / hide this phone's part so you can use the app underneath. */
    fun toggle() {
        main.post {
            autoHidden = false // the user decides now
            setShown(!shown)
        }
    }

    /**
     * The shared app went out of sight (the user pressed Home, or opened another app): there is nothing to show,
     * and an opaque layer would cover the home screen. Get out of the way (invisible, touches go through) and come
     * back by itself when the shared app is visible again.
     */
    fun setContentVisible(visible: Boolean) {
        main.post {
            if (!visible) {
                if (shown) {
                    autoHidden = true
                    setShown(false)
                }
            } else if (autoHidden) {
                autoHidden = false
                setShown(true)
            }
        }
    }

    /**
     * Shown: the picture is a fully opaque, touchable layer (the app underneath is not visible at all,
     * so nothing looks doubled). Hidden ("peek"): the whole window turns invisible and lets touches
     * through, so the real app can be used. [autoRestoreMs] > 0 brings the picture back by itself.
     */
    private fun setShown(value: Boolean, autoRestoreMs: Long = 0) {
        shown = value
        main.removeCallbacks(restore)
        val r = root
        val lp = overlayLp
        if (r != null && lp != null) {
            lp.alpha = if (value) 1f else 0f
            lp.screenBrightness = brightnessFor(value)
            lp.flags = if (value) {
                lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            try { wm.updateViewLayout(r, lp) } catch (_: Exception) {}
        }
        peekIdle = !value && autoRestoreMs > 0
        if (peekIdle) addWatcher() else removeWatcher()
        if (!value && autoRestoreMs > 0) main.postDelayed(restore, autoRestoreMs)
        refreshPill()
        showPill() // while peeking at the app it must stay: it is the way back
    }

    /** Returns true when this overlay fell behind and needs a fresh key frame. */
    @Synchronized
    fun offer(p: Packet): Boolean {
        if (!alive || p.type == Protocol.AUDIO) return false
        val video = p.type == Protocol.KEY || p.type == Protocol.DELTA
        if (video) {
            if (needKey) {
                if (p.type != Protocol.KEY) return false
                needKey = false
            }
            if (queue.size > 120) {
                queue.removeIf { it.type == Protocol.KEY || it.type == Protocol.DELTA }
                if (p.type != Protocol.KEY) {
                    needKey = true
                    return true
                }
            }
        }
        queue.offer(p)
        return false
    }

    private fun loop() {
        var decoder: StreamDecoder? = null
        try {
            while (alive) {
                val p = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                when (p.type) {
                    Protocol.INFO -> {
                        val info = StreamInfo.from(p.data)
                        if (info != null && decoder != null && info.w == videoW && info.h == videoH) {
                            // same video, only the layout changed (a screen was moved / turned): keep decoding
                            val moved = place.index != info.place.index || place.count != info.place.count
                            place = info.place
                            main.post {
                                applyLayout()
                                if (moved) showBadge() else refreshPill()
                            }
                        } else if (info != null) {
                            decoder?.stop()
                            decoder = null
                            videoW = info.w
                            videoH = info.h
                            place = info.place
                            var waited = 0
                            while (alive && surface == null && waited < 100) {
                                Thread.sleep(20)
                                waited++
                            }
                            val s = surface
                            if (s != null) {
                                decoder = StreamDecoder(videoW, videoH, s).also {
                                    it.offsetUs = 0L // same phone, same clock
                                    it.synced = true
                                    it.delayUs = syncDelayMs * 1000L
                                }
                                dec = decoder
                                main.post {
                                    applyLayout()
                                    showBadge()
                                }
                            }
                        }
                    }
                    Protocol.VIEW -> {
                        val v = ViewState.from(p.data)
                        if (v != null) {
                            main.post {
                                // ignore echoes of what we are changing right now (pinching)
                                if (SystemClock.uptimeMillis() - lastLocalChange > 400) {
                                    look = v
                                    applyLayout()
                                    refreshPill()
                                }
                            }
                        }
                    }
                    Protocol.GEO -> {
                        val g = WallGeo.from(p.data)
                        if (g != null) {
                            geo = g
                            main.post { applyLayout() }
                        }
                    }
                    Protocol.CONFIG, Protocol.KEY, Protocol.DELTA -> decoder?.feed(p.type, p.pts, p.data)
                }
            }
        } catch (_: Exception) {
        } finally {
            dec = null
            decoder?.stop()
        }
    }

    /** A change made on THIS screen (pinch, chips): apply here at once, and tell everybody. */
    private fun changeLook(v: ViewState) {
        look = v
        lastLocalChange = SystemClock.uptimeMillis()
        applyLayout()
        refreshPill()
        onLook(v)
    }

    private fun addOverlay() {
        try {
            baseDisplayRot = displayRot()
            lastDisplayRot = baseDisplayRot
            val tv = TextureView(context)
            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    surface = Surface(st)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {}

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    surface = null
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
            val fl = FrameLayout(context)
            fl.setBackgroundColor(Color.BLACK)
            fl.clipChildren = true

            // pinch = resize on every screen, drag = move, double tap = reset, tap = peek at the app
            val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val z = (look.zoom * detector.scaleFactor).coerceIn(ViewState.MIN_ZOOM, ViewState.MAX_ZOOM)
                    changeLook(look.copy(zoom = z))
                    return true
                }
            })
            val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    setShown(false, PEEK_IDLE_MS) // switch to the real app; the picture returns after PEEK_IDLE_MS without a touch
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    changeLook(look.copy(zoom = 1f, panX = 0f, panY = 0f))
                    return true
                }

                override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    val r = root ?: return false
                    val d = Wall.panDelta(r.width, r.height, effPlace(), -distanceX, -distanceY, wallGeo())
                    changeLook(look.copy(panX = look.panX + d.first, panY = look.panY + d.second))
                    return true
                }
            })
            fl.setOnTouchListener { _, ev ->
                val p = pill
                if (p == null || p.visibility != View.VISIBLE || p.alpha < 1f) showPill() else schedulePillHide()
                twist.onTouch(ev)
                scale.onTouchEvent(ev)
                gestures.onTouchEvent(ev)
                true
            }

            fl.addView(
                tv,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            val b = context.partBadge()
            fl.addView(b, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ))
            badge = b
            fl.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyLayout() }

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.OPAQUE
            )
            lp.gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) {
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            lp.screenBrightness = brightnessFor(true)
            tv.setLayerPaint(tune.paint())
            wm.addView(fl, lp)
            root = fl
            texture = tv
            overlayLp = lp
            addPill()
            main.removeCallbacks(rotPoll)
            main.postDelayed(rotPoll, 250)
            main.removeCallbacks(callPoll)
            main.postDelayed(callPoll, 300)
        } catch (e: Exception) {
            onError(e.message ?: "Could not show this phone's part (Display over other apps?)")
        }
    }

    /** Big "1 / 3" on this phone's part for a moment, so it is clear which part of the picture it shows. */
    private fun showBadge() {
        refreshPill()
        if (place.count > 1) badge?.flash("${place.index + 1} / ${place.count}")
    }

    /** Put the control where the user left it (first time: top, in the middle), always fully on screen. */
    private fun placePill() {
        val p = pill ?: return
        val lp = pillLp ?: return
        if (pillDrag?.dragging == true) return // never fight the finger
        val scr = FloatDrag.screen(context, wm)
        if (!pillPlaced || scr != pillScreen) {
            // first time, or the display turned: back to the saved (proportional) place
            if (!FloatDrag.restore(context, wm, p, lp, "pill", 0.5f, context.dp(40))) return
            pillPlaced = true
            pillScreen = scr
            p.alpha = 1f
        } else {
            FloatDrag.clamp(context, wm, p, lp) // only keep it on screen (its width may have changed)
        }
    }

    private fun refreshPill() {
        val part = "${place.index + 1}/${place.count}"
        pillLabel?.text = if (shown) "$part  \u00B7  Peek" else "$part  \u00B7  Show"
        fitChip?.text = if (look.fill) "Fill" else "Fit"
        turnChip?.text = "\u21BB ${look.rot}\u00B0"
        resChip?.text = "${CastService.resolution}p"
        syncChip?.text = syncText()
        val locked = CastService.rotLocked
        lockChip?.text = if (locked) "Rot: locked" else "Rot: free"
        // a locked rotation is "on": accent line and accent text, like a selected switch
        lockChip?.background = if (locked) context.panelOn(12) else context.panel(12, K_RAISED, K_LINE)
        lockChip?.setTextColor(if (locked) K_ACCENT else K_TEXT)
        pill?.post { placePill() } // the texts changed the width: keep it inside the screen
    }

    private fun syncText(): String = if (CastService.syncMs == 0) "Sync: off" else "Sync: ${CastService.syncMs} ms"

    /** A flat button of the floating control: fixed height, text centred, equal width inside its row. */
    private fun chip(text: String, onClick: () -> Unit): TextView {
        val c = context.label(text, 12f, K_TEXT, true)
        c.gravity = Gravity.CENTER
        c.isSingleLine = true
        c.background = context.panel(12, K_RAISED, K_LINE)
        c.setPadding(context.dp(4), 0, context.dp(4), 0) // the width comes from the fixed bar: equal shares of a line
        c.setOnClickListener { onClick() }
        return c
    }

    /** A flat square button with a hand-drawn house: "back to the DualCast main screen". */
    private class HomeButton(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = K_TEXT
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 1.8f * d
        }
        private val path = Path()

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val u = min(width, height) / 34f // 1 unit = 1dp of a 34dp button
            path.reset()
            // roof
            path.moveTo(cx - 8f * u, cy - 0.5f * u)
            path.lineTo(cx, cy - 8f * u)
            path.lineTo(cx + 8f * u, cy - 0.5f * u)
            // walls and floor
            path.moveTo(cx - 5.5f * u, cy - 2.5f * u)
            path.lineTo(cx - 5.5f * u, cy + 7f * u)
            path.lineTo(cx + 5.5f * u, cy + 7f * u)
            path.lineTo(cx + 5.5f * u, cy - 2.5f * u)
            // door
            path.moveTo(cx - 1.8f * u, cy + 7f * u)
            path.lineTo(cx - 1.8f * u, cy + 2.5f * u)
            path.lineTo(cx + 1.8f * u, cy + 2.5f * u)
            path.lineTo(cx + 1.8f * u, cy + 7f * u)
            c.drawPath(path, line)
        }
    }

    /** Bring the DualCast main screen to the front (this overlay stays on top of it). */
    private fun openApp() {
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        } catch (_: Exception) {
            onError("Could not open DualCast")
        }
    }

    /** A round red close button with a hand-drawn X (a text glyph sits off-centre in a circle on many fonts). */
    private class CloseButton(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = K_DANGER }
        private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.2f * d
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            c.drawCircle(cx, cy, min(width, height) / 2f, fill)
            val a = min(width, height) * 0.18f
            c.drawLine(cx - a, cy - a, cx + a, cy + a, cross)
            c.drawLine(cx - a, cy + a, cx + a, cy - a, cross)
        }
    }

    /**
     * A small touchable control on top of everything: peek at the real app underneath, Fit / Fill and
     * rotation of the picture for ALL screens, capture resolution, and \u2715 to stop casting.
     */
    private fun addPill() {
        try {
            // any touch on the control keeps it on screen
            val row = object : LinearLayout(context) {
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                    schedulePillHide()
                    bumpPeek()
                    return super.dispatchTouchEvent(ev)
                }

                // Press anywhere on the control and move the finger: the whole control follows.
                // A plain tap still reaches the buttons.
                override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                    val d = pillDrag
                    if (d != null) {
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> d.down(ev)
                            MotionEvent.ACTION_MOVE -> if (d.exceeded(ev)) return true
                        }
                    }
                    return super.onInterceptTouchEvent(ev)
                }

                override fun onTouchEvent(ev: MotionEvent): Boolean {
                    val d = pillDrag ?: return true
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> d.down(ev)
                        MotionEvent.ACTION_MOVE -> d.move(ev)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> d.up()
                    }
                    return true
                }
            }
            row.orientation = LinearLayout.VERTICAL
            row.background = context.panel(20, Color.parseColor("#EB121317"), Color.parseColor("#33FFFFFF"))
            row.setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))

            val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
            val match = LinearLayout.LayoutParams.MATCH_PARENT
            val h = context.dp(34)

            // Line 1 (header): grip and this screen's part on the left, the red close button in the right corner.
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            // Line 2: the look of the picture on ALL screens. Line 3: rotation lock and sync.
            val rowA = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val rowB = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val rowC = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val divider = View(context).apply { setBackgroundColor(K_LINE) }
            row.addView(header, LinearLayout.LayoutParams(match, h))
            row.addView(divider, LinearLayout.LayoutParams(match, 1).apply {
                topMargin = context.dp(8)
                bottomMargin = context.dp(8)
            })
            row.addView(rowA, LinearLayout.LayoutParams(match, h))
            row.addView(rowB, LinearLayout.LayoutParams(match, h).apply { topMargin = context.dp(6) })
            row.addView(rowC, LinearLayout.LayoutParams(match, h).apply { topMargin = context.dp(6) })

            // the grip: drag it (or any empty part of the control) to move it anywhere on the screen
            val grip = FloatDrag.grip(context)
            header.addView(grip, LinearLayout.LayoutParams(context.dp(22), h))

            val l = context.label("", 12f, K_ACCENT, true)
            l.gravity = Gravity.CENTER
            l.isSingleLine = true
            l.background = context.panelOn(12)
            l.setPadding(context.dp(12), 0, context.dp(12), 0)
            l.setOnClickListener { toggle() }
            header.addView(l, LinearLayout.LayoutParams(wrap, h).apply { leftMargin = context.dp(4) })

            // pushes the close button to the far right, whatever the width of the control
            header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))

            val home = HomeButton(context)
            home.contentDescription = "Open DualCast"
            home.background = context.panel(12, K_RAISED, K_LINE)
            home.setOnClickListener { openApp() }
            header.addView(home, LinearLayout.LayoutParams(h, h).apply { leftMargin = context.dp(10) })

            val x = CloseButton(context)
            x.contentDescription = "Stop casting"
            x.setOnClickListener { showConfirmStop() }
            header.addView(x, LinearLayout.LayoutParams(h, h).apply { leftMargin = context.dp(10) })

            /** Buttons of one line share its width equally. */
            fun add(into: LinearLayout, v: View, last: Boolean) {
                into.addView(v, LinearLayout.LayoutParams(0, match, 1f).apply {
                    if (!last) rightMargin = context.dp(6)
                })
            }
            val f = chip("Fit") { changeLook(look.copy(fill = !look.fill)) }
            val t = chip("\u21BB 0\u00B0") { changeLook(look.copy(rot = (look.rot + 90) % 360)) }
            val rs = chip("${CastService.resolution}p") {
                onResolution()
                refreshPill()
            }
            val lk = chip("Rot: free") {
                onToggleRot()
                main.postDelayed({ refreshPill() }, 150)
            }
            // Sync: every screen shows a frame this long after the sender made it. Higher = steadier on a weak Wi-Fi.
            val sy = chip(syncText()) {
                CastService.syncMs = CastService.nextSyncMs(CastService.syncMs) // the running cast follows within a moment
                context.getSharedPreferences("dualcast", android.content.Context.MODE_PRIVATE)
                    .edit().putInt("sync_ms", CastService.syncMs).apply()
                refreshPill()
            }
            add(rowA, f, false)
            add(rowA, t, false)
            add(rowA, rs, true)
            add(rowB, lk, false)
            add(rowB, sy, true)
            // Only the sender has this: the same "where is this screen?" window a joining phone gets, for every screen
            add(rowC, chip("Change places") { showPicker() }, true)

            // A FIXED width, so the bar is exactly the same size in portrait and in landscape (a wrap-content window
            // grows with the screen). Never wider than the short side of the screen.
            val (sw, sh) = FloatDrag.screen(context, wm)
            val barW = minOf(context.dp(264), minOf(sw, sh) - context.dp(16))
            val lp = WindowManager.LayoutParams(
                barW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.LEFT // x / y are plain offsets (LEFT, not START: right-to-left phones)
            lp.x = 0
            lp.y = context.dp(40)
            row.alpha = 0f // invisible until it has been put where the user left it
            wm.addView(row, lp)
            pillLp = lp
            pillDrag = FloatDrag.Dragger(context, wm, row, lp, "pill")
            pillPlaced = false
            pill = row
            // as soon as the control has a size (and whenever it changes): put it where the user left it
            row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placePill() }
            row.post { placePill() }
            main.postDelayed({ if (!pillPlaced) row.alpha = 1f }, 1000) // never stay invisible
            pillLabel = l
            fitChip = f
            turnChip = t
            resChip = rs
            syncChip = sy
            lockChip = lk
            refreshPill()
            schedulePillHide()
        } catch (_: Exception) {
        }
    }

    // ---- "Stop casting?": the red X asks first --------------------------------------------------

    private var confirm: FrameLayout? = null

    private fun showConfirmStop() {
        if (confirm != null) return
        try {
            val (sw, sh) = FloatDrag.screen(context, wm)
            val boxW = minOf(minOf(sw, sh) - context.dp(48), context.dp(320)).coerceAtLeast(context.dp(200))
            val overlay = FrameLayout(context)
            overlay.setBackgroundColor(Color.parseColor("#E60E1014"))
            overlay.isClickable = true
            overlay.setOnClickListener { hideConfirm() } // a tap next to the window = keep casting
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(context.dp(20), context.dp(22), context.dp(20), context.dp(18))
                background = context.panel(22, Color.parseColor("#F5121317"), K_LINE)
                isClickable = true
            }
            val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
            box.addView(context.label("Stop casting?", 20f, K_TEXT, true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, wrap))
            box.addView(context.label("Are you sure? All the screens will stop showing the picture.", 13f, K_MUTED).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, wrap).apply { topMargin = context.dp(8) })
            val keep = context.label("Keep casting", 14f, K_TEXT, true).apply {
                gravity = Gravity.CENTER
                background = context.panel(12, K_RAISED, K_LINE)
                setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(12))
                setOnClickListener { hideConfirm() }
            }
            val stop = context.label("Stop", 14f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = context.rounded(C_RED, 12)
                setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(12))
                setOnClickListener {
                    hideConfirm()
                    onStop()
                }
            }
            val buttons = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.addView(keep, LinearLayout.LayoutParams(0, wrap, 1f))
            buttons.addView(stop, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = context.dp(10) })
            box.addView(buttons, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, wrap).apply { topMargin = context.dp(18) })
            overlay.addView(box, FrameLayout.LayoutParams(boxW, wrap, Gravity.CENTER))
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            wm.addView(overlay, lp)
            confirm = overlay
            showPill()
        } catch (_: Exception) {
            hideConfirm()
            onStop() // the question could not be shown: the X must still work
        }
    }

    private fun hideConfirm() {
        try { confirm?.let { wm.removeView(it) } } catch (_: Exception) {}
        confirm = null
    }

    // ---- "Change places": move every screen of the running cast (this phone too) ------------------

    private var picker: FrameLayout? = null
    private var pickBox: LinearLayout? = null
    private var pickSel: String? = null // the screen that was tapped and now waits for its new place
    private var pickBoxW = 0
    private var pickSig = "" // what the window shows now: it is redrawn only when this changes (never under a finger)

    private val pickRefresh = object : Runnable {
        override fun run() {
            if (picker == null) return
            val w = onPickWall()
            if (w == null || sigOf(w) != pickSig) fillPicker() // a screen joined or left, or somebody moved from another phone
            main.postDelayed(this, 1500)
        }
    }

    private fun sigOf(w: PickWall): String =
        "${w.cols}x${w.rows}|$pickSel|" + w.cells.joinToString(",") { "${it.host}:${it.col}:${it.row}:${it.rot}" }

    private fun showPicker() {
        if (picker != null) { hidePicker(); return }
        if (onPickWall() == null) return
        try {
            val (sw, sh) = FloatDrag.screen(context, wm)
            pickBoxW = minOf(minOf(sw, sh) - context.dp(32), context.dp(360)).coerceAtLeast(context.dp(200))
            pickSel = null
            val overlay = FrameLayout(context)
            overlay.setBackgroundColor(Color.parseColor("#E60E1014"))
            overlay.isClickable = true
            overlay.setOnClickListener { hidePicker() } // a tap next to the window closes it
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(context.dp(16), context.dp(20), context.dp(16), context.dp(18))
                background = context.panel(22, Color.parseColor("#F5121317"), K_LINE)
                isClickable = true
            }
            val scroll = ScrollView(context)
            scroll.addView(box, FrameLayout.LayoutParams(pickBoxW, LinearLayout.LayoutParams.WRAP_CONTENT))
            overlay.addView(scroll, FrameLayout.LayoutParams(pickBoxW, LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            wm.addView(overlay, lp)
            picker = overlay
            pickBox = box
            fillPicker()
            main.removeCallbacks(pickRefresh)
            main.postDelayed(pickRefresh, 1500)
            schedulePillHide()
        } catch (_: Exception) {
            hidePicker()
        }
    }

    private fun hidePicker() {
        main.removeCallbacks(pickRefresh)
        try { picker?.let { wm.removeView(it) } } catch (_: Exception) {}
        picker = null
        pickBox = null
        pickSel = null
    }

    /** (Re)draw the window: two steps, the wall as little phones (plus one free column and row), then Turn / Done. */
    private fun fillPicker() {
        val box = pickBox ?: return
        val w = onPickWall()
        if (w == null) { hidePicker(); return }
        if (pickSel != null && w.cells.none { it.host == pickSel }) pickSel = null
        pickSig = sigOf(w)
        box.removeAllViews()
        val match = LinearLayout.LayoutParams.MATCH_PARENT
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        val sel = pickSel
        val picked = w.cells.firstOrNull { it.host == sel }

        box.addView(context.label("Change places", 20f, K_TEXT, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(match, wrap))
        box.addView(context.label(
            if (picked == null) "Move or turn any screen while casting" else "${picked.name} is picked",
            12f, K_MUTED
        ).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(match, wrap).apply { topMargin = context.dp(2) })

        // the two steps: the one that is waiting for you is lit
        fun step(n: String, text: String, on: Boolean) = context.label("$n  $text", 12f, if (on) K_TEXT else K_MUTED, true).apply {
            gravity = Gravity.CENTER
            isSingleLine = true
            background = if (on) context.panelOn(10) else context.panel(10, K_RAISED, K_LINE)
            setPadding(context.dp(4), context.dp(8), context.dp(4), context.dp(8))
        }
        val steps = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        steps.addView(step("1", "Pick a screen", picked == null), LinearLayout.LayoutParams(0, wrap, 1f))
        steps.addView(step("2", "Pick its place", picked != null), LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = context.dp(8) })
        box.addView(steps, LinearLayout.LayoutParams(match, wrap).apply { topMargin = context.dp(14) })

        // the wall: one little phone per screen, free cells are dashed (+)
        val shownCols = (w.cols + 1).coerceIn(1, 4)
        val shownRows = (w.rows + 1).coerceIn(1, 4)
        val inner = pickBoxW - context.dp(32) - context.dp(20)
        val cellW = ((inner / shownCols) - context.dp(10)).coerceIn(context.dp(50), context.dp(92))
        val cellH = (cellW * 1.2f).toInt()
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = context.panel(16, K_SURFACE, K_LINE)
            setPadding(context.dp(5), context.dp(5), context.dp(5), context.dp(5))
        }
        for (r in 0 until shownRows) {
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            for (c in 0 until shownCols) {
                val cell = w.cells.firstOrNull { it.col == c && it.row == r }
                val tile = PickTile(context).apply {
                    empty = cell == null
                    num = cell?.num ?: 0
                    title = cell?.name ?: ""
                    rot = cell?.rot ?: 0
                    isPicked = cell != null && cell.host == sel
                    target = sel != null && cell == null          // a free place the picked screen can go to
                    swapHint = sel != null && cell != null && cell.host != sel
                    setOnClickListener { onPickCell(c, r, cell) }
                }
                line.addView(tile, LinearLayout.LayoutParams(cellW, cellH).apply {
                    setMargins(context.dp(5), context.dp(5), context.dp(5), context.dp(5))
                })
            }
            grid.addView(line, LinearLayout.LayoutParams(match, wrap))
        }
        box.addView(grid, LinearLayout.LayoutParams(match, wrap).apply { topMargin = context.dp(12) })

        // Turn (lit only while a screen is picked) and Done
        val turn = context.label("\u21BB  Turn", 14f, if (sel != null) K_TEXT else K_MUTED, true).apply {
            gravity = Gravity.CENTER
            background = context.panel(12, K_RAISED, if (sel != null) K_ACCENT else K_LINE)
            alpha = if (sel != null) 1f else 0.45f
            setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(12))
            setOnClickListener {
                if (sel != null) {
                    onRotate(sel)
                    main.postDelayed({ fillPicker() }, 350)
                }
            }
        }
        val done = context.label("Done", 14f, K_TEXT, true).apply {
            gravity = Gravity.CENTER
            background = context.panelOn(12)
            setPadding(context.dp(8), context.dp(12), context.dp(8), context.dp(12))
            setOnClickListener { hidePicker() }
        }
        val buttons = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(turn, LinearLayout.LayoutParams(0, wrap, 1f))
        buttons.addView(done, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = context.dp(8) })
        box.addView(buttons, LinearLayout.LayoutParams(match, wrap).apply { topMargin = context.dp(12) })
        box.addView(context.label(
            if (picked == null) "Tap a screen to pick it" else "Tap a dashed place to move it, a screen to swap, or Turn",
            11f, K_MUTED
        ).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(match, wrap).apply { topMargin = context.dp(10) })
    }

    /** One place of the wall, drawn as a little phone: its number, name and which way is up (turns with the screen). */
    private class PickTile(context: Context) : View(context) {
        var empty = true
        var num = 0
        var title = ""
        var rot = 0
        var isPicked = false
        var target = false
        var swapHint = false

        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val arrow = Path()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val rad = 14f * d
            r.set(1.5f * d, 1.5f * d, w - 1.5f * d, h - 1.5f * d)
            tp.textAlign = Paint.Align.CENTER
            tp.typeface = Typeface.DEFAULT_BOLD
            if (empty) {
                p.style = Paint.Style.FILL
                p.color = if (target) K_ACCENT_DIM else 0x0DFFFFFF
                c.drawRoundRect(r, rad, rad, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.5f * d
                p.color = if (target) K_ACCENT else K_LINE
                p.pathEffect = DashPathEffect(floatArrayOf(6f * d, 5f * d), 0f)
                c.drawRoundRect(r, rad, rad, p)
                p.pathEffect = null
                tp.color = if (target) K_ACCENT else K_MUTED
                tp.textSize = 28f * d
                c.drawText("+", w / 2f, h / 2f + tp.textSize * 0.35f, tp)
                return
            }
            // the little phone
            p.style = Paint.Style.FILL
            p.color = if (isPicked) K_ACCENT_DIM else K_RAISED
            c.drawRoundRect(r, rad, rad, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = (if (isPicked) 2.5f else 1.5f) * d
            p.color = if (isPicked) K_ACCENT else K_MUTED
            c.drawRoundRect(r, rad, rad, p)
            // speaker slit at the top
            p.style = Paint.Style.FILL
            p.color = if (isPicked) K_ACCENT else K_LINE
            c.drawRoundRect(w / 2f - 9f * d, 7f * d, w / 2f + 9f * d, 10f * d, 2f * d, 2f * d, p)

            // number in a circle
            val br = minOf(w, h) * 0.2f
            val cy = h * 0.38f
            p.color = if (isPicked) K_ACCENT else K_LINE
            c.drawCircle(w / 2f, cy, br, p)
            tp.color = Color.WHITE
            tp.textSize = br * 1.15f
            c.drawText(num.toString(), w / 2f, cy + tp.textSize * 0.35f, tp)

            // name, shortened to fit
            tp.typeface = Typeface.DEFAULT_BOLD
            tp.textSize = 10.5f * d
            tp.color = K_TEXT
            val name = TextUtils.ellipsize(title, tp, w - 12f * d, TextUtils.TruncateAt.END).toString()
            c.drawText(name, w / 2f, h * 0.72f, tp)

            // bottom line: what a tap does here, or how it is turned
            tp.textSize = 9.5f * d
            when {
                swapHint -> {
                    tp.color = K_ACCENT
                    c.drawText("\u21C5 swap", w / 2f, h - 9f * d, tp)
                }
                rot != 0 -> {
                    tp.color = K_ACCENT
                    c.drawText("\u21BB $rot\u00B0", w / 2f, h - 9f * d, tp)
                }
            }

            // compass: an arrow that points to the screen's own "up"
            val ax = w - 12f * d
            val ay = 14f * d
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1f * d
            p.color = K_MUTED
            c.drawCircle(ax, ay, 7.5f * d, p)
            c.save()
            c.translate(ax, ay)
            c.rotate(-rot.toFloat())
            arrow.reset()
            arrow.moveTo(0f, -5f * d)
            arrow.lineTo(3.3f * d, 4f * d)
            arrow.lineTo(0f, 2f * d)
            arrow.lineTo(-3.3f * d, 4f * d)
            arrow.close()
            p.style = Paint.Style.FILL
            p.color = if (isPicked) K_ACCENT else K_TEXT
            c.drawPath(arrow, p)
            c.restore()
        }
    }

    private fun onPickCell(col: Int, row: Int, cell: PickCell?) {
        val sel = pickSel
        when {
            cell != null && sel == null -> pickSel = cell.host   // pick up a screen
            cell != null && cell.host == sel -> pickSel = null    // tap it again: cancel
            sel != null -> {                                      // put it here (swaps with whoever sits here)
                onPlace(sel, col, row)
                pickSel = null
                main.postDelayed({ fillPicker() }, 350)          // the sender applies it a moment later
            }
        }
        fillPicker()
    }

    /** Brings the floating control back (a touch on the screen) and starts the idle timer again. */
    private fun showPill() {
        if (callHold) return // ringing / in a call: stay out of the way
        val p = pill ?: return
        p.animate().cancel()
        p.visibility = View.VISIBLE
        p.animate().alpha(1f).setDuration(150).start()
        schedulePillHide()
    }

    /** Hide it after 4.5 s without a touch. Never while the picture is hidden (peek): it is the way back. */
    private fun schedulePillHide() {
        main.removeCallbacks(hidePill)
        if (shown) main.postDelayed(hidePill, 4500)
    }

    private fun removeOverlay() {
        hidePicker()
        hideConfirm()
        try { pill?.let { wm.removeView(it) } } catch (_: Exception) {}
        pill = null
        pillLp = null
        pillDrag = null
        pillPlaced = false
        pillLabel = null
        fitChip = null
        turnChip = null
        resChip = null
        lockChip = null
        badge = null
        main.removeCallbacks(restore)
        removeWatcher()
        main.removeCallbacks(rotPoll)
        main.removeCallbacks(hidePill)
        main.removeCallbacks(callPoll)
        callHold = false
        overlayLp = null
        try { root?.let { wm.removeView(it) } } catch (_: Exception) {}
        root = null
        texture = null
        surface = null
    }

    private fun applyLayout() {
        val r = root ?: return
        val tv = texture ?: return
        val vw = r.width
        val vh = r.height
        reportScreen()
        pill?.post { placePill() } // the display turned: keep the control inside the screen
        if (vw == 0 || vh == 0 || videoW == 0 || videoH == 0) return
        tv.setTransform(Wall.matrix(vw, vh, videoW, videoH, effPlace(), look, wallGeo()))
    }

    private fun wallGeo(): WallGeo? = if (place.count > 1) geo else null

    /**
     * Tell the sender how big this screen really is. The display can turn by itself (YouTube full screen)
     * while the phone lies still on the table, so the size is reported the way the phone lay when casting
     * started: width and height swap back when the display is turned by a quarter.
     */
    private fun reportScreen() {
        val r = root ?: return
        var w = r.width
        var h = r.height
        if (w <= 0 || h <= 0) return
        val d = ((displayRot() - baseDisplayRot) % 4 + 4) % 4
        if (d % 2 == 1) {
            val t = w
            w = h
            h = t
        }
        if (w == reportedW && h == reportedH) return
        val dm = Discovery.displayReport(context) ?: return
        reportedW = w
        reportedH = h
        onScreen(ScreenReport(w, h, dm.xdpi, dm.ydpi))
    }
}
/** One screen in the "change places" window of the sending phone: [num] is its number (reading order). */
class PickCell(val host: String, val num: Int, val name: String, val col: Int, val row: Int, val rot: Int = 0)

/** The wall as it is now: the size of the grid and the cell of every screen (this phone included). */
class PickWall(val cols: Int, val rows: Int, val cells: List<PickCell>)

/** While peeking at the real app: how long without any touch until the picture comes back. */
private const val PEEK_IDLE_MS = 3000L