package com.davidsakbulut.porthole

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** English (default) and Turkish must offer exactly the same strings and format arguments. */
class StringResourcesTest {
    private val res = File("src/main/res")

    /** name -> text of every <string> and <plurals> item, without untranslatable entries. */
    private fun load(dir: String): Map<String, String> {
        val file = File(res, "$dir/strings.xml")
        assertTrue("missing ${file.absolutePath}", file.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val out = linkedMapOf<String, String>()
        for (tag in listOf("string", "plurals")) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                if (el.getAttribute("translatable") == "false") continue
                out[el.getAttribute("name")] = el.textContent
            }
        }
        return out
    }

    private val placeholder = Regex("%(\\d+\\$)?[sd]")

    private fun args(text: String): Set<String> = placeholder.findAll(text).map { it.value }.toSet()

    @Test
    fun englishAndTurkishHaveTheSameKeys() {
        val en = load("values")
        val tr = load("values-tr")
        assertEquals("only in English: ${en.keys - tr.keys}, only in Turkish: ${tr.keys - en.keys}", en.keys, tr.keys)
        assertTrue(en.size > 50)
    }

    @Test
    fun translationsUseTheSameFormatArguments() {
        val en = load("values")
        val tr = load("values-tr")
        en.forEach { (name, text) ->
            assertEquals("format arguments of $name", args(text), args(tr.getValue(name)))
        }
    }

    @Test
    fun appNameIsOnlyInTheDefaultFile() {
        assertTrue(File(res, "values/strings.xml").readText().contains("name=\"app_name\""))
        assertTrue(!File(res, "values-tr/strings.xml").readText().contains("name=\"app_name\""))
    }
}
