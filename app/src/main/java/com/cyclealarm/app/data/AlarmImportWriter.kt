package com.cyclealarm.app.data

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.cyclealarm.app.core.AlarmResyncHelper
import com.cyclealarm.app.core.AlarmScheduler
import com.cyclealarm.app.core.DayPlanAlarmSync
import com.cyclealarm.app.importer.ImportedEntry
import com.cyclealarm.app.importer.ScheduleKind
import java.time.LocalDate

/**
 * 导入结果 → 数据库的唯一写入入口。
 * 数据库变更与导入快照位于同一事务；AlarmManager 操作只在事务提交后执行。
 */
class AlarmImportWriter(private val context: Context) {

    /**
     * 导入前快照。
     *
     * v2 起包含 day_plans 与 activity_types：撤销时能把「安排」也恢复回去，
     * batchId 用来标识同一批导入，便于诊断与后续按批次撤销。
     */
    data class Snapshot(
        val alarms: List<AlarmEntity>,
        val dateAlarms: List<DateAlarmEntity>,
        val settings: AppSettingsEntity?,
        val dayPlans: List<DayPlanEntity> = emptyList(),
        val activityTypes: List<ActivityTypeEntity> = emptyList(),
        /** 快照是否包含 day_plans（V2+）：空列表也是有效内容，撤销时必须清空当前安排。 */
        val dayPlansIncluded: Boolean = true,
        /** 快照是否包含 activity_types（V2+）。 */
        val activityTypesIncluded: Boolean = true,
        /** 导入前的 snooze（0.6.14 起包含，撤销时完整恢复）。 */
        val snoozes: List<SnoozeEntity> = emptyList(),
        /** 快照是否包含 snooze：老快照没有，撤销时不能清掉当前 snooze。 */
        val snoozesIncluded: Boolean = false,
        val batchId: Long = 0L
    )

    data class WriteResult(
        val cycleCount: Int,
        val dateCount: Int,
        val switchedToWeekly: Boolean,
        /** 因未确认循环切换而被跳过的周条目数（正常 UI 路径为 0）。 */
        val skippedWeeklyCount: Int = 0,
        /** 导入后重排是否有失败项（数据已写入，但可能没排上系统闹钟；第九轮 M6）。 */
        val rescheduleFailed: Boolean = false
    )

    private data class TransactionWrite(
        val result: WriteResult,
        val alarmsToCancel: List<AlarmEntity>,
        val dateAlarmsToCancel: List<DateAlarmEntity>
    )

    private data class TransactionUndo(
        val alarmsToCancel: List<AlarmEntity>,
        val dateAlarmsToCancel: List<DateAlarmEntity>
    )

    /**
     * @param weeklySwitchConfirmed 调用方是否已明确同意「把循环方式改为每周」。
     *   UI 的确认卡片会传 true；其它调用方默认 false，此时周条目不会被写入，循环配置保持不变。
     */
    suspend fun write(
        entries: List<ImportedEntry>,
        overwrite: Boolean,
        weeklySwitchConfirmed: Boolean = false
    ): WriteResult = com.cyclealarm.app.core.ScheduleLock.withLock {
        // 0.6.17（第九轮 H5）：快照读取 + 导入写入 + 排期重建在同一把锁里，
        // 避免读到旧状态后在写入时数据已变（响铃 snooze / 编辑保存等）。
        writeLocked(entries, overwrite, weeklySwitchConfirmed)
    }

