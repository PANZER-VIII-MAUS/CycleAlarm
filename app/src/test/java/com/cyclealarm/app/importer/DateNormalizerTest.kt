package com.cyclealarm.app.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DateNormalizerTest {

    @Test
    fun `four digit year`() {
        assertEquals(LocalDate.of(2026, 1, 2), DateNormalizer.parse("2026-1-2"))
    }

    @Test
    fun `two digit year uses 2000 window`() {
        // 排班表里的 26-1-2 指 2026 年，不能丢行（第四轮审查 F3）
        assertEquals(LocalDate.of(2026, 1, 2), DateNormalizer.parse("26-1-2"))
    }

    @Test
    fun `two digit year with chinese separators`() {
        assertEquals(LocalDate.of(2026, 1, 2), DateNormalizer.parse("26年1月2日"))
    }

    @Test
    fun `invalid date returns null`() {
        assertNull(DateNormalizer.parse("26-13-40"))
        assertNull(DateNormalizer.parse("没有日期"))
    }
}
