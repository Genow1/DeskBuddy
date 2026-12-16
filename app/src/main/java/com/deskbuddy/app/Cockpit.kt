package com.deskbuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.util.Date
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Carbon-fibre weave with a soft Lapiz Blue glow rising from the bottom edge. */
class CarbonDrawable(density: Float) : Drawable() {
    private val weave = Paint()
    private val glow = Paint()

    init {
        val s = max(2, (3f * density).toInt())
        val bmp = Bitmap.createBitmap(s * 2, s * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.parseColor("#08090C"))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val gap = density * 0.4f
        p.shader = LinearGradient(0f, 0f, s.toFloat(), s.toFloat(),
            Color.parseColor("#13161E"), Color.parseColor("#0D1015"), Shader.TileMode.CLAMP)
        c.drawRect(gap, gap, s - gap, s - gap, p)
        p.shader = LinearGradient(s.toFloat(), s.toFloat(), 2f * s, 2f * s,
            Color.parseColor("#13161E"), Color.parseColor("#0D1015"), Shader.TileMode.CLAMP)
        c.drawRect(s + gap, s + gap, 2 * s - gap, 2 * s - gap, p)
        p.shader = null
        p.color = Color.parseColor("#0A0B0F")
        c.drawRect(s + gap, gap, 2 * s - gap, s - gap, p)
        c.drawRect(gap, s + gap, s - gap, 2 * s - gap, p)
        weave.shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setRotate(45f) })
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w > 0f && h > 0f) {
            glow.shader = RadialGradient(w / 2f, h * 1.05f, max(w, h) * 0.75f,
                intArrayOf(Color.argb(41, 43, 99, 217), Color.argb(14, 43, 99, 217), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
    }

    override fun draw(canvas: Canvas) {
        canvas.drawColor(BG)
        canvas.drawRect(bounds, weave)
        canvas.drawRect(bounds, glow)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Instrument-cluster panel: translucent gradient, thin edge, inner highlight and a glowing top line. */
open class Panel(ctx: Context, glow: Boolean = false) : FrameLayout(ctx) {
    var glowBorder: Boolean = glow
        set(v) {
            field = v
            invalidate()
        }
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
    }
    private val highlight = Paint().apply { color = Color.argb(14, 255, 255, 255); strokeWidth = d }
    private val topLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = d }
    private val rect = RectF()

    init {
        setWillNotDraw(false)
        val p = (12 * d).toInt()
        setPadding(p, p, p, p)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
            Color.argb(214, 18, 23, 33), Color.argb(219, 8, 10, 15), Shader.TileMode.CLAMP)
        val b = Color.argb(140, 91, 147, 255)
        topLine.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.TRANSPARENT, b, b, Color.TRANSPARENT), floatArrayOf(0f, 0.3f, 0.7f, 1f),
            Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val r = 6f * d
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(d / 2f, d / 2f, w - d / 2f, h - d / 2f)
        canvas.drawRoundRect(rect, r, r, fill)
        if (glowBorder) {
            border.color = LAPIZ
            border.setShadowLayer(6f * d, 0f, 0f, GLOW)
        } else {
            border.color = EDGE
            border.clearShadowLayer()
        }
        canvas.drawRoundRect(rect, r, r, border)
        canvas.drawLine(r, 1.5f * d, w - r, 1.5f * d, highlight)
        topLine.setShadowLayer(4f * d, 0f, 0f, GLOW)
        canvas.drawLine(r, d / 2f, w - r, d / 2f, topLine)
        super.onDraw(canvas)
    }
}

/** Small uppercase label with a glowing blue bar in front: "▬ NOW PLAYING". */
class SectionLabel(ctx: Context, label: String) : View(ctx) {
    var label: String = label.uppercase()
        set(v) {
            field = v.uppercase()
            invalidate()
        }
    private val d = ctx.resources.displayMetrics.density
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLUE
        setShadowLayer(4f * d, 0f, 0f, GLOW)
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM
        typeface = Fonts.textSemi
        textSize = 11f * ctx.resources.displayMetrics.scaledDensity
        letterSpacing = 0.16f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (18 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        canvas.drawRect(0f, cy - d, 10f * d, cy + d, bar)
        canvas.drawText(label, 16f * d, cy - (txt.ascent() + txt.descent()) / 2f, txt)
    }
}

