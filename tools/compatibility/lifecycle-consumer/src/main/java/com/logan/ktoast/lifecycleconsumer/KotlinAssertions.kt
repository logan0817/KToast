package com.logan.ktoast.lifecycleconsumer

import android.os.SystemClock
import com.logan.ktoast.*
import kotlin.time.Duration.Companion.seconds

// 在消费者工作线程等待主线程确认挂载，避免阻塞实际窗口回调。
private fun await(handle: ToastHandle, state: ToastState) {
    val deadline = SystemClock.uptimeMillis() + 10000
    while (handle.state != state && !handle.isFinished && SystemClock.uptimeMillis() < deadline) {
        SystemClock.sleep(16)
    }
    check(handle.state == state) { "Expected $state, got " + handle.state + " / " + handle.result?.reason }
}

fun finish(handle: ToastHandle): ToastEndReason {
    await(handle, ToastState.FINISHED)
    return checkNotNull(handle.result).reason
}

fun verifyWindow(handle: ToastHandle) {
    await(handle, ToastState.SHOWING)
    check(handle.cancel() && finish(handle) == ToastEndReason.CANCELED)
    check(handle.result?.presentation == ToastPresentation.WINDOW)
}

fun verifyKotlinConsumer(scope: ToastScope) {
    val first = scope.success("first") { duration = 3.seconds }
    await(first, ToastState.SHOWING)
    val next = scope.show("next") { delivery = Delivery.Queue }
    check(next.state == ToastState.PENDING)
    verifyWindow(first)
    verifyWindow(next)
    val delayed = scope.info("delayed") { delay = 60.seconds }
    check(delayed.cancel() && finish(delayed) == ToastEndReason.CANCELED)
    val upload = scope.loading("upload") { showAfter = 10.seconds }
    upload.progress(75)
    upload.success("uploaded")
    verifyWindow(upload)
}
