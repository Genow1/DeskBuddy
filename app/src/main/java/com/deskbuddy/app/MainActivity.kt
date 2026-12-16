package com.deskbuddy.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.Rect
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity() {

    companion object {
        const val PET = 0
        const val HOME = 1
        const val MIXER = 2
        const val STATS = 3
        const val FOCUS = 4
        const val PC = 5
        const val SCREEN = 6
        val TABS = listOf("PET", "HOME", "MIXER", "STATS", "FOCUS", "PC", "SCREEN")
    }

    private lateinit var prefs: Prefs
    private var portrait = false
    private var demo = false

    private lateinit var topBar: TopBar
    private lateinit var tabBar: TabBar
    private lateinit var container: FrameLayout
    private lateinit var pages: List<View>
    private var page = 0

    // pet
    private lateinit var pet: PetView

    // home
    private lateinit var cpuGauge: GaugeView
    private lateinit var gpuGauge: GaugeView
    private lateinit var clockTime: TextView
    private lateinit var clockAmPm: TextView
    private lateinit var clockDate: TextView
    private lateinit var weatherLine: TextView
    private lateinit var nextEvent: TextView
    private lateinit var art: ImageView
    private lateinit var trackTitle: TextView
    private lateinit var trackArtist: TextView
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var progress: ProgressLine
    private lateinit var playBtn: IconButton

    // mixer
    private lateinit var masterChannel: ChannelView
    private lateinit var appsScroll: HorizontalScrollView
    private lateinit var appsRow: LinearLayout
    private lateinit var mixerHint: TextView
    private val channels = LinkedHashMap<String, ChannelView>()
    private val iconsRequested = HashSet<String>()

    // stats
    private lateinit var cpuStat: StatView
    private lateinit var gpuStat: StatView
    private lateinit var memStat: StatView
    private lateinit var netStat: StatView
    private lateinit var diskVal: TextView
    private lateinit var vramVal: TextView
    private lateinit var gpuTempVal: TextView
    private lateinit var uptimeVal: TextView

    // focus
    private lateinit var ring: RingView
    private lateinit var pomoTime: TextView
    private lateinit var pomoPhase: TextView
    private lateinit var pomoLabel: TextView
    private lateinit var pomoSessions: TextView
    private lateinit var pomoStart: TextView

    // pc
    private lateinit var pcGrid: LinearLayout
    private lateinit var pcStatus: TextView

    // second monitor
    private lateinit var screenView: ScreenView
    private lateinit var screenStatus: TextView
    private lateinit var screenFull: IconButton
    private lateinit var screenChip: TextView
    private lateinit var screenWarn: TextView
    private lateinit var screenPicker: LinearLayout
    private var screenInfo: PcClient.ScreenInfo? = null
    private var screenStream: ScreenStream? = null
    private lateinit var screenInput: ScreenInput
    private var fullScreen = false
    private var resumed = false

    private lateinit var gestures: GestureDetector
    private var swipeBlocked = false
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private val poller = Executors.newSingleThreadScheduledExecutor()
    private var pollTask: ScheduledFuture<*>? = null
    private var lastWeather = 0L
    private var lastCalendar = 0L
    private var media: PcClient.Media? = null
    private var lastArtId: String? = null

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        demo = intent?.getBooleanExtra("demo", false) ?: false
        portrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 30) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val root = FrameLayout(this).apply { background = CarbonDrawable(resources.displayMetrics.density) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topBar = TopBar(this).apply { onSettings = { openSettings() } }
        container = FrameLayout(this)
        tabBar = TabBar(this, TABS).apply { onSelect = { i -> showPage(i, i > page) } }
        col.addView(topBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        col.addView(container, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        col.addView(tabBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.setOnApplyWindowInsetsListener { v, insets ->
            val c = insets.displayCutout
            v.setPadding(c?.safeInsetLeft ?: 0, c?.safeInsetTop ?: 0, c?.safeInsetRight ?: 0, c?.safeInsetBottom ?: 0)
            insets
        }
        setContentView(root)

        pet = PetView(this)
        screenInput = ScreenInput(prefs)
        pages = listOf(pet, buildHome(), buildMixer(), buildStats(), buildFocus(), buildPc(), buildScreen())
        for (p in pages) {
            p.visibility = View.GONE
            container.addView(p, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null || swipeBlocked) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) > dp(70) && abs(dx) > abs(dy) * 1.5f) {
                    val forward = dx < 0
                    showPage(page + if (forward) 1 else -1, forward)
                    return true
                }
                return false
            }
        })

        Pomodoro.onPhaseEnd = { ended ->
            chime()
            if (ended == Pomodoro.Phase.FOCUS) pet.react(PetView.Mood.HAPPY, 4000L)
            else pet.react(PetView.Mood.SURPRISED, 1500L)
        }

        val startPage = if (demo) intent.getIntExtra("page", 0) else prefs.lastPage
        page = startPage.coerceIn(0, pages.size - 1)
        showPage(page, forward = true, animate = false)

        if (demo) {
            fillDemo()
        } else if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (Pomodoro.phase == Pomodoro.Phase.IDLE) {
            Pomodoro.focusMs = prefs.focusMin * 60_000L
            Pomodoro.breakMs = prefs.breakMin * 60_000L
        }
        lastWeather = 0L
        lastCalendar = 0L
        pet.active = page == PET
        if (page == PC && !demo) loadPcButtons()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        pollTask?.cancel(false)
        if (!demo) pollTask = poller.scheduleWithFixedDelay({ poll() }, 0L, 1L, TimeUnit.SECONDS)
        resumed = true
        updateScreenStream()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        pollTask?.cancel(false)
        pet.active = false
        resumed = false
        updateScreenStream()
    }

    override fun onDestroy() {
        super.onDestroy()
        poller.shutdownNow()
        io.shutdown()
        screenStream?.stop()
        screenInput.shutdown()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        lastCalendar = 0L
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) swipeBlocked = touchBlocksSwipe(ev)
        gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    /** Faders and a scrollable mixer row need horizontal/vertical drags for themselves. */
    private fun touchBlocksSwipe(ev: MotionEvent): Boolean {
        if (page == SCREEN) {
            // every drag on the monitor is a mouse drag; only the tab bar can change pages here
            val r = Rect()
            return !(tabBar.getGlobalVisibleRect(r) && r.contains(ev.rawX.toInt(), ev.rawY.toInt()))
        }
        if (page != MIXER) return false
        val r = Rect()
        val x = ev.rawX.toInt()
        val y = ev.rawY.toInt()
        val faders = channels.values.map { it.fader } + masterChannel.fader
        for (f in faders) if (f.getGlobalVisibleRect(r) && r.contains(x, y)) return true
        val row = appsScroll.getChildAt(0)
        val scrollable = row != null && row.width > appsScroll.width
        return scrollable && appsScroll.getGlobalVisibleRect(r) && r.contains(x, y)
    }

    private val ticker = object : Runnable {
        override fun run() {
            Pomodoro.tick()
            updatePomodoro()
            updatePetMood()
            updateClock()
            updateMediaProgress()
            if (!demo) refreshInfo()
            applyNightDim()
            topBar.invalidate()
            handler.postDelayed(this, 500L)
        }
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    // ------------------------------------------------------------------ layout helpers

    private fun lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

    private fun vbox(gravity: Int = Gravity.NO_GRAVITY) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        this.gravity = gravity
    }

    private fun hbox(gravity: Int = Gravity.NO_GRAVITY) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
    }

    private fun pagePad(v: ViewGroup) = v.apply { setPadding(dp(8), dp(8), dp(8), dp(2)) }

    // ------------------------------------------------------------------ pages

    private fun buildHome(): View {
        cpuGauge = GaugeView(this, "CPU").apply { sub = "RAM --" }
        gpuGauge = GaugeView(this, "GPU").apply { sub = "--" }
        val cpuPanel = Panel(this).apply { addView(cpuGauge) }
        val gpuPanel = Panel(this).apply { addView(gpuGauge) }

        // clock
        val clock = Panel(this).apply { if (!portrait) setPadding(dp(10), dp(6), dp(10), dp(6)) }
        val clockCol = vbox(Gravity.CENTER)
        val timeRow = hbox(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        clockTime = cText(if (portrait) 72f else 46f, TEXT, numbers = true, weight = 600)
        clockAmPm = cText(16f, DIM, numbers = true, weight = 600).apply { setPadding(dp(6), 0, 0, dp(8)) }
        timeRow.addView(clockTime)
        timeRow.addView(clockAmPm)
        clockDate = cText(13f, DIM, weight = 600, spacing = 0.14f).apply { gravity = Gravity.CENTER }
        weatherLine = cText(14f, DIM, weight = 500).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        nextEvent = cText(12f, DIM, weight = 500).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        clockCol.addView(timeRow, lp(WRAP_CONTENT, WRAP_CONTENT))
        clockCol.addView(clockDate, lp(MATCH_PARENT, WRAP_CONTENT, t = 4))
        clockCol.addView(weatherLine, lp(MATCH_PARENT, WRAP_CONTENT, t = if (portrait) 8 else 5))
        clockCol.addView(nextEvent, lp(MATCH_PARENT, WRAP_CONTENT, t = 4))
        clock.addView(clockCol, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // media
        val mediaPanel = Panel(this).apply { if (!portrait) setPadding(dp(12), dp(10), dp(12), dp(6)) }
        val mCol = vbox()
        val top = hbox(Gravity.CENTER_VERTICAL)
        art = ImageView(this).apply {
            setImageDrawable(NoteDrawable(resources.displayMetrics.density))
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(5f))
                }
            }
            clipToOutline = true
        }
        val artSize = if (portrait) 72 else 52
        top.addView(art, lp(dp(artSize), dp(artSize)))
        val meta = vbox()
        meta.addView(SectionLabel(this, "Now playing"), lp(MATCH_PARENT, WRAP_CONTENT))
        trackTitle = cText(17f, TEXT, weight = 600).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Nothing playing"
        }
        trackArtist = cText(13f, DIM, weight = 500).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        meta.addView(trackTitle, lp(MATCH_PARENT, WRAP_CONTENT, t = 4))
        meta.addView(trackArtist, lp(MATCH_PARENT, WRAP_CONTENT, t = 3))
        top.addView(meta, lp(0, WRAP_CONTENT, 1f, l = 12))
        mCol.addView(top, lp(MATCH_PARENT, WRAP_CONTENT))

        val progRow = hbox(Gravity.CENTER_VERTICAL)
        elapsed = cText(12f, DIM, numbers = true, weight = 600).apply { text = "0:00" }
        total = cText(12f, DIM, numbers = true, weight = 600).apply { text = "0:00" }
        progress = ProgressLine(this)
        progRow.addView(elapsed)
        progRow.addView(progress, lp(0, dp(10), 1f, l = 10, r = 10))
        progRow.addView(total)
        mCol.addView(progRow, lp(MATCH_PARENT, WRAP_CONTENT, t = if (portrait) 10 else 6))

        val controls = hbox(Gravity.CENTER_VERTICAL)
        val volDown = IconButton(this, Glyph.MINUS).apply { tint = DIM }
        val prev = IconButton(this, Glyph.PREV)
        playBtn = IconButton(this, Glyph.PLAY, hero = true)
        val next = IconButton(this, Glyph.NEXT)
        val volUp = IconButton(this, Glyph.PLUS).apply { tint = DIM }
        volDown.setOnClickListener { pcAction("voldown") }
        prev.setOnClickListener { pcAction("prev") }
        playBtn.setOnClickListener {
            media?.let { media = it.copy(playing = !it.playing, pos = currentPos(it), receivedAt = System.currentTimeMillis()) }
            playBtn.glyph = if (media?.playing == true) Glyph.PAUSE else Glyph.PLAY
            pcAction("playpause")
        }
        next.setOnClickListener { pcAction("next") }
        volUp.setOnClickListener { pcAction("volup") }
        controls.addView(volDown, lp(0, dp(if (portrait) 46 else 42), 1f))
        controls.addView(prev, lp(0, dp(if (portrait) 46 else 42), 1f))
        controls.addView(playBtn, lp(dp(60), dp(if (portrait) 46 else 42)))
        controls.addView(next, lp(0, dp(if (portrait) 46 else 42), 1f))
        controls.addView(volUp, lp(0, dp(if (portrait) 46 else 42), 1f))
        mCol.addView(controls, lp(MATCH_PARENT, WRAP_CONTENT, t = if (portrait) 8 else 2))
        mediaPanel.addView(mCol, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_VERTICAL))

        return if (portrait) {
            val v = pagePad(vbox())
            v.addView(clock, lp(MATCH_PARENT, WRAP_CONTENT, b = 8))
            v.addView(mediaPanel, lp(MATCH_PARENT, WRAP_CONTENT, b = 8))
            val gauges = hbox()
            gauges.addView(cpuPanel, lp(0, MATCH_PARENT, 1f, r = 4))
            gauges.addView(gpuPanel, lp(0, MATCH_PARENT, 1f, l = 4))
            v.addView(gauges, lp(MATCH_PARENT, 0, 1f))
            v
        } else {
            val h = pagePad(hbox())
            h.addView(cpuPanel, lp(0, MATCH_PARENT, 1f, r = 8))
            val center = vbox()
            center.addView(clock, lp(MATCH_PARENT, 0, 1f, b = 8))
            center.addView(mediaPanel, lp(MATCH_PARENT, WRAP_CONTENT))
            h.addView(center, lp(0, MATCH_PARENT, 1.25f, r = 8))
            h.addView(gpuPanel, lp(0, MATCH_PARENT, 1f))
            h
        }
    }

    private fun buildMixer(): View {
        val h = pagePad(hbox())
        masterChannel = ChannelView(this, "master", "Master", true) { id, v, m -> sendMixer(id, v, m) }
        h.addView(masterChannel, lp(dp(112), MATCH_PARENT, r = 8))
        val right = FrameLayout(this)
        appsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        appsRow = hbox()
        appsScroll.addView(appsRow, FrameLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT))
        right.addView(appsScroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        mixerHint = cText(14f, DIM, weight = 500).apply {
            gravity = Gravity.CENTER
            text = "Apps that are playing sound show up here."
        }
        right.addView(mixerHint, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        h.addView(right, lp(0, MATCH_PARENT, 1f))
        return h
    }

    private fun stripCell(label: String): Pair<View, TextView> {
        val c = vbox(Gravity.CENTER)
        c.addView(cText(10f, DIM, weight = 600, spacing = 0.16f).apply {
            text = label.uppercase()
            gravity = Gravity.CENTER
        })
        val v = cText(if (portrait) 17f else 20f, TEXT, numbers = true, weight = 600).apply {
            text = "--"
            gravity = Gravity.CENTER
            maxLines = 1
        }
        c.addView(v, lp(WRAP_CONTENT, WRAP_CONTENT, t = 3))
        return Pair(c, v)
    }

    private fun buildStats(): View {
        cpuStat = StatView(this, "CPU LOAD").apply { unit = "%" }
        gpuStat = StatView(this, "GPU LOAD").apply { unit = "%" }
        memStat = StatView(this, "MEMORY").apply { unit = "%" }
        netStat = StatView(this, "NETWORK").apply { scaleMax = null; unit = "KB/s" }

        val strip = Panel(this).apply { setPadding(dp(8), dp(10), dp(8), dp(10)) }
        val sRow = hbox(Gravity.CENTER_VERTICAL)
        val disk = stripCell("Disk C:")
        val vram = stripCell("VRAM")
        val temp = stripCell("GPU temp")
        val up = stripCell("Uptime")
        diskVal = disk.second
        vramVal = vram.second
        gpuTempVal = temp.second
        uptimeVal = up.second
        for (c in listOf(disk, vram, temp, up)) sRow.addView(c.first, lp(0, WRAP_CONTENT, 1f))
        strip.addView(sRow, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val v = pagePad(vbox())
        if (portrait) {
            val r1 = hbox()
            r1.addView(cpuStat, lp(0, MATCH_PARENT, 1f, r = 4))
            r1.addView(gpuStat, lp(0, MATCH_PARENT, 1f, l = 4))
            val r2 = hbox()
            r2.addView(memStat, lp(0, MATCH_PARENT, 1f, r = 4))
            r2.addView(netStat, lp(0, MATCH_PARENT, 1f, l = 4))
            v.addView(r1, lp(MATCH_PARENT, 0, 1f, b = 8))
            v.addView(r2, lp(MATCH_PARENT, 0, 1f, b = 8))
        } else {
            val r = hbox()
            r.addView(cpuStat, lp(0, MATCH_PARENT, 1f, r = 8))
            r.addView(gpuStat, lp(0, MATCH_PARENT, 1f, r = 8))
            r.addView(memStat, lp(0, MATCH_PARENT, 1f, r = 8))
            r.addView(netStat, lp(0, MATCH_PARENT, 1f))
            v.addView(r, lp(MATCH_PARENT, 0, 1f, b = 8))
        }
        v.addView(strip, lp(MATCH_PARENT, WRAP_CONTENT))
        return v
    }

    private fun buildFocus(): View {
        val ringPanel = Panel(this)
        val ringBox = FrameLayout(this)
        ring = RingView(this)
        ringBox.addView(ring, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val center = vbox(Gravity.CENTER)
        pomoPhase = cText(11f, DIM, weight = 600, spacing = 0.2f).apply { gravity = Gravity.CENTER }
        pomoTime = cText(if (portrait) 64f else 56f, TEXT, numbers = true, weight = 600).apply { gravity = Gravity.CENTER }
        center.addView(pomoPhase)
        center.addView(pomoTime)
        ringBox.addView(center, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        ringPanel.addView(ringBox)

        val ctrl = Panel(this)
        val c = vbox(Gravity.CENTER_VERTICAL)
        c.addView(SectionLabel(this, "Focus timer"), lp(MATCH_PARENT, WRAP_CONTENT))
        pomoLabel = cText(28f, TEXT, weight = 600)
        pomoSessions = cText(14f, DIM, weight = 500)
        c.addView(pomoLabel, lp(MATCH_PARENT, WRAP_CONTENT, t = 10))
        c.addView(pomoSessions, lp(MATCH_PARENT, WRAP_CONTENT, t = 4, b = 18))
        val buttons = hbox()
        pomoStart = cockpitButton("Start", hero = true) { Pomodoro.startOrPause(); updatePomodoro() }
        buttons.addView(pomoStart, lp(0, dp(46), 1.2f, r = 8))
        buttons.addView(cockpitButton("Skip") { Pomodoro.skip(); updatePomodoro() }, lp(0, dp(46), 1f, r = 8))
        buttons.addView(cockpitButton("Reset") { Pomodoro.reset(); updatePomodoro() }, lp(0, dp(46), 1f))
        c.addView(buttons, lp(MATCH_PARENT, WRAP_CONTENT))
        c.addView(cText(12f, FAINT, weight = 500).apply {
            text = "The pet watches you focus on the PET tab."
        }, lp(MATCH_PARENT, WRAP_CONTENT, t = 14))
        ctrl.addView(c, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        return if (portrait) {
            val v = pagePad(vbox())
            v.addView(ringPanel, lp(MATCH_PARENT, 0, 1.2f, b = 8))
            v.addView(ctrl, lp(MATCH_PARENT, 0, 1f))
            v
        } else {
            val h = pagePad(hbox())
            h.addView(ringPanel, lp(0, MATCH_PARENT, 1f, r = 8))
            h.addView(ctrl, lp(0, MATCH_PARENT, 1.2f))
            h
        }
    }

    private fun buildPc(): View {
        val panel = Panel(this)
        val c = vbox()
        val head = hbox(Gravity.CENTER_VERTICAL)
        head.addView(SectionLabel(this, "PC control"), lp(0, WRAP_CONTENT, 1f))
        head.addView(cockpitButton("Reload") { loadPcButtons() }, lp(WRAP_CONTENT, dp(38), r = 8))
        head.addView(cockpitButton("Second monitor", hero = true) { showPage(SCREEN, true) }, lp(WRAP_CONTENT, dp(38)))
        c.addView(head, lp(MATCH_PARENT, WRAP_CONTENT))
        pcStatus = cText(13f, DIM, weight = 500)
        c.addView(pcStatus, lp(MATCH_PARENT, WRAP_CONTENT, t = 6))
        pcGrid = vbox()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(pcGrid)
        }
        c.addView(scroll, lp(MATCH_PARENT, 0, 1f, t = 8))
        panel.addView(c, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val wrap = pagePad(FrameLayout(this))
        wrap.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return wrap
    }

    private fun buildScreen(): View {
        val box = FrameLayout(this)
        screenView = ScreenView(this).apply {
            onInput = { t, x, y, dy -> if (!demo) screenInput.send(t, x, y, dy) }
        }
        box.addView(screenView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        screenStatus = cText(15f, DIM, weight = 500).apply {
            gravity = Gravity.CENTER
            setPadding(dp(40), 0, dp(40), 0)
        }
        box.addView(screenStatus, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        screenFull = IconButton(this, Glyph.EXPAND).apply {
            tint = DIM
            alpha = 0.8f
            setOnClickListener { setFullScreen(!fullScreen) }
        }
        box.addView(screenFull, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END))

        // which monitor is showing; tap to choose another
        screenChip = cockpitButton("Monitor") { togglePicker() }.apply {
            textSize = 11f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            alpha = 0.85f
        }
        box.addView(screenChip, FrameLayout.LayoutParams(WRAP_CONTENT, dp(32), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(6), dp(6), 0, 0)
        })

        // shown when the PC has no virtual monitor, so you know it's a mirror
        screenWarn = cText(13f, TEXT, weight = 500).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dpf(6f)
                setColor(android.graphics.Color.argb(225, 40, 10, 14))
                setStroke(dp(1).coerceAtLeast(1), RED)
            }
            visibility = View.GONE
        }
        box.addView(screenWarn, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(10)
        })

        val pickerPanel = Panel(this)
        screenPicker = vbox()
        pickerPanel.addView(screenPicker, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        pickerPanel.visibility = View.GONE
        box.addView(pickerPanel, FrameLayout.LayoutParams(dp(300), WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(6), dp(44), 0, 0)
        })
        box.setPadding(dp(4), dp(4), dp(4), dp(4))
        return box
    }

    /** Streams only while the SCREEN tab is showing and the app is open, to save Wi-Fi and battery. */
    private fun updateScreenStream() {
        if (demo || !::screenView.isInitialized) return
        val want = resumed && page == SCREEN
        if (want && screenStream == null) {
            val w = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
            screenStream = ScreenStream(prefs, w,
                onFrame = { bmp -> runOnUiThread { screenView.frame = bmp } },
                onStatus = { msg ->
                    runOnUiThread {
                        screenStatus.text = msg ?: ""
                        screenStatus.visibility = if (msg == null) View.GONE else View.VISIBLE
                        if (msg != null) screenView.frame = null
                    }
                }).also { it.start() }
            refreshScreenInfo()
        } else if (!want && screenStream != null) {
            screenStream?.stop()
            screenStream = null
        }
    }

    private fun monitorLabel(m: PcClient.Monitor): String =
        "${m.name} · ${m.w}×${m.h}" + when {
            m.virtual -> " · virtual"
            m.primary -> " · main"
            else -> ""
        }

    /** Asks the helper which monitors exist, then updates the chip, warning and picker. */
    private fun refreshScreenInfo() {
        if (demo || prefs.pcAddress.isBlank()) return
        io.execute {
            val info = try {
                PcClient.screenInfo(prefs)
            } catch (e: Exception) {
                null
            }
            runOnUiThread { applyScreenInfo(info) }
        }
    }

    private fun applyScreenInfo(info: PcClient.ScreenInfo?) {
        screenInfo = info
        if (info == null || info.monitors.isEmpty()) {
            screenChip.text = "MONITOR"
            screenWarn.visibility = View.GONE
            return
        }
        val chosen = info.monitors.getOrNull(prefs.screenMonitor)
            ?: info.monitors.getOrNull(info.autoIndex ?: 0) ?: info.monitors[0]
        screenChip.text = ((if (prefs.screenMonitor < 0) "AUTO · " else "") + monitorLabel(chosen)).uppercase()
        val hasVirtual = info.monitors.any { it.virtual }
        screenWarn.text = when {
            !hasVirtual ->
                "No virtual monitor found, so this mirrors your ${chosen.name}. Install the Virtual Display Driver on the PC to get an extra screen (setup guide, step 4)."
            !chosen.virtual ->
                "This is a mirror of a real monitor. Tap the monitor name to pick the virtual one."
            else -> ""
        }
        screenWarn.visibility = if (screenWarn.text.isEmpty()) View.GONE else View.VISIBLE
        buildPicker(info)
    }

    private fun buildPicker(info: PcClient.ScreenInfo) {
        screenPicker.removeAllViews()
        screenPicker.addView(SectionLabel(this, "Show monitor"), lp(MATCH_PARENT, WRAP_CONTENT, b = 6))
        val autoName = info.monitors.getOrNull(info.autoIndex ?: -1)?.name ?: "best match"
        screenPicker.addView(cockpitButton("Auto ($autoName)", hero = prefs.screenMonitor < 0) {
            chooseMonitor(-1)
        }, lp(MATCH_PARENT, dp(40), b = 6))
        for (m in info.monitors) {
            screenPicker.addView(cockpitButton(monitorLabel(m), hero = prefs.screenMonitor == m.index) {
                chooseMonitor(m.index)
            }, lp(MATCH_PARENT, dp(40), b = 6))
        }
    }

    private fun togglePicker() {
        val panel = screenPicker.parent as View
        if (panel.visibility == View.VISIBLE) {
            panel.visibility = View.GONE
        } else {
            refreshScreenInfo()
            panel.visibility = View.VISIBLE
        }
    }

    private fun chooseMonitor(index: Int) {
        prefs.screenMonitor = index
        (screenPicker.parent as View).visibility = View.GONE
        screenStream?.stop()
        screenStream = null
        screenView.frame = null
        updateScreenStream()
        screenInfo?.let { applyScreenInfo(it) }
    }

    private fun setFullScreen(on: Boolean) {
        fullScreen = on
        topBar.visibility = if (on) View.GONE else View.VISIBLE
        tabBar.visibility = if (on) View.GONE else View.VISIBLE
        screenFull.glyph = if (on) Glyph.COLLAPSE else Glyph.EXPAND
        screenFull.alpha = if (on) 0.45f else 0.8f
    }

    override fun onBackPressed() {
        if (fullScreen) setFullScreen(false) else super.onBackPressed()
    }

    // ------------------------------------------------------------------ paging

    private fun showPage(target: Int, forward: Boolean, animate: Boolean = true) {
        val n = (target + pages.size) % pages.size
        val old = pages[page]
        val new = pages[n]
        if (animate && old !== new && container.width > 0) {
            val w = container.width.toFloat()
            new.animate().cancel()
            old.animate().cancel()
            new.translationX = if (forward) w else -w
            new.visibility = View.VISIBLE
            new.animate().translationX(0f).setDuration(220L).start()
            old.animate().translationX(if (forward) -w else w).setDuration(220L).withEndAction {
                if (pages[page] !== old) old.visibility = View.GONE
                old.translationX = 0f
            }.start()
        } else {
            for (p in pages) p.visibility = View.GONE
            new.translationX = 0f
            new.visibility = View.VISIBLE
        }
        page = n
        if (!demo) prefs.lastPage = n
        tabBar.active = n
        pet.active = n == PET
        if (n == PC && !demo) loadPcButtons()
        if (n != SCREEN && fullScreen) setFullScreen(false)
        updateScreenStream()
    }

    // ------------------------------------------------------------------ PC data

    private fun poll() {
        if (prefs.pcAddress.isBlank()) {
            runOnUiThread { topBar.linked = null }
            return
        }
        try {
            val st = PcClient.state(prefs)
            val m = st.media
            var artBmp: Bitmap? = null
            var artChanged = false
            if (m != null && m.artId != lastArtId) {
                artChanged = true
                artBmp = if (m.artId.isNotEmpty()) PcClient.bytes(prefs, "/art")?.let {
                    BitmapFactory.decodeByteArray(it, 0, it.size)
                } else null
                lastArtId = m.artId
            }
            val icons = HashMap<String, Bitmap>()
            for (a in st.apps) {
                if (a.icon && iconsRequested.add(a.id)) {
                    PcClient.bytes(prefs, "/icon/" + Uri.encode(a.id))?.let { b ->
                        BitmapFactory.decodeByteArray(b, 0, b.size)?.let { icons[a.id] = it }
                    }
                }
            }
            runOnUiThread {
                topBar.linked = true
                applyState(st)
                if (artChanged) setArt(artBmp)
                for ((id, bmp) in icons) channels[id]?.setIcon(bmp)
            }
        } catch (e: Exception) {
            runOnUiThread { topBar.linked = false }
        }
    }

    private fun setArt(b: Bitmap?) {
        if (b != null) art.setImageBitmap(b) else art.setImageDrawable(NoteDrawable(resources.displayMetrics.density))
    }

    private fun gb(v: Float) = String.format(Locale.US, if (v >= 100f) "%.0f" else "%.1f", v)

    private fun rate(bytesPerSec: Float): Pair<String, String> = when {
        bytesPerSec >= 1_000_000f -> Pair(String.format(Locale.US, "%.1f", bytesPerSec / 1_000_000f), "MB/s")
        else -> Pair(String.format(Locale.US, "%.0f", bytesPerSec / 1_000f), "KB/s")
    }

    private fun uptime(sec: Long): String {
        val d = sec / 86400
        val h = (sec % 86400) / 3600
        val m = (sec % 3600) / 60
        return if (d > 0) "${d}d ${h}h" else "${h}h ${m}m"
    }

    private fun applyState(st: PcClient.State) {
        val s = st.stats
        if (s != null) {
            cpuGauge.setValue(s.cpu)
            cpuGauge.sub = "RAM ${s.ram.roundToInt()}%"
            val g = s.gpu
            gpuGauge.setValue(g?.load)
            gpuGauge.sub = when {
                g?.temp != null -> "${g.temp.roundToInt()}°C"
                g?.vramUsed != null -> "VRAM ${gb(g.vramUsed)} GB"
                else -> "--"
            }

            cpuStat.value = "${s.cpu.roundToInt()}"
            cpuStat.sub = "Up ${uptime(s.uptime)}"
            cpuStat.push(s.cpu)
            gpuStat.value = g?.load?.let { "${it.roundToInt()}" } ?: "--"
            gpuStat.sub = listOfNotNull(g?.name?.takeIf { it.isNotBlank() }?.let { shortGpu(it) },
                g?.temp?.let { "${it.roundToInt()}°C" }).joinToString(" · ")
            gpuStat.push(g?.load)
            memStat.value = "${s.ram.roundToInt()}"
            memStat.sub = "${gb(s.ramUsed)} of ${gb(s.ramTotal)} GB"
            memStat.push(s.ram)
            val down = rate(s.netDown)
            val upRate = rate(s.netUp)
            netStat.value = down.first
            netStat.unit = down.second
            netStat.sub = "Up ${upRate.first} ${upRate.second}"
            netStat.push(s.netDown)

            diskVal.text = "${s.disk.roundToInt()}%"
            vramVal.text = when {
                g?.vramUsed != null && g.vramTotal != null -> "${gb(g.vramUsed)}/${g.vramTotal.roundToInt()} GB"
                g?.vramUsed != null -> "${gb(g.vramUsed)} GB"
                else -> "--"
            }
            gpuTempVal.text = g?.temp?.let { "${it.roundToInt()}°C" } ?: "--"
            uptimeVal.text = uptime(s.uptime)
        }

        media = st.media
        val m = st.media
        if (m == null || m.title.isBlank()) {
            trackTitle.text = "Nothing playing"
            trackArtist.text = ""
            playBtn.glyph = Glyph.PLAY
        } else {
            trackTitle.text = m.title
            trackArtist.text = m.artist
            playBtn.glyph = if (m.playing) Glyph.PAUSE else Glyph.PLAY
        }
        updateMediaProgress()

        st.masterVol?.let { masterChannel.update(it, st.masterMute) }
        val ids = st.apps.map { it.id }.toSet()
        val gone = channels.keys.filter { it !in ids }
        for (id in gone) channels.remove(id)?.let { appsRow.removeView(it) }
        for ((i, a) in st.apps.withIndex()) {
            val ch = channels.getOrPut(a.id) {
                ChannelView(this, a.id, a.name, false) { id, v, mu -> sendMixer(id, v, mu) }.also {
                    appsRow.addView(it, i.coerceAtMost(appsRow.childCount), lp(dp(98), MATCH_PARENT, r = 8))
                }
            }
            ch.update(a.vol, a.mute)
        }
        mixerHint.visibility = if (channels.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun shortGpu(name: String) = name
        .replace("NVIDIA ", "").replace("GeForce ", "").replace("AMD ", "").replace("Radeon ", "")
        .replace("(TM)", "").replace("(R)", "").trim()

    private fun currentPos(m: PcClient.Media): Float =
        if (m.playing) (m.pos + (System.currentTimeMillis() - m.receivedAt) / 1000f).coerceAtMost(m.dur.coerceAtLeast(0f))
        else m.pos

    private fun mmss(sec: Float): String {
        val s = sec.coerceAtLeast(0f).toInt()
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun updateMediaProgress() {
        val m = media
        if (m == null || m.dur <= 0f) {
            elapsed.text = "0:00"
            total.text = "0:00"
            progress.progress = 0f
            return
        }
        val p = currentPos(m)
        elapsed.text = mmss(p)
        total.text = mmss(m.dur)
        progress.progress = p / m.dur
    }

    private fun pcAction(name: String) {
        if (demo) return
        io.execute {
            try {
                PcClient.action(prefs, name)
            } catch (e: Exception) {
                runOnUiThread { topBar.linked = false }
            }
        }
    }

    private fun sendMixer(id: String, vol: Float?, mute: String?) {
        if (demo) return
        io.execute {
            try {
                PcClient.mixer(prefs, id, vol, mute)
            } catch (e: Exception) {
                runOnUiThread { topBar.linked = false }
            }
        }
    }

    // ------------------------------------------------------------------ clock, weather, calendar

    private fun updateClock() {
        val now = Date()
        val h24 = DateFormat.is24HourFormat(this)
        clockTime.text = DateFormat.format(if (h24) "HH:mm" else "h:mm", now)
        clockAmPm.text = if (h24) "" else DateFormat.format("a", now).toString().uppercase()
        clockDate.text = SimpleDateFormat("EEEE, MMM d", Locale.US).format(now).uppercase()
    }

    private fun setWeather(w: Weather.Now) {
        topBar.outTemp = "${w.temp}${w.unit}"
        val sb = SpannableStringBuilder()
        fun add(t: String, color: Int) {
            val start = sb.length
            sb.append(t)
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        add(Weather.describe(w.code).ifBlank { "Weather" }, DIM)
        add("  ·  H ", DIM)
        add("${w.hi}°", TEXT)
        add(" L ", DIM)
        add("${w.lo}°", TEXT)
        add("  ·  ${w.place}", DIM)
        weatherLine.text = sb
    }

    private fun refreshInfo() {
        val now = System.currentTimeMillis()
        if (now - lastWeather > 15 * 60_000L) {
            lastWeather = now
            io.execute {
                try {
                    val w = Weather.fetch(prefs)
                    runOnUiThread {
                        if (w == null) weatherLine.text = "Tap the gear to set your city" else setWeather(w)
                    }
                } catch (e: IllegalStateException) {
                    runOnUiThread { weatherLine.text = e.message ?: "Weather unavailable" }
                } catch (e: Exception) {
                    lastWeather = now - 13 * 60_000L // retry in ~2 minutes
                    runOnUiThread { weatherLine.text = "Weather unavailable" }
                }
            }
        }
        if (now - lastCalendar > 5 * 60_000L) {
            lastCalendar = now
            io.execute {
                val msg = try {
                    val events = CalendarReader.upcoming(this, 1)
                    when {
                        events == null -> "Allow calendar access to see events"
                        events.isEmpty() -> ""
                        else -> "NEXT  " + formatEvent(events[0])
                    }
                } catch (e: Exception) {
                    ""
                }
                runOnUiThread {
                    nextEvent.text = msg
                    nextEvent.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun formatEvent(e: CalendarReader.Event): String {
        val cal = Calendar.getInstance().apply { timeInMillis = e.begin }
        val today = Calendar.getInstance()
        val dayDiff = (cal.get(Calendar.YEAR) - today.get(Calendar.YEAR)) * 366 +
            cal.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR)
        val time = DateFormat.getTimeFormat(this).format(Date(e.begin))
        val day = when {
            e.allDay -> "All day"
            dayDiff <= 0 -> time
            dayDiff == 1 -> "Tmrw $time"
            else -> DateFormat.format("EEE", cal).toString() + " " + time
        }
        return "$day  ·  ${e.title}"
    }

    // ------------------------------------------------------------------ focus + pet

    private fun updatePomodoro() {
        val rem = Pomodoro.remaining()
        val secs = (rem + 999L) / 1000L
        val t = String.format(Locale.US, "%d:%02d", secs / 60L, secs % 60L)
        pomoTime.text = t
        ring.progress = if (Pomodoro.phase == Pomodoro.Phase.IDLE) 0f else 1f - rem.toFloat() / Pomodoro.total()
        ring.onBreak = Pomodoro.phase == Pomodoro.Phase.BREAK
        pomoPhase.text = when (Pomodoro.phase) {
            Pomodoro.Phase.IDLE -> "READY"
            Pomodoro.Phase.FOCUS -> "FOCUS"
            Pomodoro.Phase.BREAK -> "BREAK"
        }
        pomoLabel.text = when (Pomodoro.phase) {
            Pomodoro.Phase.IDLE -> "Ready to focus"
            Pomodoro.Phase.FOCUS -> if (Pomodoro.running) "Focus time" else "Focus paused"
            Pomodoro.Phase.BREAK -> if (Pomodoro.running) "Break time" else "Break paused"
        }
        pomoSessions.text = "Sessions done: ${Pomodoro.sessionsDone}"
        pomoStart.text = when {
            Pomodoro.running -> "PAUSE"
            Pomodoro.phase == Pomodoro.Phase.IDLE -> "START"
            else -> "RESUME"
        }
        pet.caption = if (Pomodoro.running) {
            (if (Pomodoro.phase == Pomodoro.Phase.FOCUS) "FOCUS  " else "BREAK  ") + t
        } else {
            DateFormat.getTimeFormat(this).format(Date())
        }
    }

    private fun isNight(): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return h >= 23 || h < 7
    }

    private fun updatePetMood() {
        pet.baseMood = when {
            Pomodoro.running && Pomodoro.phase == Pomodoro.Phase.FOCUS -> PetView.Mood.FOCUS
            Pomodoro.running && Pomodoro.phase == Pomodoro.Phase.BREAK -> PetView.Mood.RELAXED
            !demo && isNight() -> PetView.Mood.SLEEPY
            else -> PetView.Mood.IDLE
        }
    }

    private fun applyNightDim() {
        val target = if (!demo && prefs.nightDim && isNight()) 0.02f
        else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val lp = window.attributes
        if (lp.screenBrightness != target) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }

    // ------------------------------------------------------------------ PC buttons + spacedesk

    private fun loadPcButtons() {
        pcStatus.text = "Connecting to your PC…"
        io.execute {
            try {
                val list = PcClient.buttons(prefs)
                runOnUiThread {
                    renderPcButtons(list)
                    pcStatus.text = "Connected. Edit desk_buddy_buttons.json on the PC to change these."
                }
            } catch (e: Exception) {
                val msg = if (e is IllegalStateException) e.message
                else "Can't reach your PC. Is the helper running and the address right?"
                runOnUiThread {
                    pcGrid.removeAllViews()
                    pcStatus.text = msg
                }
            }
        }
    }

    private fun renderPcButtons(list: List<PcClient.Btn>) {
        pcGrid.removeAllViews()
        val perRow = if (portrait) 3 else 4
        for (start in list.indices step perRow) {
            val row = hbox()
            for (i in start until start + perRow) {
                val l = lp(0, dp(64), 1f, l = 4, t = 4, r = 4, b = 4)
                if (i < list.size) {
                    val b = list[i]
                    row.addView(cockpitButton(b.label) { pressPc(b) }, l)
                } else {
                    row.addView(View(this), l)
                }
            }
            pcGrid.addView(row)
        }
    }

    private fun pressPc(b: PcClient.Btn) {
        if (demo) return
        io.execute {
            val msg = try {
                PcClient.press(prefs, b.id)
                "Sent: ${b.label}"
            } catch (e: Exception) {
                if (e is IllegalStateException) e.message else "Couldn't reach your PC"
            }
            runOnUiThread { pcStatus.text = msg }
        }
    }

    // ------------------------------------------------------------------ demo data (for screenshots)

    private fun fillDemo() {
        topBar.linked = true
        setWeather(Weather.Now("Denver", 34, 2, 41, 22, "°F"))
        nextEvent.text = "NEXT  10:30 AM  ·  Team standup"
        Pomodoro.demo(9 * 60_000L + 26_000L)
        val apps = listOf(
            PcClient.App("spotify.exe", "Spotify", 0.72f, false, false),
            PcClient.App("chrome.exe", "Chrome", 0.45f, false, false),
            PcClient.App("discord.exe", "Discord", 0.58f, true, false),
            PcClient.App("game.exe", "Game", 0.86f, false, false)
        )
        for (i in 0 until 60) {
            val t = i / 6f
            cpuStat.push(22f + 10f * sin(t) + (i % 7))
            gpuStat.push(55f + 15f * sin(t * 0.7f + 1f) + (i % 5))
            memStat.push(41f + 2f * sin(t * 0.3f))
            netStat.push(2_000_000f + 1_800_000f * sin(t * 1.3f) + 300_000f * (i % 4))
        }
        val st = PcClient.State(
            PcClient.Stats(23f, 41f, 13.1f, 32f, 4_200_000f, 310_000f, 62f, 590f, 953f, 3 * 3600L + 12 * 60L,
                PcClient.Gpu(64f, 61f, 6.2f, 12f, "NVIDIA GeForce RTX 4070")),
            PcClient.Media("Night Drive", "Neon Coast", true, 95f, 241f, "", System.currentTimeMillis()),
            0.64f, false, apps
        )
        applyState(st)
        renderPcButtons(listOf("Play / Pause", "Previous", "Next", "Mute", "Volume down", "Volume up",
            "Show desktop", "Task view", "Screenshot", "Lock PC", "Calculator", "YouTube")
            .mapIndexed { i, l -> PcClient.Btn(i.toString(), l) })
        pcStatus.text = "Connected. Edit desk_buddy_buttons.json on the PC to change these."
        screenView.frame = demoDesktop(1600, 720)
        screenStatus.visibility = View.GONE
        applyScreenInfo(PcClient.ScreenInfo(true, listOf(
            PcClient.Monitor(0, "Main display", 2560, 1440, true, false),
            PcClient.Monitor(1, "Side display", 1920, 1080, false, false),
            PcClient.Monitor(2, "Virtual Display", 1600, 720, false, true)), 2))
    }

    // ------------------------------------------------------------------ misc

    private fun chime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 500)
            handler.postDelayed({ tg.release() }, 800L)
        } catch (ignored: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }
}
