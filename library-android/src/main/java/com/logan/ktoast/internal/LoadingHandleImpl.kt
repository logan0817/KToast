package com.logan.ktoast.internal

import com.logan.ktoast.LoadingHandle
import com.logan.ktoast.LoadingSpec
import com.logan.ktoast.OnToastFinished
import com.logan.ktoast.ToastMessage
import com.logan.ktoast.ToastType
import java.util.concurrent.atomic.AtomicLong

/** 每个操作最多排一个待消费的进度任务。完成后拒绝后续更新，终态释放对运行时的引用。 */
internal class LoadingHandleImpl(
    id: Long,
    loop: SerialLoop,
    private val spec: LoadingSpec,
    private val sequence: AtomicLong,
    private var consume: ((Command) -> Unit)?,
    cancel: () -> Unit
) : ToastHandleImpl(id, loop, cancel), LoadingHandle {
    private var latest: Int? = null
    @Volatile var completionRequested = false
        private set

    override fun progress(percent: Int) {
        require(percent in 0..100)
        synchronized(this) {
            if (completionRequested || isFinished || cancellationRequested) return
            val scheduled = latest != null
            latest = percent
            if (scheduled) return
        }
        loop.post {
            val update = synchronized(this) {
                val value = latest ?: return@post
                latest = null
                Command.Progress(id, value)
            }
            consume?.invoke(update)
        }
    }

    override fun success(message: String) = complete(ToastMessage.Text(message), ToastType.SUCCESS)
    override fun success(messageRes: Int) = complete(ToastMessage.Resource(messageRes), ToastType.SUCCESS)
    override fun error(message: String) = complete(ToastMessage.Text(message), ToastType.ERROR)
    override fun error(messageRes: Int) = complete(ToastMessage.Resource(messageRes), ToastType.ERROR)

    private fun complete(message: ToastMessage, type: ToastType) {
        synchronized(this) {
            if (completionRequested || isFinished || cancellationRequested) return
            completionRequested = true
            latest = null
        }
        val command = Command.Complete(id, sequence.incrementAndGet(), spec.content(message, type))
        loop.post { consume?.invoke(command) }
    }

    override fun onTerminal() {
        latest = null
        consume = null
    }

    override fun onFinished(listener: OnToastFinished): LoadingHandle {
        super.onFinished(listener)
        return this
    }
}
