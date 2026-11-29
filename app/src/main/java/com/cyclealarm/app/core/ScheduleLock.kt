package com.cyclealarm.app.core

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 排期一致性全局锁（0.6.14）。
 *
 * 数据库、AlarmManager 与后台重排之间原本没有互斥：后台任务可能拿着旧快照
 * 覆盖用户刚改的新时间。所有「读库 → 改系统排期」的入口都必须经过这里串行化。
 */
object ScheduleLock {

    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
