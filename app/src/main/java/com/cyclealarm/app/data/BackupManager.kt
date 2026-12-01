package com.cyclealarm.app.data

import android.content.Context
import androidx.room.withTransaction
import com.cyclealarm.app.R
import com.cyclealarm.app.core.AlarmResyncHelper
import com.cyclealarm.app.core.LocalizedFailure
import android.util.Log
import java.io.File

/**
 * 数据备份的导出 / 导入。
 *
 * 导入是「先解码校验、再一次性事务替换、最后重排」的三段式：
 * 解码失败时数据库完全不动，不会出现「删了一半又失败」的中间态。
 */
object BackupManager {
    private const val TAG = "BackupManager"

    /** 备份文件大小上限：超过视为损坏，避免把超大文件读进内存。 */
    private const val MAX_BACKUP_BYTES = 2L * 1024 * 1024

    data class BackupSummary(
        val alarms: Int,
        val dateAlarms: Int,
        val activityTypes: Int,
        val dayPlans: Int,
        val holidays: Int,
        val snoozes: Int,
        /** 恢复前自动保存的当前数据备份路径；保存失败时为 null。 */
        val autoBackupPath: String? = null,
        /** 恢复后重排是否失败（失败时数据已恢复，但闹钟可能没排上，需要提示用户重试）。 */
        val rescheduleFailed: Boolean = false
    )

    /** 恢复前快照保留份数。 */
    private const val AUTO_BACKUP_KEEP = 3

    /** 每日自动备份保留份数（5 天，够覆盖「发现数据不对劲」的时间窗）。 */
    private const val AUTO_BACKUP_KEEP_DAILY = 5

    suspend fun export(context: Context): String {
        val db = AppDatabase.get(context)
        // 一致性快照：七张表必须在同一个事务里读，否则可能拼出「新设置 + 旧闹钟」这种
        // 自身都恢复不了的备份（0.6.12 审查 §9）
        val backup = db.withTransaction {
            BackupCodec.Backup(
                settings = db.settingsDao().get(),
                alarms = db.alarmDao().getAll(),
                dateAlarms = db.dateAlarmDao().getAll(),
                activityTypes = db.activityTypeDao().getAll(),
                dayPlans = db.dayPlanDao().getAll(),
                holidays = db.holidayDao().getAll(),
                snoozes = db.snoozeDao().getAll(),
                exportedAt = System.currentTimeMillis()
            )
        }
        return BackupCodec.encode(backup)
    }

    suspend fun import(context: Context, payload: String): BackupSummary =
        com.cyclealarm.app.core.ScheduleLock.withLock {
            // 恢复全过程持有排期锁（第三轮 H8）：读旧状态、事务、取消旧 PI、重排
            // 必须作为一个原子阶段，否则并发 snooze/编辑会穿插。
            importLocked(context, payload)
        }

