package com.cyclealarm.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.room.withTransaction
import com.cyclealarm.app.data.AppDatabase
import com.cyclealarm.app.data.AlarmEntity
import com.cyclealarm.app.data.AppSettingsEntity
import com.cyclealarm.app.data.DateAlarmEntity
import com.cyclealarm.app.data.HolidayEntity
import com.cyclealarm.app.data.SnoozeEntity
import com.cyclealarm.app.MainActivity
import com.cyclealarm.app.receiver.AlarmReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 闹钟排期核心：同时管理「周期闹钟」与「按日期的一次性闹钟」。
 *
 * 关键设计：
 * 1. 每条闹钟用自己的数据库行 id 作为 PendingIntent requestCode，保证唯一、互不覆盖；
 *    按日期闹钟使用 [DATE_REQUEST_BASE] + id 的独立命名空间，避免与周期闹钟 id 撞车。
 * 2. 使用 setAlarmClock()，系统按最高优先级处理，并在状态栏显示闹钟图标。
 * 3. 假期模式下，被标记“假期静音”的闹钟会被跳过一次；周期闹钟会顺延到假期后的下一个匹配日，
 *    按日期闹钟则直接跳过当天（一次性语义），因此假期结束会自动恢复，无需额外定时任务。
 */
// 注意：本文件里的中文只出现在开发日志/断言里，不上界面，刻意不资源化。
object AlarmScheduler {
    private const val TAG = "AlarmScheduler"

    const val ACTION_FIRE = "com.cyclealarm.app.action.FIRE"
    const val ACTION_STOP_RING = "com.cyclealarm.app.action.STOP_RING"

    /** 响铃事件的数据库 id：服务在前台化成功后据此写 rungAt / 消费 snooze。 */
    const val EXTRA_RING_EVENT_ID = "ring_event_id"

    /** 兜底通知里的「立即重排」action。 */
    const val ACTION_RESYNC = "com.cyclealarm.app.action.RESYNC"

    /** v10：每闹钟响铃设置（随 FIRE 广播一起传给响铃服务）。 */
    const val EXTRA_RINGTONE_URI = "extra_ringtone_uri"
    const val EXTRA_VIBRATE = "extra_vibrate"
    const val EXTRA_RAMP_VOLUME = "extra_ramp_volume"

    /** v10：提前提醒（只发通知，不响铃）。 */
    /** 通知栏「稍后」动作：锁屏上无需解锁即可延后（ColorOS 会拦跨锁屏窗口，但通知操作不受限）。 */
    const val ACTION_SNOOZE_FROM_RING = "com.cyclealarm.app.action.SNOOZE_FROM_RING"
    const val SNOOZE_ACTION_REQUEST_OFFSET = 500_000

    const val ACTION_PRE_ALERT = "com.cyclealarm.app.action.PRE_ALERT"
    const val EXTRA_PRE_ALERT_MINUTES = "extra_pre_alert_minutes"
    const val PRE_ALERT_REQUEST_OFFSET = 300_000

    const val EXTRA_ALARM_ID = "alarmId"
    const val EXTRA_ALARM_KIND = "alarmKind"
    const val EXTRA_DAY_INDEX = "dayIndex"
    const val EXTRA_HOUR = "hour"
    const val EXTRA_MINUTE = "minute"
    const val EXTRA_LABEL = "label"
    const val EXTRA_SNOOZED = "snoozed"
    const val EXTRA_SNOOZE_ID = "snoozeId"
    const val EXTRA_ORIGINAL_HOUR = "originalHour"
    const val EXTRA_ORIGINAL_MINUTE = "originalMinute"

    /** 试听（预览）标记：禁止 snooze 与任何数据库写入。 */
    const val EXTRA_PREVIEW = "preview"

    /** 周期闹钟（第 1..N 天 / 周一..周日）。 */
    const val KIND_CYCLE = "cycle"

    /** 按具体日期的一次性闹钟。 */
    const val KIND_DATE = "date"

    /** 按日期闹钟的 requestCode 偏移，避免与周期闹钟 id 冲突。 */
    const val DATE_REQUEST_BASE = 1_000_000

