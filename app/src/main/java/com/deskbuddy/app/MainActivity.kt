package com.deskbuddy.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var container: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var pages: List<View>
    private var page = 0

    private lateinit var pet: PetView

    private lateinit var weatherText: TextView
    private lateinit var eventsText: TextView

    private lateinit var ring: RingView
    private lateinit var pomoTime: TextView
    private lateinit var pomoLabel: TextView
    private lateinit var pomoSessions: TextView
    private lateinit var pomoStart: Button

    private lateinit var pcGrid: LinearLayout
    private lateinit var pcStatus: TextView

    private lateinit var gestures: GestureDetector
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private var lastWeather = 0L
    private var lastCalendar = 0L

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        container = FrameLayout(this)
        root.addView(container, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        pet = PetView(this)
        pages = listOf(pet, buildDashboard(), buildPomodoro(), buildPc())
        for (p in pages) {
            p.visibility = View.GONE
            container.addView(p, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }

        dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        root.addView(dots, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(8)
        })

        val gear = TextView(this).apply {
            text = "⚙"
            textSize = 24f
            setTextColor(Color.parseColor("#55FFFFFF"))
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        root.addView(gear, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
        setContentView(root)

        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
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

        page = prefs.lastPage.coerceIn(0, pages.size - 1)
        showPage(page, forward = true, animate = false)

        if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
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
        lastWeather = 0L   // settings may have changed: refresh now
        lastCalendar = 0L
        pet.active = page == 0
        if (page == 3) loadPcButtons()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        pet.active = false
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
        gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    private val ticker = object : Runnable {
        override fun run() {
            Pomodoro.tick()
            updatePomodoro()
            updatePetMood()
            refreshInfo()
            applyNightDim()
            handler.postDelayed(this, 500L)
        }
    }

    // ---------------------------------------------------------------- pages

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
            new.animate().translationX(0f).setDuration(250L).start()
            old.animate().translationX(if (forward) -w else w).setDuration(250L).withEndAction {
                if (pages[page] !== old) old.visibility = View.GONE
                old.translationX = 0f
            }.start()
        } else {
            for (p in pages) p.visibility = View.GONE
            new.translationX = 0f
            new.visibility = View.VISIBLE
        }
        page = n
        prefs.lastPage = n
        pet.active = n == 0
        updateDots()
        if (n == 3) loadPcButtons()
    }

    private fun updateDots() {
        dots.removeAllViews()
        for (i in pages.indices) {
            val d = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i == page) ACCENT else Color.parseColor("#33FFFFFF"))
                }
            }
            dots.addView(d, LinearLayout.LayoutParams(dp(7), dp(7)).apply { setMargins(dp(5), 0, dp(5), 0) })
        }
    }

    // Page 2: clock, weather, calendar
    private fun buildDashboard(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), dp(20), dp(40), dp(30))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val clock = TextClock(this).apply {
            format12Hour = "h:mm"
            format24Hour = "HH:mm"
            textSize = 104f
            includeFontPadding = false
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val date = TextClock(this).apply {
            format12Hour = "EEEE, MMMM d"
            format24Hour = "EEEE, d MMMM"
            textSize = 24f
            setTextColor(ACCENT)
        }
        left.addView(clock)
        left.addView(date)

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        weatherText = text(28f, Color.WHITE).apply { text = "Loading weather…" }
        eventsText = text(19f, Color.parseColor("#C8D2D8"))
        right.addView(weatherText)
        right.addView(text(15f, MUTED).apply {
            text = "Up next"
            setPadding(0, dp(18), 0, dp(4))
        })
        right.addView(eventsText)

        row.addView(left, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.25f))
        row.addView(right, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return row
    }

    // Page 3: Pomodoro
    private fun buildPomodoro(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(20), dp(32), dp(30))
        }
        val ringBox = FrameLayout(this)
        ring = RingView(this)
        ringBox.addView(ring, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        pomoTime = text(64f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        ringBox.addView(pomoTime, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(36), 0, 0, 0)
        }
        pomoLabel = text(30f, Color.WHITE)
        pomoSessions = text(16f, MUTED).apply { setPadding(0, dp(4), 0, dp(20)) }
        pomoStart = pill("Start", ACCENT, Color.BLACK) { Pomodoro.startOrPause(); updatePomodoro() }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(pomoStart, LinearLayout.LayoutParams(dp(130), dp(56)))
        buttons.addView(pill("Skip", CARD, Color.WHITE) { Pomodoro.skip(); updatePomodoro() },
            LinearLayout.LayoutParams(dp(100), dp(56)).apply { leftMargin = dp(10) })
        buttons.addView(pill("Reset", CARD, Color.WHITE) { Pomodoro.reset(); updatePomodoro() },
            LinearLayout.LayoutParams(dp(100), dp(56)).apply { leftMargin = dp(10) })
        controls.addView(pomoLabel)
        controls.addView(pomoSessions)
        controls.addView(buttons)

        row.addView(ringBox, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        row.addView(controls, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.3f))
        return row
    }

    // Page 4: PC control buttons + second monitor
    private fun buildPc(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(16), dp(64), dp(26))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pcStatus = text(15f, MUTED)
        top.addView(pcStatus, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(pill("Reload", CARD, Color.WHITE) { loadPcButtons() },
            LinearLayout.LayoutParams(dp(100), dp(44)))
        top.addView(pill("Second monitor", ACCENT, Color.BLACK) { openSpacedesk() },
            LinearLayout.LayoutParams(dp(170), dp(44)).apply { leftMargin = dp(10) })

        pcGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(pcGrid) }
        col.addView(top)
        col.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        return col
    }

    // ---------------------------------------------------------------- updates

    private fun updatePomodoro() {
        val rem = Pomodoro.remaining()
        val secs = (rem + 999L) / 1000L
        pomoTime.text = String.format(Locale.US, "%d:%02d", secs / 60L, secs % 60L)
        ring.progress = if (Pomodoro.phase == Pomodoro.Phase.IDLE) 0f else 1f - rem.toFloat() / Pomodoro.total()
        ring.ringColor = if (Pomodoro.phase == Pomodoro.Phase.BREAK) GREEN else ACCENT
        pomoLabel.text = when (Pomodoro.phase) {
            Pomodoro.Phase.IDLE -> "Ready to focus"
            Pomodoro.Phase.FOCUS -> if (Pomodoro.running) "Focus time" else "Focus (paused)"
            Pomodoro.Phase.BREAK -> if (Pomodoro.running) "Break time" else "Break (paused)"
        }
        pomoSessions.text = "Sessions done: ${Pomodoro.sessionsDone}"
        pomoStart.text = when {
            Pomodoro.running -> "Pause"
            Pomodoro.phase == Pomodoro.Phase.IDLE -> "Start"
            else -> "Resume"
        }
        pet.caption = if (Pomodoro.running) {
            (if (Pomodoro.phase == Pomodoro.Phase.FOCUS) "Focus  " else "Break  ") + pomoTime.text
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
            isNight() -> PetView.Mood.SLEEPY
            else -> PetView.Mood.IDLE
        }
    }

    private fun applyNightDim() {
        val target = if (prefs.nightDim && isNight()) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val lp = window.attributes
        if (lp.screenBrightness != target) {
            lp.screenBrightness = target
            window.attributes = lp
        }
    }

    private fun refreshInfo() {
        val now = System.currentTimeMillis()
        if (now - lastWeather > 15 * 60_000L) {
            lastWeather = now
            io.execute {
                val msg = try {
                    val w = Weather.fetch(prefs)
                    if (w == null) "Tap ⚙ to set your city"
                    else "${w.temp}${w.unit}  ${Weather.describe(w.code)}\n" +
                        "H ${w.hi}°  L ${w.lo}°  ·  ${w.place}"
                } catch (e: IllegalStateException) {
                    e.message ?: "Weather unavailable"
                } catch (e: Exception) {
                    lastWeather = now - 13 * 60_000L // retry in ~2 minutes
                    "Weather unavailable (no internet?)"
                }
                runOnUiThread { weatherText.text = msg }
            }
        }
        if (now - lastCalendar > 5 * 60_000L) {
            lastCalendar = now
            io.execute {
                val msg = try {
                    val events = CalendarReader.upcoming(this)
                    when {
                        events == null -> "Allow calendar access to see events"
                        events.isEmpty() -> "Nothing in the next 3 days"
                        else -> events.joinToString("\n") { formatEvent(it) }
                    }
                } catch (e: Exception) {
                    "Couldn't read calendar"
                }
                runOnUiThread { eventsText.text = msg }
            }
        }
    }

    private fun formatEvent(e: CalendarReader.Event): String {
        val cal = Calendar.getInstance().apply { timeInMillis = e.begin }
        val today = Calendar.getInstance()
        val dayDiff = (cal.get(Calendar.YEAR) - today.get(Calendar.YEAR)) * 366 +
            cal.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR)
        val day = when {
            e.allDay -> "All day"
            dayDiff <= 0 -> DateFormat.getTimeFormat(this).format(Date(e.begin))
            dayDiff == 1 -> "Tmrw " + DateFormat.getTimeFormat(this).format(Date(e.begin))
            else -> DateFormat.format("EEE", cal).toString() + " " +
                DateFormat.getTimeFormat(this).format(Date(e.begin))
        }
        return "$day  ·  ${e.title}"
    }

    // ---------------------------------------------------------------- PC control

    private fun loadPcButtons() {
        pcStatus.text = "Connecting to your PC…"
        io.execute {
            try {
                val list = PcClient.buttons(prefs)
                runOnUiThread {
                    renderPcButtons(list)
                    pcStatus.text = "Connected to your PC"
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
        val perRow = 4
        for (start in list.indices step perRow) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in start until start + perRow) {
                val lp = LinearLayout.LayoutParams(0, dp(84), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }
                if (i < list.size) {
                    val b = list[i]
                    row.addView(pill(b.label, CARD, Color.WHITE) { pressPc(b) }, lp)
                } else {
                    row.addView(View(this), lp)
                }
            }
            pcGrid.addView(row)
        }
    }

    private fun pressPc(b: PcClient.Btn) {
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

    @Suppress("DEPRECATION")
    private fun openSpacedesk() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(launcher, 0)
            .firstOrNull { it.activityInfo.packageName.contains("spacedesk", ignoreCase = true) }
        val launch = match?.let { packageManager.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (launch != null) {
            startActivity(launch)
            return
        }
        pcStatus.text = "Install spacedesk on this phone and your PC to use it as a second monitor"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=spacedesk")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=spacedesk")))
            } catch (ignored: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun chime() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 500)
            handler.postDelayed({ tg.release() }, 800L)
        } catch (ignored: Exception) {
        }
    }

    private fun text(size: Float, color: Int): TextView = TextView(this).apply {
        textSize = size
        setTextColor(color)
    }

    private fun pill(label: String, bg: Int, fg: Int, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 17f
        setTextColor(fg)
        stateListAnimator = null
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(bg)
        }
        setOnClickListener {
            animate().scaleX(0.94f).scaleY(0.94f).setDuration(70L).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
            }.start()
            onClick()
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