    private suspend fun writeLocked(
        entries: List<ImportedEntry>,
        overwrite: Boolean,
        weeklySwitchConfirmed: Boolean
    ): WriteResult {
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        // 快照读取与编码放在事务外：编码是纯 CPU 工作，不该占着数据库锁
        val snapshot = Snapshot(
            alarms = db.alarmDao().getAll(),
            dateAlarms = db.dateAlarmDao().getAll(),
            settings = db.settingsDao().get(),
            dayPlans = db.dayPlanDao().getAll(),
            activityTypes = db.activityTypeDao().getAll(),
            snoozes = db.snoozeDao().getAll(),
            snoozesIncluded = true,
            batchId = now
        )
        val snapshotPayload = ImportSnapshotCodec.encode(snapshot)
        val transaction = db.withTransaction {
            db.importSnapshotDao().deleteExpired(now)
            db.importSnapshotDao().upsert(
                ImportSnapshotEntity(
                    payload = snapshotPayload,
                    createdAt = now,
                    expiresAt = now + SNAPSHOT_LIFETIME_MS
                )
            )

            val alarmsToCancel = mutableListOf<AlarmEntity>()
            val dateAlarmsToCancel = mutableListOf<DateAlarmEntity>()
            if (overwrite) {
                alarmsToCancel += snapshot.alarms
                dateAlarmsToCancel += snapshot.dateAlarms
                db.alarmDao().deleteAll()
                db.dateAlarmDao().deleteAll()
            }

            val weeklyEntries = entries.filter { it.kind == ScheduleKind.WEEKLY }
            val datedEntries = entries.filter { it.kind == ScheduleKind.DATED }
            // 写入层门禁：未经确认不得改用户的循环配置（UI 只是其中一个调用方）
            val allowWeeklySwitch =
                ImportWeeklyPolicy.allowCycleSwitch(entries, weeklySwitchConfirmed)
            val weeklySwitch = if (allowWeeklySwitch) ensureWeekly(db) else false to emptyList()
            alarmsToCancel += weeklySwitch.second
            val weeklySource = if (allowWeeklySwitch) weeklyEntries else emptyList()

            val existingCycle = ImportWritePolicy.existingCycleKeys(
                snapshot.alarms,
                overwrite
            ).toMutableSet()
            val existingDated = ImportWritePolicy.existingDateKeys(
                snapshot.dateAlarms,
                overwrite
            ).toMutableSet()

            val newCycle = weeklySource.mapNotNull { entry ->
                val weekday = entry.weekday ?: return@mapNotNull null
                val key = Triple(weekday - 1, entry.hour, entry.minute)
                if (!existingCycle.add(key)) return@mapNotNull null
                AlarmEntity(
                    dayIndex = weekday - 1,
                    hour = entry.hour,
                    minute = entry.minute,
                    enabled = true,
                    mutedDuringHoliday = true,
                    label = entry.title
                )
            }
            newCycle.forEach { db.alarmDao().upsert(it) }

            val newDated = datedEntries.mapNotNull { entry ->
                val epochDay = entry.epochDay ?: return@mapNotNull null
                val key = Triple(epochDay, entry.hour, entry.minute)
                if (!existingDated.add(key)) return@mapNotNull null
                DateAlarmEntity(
                    epochDay = epochDay,
                    hour = entry.hour,
                    minute = entry.minute,
                    enabled = true,
                    mutedDuringHoliday = true,
                    label = entry.title
                )
            }
            db.dateAlarmDao().upsertAll(newDated)

            // 覆盖导入可能删掉安排生成的闹钟；数据库同步仍在本事务内完成。
            alarmsToCancel += DayPlanAlarmSync.syncFromDatabaseOnly(db)

            TransactionWrite(
                result = WriteResult(
                    cycleCount = newCycle.size,
                    dateCount = newDated.size,
                    switchedToWeekly = weeklySwitch.first,
                    skippedWeeklyCount = if (allowWeeklySwitch) 0 else weeklyEntries.size
                ),
                alarmsToCancel = alarmsToCancel.distinctBy { it.id },
                dateAlarmsToCancel = dateAlarmsToCancel.distinctBy { it.id }
            )
        }

        cancelSchedules(transaction.alarmsToCancel, transaction.dateAlarmsToCancel)
        val resyncOutcome = runCatching { AlarmResyncHelper.resyncAll(context, auditMissed = false) }
            .onFailure { Log.e(TAG, "resync after import failed", it) }
        val resyncFailed = resyncOutcome.isFailure ||
            (resyncOutcome.getOrNull()?.allSucceeded == false)
        return transaction.result.copy(rescheduleFailed = resyncFailed)
    }

