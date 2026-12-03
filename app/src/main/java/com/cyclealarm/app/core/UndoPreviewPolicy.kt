package com.cyclealarm.app.core

import com.cyclealarm.app.data.ActivityTypeEntity
import com.cyclealarm.app.data.AlarmEntity
import com.cyclealarm.app.data.DateAlarmEntity
import com.cyclealarm.app.data.DayPlanEntity

/**
 * 撤销预览计数（纯逻辑，可单测）。
 *
 * 旧实现只比较 id 集合：导入后对「同一条闹钟」改了时间/标签/开关时，
 * 预览显示「没有新增」→ 不弹撤销确认 → 撤销静默覆盖用户的修改。
 * 这里把「同 id 但内容不同」也算进 total（第三轮复审 M7）。
 */
object UndoPreviewPolicy {

    data class Counts(
        val extraAlarms: Int = 0,
        val extraDateAlarms: Int = 0,
        val extraTypes: Int = 0,
        val extraPlans: Int = 0,
        /** 同 id 但内容与快照不同的条目数（撤销会覆盖这些修改）。 */
        val changedEntries: Int = 0
    ) {
        val total: Int
            get() = extraAlarms + extraDateAlarms + extraTypes + extraPlans + changedEntries
        val hasExtras: Boolean get() = total > 0
    }

    fun compute(
        currentAlarms: List<AlarmEntity>,
        snapshotAlarms: List<AlarmEntity>,
        currentDateAlarms: List<DateAlarmEntity>,
        snapshotDateAlarms: List<DateAlarmEntity>,
        currentTypes: List<ActivityTypeEntity> = emptyList(),
        snapshotTypes: List<ActivityTypeEntity> = emptyList(),
        currentPlans: List<DayPlanEntity> = emptyList(),
        snapshotPlans: List<DayPlanEntity> = emptyList(),
        includeTypes: Boolean = false,
        includePlans: Boolean = false
    ): Counts {
        val currentAlarmById = currentAlarms.associateBy { it.id }
        val snapshotAlarmById = snapshotAlarms.associateBy { it.id }
        val currentDateById = currentDateAlarms.associateBy { it.id }
        val snapshotDateById = snapshotDateAlarms.associateBy { it.id }
        val currentTypeById = currentTypes.associateBy { it.id }
        val snapshotTypeById = snapshotTypes.associateBy { it.id }
        val currentPlanByDay = currentPlans.associateBy { it.dayIndex }
        val snapshotPlanByDay = snapshotPlans.associateBy { it.dayIndex }

        val changed = currentAlarmById.keys.intersect(snapshotAlarmById.keys)
            .count { currentAlarmById[it] != snapshotAlarmById[it] } +
            currentDateById.keys.intersect(snapshotDateById.keys)
                .count { currentDateById[it] != snapshotDateById[it] } +
            if (includeTypes) {
                currentTypeById.keys.intersect(snapshotTypeById.keys)
                    .count { currentTypeById[it] != snapshotTypeById[it] }
            } else {
                0
            } +
            if (includePlans) {
                currentPlanByDay.keys.intersect(snapshotPlanByDay.keys)
                    .count { currentPlanByDay[it] != snapshotPlanByDay[it] }
            } else {
                0
            }

        return Counts(
            extraAlarms = (currentAlarmById.keys - snapshotAlarmById.keys).size,
            extraDateAlarms = (currentDateById.keys - snapshotDateById.keys).size,
            extraTypes = if (includeTypes) (currentTypeById.keys - snapshotTypeById.keys).size else 0,
            extraPlans = if (includePlans) (currentPlanByDay.keys - snapshotPlanByDay.keys).size else 0,
            changedEntries = changed
        )
    }
}
