package com.cyclealarm.app.importer.xlsx

import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * XLSX 内部 XML 的安全解析器。
 *
 * XXE 防护必须 fail-closed：所有特性显式设置、设置失败直接抛异常，
 * 由外层 read() 统一转成用户可读的解析失败；绝不静默降级（第四轮审查 F1）。
 * 抽成独立对象也是为了能直接用带 DOCTYPE 的输入做单测。
 */
internal object XmlSecureParser {

    fun parse(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        // 四个特性任一不被支持都说明当前解析器无法安全解析，直接失败
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        val parser = factory.newSAXParser()
        parser.parse(InputSource(ByteArrayInputStream(bytes)), handler)
    }
}