    private const val SNOOZE_REQUEST_OFFSET = 100_000

    /**
     * 允许的数据库 id 上限：requestCode 用「相加偏移」分区（主响铃 / 停止 / showIntent /
     * snooze / 全屏五组），前提是 id 远小于偏移量。这里把隐含前提变成显式断言。
     */
    const val MAX_ALARM_ID = SNOOZE_REQUEST_OFFSET - 1

    /** 把「今天（now 所在日）的 hour:minute」换算成时间戳；用于响铃留痕与漏响对账。 */
    /**
     * 「原定时间」对应的毫秒：以 [now] 所在日为基准，若算出来是未来（跨午夜 snooze：
     * 23:55 的闹钟 00:05 触发），说明原时间属于前一天，回退一天（四轮复审 N5）。
     */
    fun expectedMillisOfOriginal(hour: Int, minute: Int, now: Long): Long {
        val zone = java.time.ZoneId.systemDefault()
        val firedDate = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayAt = firedDate.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        // 不能用「减 24 小时」：夏令时切换日会差一小时（例：2026-03-08 美东春季跳变）。
        // 正确做法是按本地日期减一天再取目标时刻。
        return if (todayAt > now) {
            firedDate.minusDays(1).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        } else {
            todayAt
        }
    }

    fun expectedMillisOfToday(hour: Int, minute: Int, now: Long): Long {
        val zone = java.time.ZoneId.systemDefault()
        val date = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    }

    /** 稍后提醒的 requestCode：kind 决定命名空间，id 决定槽位。 */
    fun snoozeRequestCode(kind: String, alarmId: Int): Int =
        schedulerId(kind, alarmId) + SNOOZE_REQUEST_OFFSET

    init {
        require(DATE_REQUEST_BASE > MAX_ALARM_ID) {
            "DATE_REQUEST_BASE($DATE_REQUEST_BASE) 必须大于 MAX_ALARM_ID($MAX_ALARM_ID)"
        }
    }

    /** 全屏响铃 Activity 的独立 requestCode 偏移，避免与 showIntent / snooze 槽位混用。 */
    const val FULLSCREEN_REQUEST_OFFSET = 200_000

    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 把 (类型, 数据库 id) 换算成全局唯一的调度 id。 */
    fun schedulerId(kind: String, alarmId: Int): Int {
        require(alarmId in 0..MAX_ALARM_ID) {
            "alarmId 超出 requestCode 命名空间: $alarmId（上限 $MAX_ALARM_ID）"
        }
        return if (kind == KIND_DATE) DATE_REQUEST_BASE + alarmId else alarmId
    }

    // ---------------------------------------------------------------------
    // 周期闹钟（原有逻辑保持不变）
    // ---------------------------------------------------------------------

    /** 计算某条周期闹钟的下一次触发时间；disabled 或无法找到返回 null。 */
    fun nextTriggerFor(
        alarm: AlarmEntity,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>,
        now: Long = System.currentTimeMillis()
    ): Long? {
        if (!alarm.enabled) return null
        val cycleLen = (settings?.cycleLength ?: 6).coerceAtLeast(1)
        val holidayMode = settings?.holidayModeEnabled ?: true
        val zone = ZoneId.systemDefault()
        // 注意：LocalDate.ofInstant 是 Java 9 新增，Android 直到 API 36 才有，
        // 用 atZone(...).toLocalDate() 保证 API 26+ 可用
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
        // 没有 settings（首启/数据缺失）时锚点必须由传入的 now 推导：
        // 之前用 LocalDate.now() 会读墙钟，导致这个「纯函数」结果依赖真实日期（测试在跨天后才失败）
        val anchor = settings?.cycleStartEpochDay ?: today

        for (offset in 0L until 4000L) {
            val candidateEpochDay = today + offset
            val dayIndex = Math.floorMod(candidateEpochDay - anchor, cycleLen.toLong())
            if (dayIndex != alarm.dayIndex.toLong()) continue
            if (isMutedOn(alarm, holidays, candidateEpochDay, holidayMode)) continue
            val millis = LocalDate.ofEpochDay(candidateEpochDay)
                .atTime(alarm.hour, alarm.minute)
                .atZone(zone)
                .toInstant()
                .toEpochMilli()
            if (millis > now) return millis
        }
        return null
    }

