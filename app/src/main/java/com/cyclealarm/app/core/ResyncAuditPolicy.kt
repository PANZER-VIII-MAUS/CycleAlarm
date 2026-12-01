package com.cyclealarm.app.core

import com.cyclealarm.app.data.AlarmEntity
import com.cyclealarm.app.data.AppSettingsEntity
import com.cyclealarm.app.data.DateAlarmEntity
import com.cyclealarm.app.data.HolidayEntity

/** 一条被错过的闹钟。 */
data class MissedAlarm(
    val label: String,
    val expectedAt: Long,
    val kind: String,
    /** 闹钟 id：同一时刻两条不同闹钟都漏响时不再被合并成一条（四轮复审 N5）。 */
    val alarmId: Int = 0
)

/**
 * 漏响判定（纯函数）：
 * 设备关机 / 被强杀 / 系统丢闹钟时，触发点会静默跨过。这里用「上次检查时间 → 现在」
 * 的区间反推应该响过的闹钟，供上层发提醒。
 */
object ResyncAuditPolicy {

    /** 距上次检查超过该阈值才判定，避免每次回前台都扫。 */
    const val CHECK_INTERVAL_MS = 10 * 60_000L

    /** 超过该回溯窗口不判定（关机很久后不逐条补报）。 */
    const val MAX_LOOKBACK_MS = 24 * 60 * 60_000L

    /** 单条闹钟在窗口内最多报几次，防御异常配置导致的长循环。 */
    const val MAX_HITS_PER_ALARM = 4

    /** 两次整轮重排之间的最小间隔：防止任何来源的广播回环。 */
    const val FULL_RESYNC_MIN_GAP_MS = 5_000L

    /** 距上次完整重排太近时跳过（返回 true = 跳过）。 */
    fun shouldSkipFullResync(lastCheckAt: Long, now: Long): Boolean =
        lastCheckAt > 0L && now > lastCheckAt && now - lastCheckAt < FULL_RESYNC_MIN_GAP_MS

    fun shouldAudit(lastCheckAt: Long, now: Long): Boolean {
        if (lastCheckAt <= 0L || now <= lastCheckAt) return false
        val delta = now - lastCheckAt
        return delta >= CHECK_INTERVAL_MS && delta <= MAX_LOOKBACK_MS
    }

    /** 真实响铃时间与「应有触发」在这个窗口内视为同一个闹钟，不算漏响。 */
    const val FIRED_TOLERANCE_MS = 2 * 60_000L

    fun findMissed(
        now: Long,
        lastCheckAt: Long,
        cycleAlarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>,
        firedAts: List<Long> = emptyList(),
        /** 已响身份键（kind|alarmId|expectedAt）。 */
        firedKeys: Set<String> = emptySet(),
        /** 身份键开始生效的时间：早于它的候选视为旧数据，用时间容差兜底（第三轮 M3）。 */
        identitySinceAt: Long = 0L,
        /** 生效触发点解析器；不传则按原始触发点算（纯逻辑测试用）。 */
        cycleNext: ((AlarmEntity, Long) -> Long?)? = null,
        /** 被「今天临时静音」的日期集合（由调用方从 SharedPreferences 读一次）。 */
        mutedDays: Set<Long> = emptySet(),
        /**
         * 某条触发点是否被用户「跳过下一次」。
         * 周期闹钟由 [cycleNext] 解析器内部跳过；按日期闹钟是一次性的，
         * 这里直接判定，避免「用户明确跳过却被报漏响」（五轮复审附录 B#6）。
         */
        isSkipped: ((kind: String, alarmId: Int, triggerAt: Long) -> Boolean)? = null
    ): List<MissedAlarm> {
        if (settings == null || !shouldAudit(lastCheckAt, now)) return emptyList()
        val missed = mutableListOf<MissedAlarm>()

        cycleAlarms.filter { it.enabled }.forEach { alarm ->
            var cursor = lastCheckAt
            var hits = 0
            while (hits < MAX_HITS_PER_ALARM) {
                val next = cycleNext?.invoke(alarm, cursor) ?: AlarmScheduler.nextTriggerFor(
                    alarm = alarm,
                    settings = settings,
                    holidays = holidays,
                    now = cursor
                ) ?: break
                if (next > now) break
                if (isSkipped?.invoke(AlarmScheduler.KIND_CYCLE, alarm.id, next) != true) {
                    missed += MissedAlarm(alarm.label, next, AlarmScheduler.KIND_CYCLE, alarm.id)
                }
                cursor = next + 1
                hits++
            }
        }

        // 按日期闹钟直接用自己的 epochDay + 时间算触发点：
        // nextTriggerForDateAlarm 对过去日期返回 null，会把「跨天的日期闹钟」全部漏报（三轮复审 §3.1）。
        val zone = java.time.ZoneId.systemDefault()
        dateAlarms.filter { it.enabled }.forEach { alarm ->
            val expected = runCatching {
                java.time.LocalDate.ofEpochDay(alarm.epochDay)
                    .atTime(alarm.hour, alarm.minute)
                    .atZone(zone)
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull() ?: return@forEach
            if (expected <= lastCheckAt || expected > now) return@forEach
            // 被「今天临时静音」覆盖的日期不算漏响
            if (mutedDays.isNotEmpty() && SkipPolicy.epochDayOf(expected) in mutedDays) return@forEach
            if (isSkipped?.invoke(AlarmScheduler.KIND_DATE, alarm.id, expected) == true) return@forEach
            val mutedByHoliday = alarm.mutedDuringHoliday &&
                settings.holidayModeEnabled &&
                holidays.any { it.enabled && alarm.epochDay in it.startEpochDay..it.endEpochDay }
            if (!mutedByHoliday) {
                missed += MissedAlarm(alarm.label, expected, AlarmScheduler.KIND_DATE, alarm.id)
            }
        }

        // 正常响过的闹钟不能算漏响：
        // - 有身份键时按 `kind|alarmId|expectedAt` 精确豁免（相邻闹钟互不掩盖，第九轮 M1）；
        // - 只有旧数据（无身份键）时才退回「2 分钟时间容差」，避免升级后误报历史漏响。
        val notFired = missed.filter { candidate ->
            val useIdentity = firedKeys.isNotEmpty() &&
                (identitySinceAt <= 0L || candidate.expectedAt >= identitySinceAt)
            if (useIdentity) {
                ResyncCheckpoint.firedIdentityKey(
                    candidate.kind, candidate.alarmId, candidate.expectedAt
                ) !in firedKeys
            } else {
                firedAts.none { fired ->
                    kotlin.math.abs(candidate.expectedAt - fired) <= FIRED_TOLERANCE_MS
                }
            }
        }
        return notFired.sortedBy { it.expectedAt }
    }
}
