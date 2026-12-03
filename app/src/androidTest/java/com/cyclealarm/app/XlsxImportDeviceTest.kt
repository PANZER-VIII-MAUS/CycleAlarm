package com.cyclealarm.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cyclealarm.app.importer.SheetReadException
import com.cyclealarm.app.importer.xlsx.XlsxSheetReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 真机/模拟器上的 xlsx 解析冒烟（第四轮复审 R1）。
 *
 * Android 的 SAX 实现与桌面 JVM 不同：不识别 Xerces 特有的特性 URI，
 * 纯 JVM 单测无法暴露这条链路在真机上的行为——0.6.21 曾因此真机导入全挂。
 * 此测试在设备上跑完整 XlsxSheetReader 链路，堵住 JVM/设备差异盲区。
 */
@RunWith(AndroidJUnit4::class)
class XlsxImportDeviceTest {

    @Test
    fun minimal_xlsx_is_parsed_on_device() {
        val sheets = XlsxSheetReader().read(ByteArrayInputStream(buildMinimalXlsx()))
        assertEquals(1, sheets.size)
        assertEquals("Sheet1", sheets[0].name)
        val rows = sheets[0].rows
        assertEquals("高等数学", rows[0][0].text)
        assertEquals(8.0, rows[0][1].numeric!!, 0.000001)
    }

    @Test
    fun doctype_xlsx_is_rejected_on_device() {
        val maliciousSheet = """
            <?xml version="1.0"?>
            <!DOCTYPE worksheet [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <worksheet><sheetData>
              <row r="1"><c r="A1" t="inlineStr"><is><t>&xxe;</t></is></c></row>
            </sheetData></worksheet>
        """.trimIndent()
        val error = runCatching {
            XlsxSheetReader().read(ByteArrayInputStream(buildMinimalXlsx(sheetXml = maliciousSheet)))
        }.exceptionOrNull()
        assertTrue("带 DOCTYPE 的 xlsx 应被拒绝", error is SheetReadException)
    }

    // ------------------------------------------------------------------

    private fun buildMinimalXlsx(sheetXml: String = DEFAULT_SHEET): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put(
                "xl/workbook.xml",
                """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>"""
            )
            put(
                "xl/_rels/workbook.xml.rels",
                """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>"""
            )
            put("xl/sharedStrings.xml", """<sst><si><t>高等数学</t></si></sst>""")
            put("xl/worksheets/sheet1.xml", sheetXml)
        }
        return out.toByteArray()
    }

    private companion object {
        val DEFAULT_SHEET = """
            <worksheet><sheetData>
              <row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1"><v>8</v></c></row>
            </sheetData></worksheet>
        """.trimIndent()
    }
}
