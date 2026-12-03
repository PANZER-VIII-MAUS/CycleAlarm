package com.cyclealarm.app.importer.xlsx

import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXNotRecognizedException
import org.xml.sax.SAXNotSupportedException
import org.xml.sax.ext.LexicalHandler
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * XLSX 内部 XML 的安全解析器（跨平台 fail-closed）。
 *
 * 两层防护：
 * 1. 兜底守卫（全平台可用，真正的 fail-closed 语义）：
 *    - [denyExternal]：EntityResolver 拒绝一切外部资源。Android 的 SAX（Expat）所有
 *      外部获取必须经过 EntityResolver，JVM/Xerces 同样如此；
 *    - [rejectDoctype]：LexicalHandler 在 startDTD 直接抛异常——xlsx 内部 XML
 *      不允许任何 DOCTYPE。
 *    DOCTYPE 拒绝不能只依赖 setFeature：Android 的 SAX 实现只识别 6 个标准 SAX 特性，
 *    不认识 Xerces 特有的特性 URI，无容错的 setFeature 会让真机所有 xlsx 导入
 *    报「解析失败」（第四轮复审 R1）。
 * 2. 平台加固（能设则设）：JVM/Xerces 上再显式关掉外部实体等特性；Android 上这些
 *    URI 抛 SAXNotRecognizedException，跳过即可——防护由第 1 层兜底。
 */
internal object XmlSecureParser {

    private const val LEXICAL_HANDLER_PROPERTY = "http://xml.org/sax/properties/lexical-handler"

    /** 一切外部资源（外部 DTD / 外部实体）一律拒绝。 */
    private val denyExternal = EntityResolver { publicId, systemId ->
        throw SAXException("external resource denied (publicId=$publicId, systemId=$systemId)")
    }

    /** DOCTYPE 一开始就拒绝：xlsx 内部 XML 不可能有合法 DOCTYPE。 */
    private val rejectDoctype = object : LexicalHandler {
        override fun startDTD(name: String?, publicId: String?, systemId: String?) {
            throw SAXException("DOCTYPE declarations are not allowed")
        }

        override fun endDTD() {}
        override fun startEntity(name: String?) {}
        override fun endEntity(name: String?) {}
        override fun startCDATA() {}
        override fun endCDATA() {}
        override fun comment(ch: CharArray?, start: Int, length: Int) {}
    }

    fun parse(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = false
        harden(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        harden(factory, "http://xml.org/sax/features/external-general-entities", false)
        harden(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        harden(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        val parser = factory.newSAXParser()
        val reader = parser.xmlReader
        // 手动接线：不能用 parser.parse(input, handler)，那会把 handler 自带的
        // EntityResolver（DefaultHandler 默认放行）装回去，覆盖掉拒绝型 resolver
        reader.contentHandler = handler
        reader.dtdHandler = handler
        reader.errorHandler = handler
        reader.entityResolver = denyExternal
        runCatching { reader.setProperty(LEXICAL_HANDLER_PROPERTY, rejectDoctype) }
        reader.parse(InputSource(ByteArrayInputStream(bytes)))
    }

    /**
     * 平台不支持该特性 URI 时跳过（Android SAX 只认标准 SAX 特性），
     * 防护由兜底守卫接管；其余异常照常抛出，仍保持 fail-closed。
     */
    private fun harden(factory: SAXParserFactory, name: String, value: Boolean) {
        try {
            factory.setFeature(name, value)
        } catch (e: SAXNotRecognizedException) {
            // 平台不支持：跳过
        } catch (e: SAXNotSupportedException) {
            // 平台不支持：跳过
        }
    }
}
