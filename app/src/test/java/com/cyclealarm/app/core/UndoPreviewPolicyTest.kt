package com.cyclealarm.app.core

import com.cyclealarm.app.data.AlarmEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoPreviewPolicyTest {

    private fun alarm(id: Int, hour: Int = 7, minute: Int = 0, label: String = "a") =
        AlarmEntity(id = id, dayIndex = 0, hour = hour, minute = minute, label = label)

    @Test
    fun `no changes means nothing to undo`() {
        val counts = UndoPreviewPolicy.compute(
            currentAlarms = listOf(alarm(1)),
            snapshotAlarms = listOf(alarm(1)),
            currentDateAlarms = emptyList(),
            snapshotDateAlarms = emptyList()
        )
        assertFalse(counts.hasExtras)
    }

    @Test
    fun `new alarm counts as extra`() {
        val counts = UndoPreviewPolicy.compute(
            currentAlarms = listOf(alarm(1), alarm(2)),
            snapshotAlarms = listOf(alarm(1)),
            currentDateAlarms = emptyList(),
            snapshotDateAlarms = emptyList()
        )
        assertEquals(1, counts.extraAlarms)
        assertEquals(0, counts.changedEntries)
        assertTrue(counts.hasExtras)
    }

    @Test
    fun `edited same id alarm counts as changed`() {
        // 导入后把 07:00 改成 08:00：撤销会覆盖这次修改，预览必须提示（第三轮 M7）
        val counts = UndoPreviewPolicy.compute(
            currentAlarms = listOf(alarm(1, hour = 8)),
            snapshotAlarms = listOf(alarm(1, hour = 7)),
            currentDateAlarms = emptyList(),
            snapshotDateAlarms = emptyList()
        )
        assertEquals(0, counts.extraAlarms)
        assertEquals(1, counts.changedEntries)
        assertTrue(counts.hasExtras)
        assertEquals(1, counts.total)
    }

    @Test
    fun `removed alarm is not reported as changed`() {
        val counts = UndoPreviewPolicy.compute(
            currentAlarms = emptyList(),
            snapshotAlarms = listOf(alarm(1)),
            currentDateAlarms = emptyList(),
            snapshotDateAlarms = emptyList()
        )
        assertFalse(counts.hasExtras)
    }
}
