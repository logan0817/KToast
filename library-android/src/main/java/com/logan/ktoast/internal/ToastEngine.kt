package com.logan.ktoast.internal

import com.logan.ktoast.Delivery
import com.logan.ktoast.ToastEndReason
import com.logan.ktoast.ToastEndReason.*
import com.logan.ktoast.ToastMessage
import com.logan.ktoast.ToastPresentation
import com.logan.ktoast.ToastResult
import com.logan.ktoast.ToastType

private fun Long.plusTime(delta: Long) = this + minOf(delta, Long.MAX_VALUE - this)

private sealed interface DedupeIdentity {
    data class Key(val value: String) : DedupeIdentity
    data class Content(val type: ToastType, val title: ToastMessage, val detail: ToastMessage?) : DedupeIdentity
}

private data class HistoryKey(val scope: ScopeRef, val group: String?, val identity: DedupeIdentity)
private enum class Phase { WAITING, MOUNTING, PRESENTING, UPDATING, RELEASING }

private class Record(val request: Submission, policy: RuntimePolicy) {
    var spec = request.spec
    val id = request.id
    var sequence = id
    val loading = request.loading != null
    var frame = request.loading?.let { LoadingFrame() }
    var readyAt = request.submittedAt.plusTime(request.loading?.showAfterMillis ?: spec.delayMillis)
        .plusTime((spec.delivery as? Delivery.Debounce)?.window?.inWholeMilliseconds ?: 0)
    var expiresAt = request.loading?.let { request.submittedAt.plusTime(it.timeoutMillis) }
        ?: readyAt.plusTime(spec.maxWaitMillis ?: policy.maxWaitMillis)
    val expiryReason get() = if (frame != null) TIMED_OUT else EXPIRED
    val historyKey = if (spec.delivery is Delivery.Dedupe) {
        val identity = spec.key?.let { DedupeIdentity.Key(it) }
            ?: DedupeIdentity.Content(spec.type, spec.message, spec.description)
        HistoryKey(request.scope, spec.group, identity)
    } else null
    var phase = Phase.WAITING
    var session: SessionRef? = null
    var presentation = ToastPresentation.NONE
    var endReason: ToastEndReason? = null
    var dismissAt = 0L
    var awaitingSystemShow = false
    var systemDisplayMillis = 0L
    var deadlineReason = COMPLETED
    val waiting get() = phase == Phase.WAITING || phase == Phase.MOUNTING

    fun deadline(now: Long): Long? = when {
        endReason != null -> null
        phase == Phase.WAITING && readyAt > now -> minOf(readyAt, expiresAt)
        phase == Phase.PRESENTING && frame == null -> dismissAt
        else -> expiresAt
    }
}

/** 只由串行执行器调用。外部操作必须在一次转换结束后执行。 */
internal class ToastEngine(private val policy: RuntimePolicy) {
    private val records = linkedMapOf<Long, Record>()
    private val history = LinkedHashMap<HistoryKey, Long>(16, 0.75f, true)
    private var active: Record? = null
    private var token = 0L
    private var revision = 0L
    private var alarm: Long? = null
    private val order = compareBy<Record> { it.frame != null }.thenBy { it.readyAt }.thenBy { it.sequence }
    val size get() = records.size
    fun contains(id: Long) = id in records

    fun accept(command: Command, now: Long): List<Effect> = buildList {
        if (command is Command.Wake) {
            if (command.revision != revision) return@buildList
            alarm = null
        }
        // 先处理本轮全部过期项。迟到的替换不能撤下仍有效的展示。
        records.values.toList().forEach { item ->
            when {
                item.endReason != null -> Unit
                item.phase == Phase.PRESENTING && item.frame == null -> {
                    if (now >= item.dismissAt) end(item, item.deadlineReason)
                }
                now >= item.expiresAt -> end(item, item.expiryReason)
            }
        }
        when (command) {
            is Command.Submit -> admit(Record(command.request, policy), now)
            is Command.Progress -> records[command.id]?.let { item ->
                if (item.frame != null && item.endReason == null && item.frame?.percent != command.percent) {
                    item.frame = LoadingFrame(command.percent)
                    if (item.phase == Phase.PRESENTING || item.phase == Phase.MOUNTING) {
                        add(Effect.Progress(checkNotNull(item.session), command.percent))
                    }
                }
            }
            is Command.Complete -> records[command.id]?.let { complete(it, command, now) }
            is Command.ResultApplied -> active?.let { item ->
                if (item.session == command.session && item.phase == Phase.UPDATING) {
                    item.phase = Phase.PRESENTING
                    item.dismissAt = now.plusTime(maxOf(item.spec.durationMillis, command.recommendedMillis))
                }
            }
            is Command.Cancel -> records[command.id]?.let { end(it, CANCELED) }
            is Command.CancelScope -> {
                records.values.filter { item ->
                    item.request.scope == command.scope && item.id <= command.through &&
                        (command.group == null || item.spec.group == command.group)
                }.forEach { end(it, command.reason) }
                if (command.group == null) history.keys.removeAll { it.scope == command.scope }
            }
            is Command.WindowAttached -> presenting(command.session, ToastPresentation.WINDOW, now) { item ->
                item.dismissAt = now.plusTime(maxOf(item.spec.durationMillis, command.recommendedMillis))
            }
            is Command.SystemSubmitted -> presenting(command.session, ToastPresentation.SYSTEM, now) { item ->
                item.systemDisplayMillis = command.displayMillis
                item.awaitingSystemShow = command.callbacks
                item.deadlineReason = if (command.callbacks) SYSTEM_TIMEOUT else COMPLETED
                item.dismissAt = now.plusTime(command.displayMillis).plusTime(if (command.callbacks) 30_000 else 0)
            }
            is Command.SystemShown -> active?.let { item ->
                if (item.session == command.session && item.phase == Phase.PRESENTING && item.awaitingSystemShow) {
                    item.awaitingSystemShow = false
                    item.dismissAt = now.plusTime(item.systemDisplayMillis).plusTime(5_000)
                }
            }
            is Command.End -> active?.takeIf {
                it.session == command.session && it.phase != Phase.RELEASING
            }?.let { end(it, command.reason) }
            is Command.Released -> active?.takeIf {
                it.session == command.session && it.phase == Phase.RELEASING
            }?.let { item ->
                active = null
                val reason = item.endReason
                if (reason != null) finish(item, reason) else {
                    item.session = null
                    item.phase = Phase.WAITING
                    if (item.presentation != ToastPresentation.NONE) add(Effect.Suspended(item.id))
                }
            }
            is Command.Wake -> Unit
            is Command.AlarmFailed -> if (command.revision == revision) {
                records.values.toList().forEach { end(it, CANCELED) }
            }
        }
        schedule(now)
    }

