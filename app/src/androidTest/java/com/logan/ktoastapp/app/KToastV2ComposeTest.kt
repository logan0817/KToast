package com.logan.ktoastapp.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalSavedStateRegistryOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.logan.ktoast.*
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.compose.ComposeToastScope
import com.logan.ktoast.compose.ToastContent
import com.logan.ktoast.compose.rememberToastScope
import com.logan.ktoast.internal.AndroidToastRuntime
import com.logan.ktoastapp.ComposeToastActivity
import com.logan.ktoastapp.R
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TestName
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.MILLISECONDS
import kotlin.time.Duration.Companion.seconds

private val LocalAccent = staticCompositionLocalOf { Color.Red }

@RunWith(AndroidJUnit4::class)
class KToastV2ComposeTest {
    @get:Rule val testName = TestName()
    @get:Rule val compose = createEmptyComposeRule()
    @get:org.junit.Rule val runtimeFixture = RuntimeFixture()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private lateinit var runtime: AndroidToastRuntime
    private fun launch() = ActivityScenario.launch(ComposeToastActivity::class.java)
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    @Before fun install() = main { runtime = AndroidToastRuntime.install(app) }
    @After fun cleanup() = main {
        try {
            assertTrue(runtime.isIdle)
            assertEquals(0, runtime.scopeCount)
        } finally { runtime.close() }
    }

    private fun awaitShowing(handle: ToastHandle) {
        compose.waitUntil(10000) { handle.state != ToastState.PENDING }
        assertEquals("Ended with " + handle.result?.reason, ToastState.SHOWING, handle.state)
        compose.waitForIdle()
    }

    private fun centered(host: ComposeToastActivity, child: View, previousWidth: Int = 0): Int {
        val safe = Rect()
        val box = Rect()
        val location = IntArray(2)
        var layout = ""
        try {
            compose.waitUntil(10000) {
                var ready = false
                main {
                    val root = child.rootView
                    host.window.decorView.getWindowVisibleDisplayFrame(safe)
                    root.getLocationOnScreen(location)
                    box.set(location[0], location[1], location[0] + root.width, location[1] + root.height)
                    val params = root.layoutParams as? WindowManager.LayoutParams
                    layout = "attached=${child.isAttachedToWindow} pending=${root.isLayoutRequested} " +
                        "child=${child.width}x${child.height} measured=${root.measuredWidth}x${root.measuredHeight} " +
                        "requestedOrigin=(${params?.x},${params?.y})"
                    ready = child.isAttachedToWindow && !root.isLayoutRequested &&
                        box.width() > previousWidth && box.height() > 0 && safe.contains(box) &&
                        kotlin.math.abs(box.centerX() - safe.centerX()) <= 1 &&
                        kotlin.math.abs(box.centerY() - safe.centerY()) <= 1
                }
                ready
            }
        } catch (failure: Throwable) {
            val detail = AssertionError("previousWidth=$previousWidth box=$box safe=$safe $layout", failure)
            WindowFailureDiagnosticsRule().capture(detail, Description.createTestDescription(javaClass, testName.methodName))
            throw detail
        }
        // 返回同一帧已验收的宽度，避免下一次主线程回调读到过渡中的布局。
        return box.width()
    }

