package com.deskbuddy.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

private fun httpGet(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 8000
    c.readTimeout = 8000
    try {
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally {
        c.disconnect()
    }
}

/** Weather from Open-Meteo (free, no account or API key needed). */
object Weather {
    data class Now(
        val place: String,
        val temp: Int,
        val code: Int,
        val hi: Int,
        val lo: Int,
        val unit: String
    )

    /** Returns null if no city is set. Throws if the network fails. */
    fun fetch(prefs: Prefs): Now? {
        val city = prefs.city.trim()
        if (city.isEmpty()) return null

        var lat = prefs.lat
        var lon = prefs.lon
        var place = prefs.placeName
        if (lat == null || lon == null) {
            val g = JSONObject(
                httpGet(
                    "https://geocoding-api.open-meteo.com/v1/search?count=1&name=" +
                        URLEncoder.encode(city, "UTF-8")
                )
            )
            val results = g.optJSONArray("results")
            if (results == null || results.length() == 0) {
                throw IllegalStateException("Couldn't find \"$city\"")
            }
            val o = results.getJSONObject(0)
            lat = o.getDouble("latitude")
            lon = o.getDouble("longitude")
            place = o.optString("name", city)
            prefs.lat = lat
            prefs.lon = lon
            prefs.placeName = place
        }

        val unit = if (prefs.fahrenheit) "fahrenheit" else "celsius"
        val j = JSONObject(
            httpGet(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                    "&current=temperature_2m,weather_code" +
                    "&daily=temperature_2m_max,temperature_2m_min" +
                    "&forecast_days=1&timezone=auto&temperature_unit=$unit"
            )
        )
        val cur = j.getJSONObject("current")
        val daily = j.getJSONObject("daily")
        return Now(
            place = place,
            temp = cur.getDouble("temperature_2m").roundToInt(),
            code = cur.getInt("weather_code"),
            hi = daily.getJSONArray("temperature_2m_max").getDouble(0).roundToInt(),
            lo = daily.getJSONArray("temperature_2m_min").getDouble(0).roundToInt(),
            unit = if (prefs.fahrenheit) "°F" else "°C"
        )
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67 -> "Rain"
        in 71..77 -> "Snow"
        in 80..82 -> "Showers"
        85, 86 -> "Snow showers"
        in 95..99 -> "Thunderstorm"
        else -> ""
    }
}

/** Reads upcoming events from the calendars synced to the phone (e.g. Google Calendar). */
object CalendarReader {
    data class Event(val title: String, val begin: Long, val allDay: Boolean)

    /** Returns null if permission hasn't been granted. */
    fun upcoming(ctx: Context, max: Int = 3): List<Event>? {
        if (ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) return null

        val now = System.currentTimeMillis()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now - 12 * 3_600_000L)
        ContentUris.appendId(builder, now + 3 * 24 * 3_600_000L)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY
        )
        val out = mutableListOf<Event>()
        ctx.contentResolver.query(
            builder.build(), projection, null, null,
            CalendarContract.Instances.BEGIN + " ASC"
        )?.use { c ->
            while (c.moveToNext() && out.size < max) {
                if (c.getLong(2) <= now) continue
                out.add(Event(c.getString(0) ?: "(No title)", c.getLong(1), c.getInt(3) == 1))
            }
        }
        return out
    }
}

/** Talks to desk_buddy_helper.py running on your computer. */
object PcClient {
    data class Btn(val id: String, val label: String)

    data class Gpu(val load: Float?, val temp: Float?, val vramUsed: Float?, val vramTotal: Float?, val name: String)
    data class Stats(
        val cpu: Float, val ram: Float, val ramUsed: Float, val ramTotal: Float,
        val netDown: Float, val netUp: Float,
        val disk: Float, val diskUsed: Float, val diskTotal: Float,
        val uptime: Long, val gpu: Gpu?
    )
    data class Media(
        val title: String, val artist: String, val playing: Boolean,
        val pos: Float, val dur: Float, val artId: String, val receivedAt: Long
    )
    data class App(val id: String, val name: String, val vol: Float, val mute: Boolean, val icon: Boolean)
    data class State(
        val stats: Stats?, val media: Media?, val masterVol: Float?, val masterMute: Boolean,
        val apps: List<App>
    )

    private fun JSONObject.f(k: String): Float? =
        if (has(k) && !isNull(k)) optDouble(k).toFloat() else null

