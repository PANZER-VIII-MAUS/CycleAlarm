package com.cyclealarm.app.importer.xlsx

import org.junit.Assert.assertThrows
import org.junit.Test
import org.xml.sax.helpers.DefaultHandler

/** XXE 防护必须 fail-closed：带 DOCTYPE 的 XML 一律拒绝（第四轮审查 F1）。 */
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
    fun `plain xml is parsed`() {
        XmlSecureParser.parse("<root><a>1</a></root>".toByteArray(), DefaultHandler())
    }
}
