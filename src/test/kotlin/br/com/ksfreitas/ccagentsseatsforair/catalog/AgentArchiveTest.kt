package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.util.zip.ZipInputStream

class AgentArchiveTest {
    @Test
    fun twoBuildsOfTheSameTextAreByteIdentical() {
        val first = AgentArchive.build("Runs through the plugin bridge.")
        val second = AgentArchive.build("Runs through the plugin bridge.")

        assertArrayEquals(first, second)
        assertEquals(AgentArchive.sha256Hex(first), AgentArchive.sha256Hex(second))
    }

    @Test
    fun differentTextGivesADifferentHash() {
        val first = AgentArchive.sha256Hex(AgentArchive.build("Runs through the plugin bridge."))
        val second = AgentArchive.sha256Hex(AgentArchive.build("Runs through the plugin bridge!"))

        assertNotEquals(first, second)
    }

    @Test
    fun archiveHoldsExactlyOneReadmeWithTheGivenUtf8Text() {
        val text = "Café: runs through the plugin bridge.\n"
        val bytes = AgentArchive.build(text)

        ZipInputStream(ByteArrayInputStream(bytes), Charsets.UTF_8).use { zip ->
            val entry = checkNotNull(zip.nextEntry) { "the archive has no entry" }
            assertEquals("README.txt", entry.name)
            assertEquals(text, zip.readBytes().toString(Charsets.UTF_8))
            assertNull(zip.nextEntry)
        }
    }

    @Test
    fun entryDateIsFixedTo1980() {
        val bytes = AgentArchive.build("Runs through the plugin bridge.")

        ZipInputStream(ByteArrayInputStream(bytes), Charsets.UTF_8).use { zip ->
            val entry = checkNotNull(zip.nextEntry) { "the archive has no entry" }
            assertEquals(LocalDateTime.of(1980, 1, 1, 0, 0), entry.timeLocal)
        }
    }

    @Test
    fun sha256OfAbcMatchesTheKnownVector() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            AgentArchive.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
    }
}
