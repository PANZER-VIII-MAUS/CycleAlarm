package com.cyclealarm.app.data

import com.cyclealarm.app.core.LocalizedFailure
import com.cyclealarm.app.R
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * 导入快照编解码（无 JSON 依赖）。
 *
 * - V1：alarms / date_alarms / settings
 * - V2：在 V1 基础上增加 day_plans、activity_types 与 batchId（同一批导入的标识）
 *
 * 解码同时接受 V1（老快照升级上来的）：缺失列表按空处理，撤销时不会去覆盖
 * 用户当前的安排数据。
 */
object ImportSnapshotCodec {
    private const val HEADER_V1 = "CYCLE_ALARM_SNAPSHOT_V1"
    private const val HEADER_V2 = "CYCLE_ALARM_SNAPSHOT_V2"

    /**
     * V3：A 记录补上 v10 的四个字段（铃声 / 振动 / 渐强 / 提前提醒）。
     * 没有它的话，撤销一次导入会把所有闹钟的响铃设置重置回默认值。
     */
    private const val HEADER_V3 = "CYCLE_ALARM_SNAPSHOT_V3"

    /** V4：增加 snooze（Z）记录，撤销导入时连「稍后提醒」一起恢复（0.6.14）。 */
    private const val HEADER_V4 = "CYCLE_ALARM_SNAPSHOT_V4"

    private const val A_SEGMENTS_V1 = 9
    private const val A_SEGMENTS_V3 = 13

    fun encode(snapshot: AlarmImportWriter.Snapshot): String = buildString {
        // 只有真正带 snooze 的快照才用 V4：老调用方/测试构造的快照仍写 V3，
        // 解码后 snoozesIncluded=false，保持往返相等
        appendLine(if (snapshot.snoozesIncluded) HEADER_V4 else HEADER_V3)
        append("B")
        append('\t').append(snapshot.batchId)
        appendLine()
        snapshot.settings?.let { settings ->
            append("S")
            append('\t').append(settings.id)
            append('\t').append(settings.cycleLength)
            append('\t').append(settings.cycleStartEpochDay)
            append('\t').append(encodeString(settings.cycleType))
            append('\t').append(settings.holidayModeEnabled.flag())
            append('\t').append(settings.plansSeeded.flag())
            appendLine()
        }
        snapshot.alarms.forEach { alarm ->
            append("A")
            append('\t').append(alarm.id)
            append('\t').append(alarm.dayIndex)
            append('\t').append(alarm.hour)
            append('\t').append(alarm.minute)
            append('\t').append(alarm.enabled.flag())
            append('\t').append(alarm.mutedDuringHoliday.flag())
            append('\t').append(alarm.planGenerated.flag())
            append('\t').append(encodeString(alarm.label))
            append('\t').append(encodeString(alarm.ringtoneUri.orEmpty()))
            append('\t').append(alarm.vibrate.flag())
            append('\t').append(alarm.rampVolume.flag())
            append('\t').append(alarm.preAlertMinutes)
            appendLine()
        }
        snapshot.dateAlarms.forEach { alarm ->
            append("D")
            append('\t').append(alarm.id)
            append('\t').append(alarm.epochDay)
            append('\t').append(alarm.hour)
            append('\t').append(alarm.minute)
            append('\t').append(alarm.enabled.flag())
            append('\t').append(alarm.mutedDuringHoliday.flag())
            append('\t').append(encodeString(alarm.label))
            appendLine()
        }
        snapshot.activityTypes.forEach { type ->
            append("T")
            append('\t').append(type.id)
            append('\t').append(encodeString(type.name))
            append('\t').append(type.hour)
            append('\t').append(type.minute)
            append('\t').append(type.rings.flag())
            append('\t').append(type.sortOrder)
            appendLine()
        }
        if (snapshot.snoozesIncluded) snapshot.snoozes.forEach { snooze ->
            append("Z")
            append('\t').append(snooze.id)
            append('\t').append(encodeString(snooze.kind))
            append('\t').append(snooze.alarmId)
            append('\t').append(snooze.dayIndex)
            append('\t').append(snooze.hour)
            append('\t').append(snooze.minute)
            append('\t').append(encodeString(snooze.label))
            append('\t').append(snooze.triggerAt)
            append('\t').append(snooze.requestCode)
            appendLine()
        }
        snapshot.dayPlans.forEach { plan ->
            append("P")
            append('\t').append(plan.dayIndex)
            append('\t').append(plan.typeId)
            append('\t').append(plan.hour)
            append('\t').append(plan.minute)
            append('\t').append(plan.enabled.flag())
            appendLine()
        }
    }

