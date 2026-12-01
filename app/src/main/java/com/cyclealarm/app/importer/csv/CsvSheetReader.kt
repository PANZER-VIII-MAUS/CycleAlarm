package com.cyclealarm.app.importer.csv

import com.cyclealarm.app.importer.Cell
import com.cyclealarm.app.importer.Sheet
import com.cyclealarm.app.importer.SheetReadException
import com.cyclealarm.app.importer.SheetReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackReader
import java.io.SequenceInputStream
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * CSV 读取（0.6.16 起流式解析）。
 *
 * 中文 Excel 另存的 CSV 默认是 GBK：先用前 64KB 采样判断编码（BOM / 严格 UTF-8 / GB18030），
 * 再用对应 [Charset] 流式逐字符解析——不再 `readBytes().toString()` 后全量建字符串，
 * 避免「10 MiB 的小文件解析成数百万对象」的堆放大（第八轮审查 §11）。
 *
 * 解析过程同时执行预算：总字节、总字符、行数、列数、单元格数、单字段长度，超限抛
 * [SheetReadException]（可展示给用户）。
 */
class CsvSheetReader : SheetReader {

    private companion object {
        /** 输入文件字节上限（与导入层一致，多读 1 字节用于判定超限）。 */
        const val MAX_BYTES = 10 * 1024 * 1024
        /** 解码后字符上限。 */
        const val MAX_CHARS = 16_000_000
        /** 行数上限。 */
        const val MAX_ROWS = 20_000
        /** 列数上限（超出即认为不是课表/排班表）。 */
        const val MAX_COLS = 200
        /** 单元格总数上限。 */
        const val MAX_CELLS = 500_000
        /** 单字段长度上限（防单行超长字段）。 */
        const val MAX_FIELD_LEN = 10_000
        /** 编码探测采样字节数。 */
        const val SNIFF_BYTES = 64 * 1024
        /** 行首采样用于分隔符探测的行数。 */
        const val SNIFF_LINES = 20
    }

