package com.logan.ktoast

enum class ToastState { PENDING, SHOWING, SUSPENDED, FINISHED }
enum class ToastPresentation { NONE, WINDOW, SYSTEM }
enum class ToastEndReason {
    COMPLETED, CANCELED, REPLACED, DUPLICATE, EXPIRED, CAPACITY_EXCEEDED,
    OWNER_STOPPED, OWNER_DESTROYED, SCOPE_CLOSED, HOST_UNAVAILABLE,
    TIMED_OUT, RENDER_FAILED, SYSTEM_TIMEOUT
}

class ToastResult internal constructor(
    val reason: ToastEndReason,
    val presentation: ToastPresentation
)

fun interface OnToastFinished {
    fun onFinished(result: ToastResult)
}

interface ToastHandle {
    val id: Long
    val state: ToastState
    val result: ToastResult?
    val isFinished: Boolean get() = state == ToastState.FINISHED
    fun cancel(): Boolean
    fun onFinished(listener: OnToastFinished): ToastHandle
}