    private suspend fun importLocked(context: Context, payload: String): BackupSummary {
        // 先解码：格式错误在这里就抛出，数据库保持原样
        val backup = BackupCodec.decode(payload)
        // 空备份检查覆盖全部业务表：只有假期/类型/snooze 的备份同样是「有数据」，
        // 不能当成空备份放行（第三轮 H2）
        if (
            backup.settings == null && backup.alarms.isEmpty() &&
            backup.dateAlarms.isEmpty() && backup.dayPlans.isEmpty() &&
            backup.activityTypes.isEmpty() && backup.holidays.isEmpty() &&
            backup.snoozes.isEmpty()
        ) {
            throw LocalizedFailure(R.string.err_backup_no_data)
        }

        // 业务约束校验：必须在动库之前（非法备份不允许写入，0.6.10 审查 Important）
        BackupValidator.firstIssue(backup)?.let { issue ->
            throw LocalizedFailure(issue.messageRes)
        }

        // 恢复前先把「当前数据」落一份自动备份，误导入时还能救回来。
        // 失败必须中止恢复：没有回滚副本的破坏性恢复风险太大（第九轮 M5）
        val autoBackupPath = runCatching { writeAutoBackup(context, export(context)) }
            .getOrElse { error ->
                Log.e(TAG, "pre-restore backup failed, abort restore", error)
                throw LocalizedFailure(R.string.err_restore_pre_backup_failed)
            }

        val db = AppDatabase.get(context)
        // 恢复前先记下当前库里的闹钟与 snooze：事务提交后要取消它们已武装的 PendingIntent
        // （旧 snooze、旧主闹钟、旧提前提醒——0.6.11 复查 §3.1）
        // 旧状态在**事务内**读取：读取失败必须中止恢复，不能静默当成「没有旧排期」，
        // 否则会留下取消不掉的幽灵 PendingIntent（第三轮 H8）
        var previousSnoozes: List<SnoozeEntity> = emptyList()
        var previousAlarms: List<AlarmEntity> = emptyList()
        var previousDateAlarms: List<DateAlarmEntity> = emptyList()
        db.withTransaction {
            previousSnoozes = db.snoozeDao().getAll()
            previousAlarms = db.alarmDao().getAll()
            previousDateAlarms = db.dateAlarmDao().getAll()
            db.alarmDao().deleteAll()
            db.dateAlarmDao().deleteAll()
            db.activityTypeDao().deleteAll()
            db.dayPlanDao().deleteAll()
            db.holidayDao().deleteAll()
            db.snoozeDao().deleteAll()
            // 恢复语义 = 回到备份时刻：撤销点与响铃历史都属于「当前状态」，必须一起清掉
            db.importSnapshotDao().deleteAll()
            db.ringEventDao().deleteAll()

            backup.settings?.let { db.settingsDao().upsert(it) }
            backup.activityTypes.forEach { db.activityTypeDao().upsert(it) }
            backup.dayPlans.forEach { db.dayPlanDao().upsert(it) }
            backup.alarms.forEach { db.alarmDao().upsert(it) }
            backup.dateAlarms.forEach { db.dateAlarmDao().upsert(it) }
            backup.holidays.forEach { db.holidayDao().upsert(it) }
            // 恢复必须严格：主键冲突要让整个事务失败，而不是静默覆盖成更少的行
            backup.snoozes.forEach { db.snoozeDao().insertStrict(it) }
        }

        // 事务已提交：先取消恢复前的旧排期（snooze / 主闹钟 / 提前提醒），再按备份内容重排
        previousSnoozes.forEach { snooze ->
            runCatching { com.cyclealarm.app.core.AlarmScheduler.cancelStoredSnooze(context, snooze) }
                .onFailure { Log.e(TAG, "cancel old snooze failed", it) }
        }
        previousAlarms.forEach { alarm ->
            runCatching { com.cyclealarm.app.core.AlarmScheduler.cancelStoredAlarm(context, alarm) }
                .onFailure { Log.e(TAG, "cancel old alarm failed id=${alarm.id}", it) }
        }
        previousDateAlarms.forEach { alarm ->
            runCatching { com.cyclealarm.app.core.AlarmScheduler.cancelStoredDateAlarm(context, alarm) }
                .onFailure { Log.e(TAG, "cancel old date alarm failed id=${alarm.id}", it) }
        }

        // 用结构化结果判断是否真的有排期失败（以前只判断有没有异常抛出，逐条失败发现不了）
        // 恢复 = 回到备份时刻：瞬时状态（跳过下一次 / 今天静音）必须在**重排之前**清掉，
        // 否则本轮排期会按旧的静音/跳过状态算，且之后不会再重排（第三轮 H3）
        com.cyclealarm.app.core.TemporaryMuteStore.clearAll(context)
        val resyncOutcome = runCatching { AlarmResyncHelper.resyncAll(context, auditMissed = false) }
            .onFailure { Log.e(TAG, "resync after restore failed", it) }
        val resyncFailed = resyncOutcome.isFailure ||
            (resyncOutcome.getOrNull()?.allSucceeded == false)

        runCatching {
            com.cyclealarm.app.core.ResyncCheckpoint.markChecked(context, System.currentTimeMillis())
        }

        return BackupSummary(
            alarms = backup.alarms.size,
            dateAlarms = backup.dateAlarms.size,
            activityTypes = backup.activityTypes.size,
            dayPlans = backup.dayPlans.size,
            holidays = backup.holidays.size,
            snoozes = backup.snoozes.size,
            autoBackupPath = autoBackupPath,
            // 排期失败不能静默当成「恢复成功」：UI 要提示用户重排（0.6.10 审查 Important）
            rescheduleFailed = resyncFailed
        )
    }

    /** 自动备份条目（恢复入口用）。 */
    enum class AutoBackupKind { DAILY, RESTORE }

    data class AutoBackupInfo(
        val file: File,
        val name: String,
        val sizeBytes: Long,
        val savedAt: Long,
        val kind: AutoBackupKind = AutoBackupKind.DAILY
    )

    /**
     * 每天首次打开应用时写一份自动备份（只保留最近 [AUTO_BACKUP_KEEP_DAILY] 份）。
     * 返回写入的文件路径；今天已经备份过则返回 null。
     */
    suspend fun writeDailyAutoBackup(context: Context): String? {
        val dir = dailyDir(context).apply { mkdirs() }
        migrateLegacyAutoBackups(context)
        val names = dir.listFiles()?.map { it.name } ?: emptyList()
        if (!AutoBackupPolicy.shouldWriteToday(names, System.currentTimeMillis())) return null
        val payload = runCatching { export(context) }.getOrNull() ?: return null
        val now = System.currentTimeMillis()
        val target = File(dir, AutoBackupPolicy.fileName(now))
        // 同步写一份到系统「下载」目录（可选功能，默认关：公共目录 = 明文暴露）
        runCatching {
            if (!com.cyclealarm.app.core.BackupPrefs.downloadCopyEnabled(context)) return@runCatching
            DownloadBackupWriter.writeIfAbsent(
                context,
                AutoBackupPolicy.downloadFileName(now),
                payload
            )
        }
        return runCatching {
            target.writeText(payload, Charsets.UTF_8)
            AutoBackupPolicy.expiredByPrefix(
                dir.listFiles()?.map { it.name } ?: emptyList(),
                AutoBackupPolicy.DAILY_PREFIX,
                AUTO_BACKUP_KEEP_DAILY
            ).forEach { stale -> File(dir, stale).delete() }
            target.absolutePath
        }.onFailure { Log.e(TAG, "daily auto backup failed", it) }.getOrNull()
    }