    /**
     * 判断某天该周期闹钟是否被静音：
     * 需要假期模式总开关打开、这条闹钟勾选了“假期静音”、
     * 且当天落在任意一段已启用假期（含调休连休）内。
     */
    fun isMutedOn(
        alarm: AlarmEntity,
        holidays: List<HolidayEntity>,
        epochDay: Long,
        holidayModeEnabled: Boolean
    ): Boolean {
        val inHolidayRange = holidays.any {
            it.enabled && epochDay in it.startEpochDay..it.endEpochDay
        }
        return HolidayMutePolicy.shouldMute(
            holidayModeEnabled,
            alarm.mutedDuringHoliday,
            inHolidayRange
        )
    }

    /** 用 setAlarmClock() 设置周期闹钟；无下一次触发则取消。 */
    fun scheduleAlarm(
        context: Context,
        alarm: AlarmEntity,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        // 跳过 / 临时静音的过滤统一由 EffectiveTriggerPolicy 负责（与审计、对账、首页、小组件同源）
        val triggerAt = EffectiveTriggerPolicy.nextCycleTrigger(context, alarm, settings, holidays)
        if (triggerAt == null) {
            cancelAlarm(context, alarm)
            return
        }
        val requestCode = alarm.id
        val operation = firePendingIntent(
            context = context,
            requestCode = requestCode,
            kind = KIND_CYCLE,
            alarmId = alarm.id,
            dayIndex = alarm.dayIndex,
            hour = alarm.hour,
            minute = alarm.minute,
            label = alarm.label,
            snoozed = false,
            ringtoneUri = alarm.ringtoneUri,
            vibrate = alarm.vibrate,
            rampVolume = alarm.rampVolume
        )
        setAlarmClock(am, triggerAt, operation, showPendingIntent(context, requestCode))
        // 先取消这条闹钟可能已存在的提前提醒：用户把「提前提醒」从 10 分钟改成关闭时，
        // 旧的那条仍然挂在系统里，会在关闭后依旧弹一次（五轮复审附录 B#8）
        cancelPreAlert(context, alarm.id, KIND_CYCLE, alarm.preAlertMinutes)
        schedulePreAlert(
            context = context,
            requestCode = requestCode,
            kind = KIND_CYCLE,
            alarmId = alarm.id,
            hour = alarm.hour,
            minute = alarm.minute,
            label = alarm.label,
            triggerAt = triggerAt,
            minutes = alarm.preAlertMinutes
        )
    }

    /**
     * 某条闹钟的排期是否真的还在系统里（PendingIntent 是否存在）。
     *
     * 用 FLAG_NO_CREATE 只查询不创建；requestCode 与 action 足以定位（extras 不参与相等判断）。
     */
    fun isScheduled(context: Context, kind: String, alarmId: Int): Boolean {
        val requestCode = schedulerId(kind, alarmId)
        val intent = Intent(context, com.cyclealarm.app.receiver.AlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ALARM_KIND, kind)
            .putExtra(EXTRA_ALARM_ID, alarmId)
        val existing = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        return existing != null
    }

    /**
     * 同步取消一条已持久化周期闹钟的主排期与提前提醒（不含 snooze）。
     * 恢复备份时要在事务提交后立刻取消旧排期，不能被 clearSnoozeForAlarm 的异步清理拖后。
     */
    fun cancelStoredAlarm(context: Context, alarm: AlarmEntity) {
        cancelBySchedulerId(context, alarm.id)
        cancelPreAlert(context, alarm.id, KIND_CYCLE, alarm.preAlertMinutes)
    }

    /** 同步取消一条已持久化按日期闹钟的排期与提前提醒（不含 snooze）。 */
    fun cancelStoredDateAlarm(context: Context, alarm: DateAlarmEntity) {
        cancelBySchedulerId(context, schedulerId(KIND_DATE, alarm.id))
        cancelPreAlert(context, alarm.id, KIND_DATE, 0)
    }

