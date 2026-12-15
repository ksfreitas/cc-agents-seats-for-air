package br.com.ksfreitas.ccagentsseatsforair.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Component
import java.awt.Graphics
import javax.swing.Icon

class ClaudeIconMapTest {
    /** Lowercase hex of the UTF-8 bytes of [text]. */
    private fun hex(text: String): String = text.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

    /** A distinct, tiny icon per call, so identity checks tell them apart. */
    private fun icon(): Icon = object : Icon {
        override fun paintIcon(c: Component?, g: Graphics?, x: Int, y: Int) {}
        override fun getIconWidth(): Int = 16
        override fun getIconHeight(): Int = 16
    }

    @Test
    fun sanitizedClaudeCodeAgentIdIsOwn() {
        assertTrue(ClaudeIconMap.isOwnAgentId("acp.dynamic.6163702e636c617564652d636f64652d706572736f6e616c"))
    }

    @Test
    fun rawClaudeCodeAgentIdIsOwn() {
        assertTrue(ClaudeIconMap.isOwnAgentId("acp.dynamic." + hex("acp.Claude Code · Personal")))
    }

    @Test
    fun otherAgentIdsAreNotOwn() {
        assertFalse(ClaudeIconMap.isOwnAgentId("acp.dynamic." + hex("acp.megachat")))
        assertFalse(ClaudeIconMap.isOwnAgentId("claude"))
        assertFalse(ClaudeIconMap.isOwnAgentId(null))
    }

    @Test
    fun malformedHexIsNotOwn() {
        assertFalse(ClaudeIconMap.isOwnAgentId("acp.dynamic.zz"))
        assertFalse(ClaudeIconMap.isOwnAgentId("acp.dynamic.616"))
    }

    @Test
    fun ownAgentGetsClaudeIconAndOtherKeysAreDelegated() {
        val claudeIcon = icon()
        val otherIcon = icon()
        val ownId = "acp.dynamic.6163702e636c617564652d636f64652d706572736f6e616c"
        val map = ClaudeIconMap(mapOf("x" to otherIcon), claudeIcon) { it as? String }

        assertSame(claudeIcon, map[ownId])
        assertTrue(map.containsKey(ownId))
        assertSame(otherIcon, map["x"])
        assertFalse(map.containsKey("y"))
        assertEquals(1, map.size)
    }

    @Test
    fun originalMapIsKeptForRestore() {
        val original = mapOf("x" to icon())
        val map = ClaudeIconMap(original, icon()) { it as? String }
        assertSame(original, map.original)
    }
}