/** Top bar: outside temperature, time, LINK light. Tap the right end for settings. */
class TopBar(ctx: Context) : View(ctx) {
    var outTemp: String = "--"
        set(v) {
            field = v
            invalidate()
        }
    /** null = no PC set up, true = connected, false = disconnected */
    var linked: Boolean? = null
        set(v) {
            field = v
            invalidate()
        }
    var onSettings: (() -> Unit)? = null

    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM; typeface = Fonts.textSemi; textSize = 11f * sd; letterSpacing = 0.14f
    }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT; typeface = Fonts.numSemi; textSize = 15f * sd
    }
    private val time = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT; typeface = Fonts.numSemi; textSize = 16f * sd; textAlign = Paint.Align.CENTER
        letterSpacing = 0.04f
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM; style = Paint.Style.STROKE; strokeWidth = 1.5f * d
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = d }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (30 * d).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        line.shader = LinearGradient(0f, 0f, w.toFloat(), 0f,
            intArrayOf(Color.TRANSPARENT, BLUE, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        line.setShadowLayer(4f * d, 0f, 0f, GLOW)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val barH = 26f * d
        val cy = barH / 2f
        val pad = 14f * d
        fun base(p: Paint) = cy - (p.ascent() + p.descent()) / 2f

        canvas.drawText("OUT", pad, base(dim), dim)
        canvas.drawText(outTemp, pad + dim.measureText("OUT ") + 3f * d, base(num), num)

        val now = Date()
        val t = DateFormat.format(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", now).toString()
        canvas.drawText(t, w / 2f, base(time), time)

        // settings gear (tap target is the right end of the bar)
        val gx = w - pad - 6f * d
        canvas.drawCircle(gx, cy, 4f * d, gear)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val x1 = gx + (5.5f * d) * cos(a).toFloat()
            val y1 = cy + (5.5f * d) * sin(a).toFloat()
            val x2 = gx + (7.5f * d) * cos(a).toFloat()
            val y2 = cy + (7.5f * d) * sin(a).toFloat()
            canvas.drawLine(x1, y1, x2, y2, gear)
        }

        val dx = gx - 22f * d
        when (linked) {
            true -> {
                dot.color = BLUE
                dot.setShadowLayer(5f * d, 0f, 0f, GLOW)
            }
            false -> {
                dot.color = RED
                dot.setShadowLayer(5f * d, 0f, 0f, Color.argb(150, 229, 48, 58))
            }
            null -> {
                dot.color = FAINT
                dot.clearShadowLayer()
            }
        }
        canvas.drawCircle(dx, cy, 3.5f * d, dot)
        dim.textAlign = Paint.Align.RIGHT
        canvas.drawText("LINK", dx - 9f * d, base(dim), dim)
        dim.textAlign = Paint.Align.LEFT

        canvas.drawLine(0f, barH + 2f * d, w, barH + 2f * d, line)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP && e.x > width - 56f * d) {
            onSettings?.invoke()
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** Drive-mode style tabs with a glowing underline under the active one. */
class TabBar(ctx: Context, private val tabs: List<String>) : View(ctx) {
    var active = 0
        set(v) {
            field = v
            invalidate()
        }
    var onSelect: ((Int) -> Unit)? = null

    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.textBold; textSize = 13f * sd; letterSpacing = 0.18f
        textAlign = Paint.Align.CENTER
    }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLUE
        setShadowLayer(5f * d, 0f, 0f, GLOW)
    }

    private fun cell(): Float = min(width / tabs.size.toFloat(), 120f * d)
    private fun left(): Float = (width - cell() * tabs.size) / 2f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), (40 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cw = cell()
        val x0 = left()
        val cy = height / 2f - 2f * d
        // shrink the labels if they don't fit (e.g. 7 tabs in portrait)
        txt.textSize = 13f * sd
        txt.letterSpacing = 0.18f
        val widest = tabs.maxOf { txt.measureText(it) }
        if (widest > cw - 10f * d) {
            txt.letterSpacing = 0.08f
            val w2 = tabs.maxOf { txt.measureText(it) }
            if (w2 > cw - 6f * d) txt.textSize = txt.textSize * (cw - 6f * d) / w2
        }
        for ((i, t) in tabs.withIndex()) {
            val cx = x0 + cw * i + cw / 2f
            txt.color = if (i == active) TEXT else DIM
            canvas.drawText(t, cx, cy - (txt.ascent() + txt.descent()) / 2f, txt)
            if (i == active) {
                val half = txt.measureText(t) / 2f
                val y = cy + 11f * d
                canvas.drawRect(cx - half, y, cx + half, y + 2f * d, under)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val i = ((e.x - left()) / cell()).toInt()
            if (i in tabs.indices) onSelect?.invoke(i)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

enum class Glyph { MINUS, PLUS, PREV, NEXT, PLAY, PAUSE, SPEAKER, MUTED, EXPAND, COLLAPSE }

/** Vector icon button. The hero version (play/pause) has a blue border, fill and glow. */
class IconButton(ctx: Context, glyph: Glyph, private val hero: Boolean = false) : View(ctx) {
    var glyph: Glyph = glyph
        set(v) {
            field = v
            invalidate()
        }
    var tint: Int = TEXT
        set(v) {
            field = v
            invalidate()
        }
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var pressedNow = false

    init {
        isClickable = true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressedNow = true; invalidate() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { pressedNow = false; invalidate() }
        }
        return super.onTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        if (hero) {
            val bw = min(w, 56f * d)
            val bh = min(h, 44f * d)
            rect.set(cx - bw / 2f + d, cy - bh / 2f + d, cx + bw / 2f - d, cy + bh / 2f - d)
            bg.style = Paint.Style.FILL
            bg.color = Color.argb(if (pressedNow) 90 else 46, 43, 99, 217)
            bg.setShadowLayer(8f * d, 0f, 0f, GLOW)
            c.drawRoundRect(rect, 6f * d, 6f * d, bg)
            bg.clearShadowLayer()
            bg.style = Paint.Style.STROKE
            bg.strokeWidth = d
            bg.color = LAPIZ
            c.drawRoundRect(rect, 6f * d, 6f * d, bg)
        } else if (pressedNow) {
            bg.style = Paint.Style.FILL
            bg.clearShadowLayer()
            bg.color = Color.argb(40, 91, 147, 255)
            val r = min(w, h) / 2f - d
            c.drawCircle(cx, cy, r, bg)
        }
        val s = min(w, h) * (if (hero) 0.22f else 0.26f)
        val col = if (hero) TEXT else tint
        fill.color = col
        stroke.color = col
        stroke.strokeWidth = 2f * d
        path.reset()
        when (glyph) {
            Glyph.MINUS -> c.drawLine(cx - s * 0.7f, cy, cx + s * 0.7f, cy, stroke)
            Glyph.PLUS -> {
                c.drawLine(cx - s * 0.7f, cy, cx + s * 0.7f, cy, stroke)
                c.drawLine(cx, cy - s * 0.7f, cx, cy + s * 0.7f, stroke)
            }
            Glyph.PLAY -> {
                path.moveTo(cx - s * 0.55f, cy - s * 0.8f)
                path.lineTo(cx + s * 0.85f, cy)
                path.lineTo(cx - s * 0.55f, cy + s * 0.8f)
                path.close()
                c.drawPath(path, fill)
            }
            Glyph.PAUSE -> {
                c.drawRect(cx - s * 0.6f, cy - s * 0.75f, cx - s * 0.18f, cy + s * 0.75f, fill)
                c.drawRect(cx + s * 0.18f, cy - s * 0.75f, cx + s * 0.6f, cy + s * 0.75f, fill)
            }
            Glyph.NEXT, Glyph.PREV -> {
                val dir = if (glyph == Glyph.NEXT) 1f else -1f
                path.moveTo(cx - dir * s * 0.7f, cy - s * 0.65f)
                path.lineTo(cx + dir * s * 0.35f, cy)
                path.lineTo(cx - dir * s * 0.7f, cy + s * 0.65f)
                path.close()
                c.drawPath(path, fill)
                val bx = cx + dir * s * 0.55f
                c.drawRect(min(bx, bx + dir * s * 0.2f), cy - s * 0.65f, max(bx, bx + dir * s * 0.2f), cy + s * 0.65f, fill)
            }
            Glyph.EXPAND, Glyph.COLLAPSE -> {
                stroke.strokeWidth = 1.8f * d
                val a = s * 0.85f
                val l = s * 0.45f
                val out = glyph == Glyph.EXPAND
                for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) {
                    val cxo = cx + sx * a
                    val cyo = cy + sy * a
                    val dir = if (out) -1f else 1f // corner brackets point out (expand) or in (collapse)
                    val px = if (out) cxo else cx + sx * (a - l)
                    val py = if (out) cyo else cy + sy * (a - l)
                    c.drawLine(px, py, px + dir * sx * l, py, stroke)
                    c.drawLine(px, py, px, py + dir * sy * l, stroke)
                }
            }
            Glyph.SPEAKER, Glyph.MUTED -> {
                path.moveTo(cx - s * 0.9f, cy - s * 0.3f)
                path.lineTo(cx - s * 0.5f, cy - s * 0.3f)
                path.lineTo(cx, cy - s * 0.75f)
                path.lineTo(cx, cy + s * 0.75f)
                path.lineTo(cx - s * 0.5f, cy + s * 0.3f)
                path.lineTo(cx - s * 0.9f, cy + s * 0.3f)
                path.close()
                c.drawPath(path, fill)
                stroke.strokeWidth = 1.5f * d
                if (glyph == Glyph.SPEAKER) {
                    rect.set(cx - s * 0.2f, cy - s * 0.5f, cx + s * 0.5f, cy + s * 0.5f)
                    c.drawArc(rect, -50f, 100f, false, stroke)
                    rect.set(cx - s * 0.35f, cy - s * 0.85f, cx + s * 0.85f, cy + s * 0.85f)
                    c.drawArc(rect, -50f, 100f, false, stroke)
                } else {
                    c.drawLine(cx + s * 0.3f, cy - s * 0.35f, cx + s * 0.95f, cy + s * 0.35f, stroke)
                    c.drawLine(cx + s * 0.3f, cy + s * 0.35f, cx + s * 0.95f, cy - s * 0.35f, stroke)
                }
            }
        }
    }
}

/** Fallback app icon: a small rounded tile with the app's first letter in blue. */
class LetterTile(ctx: Context, letter: String) : View(ctx) {
    private val letter = letter.take(1).uppercase()
    private val d = ctx.resources.displayMetrics.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HUB }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = d; color = EDGE
    }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLUE; typeface = Fonts.numBold; textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    override fun onDraw(c: Canvas) {
        rect.set(d, d, width - d, height - d)
        c.drawRoundRect(rect, 6f * d, 6f * d, bg)
        c.drawRoundRect(rect, 6f * d, 6f * d, edge)
        txt.textSize = height * 0.55f
        c.drawText(letter, width / 2f, height / 2f - (txt.ascent() + txt.descent()) / 2f, txt)
    }
}

