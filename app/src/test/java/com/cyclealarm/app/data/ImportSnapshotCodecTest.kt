package com.cyclealarm.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportSnapshotCodecTest {

    @Test
    fun `round trips lists and settings including delimiters in labels`() {
        val snapshot = AlarmImportWriter.Snapshot(
            alarms = listOf(
                AlarmEntity(
                    id = 9,
                    dayIndex = 2,
                    hour = 7,
                    minute = 30,
                    label = "高数\t教室\nA",
                    planGenerated = true
                )
            ),
            dateAlarms = listOf(
                DateAlarmEntity(
                    id = 4,
                    epochDay = 20_000,
                    hour = 8,
                    minute = 20,
                    label = "排班|实验",
                    mutedDuringHoliday = false
                )
            ),
            settings = AppSettingsEntity(
                cycleLength = 6,
                cycleStartEpochDay = 19_998,
                cycleType = CycleTypes.CUSTOM,
                holidayModeEnabled = false,
                plansSeeded = true
            )
        )

        assertEquals(snapshot, ImportSnapshotCodec.decode(ImportSnapshotCodec.encode(snapshot)))
    }
    @Test
    fun `round trips snoozes when included`() {
        val snooze = com.cyclealarm.app.data.SnoozeEntity(
            id = 7L,
            kind = "CYCLE",
            alarmId = 9L,
            dayIndex = 2,
            hour = 7,
            minute = 30,
            label = "稍后",
            triggerAt = 1_800_000_000_000L,
            requestCode = 9
        )
        val snapshot = com.cyclealarm.app.data.AlarmImportWriter.Snapshot(
            alarms = emptyList(),
            dateAlarms = emptyList(),
            settings = null,
            snoozes = listOf(snooze),
            snoozesIncluded = true
        )
        val decoded = com.cyclealarm.app.data.ImportSnapshotCodec.decode(
            com.cyclealarm.app.data.ImportSnapshotCodec.encode(snapshot)
        )
        assertTrue(decoded.snoozesIncluded)
        assertEquals(listOf(snooze), decoded.snoozes)
    }
}
