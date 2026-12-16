package com.deskbuddy.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface

// Cockpit palette
val BG: Int = Color.parseColor("#040507")
val TEXT: Int = Color.parseColor("#EEF2F8")
val DIM: Int = Color.parseColor("#7A8597")
val FAINT: Int = Color.parseColor("#3A4354")
val EDGE: Int = Color.parseColor("#1A2130")
val LAPIZ: Int = Color.parseColor("#2B63D9")
val BLUE: Int = Color.parseColor("#5B93FF")
val GLOW: Int = Color.argb(140, 56, 116, 255)
val RED: Int = Color.parseColor("#E5303A")
val TICK: Int = Color.parseColor("#9AA6BA")
val HUB: Int = Color.parseColor("#0D121B")
val HUB_EDGE: Int = Color.parseColor("#2A3447")

// Kept for older code paths
val ACCENT: Int = BLUE
val GREEN: Int = BLUE
val PINK: Int = BLUE
val MUTED: Int = DIM
val CARD: Int = EDGE

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

/** Rajdhani for numbers, Barlow Semi Condensed for text (both SIL OFL, bundled in res/font). */
object Fonts {
    lateinit var num: Typeface      // Rajdhani 500
    lateinit var numSemi: Typeface  // Rajdhani 600
    lateinit var numBold: Typeface  // Rajdhani 700
    lateinit var text: Typeface     // Barlow 400
    lateinit var textMed: Typeface  // Barlow 500
    lateinit var textSemi: Typeface // Barlow 600
    lateinit var textBold: Typeface // Barlow 700

    fun init(ctx: Context) {
        if (::num.isInitialized) return
        val r = ctx.resources
        num = r.getFont(R.font.rajdhani_medium)
        numSemi = r.getFont(R.font.rajdhani_semibold)
        numBold = r.getFont(R.font.rajdhani_bold)
        text = r.getFont(R.font.barlow_regular)
        textMed = r.getFont(R.font.barlow_medium)
        textSemi = r.getFont(R.font.barlow_semibold)
        textBold = r.getFont(R.font.barlow_bold)
    }
}

/** All saved settings, stored on the phone. */
class Prefs(ctx: Context) {
    private val p: SharedPreferences =
        ctx.getSharedPreferences("deskbuddy", Context.MODE_PRIVATE)

    var city: String
        get() = p.getString("city", "") ?: ""
        set(v) {
            if (v != city) {
                // New city: forget the old coordinates so they get looked up again
                p.edit().putString("city", v).remove("lat").remove("lon").remove("place").apply()
            }
        }

    var lat: Double?
        get() = p.getString("lat", null)?.toDoubleOrNull()
        set(v) = p.edit().putString("lat", v?.toString()).apply()

    var lon: Double?
        get() = p.getString("lon", null)?.toDoubleOrNull()
        set(v) = p.edit().putString("lon", v?.toString()).apply()

    var placeName: String
        get() = p.getString("place", "") ?: ""
        set(v) = p.edit().putString("place", v).apply()

    var fahrenheit: Boolean
        get() = p.getBoolean("fahrenheit", true)
        set(v) = p.edit().putBoolean("fahrenheit", v).apply()

    var pcAddress: String
        get() = p.getString("pc", "") ?: ""
        set(v) = p.edit().putString("pc", v).apply()

    var pcCode: String
        get() = p.getString("code", "") ?: ""
        set(v) = p.edit().putString("code", v).apply()

    var focusMin: Int
        get() = p.getInt("focus", 25)
        set(v) = p.edit().putInt("focus", v).apply()

    var breakMin: Int
        get() = p.getInt("break", 5)
        set(v) = p.edit().putInt("break", v).apply()

    var nightDim: Boolean
        get() = p.getBoolean("nightDim", true)
        set(v) = p.edit().putBoolean("nightDim", v).apply()

    /** Which PC monitor the SCREEN tab shows; -1 = automatic (the virtual monitor). */
    var screenMonitor: Int
        get() = p.getInt("screenMonitor", -1)
        set(v) = p.edit().putInt("screenMonitor", v).apply()

    var lastPage: Int
        get() = p.getInt("page", 0)
        set(v) = p.edit().putInt("page", v).apply()
}
