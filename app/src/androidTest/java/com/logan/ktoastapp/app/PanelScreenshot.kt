package com.logan.ktoastapp.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.internal.WindowHost
import java.io.File
import kotlin.math.abs

// 布局坐标可能比合成画面先更新。用当前文字笔画的位置确认截到的是本次展示。
internal fun capturePanel(name: String, window: WindowHost) {
    if (InstrumentationRegistry.getArguments().getString("v2Screenshots") != "true") return
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val deadline = SystemClock.uptimeMillis() + 10_000
    do {
        var samples = emptyList<Glyphs>()
        instrumentation.runOnMainSync {
            val ui = checkNotNull(window.content)
            if (!ui.content.isLayoutRequested && ui.title.isLaidOut) {
                samples = listOfNotNull(ui.title, ui.percentLabel?.takeIf { it.isShown }).map(::Glyphs)
            }
        }
        if (samples.isNotEmpty()) {
            val screen = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                if (samples.all { it.matches(screen) }) {
                    File(instrumentation.targetContext.filesDir, "v2-$name.png").outputStream().use {
                        check(screen.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    return
                }
            } finally { screen.recycle() }
        }
        SystemClock.sleep(40)
    } while (SystemClock.uptimeMillis() < deadline)
    throw AssertionError("Screen did not show the current panel at its measured position: $name")
}

private class Glyphs(label: TextView) {
    private val color = label.currentTextColor
    private val points = ArrayList<Pair<Int, Int>>()

    init {
        val origin = IntArray(2)
        label.getLocationOnScreen(origin)
        val mask = Bitmap.createBitmap(label.width, label.height, Bitmap.Config.ARGB_8888)
        try {
            label.draw(Canvas(mask))
            for (y in 0 until mask.height step 2) {
                for (x in 0 until mask.width step 2) {
                    if (Color.alpha(mask.getPixel(x, y)) >= 220) points.add(origin[0] + x to origin[1] + y)
                }
            }
        } finally { mask.recycle() }
    }

    fun matches(screen: Bitmap): Boolean {
        // 允许硬件和软件文字栅格化在边缘处存在差异，每个标签都要单独匹配。
        val hits = points.count { (x, y) ->
            if (x !in 0 until screen.width || y !in 0 until screen.height) return@count false
            val actual = screen.getPixel(x, y)
            abs(Color.red(actual) - Color.red(color)) <= 48 &&
                abs(Color.green(actual) - Color.green(color)) <= 48 &&
                abs(Color.blue(actual) - Color.blue(color)) <= 48
        }
        return points.isNotEmpty() && hits * 5 >= points.size * 4
    }
}
