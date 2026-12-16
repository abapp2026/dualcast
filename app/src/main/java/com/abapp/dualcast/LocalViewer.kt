package com.abapp.dualcast

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
 * single tap = peek at the real app for a few seconds.
 */
class LocalViewer(
    private val context: Context,
    private val onError: (String) -> Unit,
    private val onStop: () -> Unit,
    private val onLook: (ViewState) -> Unit,   // fit/fill, rotation, zoom changed here -> everybody
    private val onResolution: () -> Int,       // next capture resolution
    private val onToggleRot: () -> Unit,       // lock / unlock the rotation of this (sending) phone only
    private val onScreen: (ScreenReport) -> Unit // real size of this screen -> the sender builds the wall from it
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
    private val restore = Runnable { if (!shown) setShown(true) }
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
                    setShown(false, 8000)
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
            val divider = View(context).apply { setBackgroundColor(K_LINE) }
            row.addView(header, LinearLayout.LayoutParams(match, h))
            row.addView(divider, LinearLayout.LayoutParams(match, 1).apply {
                topMargin = context.dp(8)
                bottomMargin = context.dp(8)
            })
            row.addView(rowA, LinearLayout.LayoutParams(match, h))
            row.addView(rowB, LinearLayout.LayoutParams(match, h).apply { topMargin = context.dp(6) })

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
            x.setOnClickListener { onStop() }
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