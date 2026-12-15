package com.deskbuddy.app

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

val ACCENT: Int = Color.parseColor("#39E6FF")
val GREEN: Int = Color.parseColor("#5CF2A0")
val PINK: Int = Color.parseColor("#FF5C8A")
val MUTED: Int = Color.parseColor("#9AA8B0")
val CARD: Int = Color.parseColor("#162026")

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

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

    var lastPage: Int
        get() = p.getInt("page", 0)
        set(v) = p.edit().putInt("page", v).apply()
}
