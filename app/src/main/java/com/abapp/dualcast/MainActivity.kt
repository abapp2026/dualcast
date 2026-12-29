package com.abapp.dualcast

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.style.ForegroundColorSpan
import android.text.Spanned
import android.text.SpannableStringBuilder
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/**
 * One screen: pick any number of nearby phones and cast to them.
 * While this screen is open the phone is also ready to RECEIVE - there are no separate modes.
 *
 * The control panel is LIVE: drag / turn the phones, change the grid or the picture, and while you
 * are casting every screen follows at once.
 */
class MainActivity : Activity() {

    companion object {
        private const val REQ_CAPTURE = 1001
        private const val REQ_PERMS = 1002
        private const val PREFS = "dualcast"
        private const val TUNE_LOCAL = "@local" // the name under which this phone's own correction is kept
        private const val KEY_AUDIO = "audio_v2" // new key: sound is OFF by default (the old "audio" value is ignored)
        private const val KEY_SPLIT = "split"
        private const val KEY_AUTOJOIN = "autojoin"
        private const val KEY_WALL = "wall_layout"
        private const val KEY_VALIGN = "wall_valign"
        private const val KEY_COLS = "wall_cols"
        private const val KEY_ROWS = "wall_rows"
        private const val KEY_FILL = "view_fill"
        private const val KEY_WROT = "view_rot"
        private const val KEY_RES = "resolution"
        private const val KEY_SYNC = "sync_ms"
        private const val KEY_SCREEN_BRIGHT = "screen_bright" // the same brightness on every screen while casting (100 by default, -1 = off)

        // Replace with the real addresses of the pages (see the README of the legal pages)
        private const val PRIVACY_URL = "https://abapp2026.github.io/dualcast/privacy-policy.html"
        private const val TERMS_URL = "https://abapp2026.github.io/dualcast/terms-of-use.html"
    }

    private lateinit var statusDot: View
    private lateinit var statusLabel: TextView
    private lateinit var ipLabel: TextView
    private lateinit var devicesBox: FlowLayout
    private lateinit var content: LinearLayout
    private lateinit var bar: LinearLayout
    private lateinit var modeSwitch: ModeSwitch
    private lateinit var soundTile: Tile
    private lateinit var joinTile: Tile
    private var barL = 0 // system bars (px), to keep the content clear of them
    private var barT = 0
    private var barR = 0
    private var barB = 0
    private lateinit var stepRow: LinearLayout
    private lateinit var editor: WallEditorView
    private lateinit var colsValue: TextView
    private lateinit var rowsValue: TextView
    private lateinit var fitChip: TextView
    private lateinit var turnPicChip: TextView
    private lateinit var resChip: TextView
    private lateinit var syncChip: TextView
    private lateinit var statusText: TextView
    private lateinit var castButton: LinearLayout
    private lateinit var castIcon: IconView
    private lateinit var castText: TextView
    private var castLook = "" // what the Cast button shows now, so it is only redrawn when it changes
    private lateinit var finder: Discovery.Finder

    private var splitOn = true
    private var audioOn = false
    private var gridCols = 2
    private var gridRows = 1
    private val valign = HashMap<String, Int>() // host -> height in its row: -1 top, 0 centre, 1 bottom (next to the phone beside it)
    private val placement = LinkedHashMap<String, IntArray>() // host -> col, row, rot (also of phones not here right now)
    private var picFill = false
    private var picRot = 0
    private var resolution = 720

    private var found: List<Discovery.Device> = emptyList()
    private val selected = LinkedHashSet<String>()   // hosts ticked for casting
    private val known = HashSet<String>()            // hosts we already auto-selected once
    private var devices: List<Pair<Discovery.Device, Boolean>> = emptyList() // device, isManual

