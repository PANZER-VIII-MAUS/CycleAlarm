package com.cyclealarm.app.core

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 排期一致性全局锁（0.6.14，0.6.15 改为可重入）。
 *
 * 数据库、AlarmManager 与后台重排之间原本没有互斥：后台任务可能拿着旧快照
 * 覆盖用户刚改的新时间。所有「读库 → 改系统排期」的入口都必须经过这里串行化。
 *
 * **可重入**：调用链里存在「VM 持锁 → syncPlans → resyncAll」这种嵌套
 * （0.6.14 首次发布时用不可重入 Mutex 直接死锁，表现为闹钟删不掉/关不掉）。
 * 这里用协程 Job 做 owner 标记：同一协程再次进入直接执行，其它协程排队等待。
 */
object ScheduleLock {

    private val mutex = Mutex()
    private val owner = AtomicReference<Any?>(null)

    suspend fun <T> withLock(block: suspend () -> T): T {
        val token = currentCoroutineContext()[Job]
        // 同一协程重入：已经持有锁，直接执行
        if (token != null && owner.get() === token) return block()
        return mutex.withLock {
            if (token != null) owner.set(token)
            try {
                block()
            } finally {
                if (token != null) owner.compareAndSet(token, null)
            }
        }
    }
}
