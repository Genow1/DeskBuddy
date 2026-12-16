package com.deskbuddy.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

/** Renders every screen in demo mode as PNG files in build/screenshots (sized like a Galaxy A42: 1600x720). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreenshotTest {
    private val names = listOf("pet", "home", "mixer", "stats", "focus", "pc", "screen")

    private fun shoot(qualifiers: String, prefix: String, wPx: Int, hPx: Int) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val out = File("build/screenshots").apply { mkdirs() }
        for (i in names.indices) {
            val intent = Intent(ApplicationProvider.getApplicationContext(), MainActivity::class.java)
                .putExtra("demo", true)
                .putExtra("page", i)
            val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1500))
            val root = controller.get().window.decorView
            if (root.width != wPx || root.height != hPx) {
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, wPx, hPx)
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
            }
            val bmp = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            FileOutputStream(File(out, "$prefix-$i-${names[i]}.png")).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun landscape() = shoot("w800dp-h360dp-land-xhdpi", "landscape", 1600, 720)

    @Test
    fun portrait() = shoot("w360dp-h800dp-port-xhdpi", "portrait", 720, 1600)
}
