package com.cyclealarm.app.core

import android.app.AlarmManager
import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.cyclealarm.app.data.AlarmEntity
import com.cyclealarm.app.data.AppDatabase
import com.cyclealarm.app.data.AppSettingsEntity
import com.cyclealarm.app.data.DateAlarmEntity
import com.cyclealarm.app.data.HolidayEntity
import java.time.LocalDate

/**
 * 从数据库读取全部配置并重建闹钟排期（周期闹钟 + 按日期闹钟）。
 *
 * 0.2.3 起多了两件事：
 * 1) 漏响审计：用 SharedPreferences 检查点判断「上次检查到现在」是否有应触发却没触发的闹钟；
 * 2) 排期对账：重排后与 AlarmManager.getNextAlarmClock() 比对，不一致立即重排一次并记日志。
 */
object AlarmResyncHelper {
    private const val TAG = "AlarmResyncHelper"

    suspend fun resyncAll(context: Context, auditMissed: Boolean = true): AlarmScheduler.RescheduleResult = ScheduleLock.withLock {
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        // 系统时间被向前跳超过审计窗口（>24h）时，这段窗口不可信；
        // 直接把检查点锚到今天，否则 shouldAudit 会永久返回 false（第九轮 M2）
        val lastCheckBefore = ResyncCheckpoint.lastCheckAt(context)
        if (lastCheckBefore > 0L && now - lastCheckBefore > ResyncAuditPolicy.MAX_LOOKBACK_MS) {
            ResyncCheckpoint.markChecked(context, now)
        }

        // 先读数据（含已过期的按日期闹钟）再做审计：否则「跨天的日期闹钟」会被提前清掉而漏报
        val cycleAlarms = db.alarmDao().getAll()
        val dateAlarms = db.dateAlarmDao().getAll()
        val settings = db.settingsDao().get()
        val holidays = db.holidayDao().getAll()

        // 间隔不足 10 分钟时 findMissed 会直接返回空：这时不能推进 checkpoint，
        // 否则窗口内的漏响会被永久跳过（0.6.12 审查 §8）
        val didAudit = auditMissed &&
            ResyncAuditPolicy.shouldAudit(ResyncCheckpoint.lastCheckAt(context), now)
        if (didAudit) {
            auditMissed(context, now, cycleAlarms, dateAlarms, settings, holidays)
        }

        // 审计完成后再清理已过期的按日期闹钟；但仍有未到期 snooze 的父闹钟要保留，
        // 否则 23:55 的日期闹钟 snooze 到 00:05 会被重排清掉（第九轮 H4）
        runCatching {
            val today = LocalDate.now().toEpochDay()
            val protectedIds = db.snoozeDao().getAll()
                .filter { it.kind == AlarmScheduler.KIND_DATE && it.triggerAt > now }
                .map { it.alarmId.toInt() }
                .toSet()
            db.dateAlarmDao().getAll()
                .filter { it.epochDay < today && it.id !in protectedIds }
                .forEach { db.dateAlarmDao().deleteById(it.id) }
        }

        // 响铃事件只保留最近 7 天，避免无限增长
        runCatching { db.ringEventDao().deleteBefore(now - 7L * 24 * 60 * 60_000L) }

        val snoozes = db.withTransaction {
            db.snoozeDao().deleteExpired(now)
            db.snoozeDao().getAll()
        }

        // 仍有未到期 snooze 的过期日期闹钟不能交给普通排期：
        // scheduleDateAlarm 会走 cancelDateAlarm，把刚恢复的 snooze 清掉（第三轮 H5）
        val protectedDateIds = db.snoozeDao().getAll()
            .filter { it.kind == AlarmScheduler.KIND_DATE && it.triggerAt > now }
            .map { it.alarmId.toInt() }
            .toSet()
        val dateAlarmsForScheduling = dateAlarms.filterNot { it.id in protectedDateIds }
        val reschedule = AlarmScheduler.rescheduleAll(
            context, cycleAlarms, dateAlarmsForScheduling, settings, holidays
        )
        val snoozeFailures = mutableListOf<String>()

        snoozes.forEach { snooze ->
            // 恢复前校验父闹钟仍然存在且启用，否则删掉记录（避免「删了闹钟还响」）
            val parentEnabled = when (snooze.kind) {
                AlarmScheduler.KIND_DATE ->
                    dateAlarms.any { it.id.toLong() == snooze.alarmId && it.enabled }
                else ->
                    cycleAlarms.any { it.id.toLong() == snooze.alarmId && it.enabled }
            }
            if (parentEnabled && SnoozeTimePolicy.shouldRestore(snooze.triggerAt, now)) {
                if (!AlarmScheduler.rescheduleStoredSnooze(context, snooze)) {
                    snoozeFailures += "snooze:${snooze.kind}:${snooze.alarmId}"
                }
            } else {
                db.snoozeDao().deleteById(snooze.id)
            }
        }

        reconcileNextAlarm(context, now, cycleAlarms, dateAlarms, settings, holidays)
        if (didAudit) {
            // 只有真的审计了这一段时间才能推进 checkpoint。
            // auditMissed=false（改时间/时区、手动重排等）推进的话，待上报的「未响事件」会被吞掉
            ResyncCheckpoint.markChecked(context, now)
        }
        // 排期变化后同步刷新桌面小组件（没有小组件时内部直接返回）
        runCatching { com.cyclealarm.app.widget.WidgetUpdater.updateAll(context) }

        return@withLock AlarmScheduler.RescheduleResult(
            attempted = reschedule.attempted + snoozes.size,
            failed = reschedule.failed + snoozeFailures
        )
    }

