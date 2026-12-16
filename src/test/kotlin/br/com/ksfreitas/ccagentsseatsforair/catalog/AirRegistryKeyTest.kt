package br.com.ksfreitas.ccagentsseatsforair.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path

private const val PATH_KEY = AirRegistryKey.PATH_KEY
private const val URL_KEY = AirRegistryKey.URL_KEY

class AirRegistryKeyTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var catalogDir: Path
    private lateinit var outsideFile: String
    private lateinit var access: FakeRegistryAccess
    private lateinit var key: AirRegistryKey

    @Before
    fun setUp() {
        catalogDir = temporaryFolder.newFolder("catalog").toPath()
        outsideFile = temporaryFolder.root.toPath().resolve("elsewhere").resolve("registry.json").toString()
        access = FakeRegistryAccess()
        key = AirRegistryKey(catalogDir, access)
    }

    @Test
    fun `isAvailable is true when the path key exists`() {
        access.values[PATH_KEY] = ""

        assertTrue(key.isAvailable())
    }

    @Test
    fun `isAvailable is false when the path key is missing`() {
        assertFalse(key.isAvailable())
    }

    @Test
    fun `isFreeOrOurs is true when both keys are blank`() {
        access.values[PATH_KEY] = ""
        access.values[URL_KEY] = ""

        assertTrue(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is true when the path is inside the catalog dir`() {
        access.values[PATH_KEY] = catalogDir.resolve("registry-abc123.json").toString()
        access.values[URL_KEY] = ""

        assertTrue(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is true for a Windows-style path to a catalog file from another OS`() {
        access.values[PATH_KEY] = """C:\Users\someone\.cc-agents-seats-for-air\catalog\registry-e158db1752d0.json"""
        access.values[URL_KEY] = ""

        assertTrue(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is true for a macOS-style path to a catalog file from another OS`() {
        access.values[PATH_KEY] = "/Users/someone/.cc-agents-seats-for-air/catalog/registry-e158db1752d0.json"
        access.values[URL_KEY] = ""

        assertTrue(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false when the path is elsewhere`() {
        access.values[PATH_KEY] = outsideFile
        access.values[URL_KEY] = ""

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false when the path only shares the catalog dir name as a prefix`() {
        access.values[PATH_KEY] = catalogDir.resolveSibling("catalog-other").resolve("registry.json").toString()
        access.values[URL_KEY] = ""

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false for a Windows-style path to another catalog folder`() {
        access.values[PATH_KEY] = """C:\Users\someone\other\catalog\registry-e158db1752d0.json"""
        access.values[URL_KEY] = ""

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false for a catalog file without a hash in its name`() {
        access.values[PATH_KEY] = """C:\Users\someone\.cc-agents-seats-for-air\catalog\registry.json"""
        access.values[URL_KEY] = ""

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false when the url is set`() {
        access.values[PATH_KEY] = ""
        access.values[URL_KEY] = "https://example.com/registry.json"

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs is false when the url is set and the path is ours`() {
        access.values[PATH_KEY] = catalogDir.resolve("registry-abc123.json").toString()
        access.values[URL_KEY] = "https://example.com/registry.json"

        assertFalse(key.isFreeOrOurs())
    }

    @Test
    fun `isFreeOrOurs treats a missing url key as blank`() {
        access.values[PATH_KEY] = catalogDir.resolve("registry-abc123.json").toString()
        // URL_KEY is deliberately absent from the fake registry.

        assertTrue(key.isFreeOrOurs())
    }

    @Test
    fun `point writes the normalized absolute path`() {
        val file = catalogDir.resolve("sub").resolve("..").resolve("registry-abc123.json")

        key.point(file)

        val expected = catalogDir.resolve("registry-abc123.json").toAbsolutePath().normalize().toString()
        assertEquals(expected, access.values[PATH_KEY])
    }

    @Test
    fun `reset gives the key back when the path is ours`() {
        access.values[PATH_KEY] = catalogDir.resolve("registry-abc123.json").toString()

        key.reset()

        assertEquals(listOf(PATH_KEY), access.resetKeys)
        assertEquals("", access.values[PATH_KEY])
    }

    @Test
    fun `reset gives the key back when the path is a catalog file from another OS`() {
        access.values[PATH_KEY] = """C:\Users\someone\.cc-agents-seats-for-air\catalog\registry-e158db1752d0.json"""

        key.reset()

        assertEquals(listOf(PATH_KEY), access.resetKeys)
        assertEquals("", access.values[PATH_KEY])
    }

    @Test
    fun `reset leaves a foreign path untouched`() {
        access.values[PATH_KEY] = outsideFile

        key.reset()

        assertTrue(access.resetKeys.isEmpty())
        assertEquals(outsideFile, access.values[PATH_KEY])
    }

    @Test
    fun `reset does nothing when the path is blank`() {
        access.values[PATH_KEY] = ""

        key.reset()

        assertTrue(access.resetKeys.isEmpty())
        assertEquals("", access.values[PATH_KEY])
    }

    @Test
    fun `invalid path text is foreign`() {
        // A NUL character makes the text an invalid path on every platform.
        access.values[PATH_KEY] = "bad\u0000path"
        access.values[URL_KEY] = ""

        assertFalse(key.isFreeOrOurs())

        key.reset()

        assertTrue(access.resetKeys.isEmpty())
        assertEquals("bad\u0000path", access.values[PATH_KEY])
    }

    /** In-memory stand-in for the IDE Registry. Missing keys read as empty strings. */
    private class FakeRegistryAccess : RegistryAccess {
        val values = mutableMapOf<String, String>()
        val resetKeys = mutableListOf<String>()

        override fun hasKey(key: String): Boolean = values.containsKey(key)

        override fun get(key: String): String = values[key].orEmpty()

        override fun set(key: String, value: String) {
            values[key] = value
        }

        override fun reset(key: String) {
            resetKeys += key
            values[key] = ""
        }
    }
}
