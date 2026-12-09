package org.orbitmaps.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Release builds speak HTTPS only, with no exception for loopback or the emulator's host
 * address (any app on the phone can listen on loopback, and 10.0.2.2 is a routable private
 * address on real networks). The dev stack over plain HTTP is a debug-build override.
 */
class NetworkSecurityConfigTest {
    private fun config(sourceSet: String): Element {
        val path = "src/$sourceSet/res/xml/network_security_config.xml"
        val file = listOf(File(path), File("app/$path")).first { it.isFile }
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    @Test
    fun releaseAllowsNoCleartextAtAll() {
        val main = config("main")
        val base = main.children("base-config").single()
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
        val exceptions = main.children("domain-config").filter { it.getAttribute("cleartextTrafficPermitted") != "false" }
        assertTrue("cleartext domains in the release config: ${exceptions.flatMap { it.children("domain") }.map { it.textContent }}", exceptions.isEmpty())
    }

    @Test
    fun debugKeepsTheLocalDevStack() {
        val base = config("debug").children("base-config").single()
        assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
    }
}
