package com.deskbuddy.app

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

class SettingsActivity : Activity() {

    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        window.decorView.background = CarbonDrawable(resources.displayMetrics.density)
        val p = Prefs(this)

        col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(20), dp(28), dp(40))
        }

        heading("Weather")
        val city = field("City", p.city, "e.g. Denver", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val fahrenheit = switch("Use °F (off = °C)", p.fahrenheit)

        heading("Pomodoro")
        val focus = field("Focus minutes", p.focusMin.toString(), "25", InputType.TYPE_CLASS_NUMBER)
        val brk = field("Break minutes", p.breakMin.toString(), "5", InputType.TYPE_CLASS_NUMBER)

        heading("PC link")
        note("Run the Desk Buddy helper on your PC (start_helper.bat). It prints the address, including the number after the colon, and the pairing code to type here. Stats, now playing, the mixer and the PC buttons all use this link.")
        val pc = field("PC address", p.pcAddress, "e.g. 192.168.1.20:8765", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val code = field("Pairing code", p.pcCode, "6 digits", InputType.TYPE_CLASS_NUMBER)

        heading("Screen")
        val dim = switch("Dim the screen at night (11 pm to 7 am)", p.nightDim)
        note("Tip: in Android Settings > Battery > More battery settings, turn on Protect battery. It keeps an always-plugged-in phone's battery healthy.")

        val save = cockpitButton("Save", hero = true) {
            run {
                p.city = city.text.toString().trim()
                p.fahrenheit = fahrenheit.isChecked
                p.focusMin = (focus.text.toString().toIntOrNull() ?: 25).coerceIn(1, 180)
                p.breakMin = (brk.text.toString().toIntOrNull() ?: 5).coerceIn(1, 60)
                p.pcAddress = pc.text.toString().trim()
                p.pcCode = code.text.toString().trim()
                p.nightDim = dim.isChecked
                finish()
            }
        }
        col.addView(save, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(24) })

        setContentView(ScrollView(this).apply { addView(col) })
    }

    private fun heading(t: String) {
        col.addView(TextView(this).apply {
            text = t.uppercase()
            textSize = 13f
            typeface = Fonts.textBold
            letterSpacing = 0.16f
            setTextColor(BLUE)
            setPadding(0, dp(22), 0, dp(4))
        })
    }

    private fun note(t: String) {
        col.addView(TextView(this).apply {
            text = t
            textSize = 14f
            setTextColor(MUTED)
            setPadding(0, dp(2), 0, dp(6))
        })
    }

    private fun field(label: String, value: String, placeholder: String, type: Int): EditText {
        col.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, dp(10), 0, 0)
        })
        val e = EditText(this).apply {
            setText(value)
            hint = placeholder
            inputType = type
            setSingleLine(true)
        }
        col.addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return e
    }

    @Suppress("UseSwitchCompatOrMaterialCode")
    private fun switch(label: String, checked: Boolean): Switch {
        val s = Switch(this).apply {
            text = label
            textSize = 15f
            isChecked = checked
            setPadding(0, dp(12), 0, dp(12))
        }
        col.addView(s, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return s
    }
}
