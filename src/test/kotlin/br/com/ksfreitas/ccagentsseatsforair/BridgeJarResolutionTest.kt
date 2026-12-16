package br.com.ksfreitas.ccagentsseatsforair

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

class BridgeJarResolutionTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun jarInsideLibResolvesToThePluginFolder() {
        val plugin = tmp.root.toPath().resolve("plugin")
        val jar = plugin.resolve("lib").resolve("x.jar")

        assertEquals(plugin, CcAgentsSeatsForAirEnvironment.pluginDirOf(jar))
    }

    @Test
    fun jarDirectlyInThePluginFolderResolvesToThatFolder() {
        val plugin = tmp.root.toPath().resolve("plugin")
        val jar = plugin.resolve("x.jar")

        assertEquals(plugin, CcAgentsSeatsForAirEnvironment.pluginDirOf(jar))
    }

    @Test
    fun jarWithoutParentFolderResolvesToNull() {
        assertNull(CcAgentsSeatsForAirEnvironment.pluginDirOf(Path.of("x.jar")))
    }

    @Test
    fun jarInsideALibFolderAtTheRootResolvesToTheRoot() {
        val root = tmp.root.toPath()
        val jar = root.resolve("lib").resolve("x.jar")

        assertEquals(root, CcAgentsSeatsForAirEnvironment.pluginDirOf(jar))
    }

    @Test
    fun bridgeJarIsNullUntilTheFileExists() {
        val plugin = tmp.root.toPath().resolve("plugin")
        val expected = plugin.resolve("bridge").resolve("cc-agents-seats-for-air-bridge.jar")

        assertNull(CcAgentsSeatsForAirEnvironment.bridgeJarIn(plugin))

        Files.createDirectories(expected.parent)
        Files.writeString(expected, "")

        assertEquals(expected, CcAgentsSeatsForAirEnvironment.bridgeJarIn(plugin))
    }
}