    @Test fun childInheritsOwnersAndParentThemeAndResizesBeforeRelease() {
        launch().use { scenario ->
            lateinit var scope: ComposeToastScope
            lateinit var host: ComposeToastActivity
            lateinit var child: View
            lateinit var owner: LifecycleOwner
            lateinit var saved: SavedStateRegistryOwner
            val accent = mutableStateOf(Color(0xFF093C65))
            val label = mutableStateOf("已保存")
            var color = Color.Black
            var disposed = 0
            scenario.onActivity {
                host = it
                it.setContent {
                    CompositionLocalProvider(LocalAccent provides accent.value) {
                        val current = rememberToastScope()
                        SideEffect { scope = current }
                    }
                }
            }
            compose.waitForIdle()
            val original = scope
            val request = scope.showContent("保存结果", { position = ToastPosition.CENTER; animated = false; duration = 60.seconds }) {
                val actual = LocalAccent.current
                val localOwner = LocalLifecycleOwner.current
                val registry = LocalSavedStateRegistryOwner.current
                val view = LocalView.current
                val prefix = rememberSaveable { "✓  " }
                SideEffect { child = view; color = actual; owner = localOwner; saved = registry }
                DisposableEffect(Unit) { onDispose { disposed++ } }
                BasicText(prefix + label.value, Modifier.background(actual, RoundedCornerShape(16.dp)).padding(18.dp),
                    style = TextStyle(color = Color.White, fontSize = 16.sp))
            }
            awaitShowing(request)
            val initialWidth = centered(host, child)
            main {
                assertEquals(accent.value, color)
                assertSame(host, owner)
                assertSame(host, saved)
                assertSame(host, child.findViewTreeLifecycleOwner())
                assertSame(host, child.findViewTreeSavedStateRegistryOwner())
                assertEquals("保存结果", child.rootView.contentDescription)
                accent.value = Color(0xFF096046)
                label.value = "更改已保存到本机"
            }
            compose.waitForIdle()
            centered(host, child, initialWidth)
            assertSame(original, scope)
            assertEquals(accent.value, color)
            val next = scope.showView("下一条", { delivery = Delivery.Queue; duration = 30.seconds }) {
                assertEquals(1, disposed)
                android.widget.TextView(it).apply { text = "下一条" }
            }
            main { host.windowManager.removeViewImmediate(child.rootView) }
            awaitShowing(next)
            assertEquals(HOST_UNAVAILABLE, request.result?.reason)
            main {
                assertEquals(1, disposed)
                assertFalse(child.isAttachedToWindow)
                assertNull(child.findViewTreeLifecycleOwner())
                assertNull(child.findViewTreeSavedStateRegistryOwner())
            }
        }
    }

    @Test fun leavingCancelsPendingWithoutCreatingContentAndOldPageCannotRevive() {
        launch().use { scenario ->
            val visible = mutableStateOf(true)
            lateinit var scope: ComposeToastScope
            var created = 0
            scenario.onActivity { host ->
                host.setContent {
                    if (visible.value) {
                        val current = rememberToastScope()
                        SideEffect { scope = current }
                    }
                }
            }
            compose.waitForIdle()
            val old = scope
            assertThrows(IllegalArgumentException::class.java) { old.showContent(" ") { BasicText("unused") } }
            val canceled = old.showContent("cancel during DSL", { old.cancelAll() }) { SideEffect { created++ } }
            val blocked = old.show("blocking") { duration = 60.seconds }
            val queue = old.showContent("queued", { delivery = Delivery.Queue }) { SideEffect { created++ } }
            val delay = old.showContent("deferred", { delay = 60.seconds; key = "delayed" }) { SideEffect { created++ } }
            awaitShowing(blocked)
            assertEquals(CANCELED, canceled.result?.reason)
            main { visible.value = false }
            compose.waitForIdle()
            main {
                assertTrue(old.isClosed)
                assertEquals(0, runtime.scopeCount)
                for (h in listOf(blocked, delay, queue)) assertEquals(SCOPE_CLOSED, h.result?.reason)
                assertEquals(SCOPE_CLOSED, old.info("late").result?.reason)
                assertEquals(SCOPE_CLOSED, old.showContent("late") { SideEffect { created++ } }.result?.reason)
                visible.value = true
            }
            compose.waitForIdle()
            assertNotSame(old, scope)
            assertEquals(0, created)
            val op = scope.loading("新任务") { showAfter = 10.seconds }
            op.success("完成")
            awaitShowing(op)
        }
    }

    private class Owner : SavedStateRegistryOwner {
        val registry = LifecycleRegistry(this)
        val baseline: Int
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = controller.savedStateRegistry
        init {
            controller.performAttach()
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.STARTED
            baseline = registry.observerCount
        }
    }

