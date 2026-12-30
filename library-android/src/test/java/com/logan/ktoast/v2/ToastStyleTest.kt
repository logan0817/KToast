package com.logan.ktoast.v2

import com.logan.ktoast.*
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.*
import org.junit.Test

class ToastStyleTest {
    @Test fun presetSnapshotAndOverridesAreIndependent() {
        lateinit var mutable: StyleOptions
        val preset = toastPreset {
            type = ToastType.ERROR
            key = "network"
            delivery = Delivery.Dedupe(3.seconds)
            position = ToastPosition.TOP
            duration = 5.seconds
            avoidIme = true
            style { mutable = this; backgroundColor = 12; icon = 34 }
        }
        mutable.backgroundColor = 0
        val a = toastSpec("network", preset) {
            description = "detail"
            duration = 1.seconds
            style { hideIcon() }
            style { cornerRadiusDp = 4f }
        }
        val b = toastSpec(123, preset)
        assertEquals(12, a.presetStyle?.backgroundColor)
        assertEquals(0, a.style?.icon)
        assertEquals(4f, a.style?.cornerRadiusDp)
        assertEquals(1000L, a.durationMillis)
        assertEquals(ToastType.ERROR, b.type)
        assertEquals(ToastPosition.TOP, b.position)
        assertEquals(5000L, b.durationMillis)
        assertEquals(34, b.presetStyle?.icon)
        assertNull(b.description)
        assertTrue(b.avoidIme)
        assertNull(b.style)
        val h = Fixture()
        val handle = h.sender.show("network", preset)
        assertEquals(ToastEndReason.DUPLICATE, h.sender.show(123, preset).result?.reason)
        handle.cancel()
        h.assertEmpty()
    }

    @Test fun themeCapturedBeforeDslAndWhileWaiting() {
        val h = Fixture()
        val first = toastTheme { defaults { textColor = 17 } }
        h.runtime.theme = first
        h.sender.info("old") { delay = 100.milliseconds; h.runtime.theme = ToastTheme.Default }
        h.advance(100)
        assertSame(first, h.lastTheme)
        h.sender.info("new")
        assertSame(ToastTheme.Default, h.lastTheme)
        h.sender.cancelAll()
        h.assertEmpty()
    }

    @Test fun accessibilityDurationAndAsyncReleaseProtectTheNextSession() {
        val h = Fixture()
        h.recommendedMillis = 3500
        lateinit var done: () -> Unit
        h.onExit = { done = it }
        val first = h.sender.show("a")
        val next = h.sender.show("b") { delivery = Delivery.Queue }
        h.advance(3499)
        assertEquals(0, h.releases)
        h.advance(1)
        assertEquals(1, h.releases)
        assertFalse(first.isFinished)
        assertEquals(ToastState.PENDING, next.state)
        done()
        assertEquals(ToastEndReason.COMPLETED, first.result?.reason)
        assertEquals(ToastState.SHOWING, next.state)
        h.onExit = null
        h.sender.cancelAll()
        h.assertEmpty()
    }

    @Test fun invalidGeometryRejectedBeforeReplacingAVisibleMessage() {
        val h = Fixture()
        val old = h.sender.info("original")
        assertThrows(IllegalArgumentException::class.java) { h.sender.info("x") { style { maxWidthRatio = Float.NaN } } }
        assertThrows(IllegalArgumentException::class.java) { h.sender.show("x") { style { iconSizeDp = -1f } } }
        assertThrows(IllegalArgumentException::class.java) { h.sender.success("x") { offsetYDp = Float.POSITIVE_INFINITY } }
        assertEquals(ToastState.SHOWING, old.state)
        old.cancel()
        h.assertEmpty()
    }
}
