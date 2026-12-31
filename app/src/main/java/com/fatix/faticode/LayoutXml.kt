package com.fatix.faticode

import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node

val Element.children: List<Element>
    get() = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

object LayoutXml {
    private const val EMPTY = "<LinearLayout xmlns:android=\"http://schemas.android.com/apk/res/android\" " +
        "android:layout_width=\"match_parent\" android:layout_height=\"match_parent\" android:orientation=\"vertical\" />"

    fun parse(text: String): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(text.ifBlank { EMPTY }.byteInputStream())

    fun write(document: Document): String {
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")
            .replace("\n", "&#10;")
        fun node(n: Node, indent: String) {
            if (n.nodeType == Node.COMMENT_NODE) out.append("$indent<!--${n.nodeValue}-->\n")
            val element = n as? Element ?: return
            out.append("$indent<${element.tagName}")
            for (i in 0 until element.attributes.length) {
                val a = element.attributes.item(i)
                out.append("\n$indent    ${a.nodeName}=\"${escape(a.nodeValue)}\"")
            }
            val kids = (0 until element.childNodes.length).map { element.childNodes.item(it) }
                .filter { it.nodeType == Node.ELEMENT_NODE || it.nodeType == Node.COMMENT_NODE }
            if (kids.isEmpty()) out.append(" />\n") else {
                out.append(">\n")
                kids.forEach { node(it, "$indent    ") }
                out.append("$indent</${element.tagName}>\n")
            }
        }
        for (i in 0 until document.childNodes.length) node(document.childNodes.item(i), "")
        return out.toString()
    }
}