    /**
     * 同步「今天的下载副本」：即使私有备份今天已存在（例如刚升级到本版本），
     * 只要 Download/CycleAlarm 里还没有今天的文件，就补写一份。
     */
    suspend fun syncDailyDownloadBackup(context: Context): Boolean {
        if (!DownloadBackupWriter.isSupported()) return false
        if (!com.cyclealarm.app.core.BackupPrefs.downloadCopyEnabled(context)) return false
        val payload = runCatching { export(context) }.getOrNull() ?: return false
        return runCatching {
            DownloadBackupWriter.writeIfAbsent(
                context,
                AutoBackupPolicy.downloadFileName(System.currentTimeMillis()),
                payload
            )
        }.getOrDefault(false)
    }

    /** 列出可恢复的自动备份（每日备份 + 恢复前快照），最近的在前。 */
    fun listAutoBackups(context: Context): List<AutoBackupInfo> {
        migrateLegacyAutoBackups(context)
        val daily = (dailyDir(context).listFiles() ?: emptyArray()).filter { it.isFile }
        val restore = (restoreDir(context).listFiles() ?: emptyArray()).filter { it.isFile }
        val legacyRoot = (autoBackupRoot(context).listFiles() ?: emptyArray())
            .filter { it.isFile && AutoBackupPolicy.isRestoreName(it.name) }
        return (daily.map { it to AutoBackupKind.DAILY } +
            restore.map { it to AutoBackupKind.RESTORE } +
            legacyRoot.map { it to AutoBackupKind.RESTORE })
            .sortedByDescending { it.first.lastModified() }
            .map { (file, kind) ->
                AutoBackupInfo(file, file.name, file.length(), file.lastModified(), kind)
            }
    }

    /** 每日备份目录。 */
    fun dailyDir(context: Context): File = File(autoBackupRoot(context), "daily")

    /** 恢复前快照目录。 */
    fun restoreDir(context: Context): File = File(autoBackupRoot(context), "restore")

    private fun autoBackupRoot(context: Context): File =
        File(context.filesDir, "auto-backups").apply { mkdirs() }

    /** 把 0.6.8 及以前留在根目录的自动备份挪进对应子目录（只做一次，失败忽略）。 */
    private fun migrateLegacyAutoBackups(context: Context) {
        val root = autoBackupRoot(context)
        val legacy = (root.listFiles() ?: return).filter { it.isFile }
        if (legacy.isEmpty()) return
        legacy.forEach { file ->
            val target = when {
                file.name.startsWith(AutoBackupPolicy.DAILY_PREFIX) ->
                    File(dailyDir(context).apply { mkdirs() }, file.name)
                file.name.startsWith(AutoBackupPolicy.LEGACY_RESTORE_PREFIX) ->
                    File(restoreDir(context).apply { mkdirs() }, file.name)
                else -> null
            }
            if (target != null) runCatching { file.renameTo(target) }
        }
    }

    fun readAutoBackup(info: AutoBackupInfo): String {
        if (info.sizeBytes > MAX_BACKUP_BYTES) {
            throw com.cyclealarm.app.core.LocalizedFailure(com.cyclealarm.app.R.string.err_backup_too_large)
        }
        return info.file.readText(Charsets.UTF_8)
    }

    /**
     * 恢复前快照：写入独立目录，只淘汰同前缀文件。
     * 六轮复审 §4.1：以前按 lastModified 对**整目录** drop(3)，会把每日备份一起裁掉。
     */
    private fun writeAutoBackup(context: Context, payload: String): String {
        val dir = restoreDir(context).apply { mkdirs() }
        val file = File(dir, AutoBackupPolicy.restoreFileName(System.currentTimeMillis()))
        file.writeText(payload, Charsets.UTF_8)
        // 旧前缀 backup-before-restore-* 也参与同一保留额度（否则迁移来的旧文件永不淘汰）
        AutoBackupPolicy.expiredByPrefixes(
            dir.listFiles()?.map { it.name } ?: emptyList(),
            listOf(
                AutoBackupPolicy.RESTORE_PREFIX,
                AutoBackupPolicy.LEGACY_RESTORE_PREFIX
            ),
            AUTO_BACKUP_KEEP
        ).forEach { stale -> File(dir, stale).delete() }
        return file.absolutePath
    }
}
