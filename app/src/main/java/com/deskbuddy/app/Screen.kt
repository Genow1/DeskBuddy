package com.deskbuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Reads the helper's MJPEG stream of the PC's second monitor on a background thread
 * and hands each decoded frame to onFrame. Reconnects by itself.
 */
class ScreenStream(
    private val prefs: Prefs,
    private val width: Int,
    private val onFrame: (Bitmap) -> Unit,
    private val onStatus: (String?) -> Unit
) {
    @Volatile private var running = false
    @Volatile private var conn: HttpURLConnection? = null
    private var thread: Thread? = null

    /** Size and kind of the monitor being shown, from the stream header: "index;WxH;virtual" */
    @Volatile var monitorInfo: String? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "screen-stream").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try {
            conn?.disconnect()
        } catch (ignored: Exception) {
        }
        thread?.interrupt()
        thread = null
    }

    private fun baseUrl(): String {
        var base = prefs.pcAddress.trim().trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        if (!base.substringAfter("://").contains(":")) base += ":8765"
        return base
    }

    private fun loop() {
        while (running) {
            if (prefs.pcAddress.isBlank()) {
                onStatus("Set up the PC link in settings (gear, top right) to use the second monitor.")
                sleep(2000)
                continue
            }
            onStatus("Connecting to your PC…")
            try {
                val c = URL(baseUrl() + "/screen/stream?w=$width&q=70&fps=25&monitor=${prefs.screenMonitor}").openConnection() as HttpURLConnection
                conn = c
                c.connectTimeout = 3000
                c.readTimeout = 8000
                c.setRequestProperty("X-Pair-Code", prefs.pcCode.trim())
                when (c.responseCode) {
                    200 -> {}
                    401 -> throw IllegalStateException("Wrong pairing code. Check settings.")
                    503 -> throw IllegalStateException("The second monitor isn't available on the PC. Update DeskBuddyHelper.exe.")
                    else -> throw IllegalStateException("PC helper error (${c.responseCode})")
                }
                monitorInfo = c.getHeaderField("X-Monitor")
                val input = c.inputStream.buffered(256 * 1024)
                val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                var first = true
                while (running) {
                    val len = readHeaders(input) ?: break
                    val data = ByteArray(len)
                    var off = 0
                    while (off < len) {
                        val n = input.read(data, off, len - off)
                        if (n < 0) throw java.io.EOFException()
                        off += n
                    }
                    val bmp = BitmapFactory.decodeByteArray(data, 0, len, opts) ?: continue
                    if (first) {
                        onStatus(null)
                        first = false
                    }
                    onFrame(bmp)
                }
            } catch (e: IllegalStateException) {
                if (running) onStatus(e.message)
                sleep(3000)
            } catch (e: Exception) {
                if (running) onStatus("Can't reach your PC. Reconnecting…")
                sleep(1500)
            } finally {
                try {
                    conn?.disconnect()
                } catch (ignored: Exception) {
                }
                conn = null
            }
        }
    }

    /** Reads one part's headers; returns its Content-Length, or null at end of stream. */
    private fun readHeaders(input: InputStream): Int? {
        var length = -1
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) {
                if (length >= 0) return length
                continue
            }
            if (line.lowercase(Locale.US).startsWith("content-length:")) {
                length = line.substringAfter(":").trim().toIntOrNull() ?: -1
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 1024) return sb.toString()
        }
    }

    private fun sleep(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (ignored: InterruptedException) {
        }
    }
}

/**
 * Shows the PC's second monitor and turns touches into mouse input:
 * tap = click, drag = click-and-drag, long press = right click, two-finger drag = scroll.
 */
class ScreenView(ctx: Context) : View(ctx) {
    var frame: Bitmap? = null
        set(v) {
            field = v
            invalidate()
        }
    /** Sends (type, x, y, dy) with x/y from 0 to 1 across the PC monitor. */
    var onInput: ((String, Float, Float, Float) -> Unit)? = null