    /** 切到「每周」循环；只改数据库，排期由调用方在事务提交后处理。 */
    private suspend fun ensureWeekly(db: AppDatabase): Pair<Boolean, List<AlarmEntity>> {
        val settings = db.settingsDao().get() ?: return false to emptyList()
        val today = LocalDate.now()
        val monday = today.toEpochDay() - (today.dayOfWeek.value - 1)
        val alreadyWeekly = settings.cycleType == CycleTypes.WEEKLY &&
            settings.cycleLength == 7 &&
            settings.cycleStartEpochDay == monday
        if (alreadyWeekly) return false to emptyList()

        // 只回收「安排生成」的越界闹钟；手动/导入的闹钟保留（排期侧自然不会命中），
        // 旧实现 deleteFromIndex(7) 会把用户手动加的闹钟永久删掉（四轮复审 H2）
        val alarmsToCancel = db.alarmDao().getAll()
            .filter { it.dayIndex >= 7 && it.planGenerated }
        db.alarmDao().deletePlanGeneratedFromIndex(7)
        // 注意：**不删除** day_plans。
        // 撤销快照不包含 day_plans，删了就再也恢复不了（三轮复审 §3.2 判定的数据丢失）。
        // 幽灵闹钟改由排期侧过滤：DayPlanAlarmSync 只处理 dayIndex < cycleLength 的安排。
        db.settingsDao().upsert(
            settings.copy(
                cycleType = CycleTypes.WEEKLY,
                cycleLength = 7,
                cycleStartEpochDay = monday
            )
        )
        return true to alarmsToCancel
    }

    /** 撤销结果：区分「没有快照」与「快照损坏」，UI 才能给出不同提示。 */
    sealed interface UndoResult {
        /** 撤销后的重排是否全部成功（第三轮 H10）。 */
        data class Success(val rescheduleFailed: Boolean = false) : UndoResult
        data object NoSnapshot : UndoResult
        data object Corrupted : UndoResult
    }

    /**
     * 撤销预览：导入之后新增、且不在快照里的条目。
     * 撤销是「恢复快照」，这些条目会被一并回滚，需要用户确认。
     */
    data class UndoPreview(
        val extraAlarms: Int = 0,
        val extraDateAlarms: Int = 0,
        val extraTypes: Int = 0,
        val extraPlans: Int = 0,
        /** 导入后新建、撤销会回滚掉的 snooze 数（第九轮 H7）。 */
        val extraSnoozes: Int = 0,
        /** 同 id 但内容被改过的条目数：撤销会覆盖这些修改（第三轮 M7）。 */
        val changedEntries: Int = 0
    ) {
        val total: Int
            get() = extraAlarms + extraDateAlarms + extraTypes + extraPlans +
                extraSnoozes + changedEntries
        val hasExtras: Boolean get() = total > 0
    }

    private sealed interface UndoOutcome {
        data class Success(val undo: TransactionUndo) : UndoOutcome
        data object Corrupted : UndoOutcome
    }

