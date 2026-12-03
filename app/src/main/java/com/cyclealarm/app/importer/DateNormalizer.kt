package com.cyclealarm.app.importer

import java.time.LocalDate

/** 日期归一化：文本日期与 Excel 日期序列 → LocalDate。 */
// 注意：本文件里的中文是「识别关键词」，用于匹配中文课表/排班表，刻意不翻译。
object DateNormalizer {

    // 支持 4 位年份与两位年份（26-1-2 → 2026-01-02，第四轮审查 F3）
    private val textPattern =
        Regex("""(\d{4}|\d{2})\s*[-/.年]\s*(\d{1,2})\s*[-/.月]\s*(\d{1,2})\s*日?""")

    /** Excel 日期序列基准（1899-12-30，兼容 Excel 的 1900 闰年 bug）。 */
    private val excelEpoch: LocalDate = LocalDate.of(1899, 12, 30)

    fun parse(text: String): LocalDate? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val m = textPattern.find(t) ?: return null
        val (y, mo, d) = m.destructured
        // 两位年份按 2000-2099 窗口推算：排班表不会指 1926 年
        val year = (y.toIntOrNull() ?: return null).let { if (y.length == 2) 2000 + it else it }
        val month = mo.toIntOrNull() ?: return null
        val day = d.toIntOrNull() ?: return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    fun fromExcelSerial(value: Double): LocalDate? {
        if (value < 20000.0) return null
        return runCatching { excelEpoch.plusDays(value.toLong()) }.getOrNull()
    }

    /** 单元格 → 日期（优先文本，其次 Excel 数字序列）。 */
    fun fromCell(cell: Cell?): LocalDate? {
        if (cell == null) return null
        return parse(cell.text) ?: cell.numeric?.let { fromExcelSerial(it) }
    }
}