    private inline fun MutableList<Effect>.presenting(
        session: SessionRef, presentation: ToastPresentation, now: Long, scheduleEnd: (Record) -> Unit
    ) {
        val item = active ?: return
        if (item.session != session || item.phase != Phase.MOUNTING) return
        item.phase = Phase.PRESENTING
        item.presentation = presentation
        scheduleEnd(item)
        item.historyKey?.let { key ->
            history[key] = now
            if (history.size > policy.maxDedupeEntries) history.remove(history.keys.first())
        }
        add(Effect.Showing(item.id))
    }

    private fun MutableList<Effect>.complete(item: Record, command: Command.Complete, now: Long) {
        if (item.frame == null || item.endReason != null) return
        item.frame = null
        item.spec = command.result
        item.sequence = command.sequence
        item.readyAt = now
        item.expiresAt = now.plusTime(policy.maxWaitMillis)
        when (item.phase) {
            Phase.PRESENTING -> {
                item.phase = Phase.UPDATING
                add(Effect.ShowResult(checkNotNull(item.session), item.spec))
            }
            // 尚未确认附着，撤下旧会话。迟到的 attached 不能确认结果。
            Phase.MOUNTING -> yieldWindow(item)
            else -> Unit
        }
    }

    private fun MutableList<Effect>.admit(item: Record, now: Long) {
        if (now >= item.expiresAt) return finish(item, item.expiryReason)
        if (item.loading) {
            val operations = records.values.filter { it.loading }
            if (operations.size >= policy.maxLoading || operations.any { it.request.scope.id == item.request.scope.id }) {
                return finish(item, CAPACITY_EXCEEDED)
            }
            records[item.id] = item
            return
        }
        val key = item.historyKey
        if (key != null) {
            val last = history[key]
            val window = (item.spec.delivery as Delivery.Dedupe).window.inWholeMilliseconds
            if ((last != null && now - last < window) || records.values.any { it.waiting && it.historyKey == key }) {
                return finish(item, DUPLICATE)
            }
        }
        val previous = item.request.replacement?.let { identity ->
            records.values.firstOrNull {
                it.request.replacement == identity && it.phase == Phase.WAITING
            }
        }
        if (previous == null && records.values.count { !it.loading && it.waiting } >= policy.maxPendingRequests) {
            return finish(item, CAPACITY_EXCEEDED)
        }
        // 已开始挂载的项拥有展示位置。延时替换只能复用尚未挂载的等待项。
        if (previous != null) end(previous, REPLACED)
        records[item.id] = item
    }

    private fun MutableList<Effect>.schedule(now: Long) {
        val current = active
        val ready = records.values.filter { it.phase == Phase.WAITING && it.readyAt <= now }
        if (current == null) {
            ready.minWithOrNull(order)?.let { next ->
                val ref = SessionRef(next.id, ++token)
                next.phase = Phase.MOUNTING
                next.session = ref
                active = next
                add(Effect.Mount(ref, next.spec, next.frame))
            }
        } else if (current.frame != null && current.phase != Phase.RELEASING && ready.any { it.frame == null }) {
            yieldWindow(current)
        } else if (current.request.replacement != null && ready.any {
                it.request.replacement == current.request.replacement
            }) {
            end(current, REPLACED)
        }
        val deadline = records.values.mapNotNull { it.deadline(now) }.minOrNull()
        if (deadline != alarm) {
            alarm = deadline
            add(Effect.Arm(deadline, ++revision))
        }
    }

    private fun MutableList<Effect>.yieldWindow(item: Record) {
        item.phase = Phase.RELEASING
        add(Effect.Release(checkNotNull(item.session), null))
    }

    private fun MutableList<Effect>.end(item: Record, reason: ToastEndReason) {
        if (item.endReason != null) return
        item.endReason = reason
        if (item.phase == Phase.RELEASING) return
        val session = item.session ?: return finish(item, reason)
        item.phase = Phase.RELEASING
        add(Effect.Release(session, reason))
    }

    private fun MutableList<Effect>.finish(item: Record, reason: ToastEndReason) {
        records.remove(item.id)
        add(Effect.Finish(item.id, ToastResult(reason, item.presentation)))
    }
}