    fun decode(payload: String): AlarmImportWriter.Snapshot {
        val lines = payload.lineSequence().filter { it.isNotBlank() }.toList()
        val header = lines.firstOrNull()
        if (header != HEADER_V1 && header != HEADER_V2 &&
            header != HEADER_V3 && header != HEADER_V4
        ) {
            throw LocalizedFailure(R.string.err_snapshot_unsupported)
        }
        var settings: AppSettingsEntity? = null
        var batchId = 0L
        val alarms = mutableListOf<AlarmEntity>()
        val dateAlarms = mutableListOf<DateAlarmEntity>()
        val activityTypes = mutableListOf<ActivityTypeEntity>()
        val dayPlans = mutableListOf<DayPlanEntity>()
        val snoozes = mutableListOf<SnoozeEntity>()

        lines.drop(1).forEach { line ->
            val parts = line.split('\t')
            when (parts.firstOrNull()) {
                "B" -> {
                    if (parts.size != 2) throw LocalizedFailure(R.string.err_snapshot_batch)
                    batchId = parts[1].toLong()
                }

                "S" -> {
                    if (parts.size != 7) throw LocalizedFailure(R.string.err_snapshot_settings)
                    settings = AppSettingsEntity(
                        id = parts[1].toInt(),
                        cycleLength = parts[2].toInt(),
                        cycleStartEpochDay = parts[3].toLong(),
                        cycleType = decodeString(parts[4]),
                        holidayModeEnabled = parts[5].toBooleanFlag(),
                        plansSeeded = parts[6].toBooleanFlag()
                    )
                }

                "A" -> {
                    if (parts.size != A_SEGMENTS_V3 && parts.size != A_SEGMENTS_V1) {
                        throw LocalizedFailure(R.string.err_snapshot_cycle_alarms)
                    }
                    alarms += AlarmEntity(
                        id = parts[1].toInt(),
                        dayIndex = parts[2].toInt(),
                        hour = parts[3].toInt(),
                        minute = parts[4].toInt(),
                        enabled = parts[5].toBooleanFlag(),
                        mutedDuringHoliday = parts[6].toBooleanFlag(),
                        planGenerated = parts[7].toBooleanFlag(),
                        label = decodeString(parts[8]),
                        // V1/V2 快照没有这四个字段 → 用默认值补齐
                        ringtoneUri = if (parts.size > 9) decodeString(parts[9]).ifBlank { null } else null,
                        vibrate = if (parts.size > 10) parts[10].toBooleanFlag() else true,
                        rampVolume = if (parts.size > 11) parts[11].toBooleanFlag() else false,
                        preAlertMinutes = if (parts.size > 12) parts[12].toInt() else 0
                    )
                }

                "D" -> {
                    if (parts.size != 8) throw LocalizedFailure(R.string.err_snapshot_date_alarms)
                    dateAlarms += DateAlarmEntity(
                        id = parts[1].toInt(),
                        epochDay = parts[2].toLong(),
                        hour = parts[3].toInt(),
                        minute = parts[4].toInt(),
                        enabled = parts[5].toBooleanFlag(),
                        mutedDuringHoliday = parts[6].toBooleanFlag(),
                        label = decodeString(parts[7])
                    )
                }

                "T" -> {
                    if (parts.size != 7) throw LocalizedFailure(R.string.err_snapshot_types)
                    activityTypes += ActivityTypeEntity(
                        id = parts[1].toInt(),
                        name = decodeString(parts[2]),
                        hour = parts[3].toInt(),
                        minute = parts[4].toInt(),
                        rings = parts[5].toBooleanFlag(),
                        sortOrder = parts[6].toInt()
                    )
                }

                "P" -> {
                    if (parts.size != 6) throw LocalizedFailure(R.string.err_snapshot_plans)
                    dayPlans += DayPlanEntity(
                        dayIndex = parts[1].toInt(),
                        typeId = parts[2].toInt(),
                        hour = parts[3].toInt(),
                        minute = parts[4].toInt(),
                        enabled = parts[5].toBooleanFlag()
                    )
                }

                "Z" -> {
                    if (parts.size != 10) throw LocalizedFailure(R.string.err_snapshot_unknown_record)
                    snoozes += SnoozeEntity(
                        id = parts[1].toLong(),
                        kind = decodeString(parts[2]),
                        alarmId = parts[3].toLong(),
                        dayIndex = parts[4].toInt(),
                        hour = parts[5].toInt(),
                        minute = parts[6].toInt(),
                        label = decodeString(parts[7]),
                        triggerAt = parts[8].toLong(),
                        requestCode = parts[9].toInt()
                    )
                }

                else -> throw LocalizedFailure(R.string.err_snapshot_unknown_record)
            }
        }

        // V2 起快照固定包含 day_plans / activity_types：空列表也是有效内容
        val includesPlans = header != HEADER_V1
        return AlarmImportWriter.Snapshot(
            alarms = alarms,
            dateAlarms = dateAlarms,
            settings = settings,
            dayPlans = dayPlans,
            activityTypes = activityTypes,
            dayPlansIncluded = includesPlans,
            activityTypesIncluded = includesPlans,
            snoozes = snoozes,
            snoozesIncluded = header == HEADER_V4,
            batchId = batchId
        )
    }

    private fun encodeString(value: String): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeString(value: String): String =
        String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)

    private fun Boolean.flag(): String = if (this) "1" else "0"

    private fun String.toBooleanFlag(): Boolean = when (this) {
        "1" -> true
        "0" -> false
        else -> throw LocalizedFailure(R.string.err_snapshot_bool)
    }
}