    // While casting the screens are fixed (the ones we started with); only their layout can change.
    private var castSnapshot: List<String>? = null
    private var noteOpen = false // the "This phone sends only" note: collapsed to its title by default
    private var seenWall = 0 // CastService.wallVersion we already took over
    private var lastReports: Map<String, ScreenReport>? = null // screens reported by the running cast
    private var castStartedAt = 0L
    private var panelTouched = 0L // ignore the service's value for a moment after the user changed something

    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 500)
        }
    }

    /** Fast loop: keeps the panel in step with what happens on the other screens while casting. */
    private val liveTick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            val jf = CastService.joinFailed
            if (jf != null) { // a screen could not join the running cast: take it out of the wall again
                CastService.joinFailed = null
                castSnapshot = castSnapshot?.filter { it != jf }
                syncWall()
                renderDevices()
                pushLive()
            }
            val wv = CastService.wallVersion
            if (CastService.running && wv != seenWall) {
                // a phone joined / chose its place by itself while this app was in the background: take over the wall
                seenWall = wv
                val wall = CastService.liveWall
                if (wall.isNotEmpty()) {
                    var snap2: List<String> = castSnapshot ?: emptyList()
                    for ((h, pl) in wall) {
                        if (h !in snap2) { snap2 = snap2 + h; selected.add(h) }
                        if (splitOn) {
                            placement[h] = intArrayOf(pl.col, pl.row, pl.rot)
                            gridCols = pl.cols.coerceIn(1, 4)
                            gridRows = pl.rows.coerceIn(1, 4)
                        }
                    }
                    castSnapshot = snap2
                    renderDevices()
                }
            }
            val reports = CastService.screenReports
            if (reports !== lastReports) { // a phone reported its real screen (or turned): redraw sizes + resolutions
                lastReports = reports
                renderDevices()
            }
            if (CastService.running) {
                if (now - panelTouched > 700) {
                    val l = CastService.liveLook
                    if (l.fill != picFill || l.rot != picRot || CastService.resolution != resolution) {
                        picFill = l.fill
                        picRot = l.rot
                        resolution = CastService.resolution
                        updateChipTexts()
                    }
                }
                val st = syncShort() // the Sync button of the floating control on this phone can change it too
                if (syncChip.text.toString() != st) syncChip.text = st
                editor.invalidate()
            } else if (castSnapshot != null && now - castStartedAt > 4000) {
                castSnapshot = null
            }
            ui.postDelayed(this, 100)
        }
    }

    private val prefs get() = getSharedPreferences(PREFS, MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        splitOn = prefs.getBoolean(KEY_SPLIT, true)
        audioOn = prefs.getBoolean(KEY_AUDIO, false)
        loadWall()
        CastService.syncMs = prefs.getInt(KEY_SYNC, 150)
        CastService.screenBright = prefs.getInt(KEY_SCREEN_BRIGHT, 100) // every screen at 100% unless changed

        // Edge to edge: the dark background reaches under the status bar and the navigation bar
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false

        val root = FrameLayout(this).apply { setBackgroundColor(K_BG) }

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
        }

        // ---- Header: the logo and the DualCast wordmark, the status line under it
        val header = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.dualcasticon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = panel(11)
            clipToOutline = true // the picture follows the rounded corners
            setPadding(dp(1), dp(1), dp(1), dp(1))
        }
        titleRow.addView(logo, LinearLayout.LayoutParams(dp(44), dp(44)))
        val wordmark = TextView(this).apply {
            val s = SpannableStringBuilder("Dual")
            val cast = s.length
            s.append("Cast")
            s.setSpan(ForegroundColorSpan(K_ACCENT), cast, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = s
            setTextColor(K_TEXT)
            textSize = 32f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = -0.03f
            includeFontPadding = false
        }
        titleRow.addView(wordmark, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
        header.addView(titleRow)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this)
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)))
        statusLabel = label("", 14f, K_TEXT, true)
        statusRow.addView(statusLabel, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(8) })
        ipLabel = label("", 13f, K_MUTED)
        statusRow.addView(ipLabel, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6) })
        header.addView(statusRow, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12); leftMargin = dp(2) })
        content.addView(header)

        // ---- Mirror (the same picture on every screen) or Split (one picture across the screens)
        modeSwitch = ModeSwitch(this).apply {
            split = splitOn
            onChange = { wantSplit ->
                if (CastService.running) {
                    toast("Stop casting to change this")
                } else {
                    splitOn = wantSplit
                    prefs.edit().putBoolean(KEY_SPLIT, splitOn).apply()
                    split = splitOn
                    renderDevices()
                }
            }
        }
        content.addView(modeSwitch, LinearLayout.LayoutParams(MATCH, dp(56)).apply { topMargin = dp(20) })

        // ---- Preview: the phones show ONE picture that continues from phone to phone
        val panelCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = panel(16)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        editor = WallEditorView(this).apply {
            lookSource = { if (CastService.running) CastService.liveLook else ViewState(picFill, picRot) }
            videoSize = {
                if (CastService.videoW > 0) {
                    Pair(CastService.videoW, CastService.videoH)
                } else {
                    val dm = resources.displayMetrics
                    Pair(minOf(dm.widthPixels, dm.heightPixels), maxOf(dm.widthPixels, dm.heightPixels))
                }
            }
            onChange = {
                for (item in items) {
                    placement[item.host] = intArrayOf(item.col, item.row, item.rot)
                    if (item.va == 0) valign.remove(item.host) else valign[item.host] = item.va // dragged up / down inside its row
                }
                CastService.vAlign = HashMap(valign)
                changed()
            }
        }
        panelCard.addView(editor, LinearLayout.LayoutParams(MATCH, WRAP))

        fitChip = chip("") {
            picFill = !picFill
            markPanel()
            changed()
        }
        turnPicChip = chip("") {
            picRot = (picRot + 90) % 360
            markPanel()
            changed()
        }
        resChip = chip("") {
            resolution = when (resolution) {
                480 -> 720
                720 -> 1080
                else -> 480
            }
            if (CastService.running) CastService.resolution = resolution // applied by the sender within half a second
            markPanel()
            changed()
        }
        // How long every screen waits before it shows a frame, so all screens show the same frame at the same moment.
        // Higher = steadier across the screens (no jumps at the seams), but the picture is a little later.
        syncChip = chip("") {
            CastService.syncMs = CastService.nextSyncMs(CastService.syncMs) // the running cast follows within a moment
            prefs.edit().putInt(KEY_SYNC, CastService.syncMs).apply()
            updateChipTexts()
            toast(
                when {
                    CastService.syncMs == 0 -> "Sync off: every screen shows a frame as soon as it arrives"
                    CastService.syncMs >= 600 -> "Sync ${CastService.syncMs} ms: for a weak Wi-Fi. The picture is clearly later"
                    else -> "Sync: all screens show a frame ${CastService.syncMs} ms after the sender made it"
                }
            )
        }
        // Fit / turn / resolution / sync in ONE line: the four share the width, the sync text (the longest) gets a bit more
        for (c in listOf(fitChip, turnPicChip, resChip, syncChip)) {
            c.minWidth = 0
            c.isSingleLine = true
            c.setPadding(dp(6), dp(10), dp(6), dp(10))
        }
        val lookRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, c) in listOf(fitChip, turnPicChip, resChip, syncChip).withIndex()) {
            lookRow.addView(c, LinearLayout.LayoutParams(0, WRAP, if (c === syncChip) 1.6f else 1f)
                .apply { if (i > 0) leftMargin = dp(6) })
        }
        panelCard.addView(lookRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        val colsStep = stepper(IconView.Kind.COLUMNS, { gridCols }, { gridCols = it }) { colsValue = it }
        val rowsStep = stepper(IconView.Kind.ROWS, { gridRows }, { gridRows = it }) { rowsValue = it }
        val autoChip = chip("Auto") {
            placement.clear()
            valign.clear()
            CastService.vAlign = emptyMap()
            editor.selectedHost = null
            markPanel()
            changed()
        }
        stepRow = evenRow(colsStep, rowsStep, autoChip)
        panelCard.addView(stepRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        content.addView(panelCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })

        // ---- Two switches: an icon with one short word under it
        soundTile = tile(IconView.Kind.SOUND, "Sound", audioOn && Build.VERSION.SDK_INT >= 29, IconView.Kind.SOUND_OFF) {
            if (CastService.running) {
                toast("Stop casting to change this")
            } else if (Build.VERSION.SDK_INT < 29) {
                toast("Sharing sound needs Android 10 or newer on this phone")
            } else {
                audioOn = !audioOn
                prefs.edit().putBoolean(KEY_AUDIO, audioOn).apply()
                setTile(soundTile, audioOn)
                UiSounds.play(this, if (audioOn) UiSounds.Kind.SOUND_ON else UiSounds.Kind.SOUND_OFF)
            }
        }
        CastService.autoJoin = prefs.getBoolean(KEY_AUTOJOIN, true)
        joinTile = tile(IconView.Kind.LINK, "Auto-join", CastService.autoJoin) {
            val on = !CastService.autoJoin // can be changed while casting
            CastService.autoJoin = on
            prefs.edit().putBoolean(KEY_AUTOJOIN, on).apply()
            setTile(joinTile, on)
            toast(if (on) "A phone that opens DualCast joins the cast by itself" else "New phones must be added by tapping them")
        }
        content.addView(evenRow(soundTile.box, joinTile.box, gap = 10), LinearLayout.LayoutParams(MATCH, WRAP)
            .apply { topMargin = dp(12) })

        // ---- Brightness & colour: make the screens look alike (opens a small window with sliders)
        val tuneRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = panel(12)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { showTuneDialog() }
        }
        val tuneText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tuneText.addView(label("Brightness & color", 14f, K_TEXT, true))
        tuneText.addView(label("Make all the screens look alike", 12f, K_MUTED))
        tuneRow.addView(tuneText, LinearLayout.LayoutParams(0, WRAP, 1f))
        tuneRow.addView(label("\u203A", 20f, K_MUTED))
        content.addView(tuneRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })

        // ---- Devices: one chip each, blue = will be used
        content.addView(label("Devices", 12f, K_MUTED, true), LinearLayout.LayoutParams(WRAP, WRAP)
            .apply { topMargin = dp(24); bottomMargin = dp(10); leftMargin = dp(2) })
        devicesBox = FlowLayout(this, dp(8), dp(8))
        content.addView(devicesBox, LinearLayout.LayoutParams(MATCH, WRAP))

        // ---- Footer: privacy policy and terms (Google Play wants the policy inside the app too)
        fun footerLink(text: String, url: String) = label(text, 12f, K_MUTED).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: Exception) {
                    toast("No browser found")
                }
            }
        }
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        footer.addView(footerLink("Privacy policy", PRIVACY_URL))
        footer.addView(label("\u00B7", 12f, K_MUTED))
        footer.addView(footerLink("Terms of use", TERMS_URL))
        content.addView(footer, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(28) })

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        // ---- Bottom bar: the status line and the Cast button
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(K_BG)
        }
        bar.addView(View(this).apply { setBackgroundColor(K_LINE) }, LinearLayout.LayoutParams(MATCH, 1))
        val barInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        statusText = label("", 12f, K_MUTED).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        barInner.addView(statusText, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        castButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setOnClickListener { onCastClicked() }
        }
        castIcon = IconView(this, IconView.Kind.CAST)
        castText = label("", 16f, Color.WHITE, true)
        castButton.addView(castIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        castButton.addView(castText, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) })
        barInner.addView(castButton, LinearLayout.LayoutParams(MATCH, dp(52)))
        bar.addView(barInner)
        root.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            barL = b.left
            barT = b.top
            barR = b.right
            barB = b.bottom
            applyInsets()
            insets
        }
        bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) applyInsets()
        }
        applyInsets()

        setContentView(root)

        // Must come after setContentView (the decor view does not exist before that)
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        known.add(Protocol.LOCAL)
        if (Build.VERSION.SDK_INT >= 34) selected.add(Protocol.LOCAL) // this phone is part of the wall by default

        finder = Discovery.Finder(this) { list ->
            found = list
            renderDevices()
        }
        renderDevices()
    }

    override fun onStart() {
        super.onStart()
        finder.start()
        // This phone can receive too: an incoming cast opens the viewer automatically.
        Listener.start(this) { socket ->
            if (CastService.running || CallState.active(this)) {
                // Casting ourselves: showing someone else's screen would be captured as well.
                // Ringing / in a call: the viewer must not pop up over the call screen.
                try { socket.close() } catch (_: Exception) {}
            } else {
                Listener.offer(socket)
                runOnUiThread { startActivity(Intent(this, ReceiverActivity::class.java)) }
            }
        }
    }

    override fun onStop() {
        finder.stop()
        found = emptyList()
        Listener.stop()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
        ui.post(liveTick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        ui.removeCallbacks(liveTick)
        super.onPause()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---- Small building blocks -------------------------------------------------------------

    /** A small flat pill with a text. */
    private fun chip(text: String, onClick: () -> Unit): TextView = label(text, 13f, K_TEXT, true).apply {
        gravity = Gravity.CENTER
        background = panel(10, K_RAISED)
        minWidth = dp(68)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { onClick() }
    }

    /** A switch: an icon with one short word under it. Blue outline = on, grey = off. */
    private class Tile(val box: LinearLayout, val icon: IconView, val label: TextView, val onKind: IconView.Kind, val offKind: IconView.Kind)

    private fun tile(kind: IconView.Kind, name: String, on: Boolean, offKind: IconView.Kind = kind, onClick: () -> Unit): Tile {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(16), dp(6), dp(14))
            setOnClickListener { onClick() }
        }
        val icon = IconView(this, kind)
        box.addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)))
        val tv = label(name, 12f, K_TEXT, true).apply { gravity = Gravity.CENTER }
        box.addView(tv, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(8) })
        return Tile(box, icon, tv, kind, offKind).also { setTile(it, on) }
    }

    private fun setTile(t: Tile, on: Boolean) {
        t.box.background = if (on) panelOn(14) else panel(14)
        t.icon.tint = if (on) K_ACCENT else K_MUTED
        t.label.setTextColor(if (on) K_TEXT else K_MUTED)
        t.icon.kind = if (on) t.onKind else t.offKind
    }

    /** Equal-width views in one row. */
    private fun evenRow(vararg views: View, gap: Int = 8): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, v) in views.withIndex()) {
            row.addView(v, LinearLayout.LayoutParams(0, WRAP, 1f).apply { if (i > 0) leftMargin = dp(gap) })
        }
        return row
    }

    /** Views next to each other, in the middle, each as wide as it needs to be. */
    private fun centerRow(vararg views: View): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for ((i, v) in views.withIndex()) {
            row.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { if (i > 0) leftMargin = dp(8) })
        }
        return row
    }

    /** [ - ]  icon value  [ + ]  for the number of columns / rows. */
    private fun stepper(kind: IconView.Kind, get: () -> Int, set: (Int) -> Unit, valueOut: (TextView) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = panel(10, K_RAISED)
        }
        fun button(t: String, d: Int) = label(t, 18f, K_TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                val v = (get() + d).coerceIn(1, 4)
                if (v != get()) {
                    set(v)
                    markPanel()
                    changed()
                }
            }
        }
        val value = label("", 14f, K_TEXT, true).apply { gravity = Gravity.CENTER }
        valueOut(value)
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        mid.addView(IconView(this, kind).apply { tint = K_MUTED }, LinearLayout.LayoutParams(dp(16), dp(16)))
        mid.addView(value, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(6) })
        box.addView(button("\u2212", -1))
        box.addView(mid, LinearLayout.LayoutParams(0, WRAP, 1f))
        box.addView(button("+", 1))
        return box
    }

    /** Make room for the system bars and for the bottom bar. */
    private fun applyInsets() {
        bar.setPadding(barL, 0, barR, barB)
        content.setPadding(dp(16) + barL, dp(16) + barT, dp(16) + barR, bar.height + dp(20))
    }

    private fun markPanel() {
        panelTouched = SystemClock.uptimeMillis()
    }

    /** Something in the control panel changed: save it, redraw, and (when casting) send it to every screen. */
    private fun changed() {
        persistWall()
        renderDevices()
        pushLive()
    }

    /** A new screen taps in while casting: the others stay connected, it gets the next free cell of the wall. */
    private fun joinLive(host: String) {
        val snap = castSnapshot ?: return
        if (host in snap) return
        castSnapshot = snap + host
        selected.add(host)
        syncWall()   // free cell for the newcomer (the grid grows when needed)
        persistWall()
        val i = Intent(this, CastService::class.java)
            .setAction(CastService.ACTION_JOIN)
            .putExtra(CastService.EXTRA_JOIN, host)
            .putExtra(CastService.EXTRA_MEMBERS, orderedMembers().toTypedArray())
            .putExtra(CastService.EXTRA_LAYOUT, layoutArray())
            .putExtra(CastService.EXTRA_GRID, intArrayOf(gridCols, gridRows))
        startService(i)
        toast("Joining ${nameOf(host)}\u2026")
        renderDevices()
    }

    private fun pushLive() {
        if (!CastService.running) return
        val i = Intent(this, CastService::class.java)
            .setAction(CastService.ACTION_LIVE)
            .putExtra(CastService.EXTRA_MEMBERS, orderedMembers().toTypedArray())
            .putExtra(CastService.EXTRA_LAYOUT, layoutArray())
            .putExtra(CastService.EXTRA_GRID, intArrayOf(gridCols, gridRows))
            .putExtra(CastService.EXTRA_FILL, picFill)
            .putExtra(CastService.EXTRA_WALL_ROT, picRot)
        startService(i)
    }

    // ---- Device list -----------------------------------------------------------------------

    private fun renderDevices() {
        val own = Discovery.localIps().toSet()
        val auto = found.filter { it.host !in own }
        val list = ArrayList<Pair<Discovery.Device, Boolean>>()
        for (d in auto) list.add(Pair(d, false))
        devices = list
        CastService.names = list.associate { it.first.host to it.first.name }
        for (p in list) if (known.add(p.first.host)) selected.add(p.first.host) // new phones start ticked
        // the colour correction of every screen (kept by the phone's name) is what the sender sends to it
        CastService.tunes[Protocol.LOCAL] = TuneStore.load(prefs, TUNE_LOCAL)
        for (p in list) CastService.tunes[p.first.host] = TuneStore.load(prefs, p.first.name)
        syncWall()

        devicesBox.removeAllViews()
        if (localAvailable()) {
            devicesBox.addView(deviceChip(Discovery.Device(Discovery.deviceName(this), Protocol.LOCAL, 0), false))
        } else if (splitOn) {
            // Android 13 and older cannot show its own part (the capture would include it): send-only
            val note = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = panel(12)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            // Only the title shows; a tap opens / closes the rest
            val title = label(if (noteOpen) "This phone sends only  \u25B4" else "This phone sends only  \u25BE", 13f, K_TEXT, true)
            note.addView(title)
            val body = label(
                "It is not one of the screens: it keeps showing its own app while the picture is split " +
                        "across the phones below. Showing a part on this phone needs Android 14+. " +
                        "When Android asks what to share, choose the whole screen.",
                12f, K_MUTED
            ).apply {
                setPadding(0, dp(4), 0, 0)
                visibility = if (noteOpen) View.VISIBLE else View.GONE
            }
            note.addView(body)
            note.setOnClickListener {
                noteOpen = !noteOpen
                body.visibility = if (noteOpen) View.VISIBLE else View.GONE
                title.text = if (noteOpen) "This phone sends only  \u25B4" else "This phone sends only  \u25BE"
            }
            devicesBox.addView(note, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        if (list.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = panel(12)
                setPadding(dp(20), dp(22), dp(20), dp(22))
            }
            empty.addView(label("Looking for devices\u2026", 14f, K_TEXT, true).apply { gravity = Gravity.CENTER })
            empty.addView(label("Open DualCast on your other phones", 12f, K_MUTED).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            })
            devicesBox.addView(empty, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            for (p in list) devicesBox.addView(deviceChip(p.first, p.second))
        }
        editor.visibility = if (splitOn) View.VISIBLE else View.GONE
        stepRow.visibility = if (splitOn) View.VISIBLE else View.GONE
        refreshPanel()
        refresh()
    }

    /** One phone as a chip. Blue outline = it will be used. While casting, a phone that is not in yet shows "Join". */
    private fun deviceChip(d: Discovery.Device, manual: Boolean): View {
        val sel = if (CastService.running) d.host in selectedMembers() else d.host in selected
        val joinable = CastService.running && !sel && d.host != Protocol.LOCAL
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = if (sel) panelOn(12) else panel(12)
        }
        val shown = if (d.host == Protocol.LOCAL) "This phone" else d.name
        row.addView(View(this).apply { background = oval(if (sel) K_ACCENT else K_LINE) }, LinearLayout.LayoutParams(dp(8), dp(8)))
        row.addView(label(shown, 14f, if (sel) K_TEXT else K_MUTED, true).apply {
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(160)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) })
        if (joinable) {
            row.addView(label("Join", 13f, K_ACCENT, true), LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) })
        }

        row.setOnClickListener {
            if (CastService.running) {
                if (joinable) joinLive(d.host)
                else if (d.host == Protocol.LOCAL && !sel) toast("This phone cannot join a running cast")
                else toast("Stop casting to remove a screen")
            } else {
                if (!selected.add(d.host)) selected.remove(d.host)
                renderDevices()
            }
        }
        return row
    }

    // ---- Brightness & colour ----------------------------------------------------------------

    /** One labelled slider. [fmt] turns the value into the text on the right. */
    private fun tuneSlider(title: String, lo: Int, hi: Int, start: Int, fmt: (Int) -> String, onChange: (Int) -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(2))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(label(title, 13f, K_TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        val value = label(fmt(start), 13f, K_ACCENT, true)
        head.addView(value)
        col.addView(head)
        val bar = SeekBar(this).apply {
            this.max = hi - lo
            progress = start - lo
            progressTintList = ColorStateList.valueOf(K_ACCENT)
            thumbTintList = ColorStateList.valueOf(K_ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(K_LINE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + lo
                    value.text = fmt(v)
                    if (fromUser) onChange(v)
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        col.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        return col
    }

    /** A new correction for one screen: remember it and let the running cast send it within a moment. */
    private fun setTune(d: Discovery.Device, t: Tune) {
        CastService.tunes[d.host] = t
        TuneStore.save(prefs, if (d.host == Protocol.LOCAL) TUNE_LOCAL else d.name, t)
        CastService.tuneVersion++
    }

    /**
     * Two things that make a wall look alike. (1) The SAME brightness on every screen, set by the sender while casting.
     * (2) A correction for each screen on its own: brightness, contrast, colour strength and warmth, applied to the picture
     * on that screen. Everything is live while casting.
     */
    private fun showTuneDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(8))
        }
        box.addView(label("Brightness & color", 18f, K_TEXT, true))
        box.addView(label("Changes apply live while casting.", 12f, K_MUTED).apply { setPadding(0, dp(2), 0, dp(10)) })

        // 1. the same brightness everywhere
        box.addView(label("Same brightness on all screens", 13f, K_TEXT, true).apply { setPadding(0, dp(6), 0, 0) })
        val sb0 = CastService.screenBright
        box.addView(tuneSlider("Screen brightness", 0, 100, if (sb0 < 0) 0 else sb0,
            { if (it < 5) "Each phone's own" else "$it%" }) { v ->
            CastService.screenBright = if (v < 5) -1 else v
            prefs.edit().putInt(KEY_SCREEN_BRIGHT, CastService.screenBright).apply()
            CastService.tuneVersion++
        })

        // 2. each screen on its own
        box.addView(label("Tune each screen", 13f, K_TEXT, true).apply { setPadding(0, dp(18), 0, dp(8)) })
        val devs = ArrayList<Discovery.Device>()
        if (localAvailable()) devs.add(Discovery.Device(Discovery.deviceName(this), Protocol.LOCAL, 0))
        for (p in devices) devs.add(p.first)
        if (devs.isEmpty()) {
            box.addView(label("Open DualCast on the other phones, then tune them here.", 12f, K_MUTED))
        } else {
            val chips = FlowLayout(this, dp(8), dp(8))
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            var current = devs[0]

            fun fill() {
                body.removeAllViews()
                var t = CastService.tunes[current.host] ?: Tune()
                fun change(n: Tune) {
                    t = n
                    setTune(current, n)
                }
                body.addView(tuneSlider("Brightness", Tune.BRIGHT_MIN, Tune.BRIGHT_MAX, t.bright, { "%+d".format(it) }) { change(t.copy(bright = it)) })
                body.addView(tuneSlider("Contrast", Tune.CONTRAST_MIN, Tune.CONTRAST_MAX, t.contrast, { "%+d".format(it) }) { change(t.copy(contrast = it)) })
                body.addView(tuneSlider("Color strength", Tune.SAT_MIN, Tune.SAT_MAX, t.sat, { "%+d".format(it) }) { change(t.copy(sat = it)) })
                body.addView(tuneSlider("Warmth (cooler  \u2190  \u2192  warmer)", Tune.WARM_MIN, Tune.WARM_MAX, t.warm, { "%+d".format(it) }) { change(t.copy(warm = it)) })
                val reset = label("Reset this screen", 13f, K_ACCENT, true).apply {
                    setPadding(dp(2), dp(14), dp(2), dp(6))
                    setOnClickListener {
                        setTune(current, Tune())
                        fill()
                    }
                }
                body.addView(reset)
            }

            fun drawChips() {
                chips.removeAllViews()
                for (d in devs) {
                    val on = d.host == current.host
                    chips.addView(label(if (d.host == Protocol.LOCAL) "This phone" else d.name, 13f, if (on) K_TEXT else K_MUTED, true).apply {
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        maxWidth = dp(150)
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        background = if (on) panelOn(12) else panel(12)
                        setOnClickListener {
                            current = d
                            drawChips()
                            fill()
                        }
                    })
                }
            }
            drawChips()
            fill()
            box.addView(chips, LinearLayout.LayoutParams(MATCH, WRAP))
            box.addView(body, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
            box.addView(label(
                "A screen cannot get brighter than its maximum. If one screen is dimmer, lower the others instead.",
                11f, K_MUTED
            ).apply { setPadding(0, dp(12), 0, 0) })
        }

        val dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Done", null)
            .create()
        dlg.setOnShowListener {
            dlg.window?.setBackgroundDrawable(panel(16, K_SURFACE))
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(K_ACCENT)
        }
        dlg.show()
    }

    // ---- Casting ---------------------------------------------------------------------------

    /** Screens ticked for casting, in the order they were ticked (= left to right in a split). */
    private fun selectedMembers(): List<String> {
        val snap = castSnapshot
        if (snap != null && CastService.running) return snap
        val visible = LinkedHashSet<String>()
        if (localAvailable()) visible.add(Protocol.LOCAL)
        for (p in devices) visible.add(p.first.host)
        return selected.filter { it in visible }
    }

    /** This phone can be one of the screens of the wall only in a split and only on Android 14+ (single-app capture). */
    private fun localAvailable(): Boolean = splitOn && Build.VERSION.SDK_INT >= 34

    private fun withLocal(): Boolean = localAvailable() && Protocol.LOCAL in selectedMembers()

    // ---- Control panel ---------------------------------------------------------------------

    /** Screens in the order of the layout: left to right, top to bottom (= the numbers). */
    private fun orderedMembers(): List<String> {
        val m = selectedMembers()
        if (!splitOn) return m
        return m.sortedWith(compareBy({ placement[it]?.get(1) ?: 0 }, { placement[it]?.get(0) ?: 0 }))
    }

    /** Every ticked screen gets its own free cell; the grid grows when there are more screens than cells. */
    private fun syncWall() {
        val members = selectedMembers()
        gridCols = gridCols.coerceIn(1, 4)
        gridRows = gridRows.coerceIn(1, 4)
        while (gridCols * gridRows < members.size && (gridCols < 4 || gridRows < 4)) {
            if (gridCols <= gridRows && gridCols < 4) gridCols++
            else if (gridRows < 4) gridRows++
            else gridCols++
        }
        val taken = HashSet<Int>()
        for (m in members) {
            val p = placement[m]
            if (p != null && p[0] < gridCols && p[1] < gridRows && taken.add(p[1] * 10 + p[0])) continue
            placement.remove(m)
        }
        for (m in members) {
            if (placement.containsKey(m)) continue
            var placed = false
            loop@ for (r in 0 until gridRows) for (c in 0 until gridCols) {
                if (taken.add(r * 10 + c)) {
                    placement[m] = intArrayOf(c, r, 0)
                    placed = true
                    break@loop
                }
            }
            if (!placed) placement[m] = intArrayOf(0, 0, 0)
        }
    }

    private fun nameOf(host: String): String = when (host) {
        Protocol.LOCAL -> Discovery.deviceName(this)
        else -> devices.firstOrNull { it.first.host == host }?.first?.name ?: "Phone"
    }

    /**
     * The REAL screen of a phone (pixels + dpi): what it reports live while casting, else what it
     * advertises on the network (this phone: its own display).
     */
    private fun reportOf(host: String): ScreenReport? {
        if (CastService.running) CastService.screenReports[host]?.let { return it }
        if (host == Protocol.LOCAL) return Discovery.displayReport(this)
        return devices.firstOrNull { it.first.host == host }?.first?.report
    }

    private fun refreshPanel() {
        editor.cols = gridCols
        editor.rows = gridRows
        editor.items = orderedMembers().mapNotNull { host ->
            val p = placement[host] ?: return@mapNotNull null
            val rep = reportOf(host)
            WallEditorView.Item(host, nameOf(host), p[0], p[1], p[2], rep?.sizeOrNull, rep?.label ?: "", valign[host] ?: 0)
        }
        editor.refresh()
        updateChipTexts()
    }

    /** Short, so it fits next to the other buttons of its line. */
    private fun syncShort(): String = if (CastService.syncMs == 0) "Sync off" else "Sync ${CastService.syncMs} ms"

    private fun updateChipTexts() {
        colsValue.text = "$gridCols"
        rowsValue.text = "$gridRows"
        fitChip.text = if (picFill) "Fill" else "Fit"
        turnPicChip.text = "\u21BB $picRot\u00B0"
        resChip.text = "${resolution}p"
        syncChip.text = syncShort()
    }

    private fun loadWall() {
        gridCols = prefs.getInt(KEY_COLS, 2)
        gridRows = prefs.getInt(KEY_ROWS, 1)
        picFill = prefs.getBoolean(KEY_FILL, false)
        picRot = normRot(prefs.getInt(KEY_WROT, 0))
        resolution = prefs.getInt(KEY_RES, 720).let { if (it == 480 || it == 1080) it else 720 }
        valign.clear()
        for (part in (prefs.getString(KEY_VALIGN, "") ?: "").split(';')) {
            val f = part.split('|')
            val v = if (f.size == 2) f[1].toIntOrNull() else null
            if (v != null && v != 0) valign[f[0]] = v.coerceIn(-1, 1)
        }
        CastService.vAlign = HashMap(valign)
        val s = prefs.getString(KEY_WALL, "") ?: ""
        for (part in s.split(';')) {
            val f = part.split('|')
            if (f.size != 4) continue
            val c = f[1].toIntOrNull()
            val r = f[2].toIntOrNull()
            val rot = f[3].toIntOrNull()
            if (c != null && r != null && rot != null) {
                placement[f[0]] = intArrayOf(c.coerceAtLeast(0), r.coerceAtLeast(0), normRot(rot))
            }
        }
    }

    private fun persistWall() {
        while (placement.size > 32) placement.remove(placement.keys.first())
        val sb = StringBuilder()
        for ((h, p) in placement) {
            if (sb.isNotEmpty()) sb.append(';')
            sb.append(h).append('|').append(p[0]).append('|').append(p[1]).append('|').append(p[2])
        }
        val va = StringBuilder()
        for ((h, v) in valign) {
            if (v == 0) continue
            if (va.isNotEmpty()) va.append(';')
            va.append(h).append('|').append(v)
        }
        prefs.edit()
            .putString(KEY_VALIGN, va.toString())
            .putString(KEY_WALL, sb.toString())
            .putInt(KEY_COLS, gridCols)
            .putInt(KEY_ROWS, gridRows)
            .putBoolean(KEY_FILL, picFill)
            .putInt(KEY_WROT, picRot)
            .putInt(KEY_RES, resolution)
            .apply()
    }

    /** col, row, rot for every screen, in the same order as the members sent to the service. */
    private fun layoutArray(): IntArray {
        val out = ArrayList<Int>()
        for (h in orderedMembers()) {
            val p = placement[h] ?: intArrayOf(0, 0, 0)
            out.add(p[0])
            out.add(p[1])
            out.add(p[2])
        }
        return out.toIntArray()
    }

    private fun onCastClicked() {
        if (CastService.running) {
            UiSounds.play(this, UiSounds.Kind.CAST_STOP)
            startService(Intent(this, CastService::class.java).setAction(CastService.ACTION_STOP))
            return
        }
        val members = selectedMembers()
        if (members.none { it != Protocol.LOCAL }) return

        if (withLocal()) {
            if (Build.VERSION.SDK_INT < 34) {
                Toast.makeText(this, "A part on this phone needs Android 14+", Toast.LENGTH_LONG).show()
                return
            }
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(
                    this, "Allow \"Display over other apps\", then tap Cast again",
                    Toast.LENGTH_LONG
                ).show()
                startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
                return
            }
        }

        val perms = ArrayList<String>()
        if (audioOn && Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) perms.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) perms.add(Manifest.permission.POST_NOTIFICATIONS)

        if (perms.isNotEmpty()) requestPermissions(perms.toTypedArray(), REQ_PERMS) else beforeCapture()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) beforeCapture() // cast even if sound / notification was refused
    }

    /** When this phone is part of the wall the user must share ONE APP, not the whole screen. */
    private fun beforeCapture() {
        if (!withLocal()) {
            launchCapture()
            return
        }
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Share one app")
            .setMessage("Choose \"A single app\" (e.g. YouTube), not \"Entire screen\".")
            .setPositiveButton("Continue") { _, _ -> launchCapture() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun launchCapture() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode == RESULT_OK && data != null) {
            val audio = audioOn && Build.VERSION.SDK_INT >= 29 &&
                    checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val members = orderedMembers()
            castSnapshot = members
            castStartedAt = SystemClock.uptimeMillis()
            val svc = Intent(this, CastService::class.java)
                .putExtra(CastService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(CastService.EXTRA_DATA, data)
                .putExtra(CastService.EXTRA_MEMBERS, members.toTypedArray())
                .putExtra(CastService.EXTRA_SPLIT, splitOn)
                .putExtra(CastService.EXTRA_LAYOUT, layoutArray())
                .putExtra(CastService.EXTRA_GRID, intArrayOf(gridCols, gridRows))
                .putExtra(CastService.EXTRA_FILL, picFill)
                .putExtra(CastService.EXTRA_WALL_ROT, picRot)
                .putExtra(CastService.EXTRA_RES, resolution)
                .putExtra(CastService.EXTRA_AUDIO, audio)
                .putExtra(CastService.EXTRA_EXCLUDE, devices.map { it.first.host }.filter { it !in members }.toTypedArray())
            UiSounds.play(this, UiSounds.Kind.CAST_START)
            startForegroundService(svc)
            Toast.makeText(this, "Live \u2013 open the app you want to share", Toast.LENGTH_LONG).show()
            moveTaskToBack(true) // get out of the way so you can open the app you want to share
        } else {
            toast("Permission denied")
        }
    }

    // ---- Live status -----------------------------------------------------------------------

    private fun refresh() {
        val running = CastService.running
        val online = Discovery.hasLocalNetwork()
        // the name of this phone (the one the other phones see in their list); "no Wi-Fi" when it is not on a network
        ipLabel.text = "\u00B7 " + if (!online) "no Wi-Fi" else Discovery.deviceName(this)

        if (running) {
            statusDot.background = oval(K_ACCENT)
            statusLabel.text = "Live \u00B7 ${CastService.devices}"
        } else if (!online) {
            statusDot.background = oval(K_DANGER) // nothing to cast over: red, not ready
            statusLabel.text = "Not ready"
        } else {
            statusDot.background = oval(if (Listener.isListening) K_OK else K_MUTED)
            statusLabel.text = "Ready"
        }

        val members = selectedMembers()
        val n = members.size
        val remotes = members.count { it != Protocol.LOCAL }
        when {
            running -> {
                statusText.visibility = View.VISIBLE
                statusText.setTextColor(K_MUTED)
                statusText.text = "${CastService.fps} fps \u00B7 ${"%.1f".format(CastService.kbps / 1000.0)} Mbps"
                setCastLook("stop", "Stop", IconView.Kind.STOP, solid(K_DANGER, 14), true)
            }
            else -> {
                if (CastService.status.startsWith("Error")) {
                    statusText.visibility = View.VISIBLE
                    statusText.setTextColor(C_RED)
                    statusText.text = CastService.status
                } else {
                    statusText.visibility = View.GONE
                }
                if (remotes == 0) {
                    setCastLook("off", "Cast", IconView.Kind.CAST, panel(14, K_RAISED), false)
                } else {
                    setCastLook("cast$n", "Cast \u00B7 $n", IconView.Kind.CAST, solid(K_ACCENT, 14), true)
                }
            }
        }
    }

    /** The Cast button: redrawn only when something about it changed (this runs twice a second). */
    private fun setCastLook(key: String, text: String, icon: IconView.Kind, bg: android.graphics.drawable.Drawable, enabled: Boolean) {
        if (key == castLook) return
        castLook = key
        castText.text = text
        castText.setTextColor(if (enabled) Color.WHITE else K_MUTED)
        castIcon.kind = icon
        castIcon.tint = if (enabled) Color.WHITE else K_MUTED
        castButton.background = bg
        castButton.isEnabled = enabled
        castButton.alpha = 1f
    }
}