    @Test fun ownerAndRegistryReplacementAndDestructionCloseOnlyOldBindings() {
        launch().use { scenario ->
            lateinit var scope: ComposeToastScope
            lateinit var owner: MutableState<Owner>
            lateinit var saved: MutableState<Owner>
            var disposed = 0
            scenario.onActivity {
                owner = mutableStateOf(Owner())
                saved = mutableStateOf(Owner())
                it.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides owner.value,
                        LocalSavedStateRegistryOwner provides saved.value) {
                        val current = rememberToastScope()
                        SideEffect { scope = current }
                    }
                }
            }
            compose.waitForIdle()
            for (index in 0..2) {
                val previous = scope
                val oldOwner = owner.value
                val oldRegistry = saved.value
                val op = previous.showContent("owner", { duration = 60.seconds; animated = false }) {
                    val currentOwner = LocalLifecycleOwner.current
                    val currentSaved = LocalSavedStateRegistryOwner.current
                    DisposableEffect(Unit) {
                        assertSame(oldOwner, currentOwner)
                        assertSame(oldRegistry, currentSaved)
                        onDispose { disposed++ }
                    }
                    BasicText("Owner")
                }
                awaitShowing(op)
                main {
                    when (index) {
                        0 -> owner.value = Owner()
                        1 -> saved.value = Owner()
                        2 -> saved.value.registry.currentState = Lifecycle.State.DESTROYED
                    }
                }
                compose.waitForIdle()
                main {
                    assertTrue(previous.isClosed)
                    assertEquals(SCOPE_CLOSED, op.result?.reason)
                    assertEquals(index + 1, disposed)
                    if (index < 2) assertNotSame(previous, scope)
                    if (index == 0) assertEquals(oldOwner.baseline, oldOwner.registry.observerCount)
                    if (index == 1) assertEquals(oldRegistry.baseline, oldRegistry.registry.observerCount)
                    if (index == 2) assertEquals(0, runtime.scopeCount)
                }
            }
        }
    }

    @Test fun previewSupportsShapeDrawableFromBrand() {
        launch().use { scenario ->
            scenario.onActivity { host ->
                host.setContent {
                    ToastContent(toastSpec("shape") { style { styleRes = R.style.ComposeShapeIconTestStyle } })
                }
            }
            compose.waitForIdle()
            scenario.onActivity { host ->
                val root = host.window.decorView.findViewWithTextForPreview("shape") as android.widget.LinearLayout
                val icon = root.getChildAt(0) as android.widget.ImageView
                assertNotNull(icon.drawable)
                assertTrue(icon.width > 0 && icon.height > 0)
            }
        }
    }

    @Test fun previewRendersWithoutBindingAndRecompositionKeepsPage() {
        launch().use { scenario ->
            lateinit var scope: ComposeToastScope
            lateinit var demo: ComposeToastScope
            compose.waitForIdle()
            scenario.onActivity { demo = it.toastScope }
            val inspection = mutableStateOf(false)
            val revision = mutableStateOf(0)
            scenario.onActivity { host ->
                host.setContent {
                    CompositionLocalProvider(LocalInspectionMode provides inspection.value) {
                        val current = rememberToastScope()
                        SideEffect { scope = current }
                        ToastContent(toastSpec("Preview " + revision.value) { type = ToastType.SUCCESS })
                    }
                }
            }
            compose.waitForIdle()
            assertTrue("Detached demo content retained its scope", demo.isClosed)
            val first = scope
            val delayed = first.info("pending") { delay = 60.seconds }
            main { revision.value++ }
            compose.waitForIdle()
            assertSame(first, scope)
            assertFalse(delayed.isFinished)
            main { inspection.value = true }
            compose.waitForIdle()
            main {
                assertTrue(first.isClosed)
                assertTrue(scope.isClosed)
                assertEquals(SCOPE_CLOSED, delayed.result?.reason)
                assertEquals(0, runtime.scopeCount)
                assertTrue(runtime.isIdle)
                val failure = assertThrows(IllegalStateException::class.java) { scope.show("blocked") }
                assertTrue(failure.message!!.contains("Preview"))
            }
            scenario.onActivity { host ->
                val content = host.window.decorView.findViewWithTextForPreview("Preview 1")
                assertNotNull(content)
                assertTrue(content!!.isShown)
            }
        }
    }

    private fun View.findViewWithTextForPreview(label: String): View? {
        if (contentDescription?.toString() == label) return this
        if (this is android.view.ViewGroup) for (index in 0 until childCount) {
            getChildAt(index).findViewWithTextForPreview(label)?.let { return it }
        }
        return null
    }

    @Test fun virtualButtonReceivesAccessibilityClickAndDisposesOnce() {
        launch().use { scenario ->
            lateinit var scope: ComposeToastScope
            lateinit var child: View
            var clicks = 0
            var disposed = 0
            val extended = InstrumentationRegistry.getArguments().getString("interactiveTimeoutFixture") == "true"
            scenario.onActivity { host ->
                host.setContent {
                    val current = rememberToastScope()
                    SideEffect { scope = current }
                }
            }
            compose.waitForIdle()
            if (extended) {
                check(Build.VERSION.SDK_INT >= 29)
                val manager = app.getSystemService(AccessibilityManager::class.java)
                assertEquals(2000, manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT))
                assertTrue(manager.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_CONTROLS) >= 5000)
            }
            val finished = CountDownLatch(1)
            val op = scope.showContent("已移到回收站，可撤销", {
                interactive = true
                animated = false
                duration = if (extended) 2.seconds else 60.seconds
            }) {
                val view = LocalView.current
                SideEffect { child = view }
                DisposableEffect(Unit) { onDispose { disposed++ } }
                Row(Modifier.background(Color(0xFF182838), RoundedCornerShape(16.dp)).padding(16.dp)) {
                    BasicText("已移到回收站", style = TextStyle(color = Color.White, fontSize = 16.sp))
                    BasicText("撤销", Modifier.padding(start = 24.dp).testTag("p6-undo").clickable { clicks++ },
                        style = TextStyle(color = Color(0xFF86E0C1), fontSize = 16.sp))
                }
            }.onFinished { finished.countDown() }
            awaitShowing(op)
            if (extended) assertFalse(finished.await(2500, MILLISECONDS))
            val id = compose.onNodeWithTag("p6-undo").fetchSemanticsNode().id
            main {
                val flags = (child.rootView.layoutParams as WindowManager.LayoutParams).flags
                assertTrue(flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
                assertEquals(0, flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                val provider = checkNotNull(child.accessibilityNodeProvider)
                val info = checkNotNull(provider.createAccessibilityNodeInfo(id))
                assertTrue(info.isClickable)
                assertTrue(provider.performAction(id, AccessibilityNodeInfo.ACTION_CLICK, null))
                assertEquals(1, clicks)
                assertEquals(ToastState.SHOWING, op.state)
            }
            if (InstrumentationRegistry.getArguments().getString("v2Screenshots") == "true") {
                val location = IntArray(2)
                main {
                    child.getLocationOnScreen(location)
                    location[0] += child.width / 2
                    location[1] += child.height / 6
                }
                // 窗口首次合成可能晚于语义节点，等深色背景真正出现在屏幕上再保存。
                val deadline = SystemClock.uptimeMillis() + 5000
                var bitmap: Bitmap
                while (true) {
                    bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
                    val pixel = bitmap.getPixel(location[0], location[1])
                    if (kotlin.math.abs(android.graphics.Color.red(pixel) - 24) <= 3 &&
                        kotlin.math.abs(android.graphics.Color.green(pixel) - 40) <= 3 &&
                        kotlin.math.abs(android.graphics.Color.blue(pixel) - 56) <= 3) break
                    bitmap.recycle()
                    assertTrue("Toast has not appeared on screen", SystemClock.uptimeMillis() < deadline)
                    SystemClock.sleep(32)
                }
                try {
                    File(app.filesDir, "v2-compose.png").outputStream().use {
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                } finally { bitmap.recycle() }
            }
            main {
                op.cancel()
                assertEquals(1, disposed)
                assertEquals(CANCELED, op.result?.reason)
                assertFalse(child.isAttachedToWindow)
            }
        }
    }
}