/** Placeholder album art: dark square with a music note. */
class NoteDrawable(private val density: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FAINT }
    private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = FAINT; style = Paint.Style.STROKE; strokeWidth = 2.5f * density
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawColor(HUB)
        val u = min(b.width(), b.height()) / 10f
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        canvas.drawOval(cx - 2.2f * u, cy + 1f * u, cx - 0.2f * u, cy + 2.6f * u, p)
        canvas.drawOval(cx + 1.0f * u, cy + 0.4f * u, cx + 3.0f * u, cy + 2.0f * u, p)
        canvas.drawLine(cx - 0.35f * u, cy + 1.8f * u, cx - 0.35f * u, cy - 2.4f * u, s)
        canvas.drawLine(cx + 2.85f * u, cy + 1.2f * u, cx + 2.85f * u, cy - 3.0f * u, s)
        canvas.drawLine(cx - 0.35f * u, cy - 2.4f * u, cx + 2.85f * u, cy - 3.0f * u, s)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** Thin progress bar with a blue gradient fill and glow. */
class ProgressLine(ctx: Context) : View(ctx) {
    var progress = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }
    private val d = ctx.resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EDGE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, LAPIZ, BLUE, Shader.TileMode.CLAMP)
        fill.setShadowLayer(4f * d, 0f, 0f, GLOW)
    }

    override fun onDraw(c: Canvas) {
        val h = 3f * d
        val y = (height - h) / 2f
        rect.set(0f, y, width.toFloat(), y + h)
        c.drawRoundRect(rect, h, h, track)
        if (progress > 0f) {
            rect.set(0f, y, width * progress, y + h)
            c.drawRoundRect(rect, h, h, fill)
        }
    }
}

