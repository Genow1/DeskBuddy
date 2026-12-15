package com.deskbuddy.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** The desk pet: a pair of animated eyes that blink, look around and react to you. */
class PetView(ctx: Context) : View(ctx) {

    enum class Mood { IDLE, HAPPY, SLEEPY, FOCUS, SURPRISED, RELAXED }

    /** Mood decided by the app (night = sleepy, Pomodoro focus = focused...). */
    var baseMood = Mood.IDLE

    /** Small line of text under the eyes (time or timer). */
    var caption = ""

    /** Animate only while visible, to save battery. */
    var active = false
        set(v) {
            field = v
            if (v) postInvalidateOnAnimation()
        }

    private class Heart(val x: Float, val y: Float, val t0: Long)

    private var reactMood: Mood? = null
    private var reactUntil = 0L
    private var wokenUntil = 0L

    private var lookX = 0f
    private var lookY = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var nextLook = 0L
    private var blinkStart = 0L
    private var nextBlink = 0L
    private var bounceStart = -10_000L

    private val hearts = mutableListOf<Heart>()
    private val taps = ArrayDeque<Long>()

    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; alpha = 170 }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val blush = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PINK; alpha = 90 }
    private val heartPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = PINK
        textAlign = Paint.Align.CENTER
    }
    private val zPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ACCENT
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MUTED
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val path = Path()

    private fun now() = System.currentTimeMillis()
    private fun rnd(a: Float, b: Float) = a + Random.nextFloat() * (b - a)

    fun react(m: Mood, ms: Long = 2000L) {
        reactMood = m
        reactUntil = now() + ms
        if (m == Mood.HAPPY) bounceStart = now()
    }

    private fun currentMood(): Mood {
        val t = now()
        val r = reactMood
        if (r != null && t < reactUntil) return r
        if (baseMood == Mood.SLEEPY && t < wokenUntil) return Mood.IDLE
        return baseMood
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN && width > 0 && height > 0) {
            val t = now()
            // Look at your finger
            targetX = ((e.x / width) * 2f - 1f).coerceIn(-1f, 1f)
            targetY = ((e.y / height) * 2f - 1f).coerceIn(-1f, 1f)
            nextLook = t + 1500L

            if (currentMood() == Mood.SLEEPY) {
                react(Mood.SURPRISED, 1200L)
                wokenUntil = t + 20_000L
            } else {
                taps.addLast(t)
                while (taps.isNotEmpty() && t - taps.first() > 2000L) taps.removeFirst()
                if (taps.size >= 6) {
                    react(Mood.SURPRISED, 1200L) // "whoa, too many pokes!"
                    taps.clear()
                } else {
                    react(Mood.HAPPY, 1800L)
                    hearts.add(Heart(e.x, e.y, t))
                }
            }
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(c: Canvas) {
        val t = now()
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawColor(Color.BLACK)
        if (w <= 0f || h <= 0f) return
        val mood = currentMood()

        // Where to look
        if (t > nextLook) {
            if (mood == Mood.SLEEPY) {
                targetX = 0f; targetY = 0.3f
            } else if (mood == Mood.FOCUS) {
                targetX = rnd(-0.2f, 0.2f); targetY = rnd(0.1f, 0.4f) // eyes on the work
            } else {
                targetX = rnd(-0.8f, 0.8f); targetY = rnd(-0.5f, 0.5f)
            }
            nextLook = t + rnd(1200f, 4000f).toLong()
        }
        lookX += (targetX - lookX) * 0.18f
        lookY += (targetY - lookY) * 0.18f

        // Blinking
        if (t > nextBlink) {
            blinkStart = t
            nextBlink = t + rnd(2000f, 6000f).toLong()
        }
        val bp = (t - blinkStart) / 90f
        val open = (if (bp < 1f) 1f - bp else if (bp < 2f) bp - 1f else 1f).coerceIn(0.06f, 1f)

        // Happy hop + gentle breathing
        val bt = (t - bounceStart) / 1000f
        val bounce = if (bt in 0f..0.5f) -sin(bt / 0.5f * PI).toFloat() * h * 0.06f else 0f
        val breathe = sin(t / 1000.0 * 1.3).toFloat() * h * 0.008f

        val eyeW = min(w * 0.16f, h * 0.30f)
        val eyeH = eyeW * 1.3f
        val gap = eyeW * 0.6f
        val cx = w / 2f + lookX * w * 0.07f
        val cy = h * 0.44f + lookY * h * 0.07f + bounce + breathe
        val lx = cx - gap / 2f - eyeW / 2f
        val rx = cx + gap / 2f + eyeW / 2f

        when (mood) {
            Mood.HAPPY -> {
                happyEye(c, lx, cy, eyeW)
                happyEye(c, rx, cy, eyeW)
                c.drawOval(lx - eyeW * 0.55f, cy + eyeW * 0.45f, lx + eyeW * 0.15f, cy + eyeW * 0.75f, blush)
                c.drawOval(rx - eyeW * 0.15f, cy + eyeW * 0.45f, rx + eyeW * 0.55f, cy + eyeW * 0.75f, blush)
            }
            Mood.RELAXED -> {
                happyEye(c, lx, cy, eyeW)
                happyEye(c, rx, cy, eyeW)
            }
            Mood.SLEEPY -> {
                sleepyEye(c, lx, cy, eyeW)
                sleepyEye(c, rx, cy, eyeW)
                for (i in 0..2) {
                    val ph = ((t / 1000f + i * 0.9f) % 2.7f) / 2.7f
                    zPaint.textSize = eyeW * 0.28f * (0.6f + ph)
                    zPaint.alpha = (255 * (1f - ph)).toInt()
                    c.drawText("z", rx + eyeW * 0.7f + ph * eyeW * 0.7f, cy - eyeH * 0.3f - ph * h * 0.25f, zPaint)
                }
            }
            Mood.FOCUS -> {
                eye(c, lx, cy, eyeW, eyeH * 0.75f * open)
                eye(c, rx, cy, eyeW, eyeH * 0.75f * open)
                brow(c, lx, cy, eyeW, eyeH * 0.75f, innerRight = true)
                brow(c, rx, cy, eyeW, eyeH * 0.75f, innerRight = false)
            }
            Mood.SURPRISED -> {
                val s = eyeW * 1.1f
                eye(c, lx, cy, s, s)
                eye(c, rx, cy, s, s)
            }
            Mood.IDLE -> {
                eye(c, lx, cy, eyeW, eyeH * open)
                eye(c, rx, cy, eyeW, eyeH * open)
            }
        }

        // Floating hearts from taps
        hearts.removeAll { t - it.t0 > 1500L }
        for (hrt in hearts) {
            val age = (t - hrt.t0) / 1500f
            heartPaint.textSize = eyeW * 0.4f
            heartPaint.alpha = (255 * (1f - age)).toInt()
            c.drawText("♥", hrt.x, hrt.y - age * h * 0.25f, heartPaint)
        }

        if (caption.isNotEmpty()) {
            captionPaint.textSize = h * 0.065f
            c.drawText(caption, w / 2f, h * 0.9f, captionPaint)
        }

        if (active) postInvalidateOnAnimation()
    }

    private fun eye(c: Canvas, x: Float, y: Float, ew: Float, eh: Float) {
        rect.set(x - ew / 2f, y - eh / 2f, x + ew / 2f, y + eh / 2f)
        val r = min(ew, eh) * 0.32f
        c.drawRoundRect(rect, r, r, eyePaint)
        if (eh > ew * 0.6f) c.drawCircle(x + ew * 0.2f, y - eh * 0.22f, ew * 0.09f, shinePaint)
    }

    private fun happyEye(c: Canvas, x: Float, y: Float, ew: Float) {
        stroke.strokeWidth = ew * 0.17f
        path.reset()
        path.moveTo(x - ew * 0.42f, y + ew * 0.15f)
        path.quadTo(x, y - ew * 0.6f, x + ew * 0.42f, y + ew * 0.15f)
        c.drawPath(path, stroke)
    }

    private fun sleepyEye(c: Canvas, x: Float, y: Float, ew: Float) {
        stroke.strokeWidth = ew * 0.12f
        path.reset()
        path.moveTo(x - ew * 0.4f, y)
        path.quadTo(x, y + ew * 0.3f, x + ew * 0.4f, y)
        c.drawPath(path, stroke)
    }

    /** Slanted "determined" eyelid cut out of the top inner corner. */
    private fun brow(c: Canvas, x: Float, y: Float, ew: Float, eh: Float, innerRight: Boolean) {
        val top = y - eh / 2f - 4f
        val l = x - ew / 2f - 4f
        val r = x + ew / 2f + 4f
        path.reset()
        path.moveTo(l, top)
        path.lineTo(r, top)
        if (innerRight) {
            path.lineTo(r, top + eh * 0.42f)
        } else {
            path.lineTo(r, top)
            path.lineTo(l, top + eh * 0.42f)
        }
        path.close()
        c.drawPath(path, bgPaint)
    }
}

/** Progress ring for the Pomodoro timer. */
class RingView(ctx: Context) : View(ctx) {
    var progress = 0f
        set(v) {
            field = v
            invalidate()
        }
    var ringColor = ACCENT
        set(v) {
            field = v
            fg.color = v
            invalidate()
        }

    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = CARD
    }
    private val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = ACCENT
    }
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        val sw = s * 0.06f
        track.strokeWidth = sw
        fg.strokeWidth = sw
        r.set((width - s) / 2f + sw, (height - s) / 2f + sw, (width + s) / 2f - sw, (height + s) / 2f - sw)
        c.drawArc(r, 0f, 360f, false, track)
        if (progress > 0f) c.drawArc(r, -90f, 360f * progress.coerceIn(0f, 1f), false, fg)
    }
}
