package com.logan.ktoast.internal

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import com.logan.ktoast.CustomContent
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastPosition
import com.logan.ktoast.ToastSpec
import com.logan.ktoast.ToastTheme
import kotlin.math.roundToInt

/** 每个面板单独持有宿主、内容和监听器，Engine 只接收带 token 的事件。 */
internal class WindowHost : PagePresentation {
    private var current: WindowSession? = null
    val content: ViewRenderer? get() = current?.renderer

    override fun mount(host: Activity, session: SessionRef, spec: ToastSpec, theme: ToastTheme,
                       pageTheme: ToastTheme, loading: LoadingFrame?, custom: CustomContent?, emit: (Command) -> Unit) {
        check(current == null)
        val token = host.window.decorView.windowToken
        if (token == null) {
            emit(Command.End(session, ToastEndReason.HOST_UNAVAILABLE))
            return
        }
        val window = WindowSession(host, session, theme, pageTheme, spec, loading, custom, emit)
        current = window
        window.show()
    }

    private fun window(session: SessionRef) = checkNotNull(current?.takeIf { it.ref == session })

    override fun progress(session: SessionRef, percent: Int) = window(session).progress(percent)
    override fun showResult(session: SessionRef, spec: ToastSpec) = window(session).showResult(spec)

    override fun exit(session: SessionRef, done: () -> Unit) {
        val window = current
        if (window?.ref == session) window.exit(done) else done()
    }

    override fun release(session: SessionRef) {
        val window = current?.takeIf { it.ref == session } ?: return
        current = null
        window.remove()
    }
}

