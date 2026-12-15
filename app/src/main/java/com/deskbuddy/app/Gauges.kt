package com.deskbuddy.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Tachometer: 250° sweep (-125°..+125°, 0° = straight up), 0-100 % shown as 0-10,
 * redline from 85 %, glowing progress arc and an animated needle with a little overshoot.
 */
class GaugeView(ctx: Context, private val label: String) : View(ctx) {
    var sub: String = ""
        set(v) {
            field = v
            invalidate()
        }
    private var target = 0f
    private var shown = 0f
    private var hasValue = false
    private var anim: ValueAnimator? = null

    fun setValue(v: Float?) {
        if (v == null) {
            hasValue = false
            animateTo(0f)
            return
        }
        hasValue = true
        val t = v.coerceIn(0f, 100f)
        if (t == target && anim?.isRunning == true) return
        target = t
        animateTo(t)
    }

    private fun animateTo(t: Float) {
        anim?.cancel()
        anim = ValueAnimator.ofFloat(shown, t).apply {
            duration = 700L
            interpolator = OvershootInterpolator(1.3f)
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private val sd = ctx.resources.displayMetrics.scaledDensity / ctx.resources.displayMetrics.density
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.BUTT }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.numSemi; textAlign = Paint.Align.CENTER
    }
    private val needle = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hub = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val oval = RectF()
    private val path = Path()

    init {
        face.shader = RadialGradient(100f, 100f, 96f,
            intArrayOf(Color.parseColor("#16203A"), Color.argb(90, 22, 32, 58), Color.TRANSPARENT),
            floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
    }

    private fun canvasAngle(theta: Float) = theta - 90f
    private fun theta(pct: Float) = -125f + 250f * pct / 100f

    override fun onDraw(c: Canvas) {
        val vw = 200f
        val vh = 196f
        val s = min(width / vw, height / vh)
        if (s <= 0f) return
        c.save()
        c.translate((width - vw * s) / 2f, (height - vh * s) / 2f)
        c.scale(s, s)
        val cx = 100f
        val cy = 100f

        c.drawCircle(cx, cy, 96f, face)

        // outer ring: dark track, red redline arc, blue progress arc
        val rArc = 90f
        oval.set(cx - rArc, cy - rArc, cx + rArc, cy + rArc)
        arc.strokeWidth = 2.5f
        arc.clearShadowLayer()
        arc.color = EDGE
        c.drawArc(oval, canvasAngle(-125f), 212.5f, false, arc)
        arc.color = RED
        arc.alpha = 200
        c.drawArc(oval, canvasAngle(theta(85f)), 37.5f, false, arc)
        arc.alpha = 255
        if (hasValue && shown > 0.2f) {
            val p = shown.coerceIn(0f, 100f)
            arc.strokeWidth = 3.2f
            arc.color = if (target >= 85f) RED else BLUE
            arc.setShadowLayer(5f, 0f, 0f, if (target >= 85f) Color.argb(160, 229, 48, 58) else GLOW)
            c.drawArc(oval, canvasAngle(-125f), 250f * p / 100f, false, arc)
            arc.clearShadowLayer()
        }

        // ticks every 2.5 %
        val rOut = 84f
        for (i in 0..40) {
            val pct = i * 2.5f
            val major = i % 4 == 0
            val medium = i % 2 == 0
            val len = if (major) 12f else if (medium) 8f else 5f
            tick.strokeWidth = if (major) 2.2f else if (medium) 1.6f else 1.1f
            tick.color = if (pct >= 85f) RED else TICK
            tick.alpha = if (major || medium) 255 else 140
            val a = Math.toRadians(theta(pct).toDouble())
            val sx = sin(a).toFloat()
            val cyy = cos(a).toFloat()
            c.drawLine(cx + sx * rOut, cy - cyy * rOut, cx + sx * (rOut - len), cy - cyy * (rOut - len), tick)
        }

        // numbers 0-10 inside the ring
        num.textSize = 13f
        for (n in 0..10) {
            val a = Math.toRadians(theta(n * 10f).toDouble())
            val r = 61f
            num.color = if (n * 10 >= 85) RED else TICK
            val x = cx + sin(a).toFloat() * r
            val y = cy - cos(a).toFloat() * r - (num.ascent() + num.descent()) / 2f
            c.drawText(n.toString(), x, y, num)
        }

        // needle with short dark tail
        c.save()
        c.rotate(theta(shown.coerceIn(-3f, 103f)), cx, cy)
        path.reset()
        path.moveTo(cx - 1.6f, cy + 14f)
        path.lineTo(cx + 1.6f, cy + 14f)
        path.lineTo(cx + 2.2f, cy)
        path.lineTo(cx - 2.2f, cy)
        path.close()
        needle.color = HUB_EDGE
        needle.clearShadowLayer()
        c.drawPath(path, needle)
        path.reset()
        path.moveTo(cx - 2.2f, cy)
        path.lineTo(cx - 0.5f, cy - 78f)
        path.lineTo(cx + 0.5f, cy - 78f)
        path.lineTo(cx + 2.2f, cy)
        path.close()
        needle.color = if (hasValue && target >= 85f) RED else BLUE
        needle.setShadowLayer(4f, 0f, 0f, if (hasValue && target >= 85f) Color.argb(170, 229, 48, 58) else GLOW)
        c.drawPath(path, needle)
        c.restore()

        // hub
        hub.style = Paint.Style.FILL
        hub.color = HUB
        c.drawCircle(cx, cy, 9f, hub)
        hub.style = Paint.Style.STROKE
        hub.strokeWidth = 1.5f
        hub.color = HUB_EDGE
        c.drawCircle(cx, cy, 9f, hub)
        hub.style = Paint.Style.FILL
        hub.color = BLUE
        hub.setShadowLayer(3f, 0f, 0f, GLOW)
        c.drawCircle(cx, cy, 2.5f, hub)
        hub.clearShadowLayer()

        // label, value, sub-line
        txt.typeface = Fonts.textSemi
        txt.textSize = 9f * sd
        txt.letterSpacing = 0.2f
        txt.color = DIM
        c.drawText(label, cx, cy + 28f, txt)
        txt.letterSpacing = 0f
        txt.typeface = Fonts.numBold
        txt.textSize = 34f * sd
        txt.color = TEXT
        c.drawText(if (hasValue) "${target.toInt()}%" else "--", cx, cy + 60f, txt)
        txt.typeface = Fonts.textSemi
        txt.textSize = 11f * sd
        txt.letterSpacing = 0.06f
        txt.color = BLUE
        c.drawText(sub, cx, cy + 78f, txt)
        c.restore()
    }
}

/** Stat panel with a big value, unit, sub-line and a 60-second sparkline behind the bottom half. */
class StatView(ctx: Context, private val title: String) : Panel(ctx) {
    var value = "--"
    var unit = ""
    var sub = ""
    /** Max of the sparkline scale; null = auto-scale (network). */
    var scaleMax: Float? = 100f
    private val history = ArrayDeque<Float>()