    /** 取消某条周期闹钟（含未触发的“稍后提醒”与提前提醒）。 */
    fun cancelAlarm(context: Context, alarm: AlarmEntity) {
        cancelStoredAlarm(context, alarm)
        clearSnoozeForAlarm(context, KIND_CYCLE, alarm.id)
    }

    /** 排一条「提前提醒」：到点只发通知，不响铃。 */
    private fun schedulePreAlert(
        context: Context,
        requestCode: Int,
        kind: String,
        alarmId: Int,
        hour: Int,
        minute: Int,
        label: String,
        triggerAt: Long,
        minutes: Int
    ) {
        val at = PreAlertPolicy.preAlertAt(triggerAt, minutes, System.currentTimeMillis())
        if (at == null) return
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
        val pi = preAlertPendingIntent(
            context, requestCode, kind, alarmId, hour, minute, label, minutes
        )
        // Doze 下 setAndAllowWhileIdle 最坏会晚 9 分钟，5/10 分钟的提前量就废了：
        // 有精确闹钟权限时用 setExactAndAllowWhileIdle，没有则退回不精确版本
        runCatching {
            val exact = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
                am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi)
            }
        }.onFailure { Log.e(TAG, "pre alert schedule failed id=$alarmId", it) }
    }

    private fun preAlertPendingIntent(
        context: Context,
        requestCode: Int,
        kind: String,
        alarmId: Int,
        hour: Int,
        minute: Int,
        label: String,
        minutes: Int
    ): PendingIntent {
        val intent = Intent(context, com.cyclealarm.app.receiver.AlarmReceiver::class.java)
            .setAction(ACTION_PRE_ALERT)
            .putExtra(EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_ALARM_KIND, kind)
            .putExtra(EXTRA_HOUR, hour)
            .putExtra(EXTRA_MINUTE, minute)
            .putExtra(EXTRA_LABEL, label)
            .putExtra(EXTRA_PRE_ALERT_MINUTES, minutes)
        return PendingIntent.getBroadcast(
            context,
            requestCode + PRE_ALERT_REQUEST_OFFSET,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelPreAlert(context: Context, alarmId: Int, kind: String, minutes: Int) {
        // 不能因为「当前 preAlertMinutes = 0」就跳过：用户正是从「有提醒」改成「关闭」时才需要取消
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
        val requestCode = schedulerId(kind, alarmId)
        val intent = android.content.Intent(
            context, com.cyclealarm.app.receiver.AlarmReceiver::class.java
        )
            .setAction(ACTION_PRE_ALERT)
            .putExtra(EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_ALARM_KIND, kind)
        // FLAG_NO_CREATE：本来没有就直接返回，避免每次全量重排凭空创建空 PI（第四轮审查 F5）
        val pi = android.app.PendingIntent.getBroadcast(
            context,
            requestCode + PRE_ALERT_REQUEST_OFFSET,
            intent,
            android.app.PendingIntent.FLAG_NO_CREATE or android.app.PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        runCatching { am.cancel(pi) }
    }

    // ---------------------------------------------------------------------
    // 按日期的一次性闹钟
    // ---------------------------------------------------------------------

    /** 计算某条按日期闹钟的下一次（也是唯一一次）触发时间；已过或静音返回 null。 */
    fun nextTriggerForDateAlarm(
        alarm: DateAlarmEntity,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>,
        now: Long = System.currentTimeMillis()
    ): Long? {
        if (!alarm.enabled) return null
        val holidayMode = settings?.holidayModeEnabled ?: true
        if (isMutedOnDate(alarm, holidays, alarm.epochDay, holidayMode)) return null
        val millis = LocalDate.ofEpochDay(alarm.epochDay)
            .atTime(alarm.hour, alarm.minute)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        return if (millis > now) millis else null
    }

    /** 某条按日期闹钟是否因假期被静音（一次性语义：静音即跳过当天）。 */
    fun isMutedOnDate(
        alarm: DateAlarmEntity,
        holidays: List<HolidayEntity>,
        epochDay: Long,
        holidayModeEnabled: Boolean
    ): Boolean {
        val inHolidayRange = holidays.any {
            it.enabled && epochDay in it.startEpochDay..it.endEpochDay
        }
        return HolidayMutePolicy.shouldMute(
            holidayModeEnabled,
            alarm.mutedDuringHoliday,
            inHolidayRange
        )
    }

    /** 排一条按日期的一次性闹钟；已过/静音则取消。 */
    fun scheduleDateAlarm(
        context: Context,
        alarm: DateAlarmEntity,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = EffectiveTriggerPolicy.nextDateTrigger(context, alarm, settings, holidays)
        if (triggerAt == null) {
            cancelDateAlarm(context, alarm)
            return
        }
        val requestCode = schedulerId(KIND_DATE, alarm.id)
        val operation = firePendingIntent(
            context = context,
            requestCode = requestCode,
            kind = KIND_DATE,
            alarmId = alarm.id,
            dayIndex = 0,
            hour = alarm.hour,
            minute = alarm.minute,
            label = alarm.label,
            snoozed = false
        )
        setAlarmClock(am, triggerAt, operation, showPendingIntent(context, requestCode))
    }

    /** 取消某条按日期闹钟（含未触发的“稍后提醒”）。 */
    fun cancelDateAlarm(context: Context, alarm: DateAlarmEntity) {
        cancelStoredDateAlarm(context, alarm)
        clearSnoozeForAlarm(context, KIND_DATE, alarm.id)
    }

    // ---------------------------------------------------------------------
    // 全量重建
    // ---------------------------------------------------------------------

    /** 排期重建结果：失败项不再是「只写日志」，恢复备份等流程要据此提示用户。 */
    data class RescheduleResult(
        val attempted: Int,
        val failed: List<String>
    ) {
        val allSucceeded: Boolean get() = failed.isEmpty()
    }

    /** 全量重建排期：周期闹钟 + 按日期闹钟。 */
    fun rescheduleAll(
        context: Context,
        alarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ): RescheduleResult {
        val failed = mutableListOf<String>()
        alarms.forEach { alarm ->
            runCatching { scheduleAlarm(context, alarm, settings, holidays) }
                .onFailure {
                    Log.e(TAG, "resync alarm failed id=${alarm.id}", it)
                    failed += "cycle:${alarm.id}"
                }
        }
        dateAlarms.forEach { alarm ->
            runCatching { scheduleDateAlarm(context, alarm, settings, holidays) }
                .onFailure {
                    Log.e(TAG, "resync date alarm failed id=${alarm.id}", it)
                    failed += "date:${alarm.id}"
                }
        }
        // 标记「这次是 App 自己改的排期」，避免后续广播触发无意义的对账。
        // 必须放在两个循环之外：没有按日期闹钟的用户原来这个守卫永远不会生效（四轮复审 N2）
        ResyncCheckpoint.markSelfWrite(context, System.currentTimeMillis())
        return RescheduleResult(attempted = alarms.size + dateAlarms.size, failed = failed)
    }

    /** 兼容旧调用：只重建周期闹钟。 */
    fun rescheduleAll(
        context: Context,
        alarms: List<AlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ) = rescheduleAll(context, alarms, emptyList(), settings, holidays)

    // ---------------------------------------------------------------------
    // 稍后提醒
    // ---------------------------------------------------------------------

    /** 稍后提醒（周期闹钟）。 */
    suspend fun snooze(context: Context, alarm: AlarmEntity, minutes: Int = 10): Boolean =
        snoozeAt(
            context = context,
            kind = KIND_CYCLE,
            alarmId = alarm.id,
            dayIndex = alarm.dayIndex,
            hour = alarm.hour,
            minute = alarm.minute,
            label = alarm.label,
            minutes = minutes
        )

    /**
     * 稍后提醒（通用）：响铃页对周期/按日期闹钟都走这里。
     * kind 决定 requestCode 命名空间，避免两类闹钟互相覆盖。
     */
    suspend fun snoozeAt(
        context: Context,
        kind: String,
        alarmId: Int,
        dayIndex: Int,
        hour: Int,
        minute: Int,
        label: String,
        minutes: Int = 10,
        originalHour: Int = hour,
        originalMinute: Int = minute
    ): Boolean = com.cyclealarm.app.core.ScheduleLock.withLock {
        // 并发「稍后」必须串行：否则可能出现「库是 B、系统排期是 A」（第八轮审查 §3）
        snoozeAtLocked(context, kind, alarmId, dayIndex, hour, minute, label, minutes, originalHour, originalMinute)
    }

    private suspend fun snoozeAtLocked(
        context: Context,
        kind: String,
        alarmId: Int,
        dayIndex: Int,
        hour: Int,
        minute: Int,
        label: String,
        minutes: Int,
        originalHour: Int,
        originalMinute: Int
    ): Boolean {
        if (!RingLaunchValidator.hasValidAlarmId(alarmId) || minutes <= 0) return false
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        val target = SnoozeTimePolicy.target(now, minutes)
        val requestCode = snoozeRequestCode(kind, alarmId)
        val snooze = runCatching {
            db.withTransaction {
                db.snoozeDao().deleteByAlarm(kind, alarmId.toLong())
                val entity = SnoozeEntity(
                    kind = kind,
                    alarmId = alarmId.toLong(),
                    dayIndex = dayIndex,
                    hour = originalHour,
                    minute = originalMinute,
                    label = label,
                    triggerAt = target.triggerAt,
                    requestCode = requestCode
                )
                entity.copy(id = db.snoozeDao().insert(entity))
            }
        }.onFailure {
            Log.e(TAG, "persist snooze failed kind=$kind alarmId=$alarmId", it)
        }.getOrNull() ?: return false
        if (!rescheduleStoredSnooze(context, snooze)) {
            runCatching { db.snoozeDao().deleteById(snooze.id) }
                .onFailure { Log.e(TAG, "delete failed snooze row id=${snooze.id}", it) }
            return false
        }
        // 稍后改变了「下次响铃」：小组件立刻刷新（第三轮 M6）
        runCatching { com.cyclealarm.app.widget.WidgetUpdater.updateAll(context) }
        return true
    }

    /** 从持久化记录重建一条未到期的 snooze。 */
    fun rescheduleStoredSnooze(context: Context, snooze: SnoozeEntity): Boolean {
        if (!SnoozeTimePolicy.shouldRestore(snooze.triggerAt, System.currentTimeMillis())) {
            return false
        }
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        val target = Instant.ofEpochMilli(snooze.triggerAt)
            .atZone(ZoneId.systemDefault())
            .toLocalTime()
        val operation = firePendingIntent(
            context = context,
            requestCode = snoozeRequestCode(snooze.kind, snooze.alarmId.toInt()),
            kind = snooze.kind,
            alarmId = snooze.alarmId.toInt(),
            dayIndex = snooze.dayIndex,
            hour = target.hour,
            minute = target.minute,
            label = snooze.label,
            snoozed = true,
            snoozeId = snooze.id,
            originalHour = snooze.hour,
            originalMinute = snooze.minute
        )
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.set(AlarmManager.RTC_WAKEUP, snooze.triggerAt, operation)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, snooze.triggerAt, operation)
            }
            true
        }.onFailure {
            Log.e(TAG, "snooze failed kind=${snooze.kind} alarmId=${snooze.alarmId}", it)
        }.getOrDefault(false)
    }

    /**
     * 同步取消一条**已持久化** snooze 的系统排期。
     * 恢复备份时库里的 snooze 会被整体替换，但恢复前已武装的 PendingIntent 不会自动消失，
     * 必须在事务提交后显式取消，否则旧「稍后」仍会在系统里到点响铃（0.6.10 审查 Critical）。
     */
    fun cancelStoredSnooze(context: Context, snooze: SnoozeEntity) {
        val alarmId = snooze.alarmId.toInt()
        if (!RingLaunchValidator.hasValidAlarmId(alarmId)) return
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        cancelByRequestCode(context, am, snoozeRequestCode(snooze.kind, alarmId))
    }

    /** 清掉某条原闹钟残留的 snooze 记录，并取消已武装的 PendingIntent（与 cancelAlarm 对称）。 */
    fun clearSnoozeForAlarm(context: Context, kind: String, alarmId: Int) {
        if (!RingLaunchValidator.hasValidAlarmId(alarmId)) return
        val appContext = context.applicationContext
        cleanupScope.launch {
            runCatching {
                // 取消 PI 与删除行必须在同一把锁的临界区内：
                // 否则「先取消旧 PI → snoozeAt 建新行+新 PI → 清理删新行」会留下不响的幽灵记录；
                // 或者「删旧行 → snoozeAt 建新行」后旧 PI 已被取消但新 PI 又被覆盖。
                // 锁内一致地表现为：要么停铃清理生效（行与 PI 都没了），要么 snooze 生效（两者都保留）
                // （第三轮 H7）
                ScheduleLock.withLock {
                    val am = appContext.getSystemService(AlarmManager::class.java)
                    if (am != null) {
                        cancelByRequestCode(appContext, am, snoozeRequestCode(kind, alarmId))
                    }
                    val dao = AppDatabase.get(appContext).snoozeDao()
                    dao.idsByAlarm(kind, alarmId.toLong()).forEach { dao.deleteById(it) }
                }
            }.onFailure {
                Log.e(TAG, "clear snooze failed kind=$kind alarmId=$alarmId", it)
            }
        }
    }

    // ---------------------------------------------------------------------
    // 内部实现
    // ---------------------------------------------------------------------

    private fun setAlarmClock(
        am: AlarmManager,
        triggerAt: Long,
        operation: PendingIntent,
        showIntent: PendingIntent
    ) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                // Android 12+ 未授予精确闹钟权限：先降级为不精确闹钟，避免启动崩溃；
                // 用户在权限引导中授权后，回到前台会自动切换回精确排期。
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, operation)
            } else {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), operation)
            }
        } catch (e: SecurityException) {
            // 兜底：仍失败时用不精确闹钟，绝不让排期异常导致应用崩溃
            runCatching { am.set(AlarmManager.RTC_WAKEUP, triggerAt, operation) }
        }
    }

    private fun showPendingIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** 按调度 id 取消主闹钟与稍后提醒两条 PendingIntent。 */
    private fun cancelBySchedulerId(context: Context, schedulerId: Int) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        cancelByRequestCode(context, am, schedulerId)
        cancelByRequestCode(context, am, schedulerId + SNOOZE_REQUEST_OFFSET)
    }

    private fun cancelByRequestCode(context: Context, am: AlarmManager, requestCode: Int) {
        val operation = PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, AlarmReceiver::class.java).setAction(ACTION_FIRE),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (operation != null) {
            am.cancel(operation)
            operation.cancel()
        }
    }

    private fun firePendingIntent(
        context: Context,
        requestCode: Int,
        kind: String,
        alarmId: Int,
        dayIndex: Int,
        hour: Int,
        minute: Int,
        label: String,
        snoozed: Boolean,
        snoozeId: Long? = null,
        originalHour: Int? = null,
        originalMinute: Int? = null,
        ringtoneUri: String? = null,
        vibrate: Boolean = true,
        rampVolume: Boolean = false
    ): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_ALARM_KIND, kind)
            .putExtra(EXTRA_DAY_INDEX, dayIndex)
            .putExtra(EXTRA_HOUR, hour)
            .putExtra(EXTRA_MINUTE, minute)
            .putExtra(EXTRA_LABEL, label)
        if (snoozed) intent.putExtra(EXTRA_SNOOZED, true)
        if (snoozeId != null) intent.putExtra(EXTRA_SNOOZE_ID, snoozeId)
        if (originalHour != null && originalMinute != null) {
            intent.putExtra(EXTRA_ORIGINAL_HOUR, originalHour)
            intent.putExtra(EXTRA_ORIGINAL_MINUTE, originalMinute)
        }
        ringtoneUri?.let { intent.putExtra(EXTRA_RINGTONE_URI, it) }
        intent.putExtra(EXTRA_VIBRATE, vibrate)
        intent.putExtra(EXTRA_RAMP_VOLUME, rampVolume)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
