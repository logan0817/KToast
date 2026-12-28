package com.logan.ktoast.internal

import android.app.Application
import android.content.Context
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastSpec

/** 只负责平台调用。所有计时与终态都由 ToastEngine 决定。 */
internal interface SystemToast {
    val callbacks: Boolean
    val displayMillis: Long
    fun show(shown: () -> Unit, hidden: () -> Unit)
    fun release(cancel: Boolean)
}

internal fun interface SystemToastFactory {
    fun create(app: Application, spec: ToastSpec): SystemToast
}

internal object AndroidSystemToast : SystemToastFactory {
    override fun create(app: Application, spec: ToastSpec): SystemToast {
        val text = listOfNotNull(spec.message, spec.description).joinToString("\n") { it.resolve(app) }
        val long = spec.durationMillis > 2_000
        val duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        val base = if (long) 3_500 else 2_000
        val millis = if (Build.VERSION.SDK_INT >= 29) {
            val manager = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            manager.getRecommendedTimeoutMillis(base, AccessibilityManager.FLAG_CONTENT_TEXT).coerceAtLeast(base)
        } else base
        return NativeToast(Toast.makeText(app, text, duration), millis.toLong())
    }

    private class NativeToast(private val toast: Toast, override val displayMillis: Long) : SystemToast {
        override val callbacks = Build.VERSION.SDK_INT >= 30
        private var unregister: (() -> Unit)? = null

        override fun show(shown: () -> Unit, hidden: () -> Unit) {
            if (Build.VERSION.SDK_INT >= 30) {
                val callback = object : Toast.Callback() {
                    override fun onToastShown() = shown()
                    override fun onToastHidden() = hidden()
                }
                unregister = { toast.removeCallback(callback) }
                toast.addCallback(callback)
            }
            toast.show()
        }

        override fun release(cancel: Boolean) {
            val remove = unregister
            unregister = null
            try {
                remove?.invoke()
            } finally {
                if (cancel) toast.cancel()
            }
        }
    }
}

/** 平台可能在 show 返回前同步回调。提交失败时丢弃这些事件。 */
internal class SystemSession(
    private val session: SessionRef,
    private val toast: SystemToast,
    private val emit: (Command) -> Unit
) {
    private var submitted = false
    private var shown = false
    private var hidden = false
    private var released = false

    fun mount() {
        toast.show(shown = {
            if (!released && !shown && !hidden) {
                shown = true
                if (submitted) emit(Command.SystemShown(session))
            }
        }, hidden = {
            if (!released && !hidden) {
                hidden = true
                if (submitted) emit(Command.End(session, ToastEndReason.COMPLETED))
            }
        })
        submitted = true
        emit(Command.SystemSubmitted(session, toast.displayMillis, toast.callbacks))
        if (shown) emit(Command.SystemShown(session))
        if (hidden) emit(Command.End(session, ToastEndReason.COMPLETED))
    }

    fun release() {
        if (released) return
        released = true
        toast.release(cancel = !submitted || !hidden)
    }
}