private class WindowSession(
    private val host: Activity,
    val ref: SessionRef,
    private val theme: ToastTheme,
    private val pageTheme: ToastTheme,
    private var spec: ToastSpec,
    loading: LoadingFrame?,
    private val custom: CustomContent?,
    private val emit: (Command) -> Unit
) : View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private val panel = custom?.let { CustomPanel(host, it) }
    var renderer = if (panel == null) ViewRenderer(host, spec, theme, pageTheme, loading) else null
        private set
    private val decor = host.window.decorView
    private val root = panel ?: checkNotNull(renderer).content
    private val manager = host.windowManager
    private val handler = Handler(Looper.getMainLooper())
    private val bounds = Rect()
    private val previous = Rect()
    private val location = IntArray(2)
    private var attached = false
    private var removed = false
    private var pendingPercent: Int? = null
    private val renderProgress = Runnable {
        val value = pendingPercent ?: return@Runnable
        pendingPercent = null
        if (removed || !attached) return@Runnable
        try {
            val ui = checkNotNull(renderer)
            val initial = ui.percentLabel?.visibility != View.VISIBLE
            ui.progress(value)
            if (initial) refreshLayout()
        } catch (_: Exception) {
            handler.post(failed)
        }
    }
    private val detached = Runnable { if (!removed) emit(Command.End(ref, ToastEndReason.HOST_UNAVAILABLE)) }
    private val failed = Runnable { if (!removed) emit(Command.End(ref, ToastEndReason.RENDER_FAILED)) }

    @SuppressLint("RtlHardcoded") // 安全区域已经转换为物理坐标，RTL 只影响内部布局。
    private val params = LayoutParams().apply {
        type = LayoutParams.TYPE_APPLICATION_PANEL
        format = PixelFormat.TRANSLUCENT
        token = decor.windowToken
        flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (custom?.interactive == true) LayoutParams.FLAG_NOT_TOUCH_MODAL else LayoutParams.FLAG_NOT_TOUCHABLE)
        gravity = Gravity.LEFT or Gravity.TOP
        softInputMode = LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        // 内容宽度在原窗口内变化，避免系统额外播放按旧左边缘起始的平移动画。
        if (Build.VERSION.SDK_INT >= 34 && (loading != null || custom != null)) setCanPlayMoveAnimation(false)
    }

    private val reposition = Runnable {
        if (!attached || removed) return@Runnable
        try {
            val x = params.x
            val y = params.y
            position(root.width, root.height)
            if (x != params.x || y != params.y) manager.updateViewLayout(root, params)
        } catch (_: Exception) {
            failed.run()
        }
    }
    private val resized = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
            handler.removeCallbacks(reposition)
            handler.post(reposition)
        }
    }

    fun show() {
        panel?.create()
        panel?.addOnLayoutChangeListener(resized)
        place()
        if (spec.animated) {
            root.alpha = 0f
            root.scaleX = 0.96f
            root.scaleY = 0.96f
        }
        root.addOnAttachStateChangeListener(this)
        decor.viewTreeObserver.addOnPreDrawListener(this)
        manager.addView(root, params)
        attached = true
    }

    override fun onViewAttachedToWindow(view: View) {
        // 不在 ViewRoot 的挂载调用栈中移除窗口，避免同步取消时重入布局。
        handler.post(shown)
    }

    private val shown = Runnable {
        if (!removed && root.isAttachedToWindow) {
            try {
                if (spec.animated) {
                    root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                val duration = panel?.recommendedMillis(spec.durationMillis)
                    ?: checkNotNull(renderer).recommendedMillis(spec.durationMillis)
                emit(Command.WindowAttached(ref, duration))
                if (!removed) {
                    @Suppress("DEPRECATION")
                    root.announceForAccessibility(root.contentDescription)
                }
            } catch (_: Exception) {
                failed.run()
            }
        }
    }

    override fun onViewDetachedFromWindow(view: View) {
        attached = false
        if (!removed) handler.post(detached)
    }

    override fun onPreDraw(): Boolean {
        if (attached && !removed) {
            try {
                if (place()) manager.updateViewLayout(root, params)
            } catch (_: Exception) {
                handler.post(failed)
            }
        }
        return true
    }

    private fun place(): Boolean {
        host.safeArea(decor, spec.avoidIme, bounds, location)
        if (previous == bounds) return false
        check(!bounds.isEmpty)
        previous.set(bounds)
        val ratio = custom?.widthRatio ?: checkNotNull(renderer).widthRatio
        val width = (bounds.width() * ratio).roundToInt().coerceIn(1, bounds.width())
        panel?.let {
            it.widthLimit = width
            it.heightLimit = bounds.height()
        }
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.AT_MOST))
        val measuredWidth = root.measuredWidth.coerceIn(1, width)
        val measuredHeight = root.measuredHeight.coerceIn(1, bounds.height())
        params.width = if (panel == null) measuredWidth else LayoutParams.WRAP_CONTENT
        params.height = if (panel == null) measuredHeight else LayoutParams.WRAP_CONTENT
        position(measuredWidth, measuredHeight)
        panel?.requestLayout()
        return true
    }

    private fun position(width: Int, height: Int) {
        params.x = bounds.left + (bounds.width() - width.coerceIn(1, bounds.width())) / 2
        val offset = host.dp(spec.offsetYDp).toLong()
        val top = bounds.top.toLong()
        val bottom = bounds.bottom.toLong() - height.coerceIn(1, bounds.height())
        params.y = when (spec.position) {
            ToastPosition.TOP -> top + host.dp(24) + offset
            ToastPosition.CENTER -> (top + bottom) / 2 + offset
            ToastPosition.BOTTOM -> bottom - host.dp(48) - offset
        }.coerceIn(top, bottom).toInt()
    }

    fun progress(percent: Int) {
        if (pendingPercent == null) root.postOnAnimation(renderProgress)
        pendingPercent = percent
    }

    private fun clearProgress() {
        pendingPercent = null
        root.removeCallbacks(renderProgress)
    }

    private fun refreshLayout() {
        previous.setEmpty()
        place()
        manager.updateViewLayout(root, params)
    }

    fun showResult(result: ToastSpec): Long {
        check(attached && root.isAttachedToWindow)
        clearProgress()
        spec = result
        val next = ViewRenderer(host, result, theme, pageTheme, content = checkNotNull(renderer).content)
        renderer = next
        refreshLayout()
        @Suppress("DEPRECATION")
        root.announceForAccessibility(root.contentDescription)
        return next.recommendedMillis(result.durationMillis)
    }

    fun exit(done: () -> Unit) {
        if (!spec.animated || !root.isAttachedToWindow) return done()
        root.animate().cancel()
        root.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(110)
            .setInterpolator(AccelerateInterpolator()).withEndAction(done).start()
    }

    fun remove() {
        if (removed) return
        removed = true
        clearProgress()
        handler.removeCallbacksAndMessages(null)
        panel?.removeOnLayoutChangeListener(resized)
        root.removeOnAttachStateChangeListener(this)
        if (decor.viewTreeObserver.isAlive) decor.viewTreeObserver.removeOnPreDrawListener(this)
        try {
            root.animate().withEndAction(null).cancel()
        } finally {
            try {
                if (attached || root.parent != null) manager.removeViewImmediate(root)
            } finally {
                attached = false
                panel?.release()
            }
        }
    }
}

@Suppress("DEPRECATION")
private fun Activity.safeArea(decor: View, ime: Boolean, out: Rect, origin: IntArray) {
    if (Build.VERSION.SDK_INT >= 30) {
        val metrics = windowManager.currentWindowMetrics
        val mask = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
            (if (ime) WindowInsets.Type.ime() else 0)
        val insets = (decor.rootWindowInsets ?: metrics.windowInsets).getInsets(mask)
        out.set(insets.left, insets.top, metrics.bounds.width() - insets.right, metrics.bounds.height() - insets.bottom)
        return
    }
    val width = decor.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
    val height = decor.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
    decor.getWindowVisibleDisplayFrame(out)
    decor.getLocationOnScreen(origin)
    out.offset(-origin[0], -origin[1])
    val insets = if (Build.VERSION.SDK_INT >= 23) decor.rootWindowInsets else null
    if (insets != null) {
        out.set(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            width - insets.systemWindowInsetRight,
            minOf(if (ime) out.bottom else height, height - insets.stableInsetBottom))
        if (Build.VERSION.SDK_INT >= 28) insets.displayCutout?.let { cutout ->
            out.set(maxOf(out.left, cutout.safeInsetLeft), maxOf(out.top, cutout.safeInsetTop),
                minOf(out.right, width - cutout.safeInsetRight), minOf(out.bottom, height - cutout.safeInsetBottom))
        }
    }
    if (!out.intersect(0, 0, width, height)) out.setEmpty()
}