    /**
     * 撤销：事务内恢复快照。
     * - 快照损坏时清掉它并返回 [UndoResult.Corrupted]，避免永久卡死撤销；
     * - 只取消「导入后新增」的闹钟排期，旧闹钟与它们的 snooze 不动（由 resync 重建）。
     */
    /** 撤销前预览：返回「导入后新增、撤销会一并丢失」的条目数；无可撤销快照时返回 null。 */
    suspend fun previewUndo(): UndoPreview? {
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        val stored = db.importSnapshotDao().get() ?: return null
        if (stored.expiresAt <= now) return null
        val snapshot = runCatching { ImportSnapshotCodec.decode(stored.payload) }.getOrNull()
            ?: return null
        val currentAlarms = db.alarmDao().getAll()
        val currentDate = db.dateAlarmDao().getAll()
        val currentTypes = db.activityTypeDao().getAll()
        val currentPlans = db.dayPlanDao().getAll()
        val currentSnoozes = db.snoozeDao().getAll()
        val snapshotSnoozeKeys = snapshot.snoozes.map { it.kind to it.alarmId }.toSet()
        // 计数（含「同 id 内容被改」）抽成纯策略，便于单测（第三轮 M7）
        val counts = com.cyclealarm.app.core.UndoPreviewPolicy.compute(
            currentAlarms = currentAlarms,
            snapshotAlarms = snapshot.alarms,
            currentDateAlarms = currentDate,
            snapshotDateAlarms = snapshot.dateAlarms,
            currentTypes = currentTypes,
            snapshotTypes = snapshot.activityTypes,
            currentPlans = currentPlans,
            snapshotPlans = snapshot.dayPlans,
            includeTypes = snapshot.activityTypesIncluded,
            includePlans = snapshot.dayPlansIncluded
        )

        return UndoPreview(
            extraAlarms = counts.extraAlarms,
            extraDateAlarms = counts.extraDateAlarms,
            extraTypes = counts.extraTypes,
            extraPlans = counts.extraPlans,
            extraSnoozes = if (snapshot.snoozesIncluded) {
                currentSnoozes.count { (it.kind to it.alarmId) !in snapshotSnoozeKeys }
            } else 0,
            changedEntries = counts.changedEntries
        )
    }

    suspend fun undo(): UndoResult {
        val db = AppDatabase.get(context)
        val now = System.currentTimeMillis()
        val outcome: UndoOutcome? = db.withTransaction {
            val stored = db.importSnapshotDao().get()
            if (stored == null || stored.expiresAt <= now) {
                db.importSnapshotDao().deleteAll()
                return@withTransaction null
            }

            val snapshot = runCatching { ImportSnapshotCodec.decode(stored.payload) }
                .getOrElse {
                    Log.e(TAG, "decode import snapshot failed, dropping it", it)
                    db.importSnapshotDao().deleteAll()
                    return@withTransaction UndoOutcome.Corrupted
                }

            val currentAlarms = db.alarmDao().getAll()
            val currentDated = db.dateAlarmDao().getAll()
            val currentSnoozes = db.snoozeDao().getAll()
            db.alarmDao().deleteAll()
            db.dateAlarmDao().deleteAll()
            snapshot.alarms.forEach { db.alarmDao().upsert(it) }
            db.dateAlarmDao().upsertAll(snapshot.dateAlarms)
            snapshot.settings?.let { db.settingsDao().upsert(it) }

            // v2+ 快照：安排与安排类型一并恢复（空列表也要清空当前安排）；
            // v1 老快照两项都标记为未包含 → 不动用户当前安排（第九轮 H6）
            if (snapshot.dayPlansIncluded || snapshot.activityTypesIncluded) {
                db.dayPlanDao().deleteAll()
                db.activityTypeDao().deleteAll()
                snapshot.activityTypes.forEach { db.activityTypeDao().upsert(it) }
                snapshot.dayPlans.forEach { db.dayPlanDao().upsert(it) }
            }

            // 0.6.14：撤销必须把导入前的 snooze 也恢复回来，否则「旧闹钟恢复了、稍后提醒丢了」
            if (snapshot.snoozesIncluded) {
                db.snoozeDao().deleteAll()
                val currentByKey = currentSnoozes.associateBy { it.kind to it.alarmId }
                snapshot.snoozes
                    .filterNot { snapshotSnooze ->
                        val newest = currentByKey[snapshotSnooze.kind to snapshotSnooze.alarmId]
                        newest != null && newest.triggerAt > snapshotSnooze.triggerAt
                    }
                    .forEach { db.snoozeDao().insert(it) }
                // 导入后新建、且父闹钟在快照里仍然有效的 snooze 保留下来，
                // 不再静默删除（第九轮 H7）
                val snapshotKeys = snapshot.snoozes.map { it.kind to it.alarmId }.toSet()
                currentSnoozes
                    .filter { it.triggerAt > now }
                    .filter { snooze ->
                        when (snooze.kind) {
                            AlarmScheduler.KIND_DATE -> snapshot.dateAlarms.any {
                                it.id.toLong() == snooze.alarmId && it.enabled
                            }
                            else -> snapshot.alarms.any {
                                it.id.toLong() == snooze.alarmId && it.enabled
                            }
                        }
                    }
                    .forEach { runCatching { db.snoozeDao().insert(it) } }
            }

            val planAlarmsToCancel = DayPlanAlarmSync.syncFromDatabaseOnly(db)
            db.importSnapshotDao().deleteAll()

            val removedAlarmIds = ImportUndoPolicy.idsToCancelAfterUndo(
                currentIds = currentAlarms.map { it.id },
                snapshotIds = snapshot.alarms.map { it.id }
            ).toSet()
            val removedDateIds = ImportUndoPolicy.idsToCancelAfterUndo(
                currentIds = currentDated.map { it.id },
                snapshotIds = snapshot.dateAlarms.map { it.id }
            ).toSet()
            UndoOutcome.Success(
                TransactionUndo(
                    alarmsToCancel = (
                        currentAlarms.filter { it.id in removedAlarmIds } + planAlarmsToCancel
                        ).distinctBy { it.id },
                    dateAlarmsToCancel = currentDated
                        .filter { it.id in removedDateIds }
                        .distinctBy { it.id }
                )
            )
        }

        return when (outcome) {
            is UndoOutcome.Success -> {
                cancelSchedules(outcome.undo.alarmsToCancel, outcome.undo.dateAlarmsToCancel)
                val resyncOutcome = runCatching { AlarmResyncHelper.resyncAll(context, auditMissed = false) }
                    .onFailure { Log.e(TAG, "resync after undo failed", it) }
                UndoResult.Success(
                    rescheduleFailed = resyncOutcome.isFailure ||
                        (resyncOutcome.getOrNull()?.allSucceeded == false)
                )
            }

            is UndoOutcome.Corrupted -> UndoResult.Corrupted
            null -> UndoResult.NoSnapshot
        }
    }