    override fun read(input: InputStream, sheetName: String?): List<Sheet> {
        try {
            val limited = LimitedInputStream(input.buffered(), MAX_BYTES.toLong())
            val sample = readSample(limited)
            if (sample.isEmpty()) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_empty)
            }
            val charset = detectCharset(sample)
            val sampleText = decodeSample(sample, charset)
            val delimiter = detectDelimiter(sampleText)
            // 把已消费的采样重新拼回输入流，交给流式解析
            // UTF-8 BOM 已在采样解码时剥掉，拼回流时也要跳过这 3 个字节，否则首字段会带 BOM
            val hasUtf8Bom = charset == StandardCharsets.UTF_8 && sample.size >= 3 &&
                sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte()
            val streamSample = if (hasUtf8Bom) sample.copyOfRange(3, sample.size) else sample
            val stream = SequenceInputStream(ByteArrayInputStream(streamSample), limited)
            val reader = PushbackReader(InputStreamReader(stream, charset), 2)
            val rows = parseRows(reader, delimiter)
            if (rows.isEmpty()) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_no_data)
            }
            return listOf(Sheet(sheetName?.takeIf { it.isNotBlank() } ?: "CSV", rows))
        } catch (e: SheetReadException) {
            throw e
        } catch (e: Exception) {
            throw SheetReadException(
                messageRes = com.cyclealarm.app.R.string.err_csv_parse_failed,
                messageArg = e.message ?: e.javaClass.simpleName,
                cause = e
            )
        }
    }

    // ------------------------------------------------------------------
    // 编码探测
    // ------------------------------------------------------------------

    private fun readSample(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (total < SNIFF_BYTES) {
            val read = input.read(buffer, 0, minOf(buffer.size, SNIFF_BYTES - total))
            if (read <= 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun detectCharset(sample: ByteArray): Charset {
        val hasBom = sample.size >= 3 &&
            sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte()
        if (hasBom) return StandardCharsets.UTF_8
        // 64KiB 采样可能把多字节汉字截断在边界：按 0~3 字节回退后再判定，
        // 否则合法 UTF-8 文件会被误判成 GB18030（第三轮 M5）
        for (trim in 0..3) {
            if (sample.size - trim < 0) break
            val strict = runCatching {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(sample.copyOfRange(0, sample.size - trim)))
            }
            if (strict.isSuccess) return StandardCharsets.UTF_8
        }
        return runCatching { Charset.forName("GB18030") }
            .getOrElse { throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_encoding) }
    }

    /** 采样解码：BOM 跳过；UTF-8 采样末尾可能截断多字节字符，解码失败时删掉末尾 1~3 字节重试。 */
    private fun decodeSample(sample: ByteArray, charset: Charset): String {
        val payload = if (
            charset == StandardCharsets.UTF_8 && sample.size >= 3 &&
            sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte()
        ) {
            sample.copyOfRange(3, sample.size)
        } else {
            sample
        }
        for (trim in 0..3) {
            if (payload.size - trim < 0) break
            val candidate = decodeStrict(payload.copyOfRange(0, payload.size - trim), charset)
            if (candidate != null) return candidate
        }
        return decodeStrict(payload, charset) ?: String(payload, charset)
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    private fun detectDelimiter(sampleText: String): Char {
        val sample = sampleText.lineSequence()
            .filter { it.isNotBlank() }
            .take(SNIFF_LINES)
            .joinToString("\n")
        val commas = sample.count { it == ',' }
        val tabs = sample.count { it == '\t' }
        val semicolons = sample.count { it == ';' }
        return when {
            tabs > commas && tabs >= semicolons -> '\t'
            semicolons > commas -> ';'
            else -> ','
        }
    }

    // ------------------------------------------------------------------
    // 流式解析
    // ------------------------------------------------------------------

    private fun parseRows(reader: PushbackReader, delimiter: Char): List<List<Cell>> {
        val rows = mutableListOf<List<Cell>>()
        var row = mutableListOf<Cell>()
        val field = StringBuilder()
        var inQuotes = false
        var totalChars = 0
        var totalCells = 0

        fun flushField() {
            if (field.length > MAX_FIELD_LEN) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_too_large)
            }
            row += toCell(field.toString())
            field.setLength(0)
            totalCells++
            if (totalCells > MAX_CELLS) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_too_large)
            }
        }

        fun flushRow() {
            flushField()
            if (row.size > MAX_COLS) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_too_large)
            }
            if (row.any { it.text.isNotBlank() }) rows += row
            if (rows.size > MAX_ROWS) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_too_large)
            }
            row = mutableListOf()
        }

        var code = reader.read()
        while (code >= 0) {
            val ch = code.toChar()
            totalChars++
            if (totalChars > MAX_CHARS) {
                throw SheetReadException(messageRes = com.cyclealarm.app.R.string.err_csv_too_large)
            }
            when {
                inQuotes && ch == '"' -> {
                    val next = reader.read()
                    if (next == '"'.code) {
                        field.append('"')
                    } else {
                        inQuotes = false
                        if (next >= 0) reader.unread(next)
                    }
                }
                ch == '"' -> inQuotes = !inQuotes
                !inQuotes && ch == delimiter -> flushField()
                !inQuotes && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r') {
                        val next = reader.read()
                        if (next >= 0 && next != '\n'.code) reader.unread(next)
                    }
                    flushRow()
                }
                else -> field.append(ch)
            }
            code = reader.read()
        }
        if (field.isNotEmpty() || row.isNotEmpty()) flushRow()
        return rows
    }

    private fun toCell(value: String): Cell {
        val text = value.trim()
        return Cell(text = text, numeric = text.toDoubleOrNull())
    }

    /** 限制字节数：读到上限后继续读一个字节来判断是否真的超限。 */
    private class LimitedInputStream(
        private val delegate: InputStream,
        private val limit: Long
    ) : InputStream() {
        private var consumed = 0L
        private var overflowed = false

        private fun checkOverflow(read: Int) {
            if (read <= 0) return
            consumed += read
            if (consumed > limit + 1) overflowed = true
        }

        override fun read(): Int {
            val b = delegate.read()
            if (b >= 0) {
                checkOverflow(1)
                if (overflowed) throw tooLarge()
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val read = delegate.read(b, off, len)
            checkOverflow(read)
            if (overflowed) throw tooLarge()
            return read
        }

        private fun tooLarge() = SheetReadException(
            messageRes = com.cyclealarm.app.R.string.err_csv_too_large
        )

        override fun close() = delegate.close()
    }
}