    fun state(prefs: Prefs): State {
        val j = JSONObject(String(request(prefs, "/state", "GET")))
        val st = j.optJSONObject("stats")
        val stats = st?.let { o ->
            val g = o.optJSONObject("gpu")
            Stats(
                cpu = o.f("cpu") ?: 0f, ram = o.f("ram") ?: 0f,
                ramUsed = o.f("ramUsed") ?: 0f, ramTotal = o.f("ramTotal") ?: 0f,
                netDown = o.f("netDown") ?: 0f, netUp = o.f("netUp") ?: 0f,
                disk = o.f("disk") ?: 0f, diskUsed = o.f("diskUsed") ?: 0f, diskTotal = o.f("diskTotal") ?: 0f,
                uptime = o.optLong("uptime", 0L),
                gpu = g?.let { Gpu(it.f("load"), it.f("temp"), it.f("vramUsed"), it.f("vramTotal"), it.optString("name", "")) }
            )
        }
        val m = j.optJSONObject("media")
        val media = m?.let {
            Media(it.optString("title", ""), it.optString("artist", ""), it.optBoolean("playing", false),
                it.f("pos") ?: 0f, it.f("dur") ?: 0f, it.optString("artId", ""), System.currentTimeMillis())
        }
        val ms = j.optJSONObject("master")
        val arr = j.optJSONArray("apps")
        val apps = if (arr == null) emptyList() else (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            App(o.getString("id"), o.optString("name", o.getString("id")), o.f("vol") ?: 0f,
                o.optBoolean("mute", false), o.optBoolean("icon", false))
        }
        return State(stats, media, ms?.f("vol"), ms?.optBoolean("mute", false) ?: false, apps)
    }

    fun bytes(prefs: Prefs, path: String): ByteArray? = try {
        request(prefs, path, "GET")
    } catch (e: Exception) {
        null
    }

    fun action(prefs: Prefs, name: String) {
        request(prefs, "/action/$name", "POST")
    }

    fun mixer(prefs: Prefs, id: String, vol: Float? = null, mute: String? = null) {
        var q = "/mixer?id=" + URLEncoder.encode(id, "UTF-8")
        if (vol != null) q += "&vol=" + String.format(java.util.Locale.US, "%.3f", vol)
        if (mute != null) q += "&mute=$mute"
        request(prefs, q, "POST")
    }

    data class Monitor(val index: Int, val name: String, val w: Int, val h: Int,
                       val primary: Boolean, val virtual: Boolean)
    data class ScreenInfo(val ok: Boolean, val monitors: List<Monitor>, val autoIndex: Int?)

    fun screenInfo(prefs: Prefs): ScreenInfo {
        val j = JSONObject(String(request(prefs, "/screen/info", "GET")))
        val arr = j.optJSONArray("monitors")
        val mons = if (arr == null) emptyList() else (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Monitor(o.optInt("index", it), o.optString("name", "Monitor ${it + 1}"), o.optInt("w"), o.optInt("h"),
                o.optBoolean("primary"), o.optBoolean("virtual"))
        }
        val sel = if (j.has("selected") && !j.isNull("selected")) j.optInt("selected") else null
        return ScreenInfo(j.optBoolean("ok", false), mons, sel)
    }

    fun screenInput(prefs: Prefs, type: String, x: Float, y: Float, dy: Float) {
        request(prefs, String.format(java.util.Locale.US, "/screen/input?t=%s&x=%.4f&y=%.4f&dy=%.0f&monitor=%d",
            type, x, y, dy, prefs.screenMonitor), "POST")
    }

    fun buttons(prefs: Prefs): List<Btn> {
        val a = JSONObject(String(request(prefs, "/buttons", "GET"))).getJSONArray("buttons")
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Btn(o.getString("id"), o.getString("label"))
        }
    }

    fun press(prefs: Prefs, id: String) {
        request(prefs, "/press/" + URLEncoder.encode(id, "UTF-8"), "POST")
    }

    private fun request(prefs: Prefs, path: String, method: String): ByteArray {
        var base = prefs.pcAddress.trim().trimEnd('/')
        if (base.isEmpty()) throw IllegalStateException("Tap the gear and enter your PC's address")
        if (!base.startsWith("http")) base = "http://$base"
        if (!base.substringAfter("://").contains(":")) base += ":8765"

        val c = URL(base + path).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 2500
        c.readTimeout = 4000
        c.setRequestProperty("X-Pair-Code", prefs.pcCode.trim())
        try {
            if (method == "POST") {
                c.doOutput = true
                c.outputStream.use { it.write(ByteArray(0)) }
            }
            val code = c.responseCode
            if (code == 401) throw IllegalStateException("Wrong pairing code. Check settings.")
            if (code != 200) throw IllegalStateException("PC helper error ($code)")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }
}
