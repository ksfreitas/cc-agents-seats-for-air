package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertEquals
import org.junit.Test

class PluginVersionTest {

    @Test
    fun `parse returns the first version element`() {
        val xml = """
            <idea-plugin>
              <id>br.com.ksfreitas.ccagentsseatsforair</id>
              <version>0.2.0-beta</version>
              <idea-version since-build="262"/>
              <change-notes><![CDATA[<version>9.9.9</version>]]></change-notes>
            </idea-plugin>
        """.trimIndent()

        assertEquals("0.2.0-beta", PluginVersion.parse(xml))
    }

    @Test
    fun `parse trims spaces around the version`() {
        assertEquals("1.2.3", PluginVersion.parse("<version>\n  1.2.3 \n</version>"))
    }

    @Test
    fun `parse falls back when there is no version element`() {
        assertEquals("0.0.0", PluginVersion.parse("<idea-plugin><id>x</id></idea-plugin>"))
        assertEquals("0.0.0", PluginVersion.parse(""))
    }
}