    /**
     * 只做对账，不重排、不做漏响审计：供 NEXT_ALARM_CLOCK_CHANGED 使用。
     *
     * 自己重排后系统会再发一次该广播，此时「期望值 == 实际值」，对账什么都不做，
     * 因此不会形成循环。
     */
    suspend fun auditNextAlarm(context: Context) = ScheduleLock.withLock {
        // 对账同样在排期锁内读库：它会把「期望排期」和系统实际值比较后重排，
        // 锁外执行会用旧快照覆盖用户刚保存的新时间（第三轮 H6）
        val now = System.currentTimeMillis()
        // 刚由本 App 改过排期：这条广播就是自己触发的，短时间内不再对账
        val lastSelfWrite = ResyncCheckpoint.lastSelfWriteAt(context)
        if (lastSelfWrite > 0L && now - lastSelfWrite in 0..3_000L) {
            Log.d(TAG, "skip audit: self write ${now - lastSelfWrite}ms ago")
        } else {
            val db = AppDatabase.get(context)
            reconcileNextAlarm(
                context = context,
                now = now,
                cycleAlarms = db.alarmDao().getAll(),
                dateAlarms = db.dateAlarmDao().getAll(),
                settings = db.settingsDao().get(),
                holidays = db.holidayDao().getAll()
            )
        }
    }

    private suspend fun auditMissed(
        context: Context,
        now: Long,
        cycleAlarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ) {
        val lastCheck = ResyncCheckpoint.lastCheckAt(context)
        // 计算式判定：覆盖「设备关机，事件压根没登记」的情况
        // 跳过列表按 (kind, alarmId) 缓存：审计循环里不重复读 SharedPreferences
        val skipsCache = HashMap<Pair<String, Int>, Set<Long>>()
        val computed = ResyncAuditPolicy.findMissed(
            now = now,
            lastCheckAt = lastCheck,
            cycleAlarms = cycleAlarms,
            dateAlarms = dateAlarms,
            settings = settings,
            holidays = holidays,
            firedAts = ResyncCheckpoint.recentFires(context, now),
            firedKeys = ResyncCheckpoint.recentFiredIdentities(context, now),
            identitySinceAt = ResyncCheckpoint.identitySince(context),
            cycleNext = EffectiveTriggerPolicy.cycleTriggerResolver(context, settings, holidays),
            mutedDays = TemporaryMuteStore.mutedDays(context),
            isSkipped = { kind, alarmId, triggerAt ->
                skipsCache.getOrPut(kind to alarmId) {
                    TemporaryMuteStore.skipsFor(context, kind, alarmId)
                }.contains(triggerAt)
            }
        )
        // 事件式判定：覆盖「登记了但没真的响」（响铃服务启动失败）
        val fromEvents = runCatching {
            AppDatabase.get(context).ringEventDao()
                .missedBetween(lastCheck.coerceAtLeast(0L), now)
                .map { MissedAlarm(it.label, it.expectedAt, it.alarmKind, it.alarmId) }
        }.getOrDefault(emptyList())

        val missed = MissedAlarmMergePolicy.merge(computed, fromEvents, lastCheck)
        if (missed.isEmpty()) return
        Log.w(TAG, "detected ${missed.size} missed alarms since $lastCheck")
        MissedAlarmNotifier.notifyMissed(context, missed)
        ResyncCheckpoint.recordMissed(context, now, missed.size)
    }

