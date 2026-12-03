package com.cyclealarm.app.importer.xlsx

import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.helpers.DefaultHandler

/** XXE 防护必须 fail-closed：带 DOCTYPE / 外部实体的 XML 一律拒绝（第四轮审查 F1）。 */
class XmlSecureParserTest {

    @Test
    fun `doctype declaration is rejected`() {
        val malicious = """
            <?xml version="1.0"?>
            <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
            <foo>&xxe;</foo>
        """.trimIndent().toByteArray()
        assertThrows(Exception::class.java) {
            XmlSecureParser.parse(malicious, DefaultHandler())
        }
    }

    @Test
    fun `external dtd doctype is rejected`() {
        // 外部 DTD 子集同样属于 DOCTYPE：startDTD 守卫直接拒绝，不发起任何网络/文件请求
        val malicious = """
            <?xml version="1.0"?>
            <!DOCTYPE worksheet SYSTEM "http://evil.example.com/dtd">
            <worksheet><sheetData/></worksheet>
        """.trimIndent().toByteArray()
        assertThrows(Exception::class.java) {
            XmlSecureParser.parse(malicious, DefaultHandler())
        }
    }

    @Test
    fun `plain xml is parsed`() {
        XmlSecureParser.parse("<root><a>1</a></root>".toByteArray(), DefaultHandler())
    }

    @Test
    fun `predefined entities are still parsed`() {
        // 内置实体（&amp; 等）不经过 EntityResolver，正常解析不受拒绝型 resolver 影响
        XmlSecureParser.parse("""<root><a>a &amp; b</a></root>""".toByteArray(), DefaultHandler())
    }
}