    fun push(v: Float?) {
        history.addLast(v ?: 0f)
        while (history.size > 60) history.removeFirst()
        invalidate()
    }

    private val d = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BLUE; setShadowLayer(4f * d, 0f, 0f, GLOW)
    }
    private val lbl = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM; typeface = Fonts.textSemi; textSize = 11f * sd; letterSpacing = 0.16f
    }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TEXT; typeface = Fonts.numBold
    }
    private val unitP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM; typeface = Fonts.numSemi
    }
    private val subP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = DIM; typeface = Fonts.textMed; textSize = 12f * sd
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.6f * d; color = BLUE
        strokeJoin = Paint.Join.ROUND
        setShadowLayer(4f * d, 0f, 0f, GLOW)
    }
    private val area = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        area.shader = LinearGradient(0f, h / 2f, 0f, h.toFloat(),
            Color.argb(80, 91, 147, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = 14f * d

        // sparkline in the bottom half
        if (history.size > 1) {
            val top = h * 0.5f
            val bottom = h - 6f * d
            val mx = scaleMax ?: max(1f, history.maxOrNull() ?: 1f) * 1.15f
            val step = (w - 2f * d) / 59f
            val x0 = w - d - step * (history.size - 1)
            path.reset()
            for ((i, v) in history.withIndex()) {
                val x = x0 + step * i
                val y = bottom - (bottom - top) * (v / mx).coerceIn(0f, 1f)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, line)
            path.lineTo(w - d, bottom)
            path.lineTo(x0, bottom)
            path.close()
            canvas.drawPath(path, area)
        }

        // label
        val ly = pad + 6f * d
        canvas.drawRect(pad, ly - d, pad + 10f * d, ly + d, bar)
        canvas.drawText(title, pad + 16f * d, ly - (lbl.ascent() + lbl.descent()) / 2f, lbl)

        // value + unit
        big.textSize = min(44f * sd, h * 0.24f)
        unitP.textSize = big.textSize * 0.4f
        val vy = ly + 10f * d - big.ascent() * 0.85f
        canvas.drawText(value, pad, vy, big)
        canvas.drawText(unit, pad + big.measureText(value) + 4f * d, vy, unitP)
        canvas.drawText(sub, pad, vy + 18f * d, subP)
    }
}