    /** 与系统侧 nextAlarmClock 对账：不一致说明排期没落下去，重排一次并记日志。 */
    private fun reconcileNextAlarm(
        context: Context,
        now: Long,
        cycleAlarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        // 没有精确闹钟权限时排期会降级为不精确闹钟，nextAlarmClock 与期望值天然不一致，
        // 此时反复重排没有意义（三轮复审 §4.2）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            !manager.canScheduleExactAlarms()
        ) {
            Log.w(TAG, "skip reconciliation: exact alarm permission not granted")
            return
        }
        val expected = expectedNextTrigger(context, now, cycleAlarms, dateAlarms, settings, holidays) ?: return
        val actual = manager.nextAlarmClock?.triggerTime

        // 逐条检查：凡是我们算出「还有下一次」的闹钟，它的 PendingIntent 是否真的还在系统里。
        // 只看最早的 nextAlarmClock 会漏掉第 2 条以后丢掉的闹钟（三轮复审 §4.1）。
        var missing = 0
        // 用「生效触发点」判断：被跳过/静音的闹钟本来就没有 PendingIntent，不能算缺失
        cycleAlarms.filter { it.enabled }.forEach { alarm ->
            val next = EffectiveTriggerPolicy.nextCycleTrigger(context, alarm, settings, holidays, now)
                ?: return@forEach
            if (next > now && !AlarmScheduler.isScheduled(context, AlarmScheduler.KIND_CYCLE, alarm.id)) {
                missing++
            }
        }
        dateAlarms.filter { it.enabled }.forEach { alarm ->
            val next = EffectiveTriggerPolicy.nextDateTrigger(context, alarm, settings, holidays, now)
                ?: return@forEach
            if (next > now && !AlarmScheduler.isScheduled(context, AlarmScheduler.KIND_DATE, alarm.id)) {
                missing++
            }
        }

        val action = ReconcilePolicy.decide(expected, actual, missing)
        val code = ReconcilePolicy.diagnosticCode(action)
        if (code != null) {
            Log.w(TAG, "reconcile action=$action missing=$missing expected=$expected actual=$actual")
            ResyncCheckpoint.recordDiagnostic(context, now, code)
        } else {
            // 对得上也要写回「正常」：否则排期诊断永远显示上一次异常（可能是一周前的）
            ResyncCheckpoint.recordDiagnostic(context, now, ResyncCheckpoint.DiagnosticCode.OK)
        }
        when (action) {
            ReconcilePolicy.Action.RESCHEDULE_MISSING,
            ReconcilePolicy.Action.RESCHEDULE_EMPTY,
            ReconcilePolicy.Action.RESCHEDULE_LATER ->
                AlarmScheduler.rescheduleAll(context, cycleAlarms, dateAlarms, settings, holidays)

            ReconcilePolicy.Action.LOG_STALE, ReconcilePolicy.Action.NONE -> Unit
        }
    }

    /** 所有启用闹钟里最近的一次触发；没有则 null。 */
    private fun expectedNextTrigger(
        context: Context,
        now: Long,
        cycleAlarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>,
        settings: AppSettingsEntity?,
        holidays: List<HolidayEntity>
    ): Long? {
        if (settings == null) return null
        var best: Long? = null
        cycleAlarms.filter { it.enabled }.forEach { alarm ->
            val next = EffectiveTriggerPolicy.nextCycleTrigger(context, alarm, settings, holidays, now)
            if (next != null && (best == null || next < best!!)) best = next
        }
        dateAlarms.filter { it.enabled }.forEach { alarm ->
            val next = EffectiveTriggerPolicy.nextDateTrigger(context, alarm, settings, holidays, now)
            if (next != null && (best == null || next < best!!)) best = next
        }
        return best
    }
}
