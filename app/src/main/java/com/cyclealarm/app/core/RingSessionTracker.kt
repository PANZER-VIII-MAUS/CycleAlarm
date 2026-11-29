package com.cyclealarm.app.core

/**
 * 响铃会话跟踪（0.6.14）。
 *
 * RingService 被多次 start 时，后一条闹钟不能把前一条「覆盖掉」：
 * 所有会话都要记账，停止时统一确认。这里抽成纯逻辑便于测试。
 */
class RingSessionTracker {

    data class Session(
        val kind: String,
        val alarmId: Int,
        /** ring_events 行 id；0 表示预览/无事件。 */
        val ringEventId: Long = 0L,
        val snoozedStart: Boolean = false,
        val snoozeId: Long = 0L,
        // 稍后提醒时需要用这些参数重建排期（第九轮 H1）
        val dayIndex: Int = 0,
        val hour: Int = 0,
        val minute: Int = 0,
        val label: String = "",
        val originalHour: Int? = null,
        val originalMinute: Int? = null
    )

    private val sessions = mutableListOf<Session>()

    /** 登记一条会话；同一 (kind, alarmId) 重复启动只保留最新一条。 */
    fun add(session: Session): Int {
        sessions.removeAll { it.kind == session.kind && it.alarmId == session.alarmId }
        sessions += session
        return sessions.size
    }

    /** 当前会话快照（用于停止时统一确认）。 */
    fun snapshot(): List<Session> = sessions.toList()

    fun size(): Int = sessions.size

    /** 清空并返回需要确认的会话。 */
    fun drain(): List<Session> {
        val out = sessions.toList()
        sessions.clear()
        return out
    }
}