    suspend fun hasUndoSnapshot(now: Long = System.currentTimeMillis()): Boolean {
        val db = AppDatabase.get(context)
        // 只读检查：不需要写事务
        db.importSnapshotDao().deleteExpired(now)
        return db.importSnapshotDao().get() != null
    }

    private suspend fun cancelSchedules(
        alarms: List<AlarmEntity>,
        dateAlarms: List<DateAlarmEntity>
    ) {
        val db = AppDatabase.get(context)
        runCatching {
            db.withTransaction {
                alarms.forEach { alarm ->
                    db.snoozeDao().deleteByAlarm(AlarmScheduler.KIND_CYCLE, alarm.id.toLong())
                }
                dateAlarms.forEach { alarm ->
                    db.snoozeDao().deleteByAlarm(AlarmScheduler.KIND_DATE, alarm.id.toLong())
                }
            }
        }.onFailure { Log.e(TAG, "clear replaced snoozes failed", it) }
        alarms.forEach { alarm ->
            runCatching { AlarmScheduler.cancelAlarm(context, alarm) }
                .onFailure { Log.e(TAG, "cancel imported alarm failed id=${alarm.id}", it) }
        }
        dateAlarms.forEach { alarm ->
            runCatching { AlarmScheduler.cancelDateAlarm(context, alarm) }
                .onFailure { Log.e(TAG, "cancel imported date alarm failed id=${alarm.id}", it) }
        }
    }

    private companion object {
        const val TAG = "AlarmImportWriter"
        const val SNAPSHOT_LIFETIME_MS = 24 * 60 * 60 * 1000L
    }
}
