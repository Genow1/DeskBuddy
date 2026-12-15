package com.deskbuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** One mixer channel: icon, name, value, LED fader, and -, mute, + buttons. */
class ChannelView(
    ctx: Context,
    val id: String,
    name: String,
    val master: Boolean,
    private val send: (id: String, vol: Float?, mute: String?) -> Unit
) : Panel(ctx, master) {

    private val iconBox = FrameLayout(ctx)
    private val valueText: TextView
    val fader = FaderView(ctx, master)
    private val muteBtn = IconButton(ctx, Glyph.SPEAKER)
    private var vol = 0f
    private var muted = false
    private var lastTouch = 0L
    private var lastSent = 0L

    private fun now() = System.currentTimeMillis()

    init {
        setPadding(ctx.dp(8), ctx.dp(12), ctx.dp(8), ctx.dp(8))
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        if (master) {
            iconBox.addView(IconButton(ctx, Glyph.SPEAKER).apply {
                tint = BLUE
                isClickable = false
            }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        } else {
            iconBox.addView(LetterTile(ctx, name), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        col.addView(iconBox, LinearLayout.LayoutParams(ctx.dp(30), ctx.dp(30)))

        val nameText = ctx.cText(11f, if (master) TEXT else DIM, weight = 600, spacing = 0.1f).apply {
            text = (if (master) "Master" else name).uppercase()
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        col.addView(nameText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ctx.dp(6) })

        valueText = ctx.cText(20f, TEXT, numbers = true, weight = 600).apply { gravity = Gravity.CENTER }
        col.addView(valueText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ctx.dp(3) })

        col.addView(fader, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply {
            topMargin = ctx.dp(8)
            bottomMargin = ctx.dp(8)
        })

        val minus = IconButton(ctx, Glyph.MINUS).apply { tint = DIM }
        val plus = IconButton(ctx, Glyph.PLUS).apply { tint = DIM }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(minus, LinearLayout.LayoutParams(0, ctx.dp(30), 1f))
        row.addView(muteBtn, LinearLayout.LayoutParams(0, ctx.dp(30), 1f))
        row.addView(plus, LinearLayout.LayoutParams(0, ctx.dp(30), 1f))
        col.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        fader.onTouchStart = { lastTouch = now() }
        fader.onChange = { v, finished ->
            lastTouch = now()
            vol = v
            render()
            val t = now()
            if (finished || t - lastSent > 80L) {
                lastSent = t
                send(id, v, null)
            }
        }
        minus.setOnClickListener { step(-0.01f) }
        plus.setOnClickListener { step(0.01f) }
        muteBtn.setOnClickListener {
            lastTouch = now()
            muted = !muted
            render()
            send(id, null, if (muted) "1" else "0")
        }
        render()
    }

    private fun step(delta: Float) {
        lastTouch = now()
        vol = (vol + delta).coerceIn(0f, 1f)
        render()
        send(id, vol, null)
    }

    /** New values from the PC; ignored for 1.5 s after you touch this channel so it doesn't fight you. */
    fun update(v: Float, m: Boolean) {
        if (fader.dragging || now() - lastTouch < 1500L) return
        vol = v
        muted = m
        render()
    }

    fun setIcon(b: Bitmap) {
        if (master) return
        iconBox.removeAllViews()
        iconBox.addView(ImageView(context).apply {
            setImageBitmap(b)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun render() {
        fader.value = vol
        fader.muted = muted
        valueText.text = if (muted) "MUTE" else "${(vol * 100).roundToInt()}"
        valueText.setTextColor(if (muted) RED else TEXT)
        muteBtn.glyph = if (muted) Glyph.MUTED else Glyph.SPEAKER
        muteBtn.tint = if (muted) RED else DIM
    }
}