/**
 * LED-segment fader. Dragging is relative to where the finger lands, so small drags make small
 * changes. Reports values with onChange(value, finished).
 */
class FaderView(ctx: Context, private val master: Boolean) : View(ctx) {
    var value = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }
    var muted = false
        set(v) {
            field = v
            invalidate()
        }
    var onChange: ((Float, Boolean) -> Unit)? = null
    var onTouchStart: (() -> Unit)? = null
    var dragging = false
        private set

    private val d = ctx.resources.displayMetrics.density
    private val seg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0E14") }
    private val rect = RectF()
    private var startY = 0f
    private var startV = 0f

    override fun onDraw(c: Canvas) {
        val fw = min(width.toFloat(), 46f * d)
        val left = (width - fw) / 2f
        rect.set(left, 0f, left + fw, height.toFloat())
        c.drawRoundRect(rect, 3f * d, 3f * d, bg)
        val segH = 5f * d
        val gap = 2f * d
        val inner = 4f * d
        val n = ((height - inner * 2 + gap) / (segH + gap)).toInt().coerceAtLeast(1)
        val lit = Math.round(value * n)
        val on = if (muted) FAINT else if (master) BLUE else LAPIZ
        for (i in 0 until n) {
            val bottom = height - inner - i * (segH + gap)
            rect.set(left + inner, bottom - segH, left + fw - inner, bottom)
            if (i < lit) {
                seg.color = on
                if (!muted) seg.setShadowLayer(4f * d, 0f, 0f, GLOW) else seg.clearShadowLayer()
            } else {
                seg.color = Color.parseColor("#151B26")
                seg.clearShadowLayer()
            }
            c.drawRoundRect(rect, d, d, seg)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onTouchStart?.invoke()
                dragging = true
                startY = e.y
                startV = value
            }
            MotionEvent.ACTION_MOVE -> {
                value = startV + (startY - e.y) / max(1f, height.toFloat())
                onChange?.invoke(value, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                onChange?.invoke(value, true)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** Focus-timer ring in gauge style. */
class RingView(ctx: Context) : View(ctx) {
    var progress = 0f
        set(v) {
            field = v
            invalidate()
        }
    var onBreak = false
        set(v) {
            field = v
            invalidate()
        }
    private val d = ctx.resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = EDGE }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TICK }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val rad = s / 2f - 8f * d
        if (face.shader == null || rad > 0f) {
            face.shader = RadialGradient(cx, cy, rad + 6f * d,
                intArrayOf(Color.parseColor("#16203A"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, rad + 6f * d, face)
        track.strokeWidth = 3f * d
        r.set(cx - rad, cy - rad, cx + rad, cy + rad)
        c.drawArc(r, 0f, 360f, false, track)
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0)
            val major = i % 5 == 0
            val l = if (major) 9f * d else 5f * d
            tick.strokeWidth = if (major) 2f * d else d
            tick.alpha = if (major) 255 else 120
            val ri = rad - 7f * d
            c.drawLine(cx + sin(a).toFloat() * ri, cy - cos(a).toFloat() * ri,
                cx + sin(a).toFloat() * (ri - l), cy - cos(a).toFloat() * (ri - l), tick)
        }
        if (progress > 0f) {
            fg.strokeWidth = 4f * d
            fg.color = if (onBreak) LAPIZ else BLUE
            fg.setShadowLayer(6f * d, 0f, 0f, GLOW)
            c.drawArc(r, -90f, 360f * progress.coerceIn(0f, 1f), false, fg)
        }
    }
}