/** Text button in the cockpit style; hero = blue outline, translucent blue fill. */
fun Context.cockpitButton(label: String, hero: Boolean = false, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = label.uppercase()
        gravity = Gravity.CENTER
        typeface = Fonts.textBold
        textSize = 13f
        letterSpacing = 0.12f
        setTextColor(TEXT)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        background = GradientDrawable().apply {
            cornerRadius = dpf(6f)
            setStroke(dp(1).coerceAtLeast(1), if (hero) LAPIZ else EDGE)
            setColor(if (hero) Color.argb(46, 43, 99, 217) else Color.argb(200, 12, 15, 22))
        }
        if (hero) setShadowLayer(dpf(6f), 0f, 0f, GLOW)
        isClickable = true
        setOnClickListener {
            animate().scaleX(0.95f).scaleY(0.95f).setDuration(60L).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(90L).start()
            }.start()
            onClick()
        }
    }

/** Plain cockpit text: Barlow for words, Rajdhani for numbers. */
fun Context.cText(size: Float, color: Int = TEXT, numbers: Boolean = false, weight: Int = 500,
                  spacing: Float = 0f): TextView = TextView(this).apply {
    textSize = size
    setTextColor(color)
    includeFontPadding = false
    letterSpacing = spacing
    typeface = if (numbers) {
        when {
            weight >= 700 -> Fonts.numBold
            weight >= 600 -> Fonts.numSemi
            else -> Fonts.num
        }
    } else {
        when {
            weight >= 700 -> Fonts.textBold
            weight >= 600 -> Fonts.textSemi
            weight >= 500 -> Fonts.textMed
            else -> Fonts.text
        }
    }
}