    private val d = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val frameEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = d; color = EDGE
    }
    private val ripple = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = BLUE
        setShadowLayer(6f * d, 0f, 0f, GLOW)
    }
    private val dst = RectF()

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var dragging = false
    private var scrolling = false
    private var longPressed = false
    private var lastMove = 0L
    private var scrollY = 0f
    private var tapX = -1f
    private var tapY = -1f
    private var tapAt = 0L
    private val slop = 10f * d

    private val longPress = Runnable {
        if (!dragging && !scrolling) {
            longPressed = true
            send("rclick", downX, downY)
            ripple(downX, downY)
        }
    }

    override fun onDraw(c: Canvas) {
        val b = frame ?: return
        val s = min(width / b.width.toFloat(), height / b.height.toFloat())
        val w = b.width * s
        val h = b.height * s
        dst.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        c.drawBitmap(b, null, dst, paint)
        c.drawRect(dst, frameEdge)
        val age = SystemClock.uptimeMillis() - tapAt
        if (tapX >= 0f && age < 350L) {
            ripple.alpha = (255 * (1f - age / 350f)).toInt()
            c.drawCircle(tapX, tapY, 8f * d + 22f * d * age / 350f, ripple)
            postInvalidateOnAnimation()
        }
    }

    private fun ripple(x: Float, y: Float) {
        tapX = x
        tapY = y
        tapAt = SystemClock.uptimeMillis()
        invalidate()
    }

    private fun send(type: String, vx: Float, vy: Float, dy: Float = 0f) {
        if (dst.width() <= 0f) return
        val x = ((vx - dst.left) / dst.width()).coerceIn(0f, 1f)
        val y = ((vy - dst.top) / dst.height()).coerceIn(0f, 1f)
        onInput?.invoke(type, x, y, dy)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x
                downY = e.y
                downTime = SystemClock.uptimeMillis()
                dragging = false
                scrolling = false
                longPressed = false
                postDelayed(longPress, 550L)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                removeCallbacks(longPress)
                if (dragging) {
                    send("up", e.x, e.y)
                    dragging = false
                }
                scrolling = true
                scrollY = avgY(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrolling && e.pointerCount >= 2) {
                    val y = avgY(e)
                    val notch = 40f * d
                    val steps = ((y - scrollY) / notch).toInt()
                    if (steps != 0) {
                        send("scroll", e.getX(0), e.getY(0), steps.toFloat())
                        scrollY += steps * notch
                    }
                } else if (!scrolling && !longPressed) {
                    if (!dragging && hypot(e.x - downX, e.y - downY) > slop) {
                        removeCallbacks(longPress)
                        dragging = true
                        send("down", downX, downY)
                    }
                    val now = SystemClock.uptimeMillis()
                    if (dragging && now - lastMove > 33L) {
                        lastMove = now
                        send("move", e.x, e.y)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                when {
                    dragging -> send("up", e.x, e.y)
                    !scrolling && !longPressed && abs(e.x - downX) < slop && abs(e.y - downY) < slop -> {
                        send("click", e.x, e.y)
                        ripple(e.x, e.y)
                        performClick()
                    }
                }
                dragging = false
                scrolling = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) send("up", e.x, e.y)
                dragging = false
                scrolling = false
            }
        }
        return true
    }

    private fun avgY(e: MotionEvent): Float {
        var t = 0f
        for (i in 0 until e.pointerCount) t += e.getY(i)
        return t / e.pointerCount
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** Sends touch input to the helper in order, on one background thread. */
class ScreenInput(private val prefs: Prefs) {
    private val exec = Executors.newSingleThreadExecutor()
    @Volatile private var pendingMoves = 0

    fun send(type: String, x: Float, y: Float, dy: Float) {
        if (type == "move") {
            if (pendingMoves > 2) return // network is behind: drop extra moves, keep clicks
            pendingMoves++
        }
        exec.execute {
            try {
                PcClient.screenInput(prefs, type, x, y, dy)
            } catch (ignored: Exception) {
            } finally {
                if (type == "move") pendingMoves--
            }
        }
    }

    fun shutdown() = exec.shutdown()
}

/** A made-up desktop for demo screenshots. */
fun demoDesktop(w: Int, h: Int): Bitmap {
    val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
        Color.parseColor("#1B2A4A"), Color.parseColor("#0B1020"), Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    p.shader = null
    fun window(x: Float, y: Float, ww: Float, hh: Float, accent: Int) {
        p.color = Color.parseColor("#20242C")
        c.drawRoundRect(x, y, x + ww, y + hh, 10f, 10f, p)
        p.color = Color.parseColor("#2B303A")
        c.drawRoundRect(x, y, x + ww, y + 34f, 10f, 10f, p)
        c.drawRect(x, y + 24f, x + ww, y + 34f, p)
        p.color = accent
        c.drawCircle(x + 20f, y + 17f, 6f, p)
        p.color = Color.parseColor("#3A4150")
        var ly = y + 60f
        var i = 0
        while (ly < y + hh - 20f) {
            c.drawRoundRect(x + 20f, ly, x + 20f + (ww - 40f) * (0.45f + 0.5f * ((i * 37) % 10) / 10f), ly + 12f, 6f, 6f, p)
            ly += 28f
            i++
        }
    }
    window(w * 0.05f, h * 0.08f, w * 0.42f, h * 0.72f, Color.parseColor("#5865F2"))
    window(w * 0.52f, h * 0.12f, w * 0.43f, h * 0.55f, Color.parseColor("#1DB954"))
    p.color = Color.parseColor("#E6141821")
    c.drawRect(0f, h - 48f, w.toFloat(), h.toFloat(), p)
    p.color = Color.parseColor("#5B93FF")
    for (i in 0 until 6) c.drawRoundRect(w / 2f - 150f + i * 52f, h - 38f, w / 2f - 122f + i * 52f, h - 10f, 6f, 6f, p)
    return b
}
