package br.com.ksfreitas.ccagentsseatsforair.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.Random

class ProfileStoreTest {
    private val fixedNow: Instant = Instant.parse("2026-12-13T12:00:00Z")

    /** Paths rooted at [dir], with the home folder created. */
    private fun pathsIn(dir: Path): CcAgentsSeatsForAirPaths {
        val paths = CcAgentsSeatsForAirPaths(userHome = dir)
        Files.createDirectories(paths.profilesFile.parent)
        return paths
    }

    /** Store with a fixed clock and a seeded random source, so generated ids are predictable. */
    private fun storeIn(paths: CcAgentsSeatsForAirPaths): ProfileStore =
        ProfileStore(paths, clock = { fixedNow }, random = Random(1L))

    /** Runs [block] and returns the NameError of the ProfileValidationException it throws. */
    private fun nameErrorOf(block: () -> Unit): NameError =
        assertThrows(ProfileValidationException::class.java) { block() }.error

    @Test
    fun `load on an empty folder creates the default profile and persists it`(@TempDir dir: Path) {
        val paths = pathsIn(dir)

        val config = storeIn(paths).load("Pessoal")

        assertEquals(1, config.profiles.size)
        val default = config.profiles[0]
        assertEquals("default", default.id)
        assertEquals("Pessoal", default.name)
        assertEquals(CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("default")), default.configDir)
        assertTrue(default.isDefault)
        assertTrue(Files.exists(paths.profilesFile))

        // A later load reads the persisted profile instead of creating another one.
        val reloaded = storeIn(paths).load("Outro nome")
        assertEquals("Pessoal", reloaded.find("default")?.name)
        assertEquals(1, reloaded.profiles.size)
    }

    @Test
    fun `load keeps an unknown top-level field written beforehand`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        // No default profile here, so load() has to rewrite the file.
        Files.writeString(paths.profilesFile, """{"version":1,"x-extra":{"keep":true},"profiles":[]}""")

        storeIn(paths).load()

        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("""{"keep":true}""", written["x-extra"].toString())
        assertEquals(1, written["profiles"]?.jsonArray?.size)
    }

    @Test
    fun `add generates an id from the slug plus 4 hex digits`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")

        val added = store.add("Café KSFREITAS")

        assertTrue(Regex("^[a-z0-9-]{1,48}$").matches(added.id))
        assertTrue(Regex("^cafe-ksfreitas-[0-9a-f]{4}$").matches(added.id))
        assertEquals("Café KSFREITAS", added.name)
        assertEquals(fixedNow.toString(), added.createdAt)
        val configDir = added.configDir ?: error("configDir is missing")
        assertTrue(configDir.endsWith("/profiles/${added.id}/claude"))
        assertFalse(configDir.contains('\\'))
    }

    @Test
    fun `add rejects empty, blank, too long, middle-dot and duplicate names`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")

        assertEquals(NameError.EMPTY, nameErrorOf { store.add("") })
        assertEquals(NameError.EMPTY, nameErrorOf { store.add("   ") })
        assertEquals(NameError.TOO_LONG, nameErrorOf { store.add("a".repeat(41)) })
        assertEquals(NameError.INVALID_CHAR, nameErrorOf { store.add("a·b") })
        assertEquals(NameError.DUPLICATE, nameErrorOf { store.add("pessoal") })
        assertEquals(40, store.add("a".repeat(40)).name.length)
    }

    @Test
    fun `rename changes the name, rejects duplicates and allows its own name in another case`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")
        val work = store.add("Trabalho")

        val renamed = store.rename(work.id, "  Trabalho 2 ")

        assertEquals(work.id, renamed.id)
        assertEquals("Trabalho 2", renamed.name)
        assertEquals("Trabalho 2", store.load().find(work.id)?.name)
        assertEquals(NameError.DUPLICATE, nameErrorOf { store.rename(work.id, "PESSOAL") })
        assertEquals("TRABALHO 2", store.rename(work.id, "TRABALHO 2").name)
    }

    @Test
    fun `rename throws for an unknown id`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")

        assertThrows(IllegalArgumentException::class.java) { store.rename("missing", "Novo") }
    }

    @Test
    fun `remove refuses the default profile`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")

        assertThrows(IllegalArgumentException::class.java) { store.remove("default") }
    }

    @Test
    fun `remove drops the profile from the list`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")
        val work = store.add("Trabalho")

        store.remove(work.id)

        assertNull(store.load().find(work.id))
    }

    @Test
    fun `reorder applies the given order and persists it`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val store = storeIn(paths)
        store.load("Pessoal")
        val work = store.add("Trabalho")
        val home = store.add("Casa")

        store.reorder(listOf(home.id, work.id))

        assertEquals(listOf(home.id, work.id, "default"), storeIn(paths).load().profiles.map { it.id })
    }

    @Test
    fun `reorder ignores unknown and repeated ids`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val store = storeIn(paths)
        store.load("Pessoal")
        val work = store.add("Trabalho")

        store.reorder(listOf("missing", work.id, work.id, "default"))

        assertEquals(listOf(work.id, "default"), storeIn(paths).load().profiles.map { it.id })
    }

    @Test
    fun `reorder moves profiles missing from the list to the end in their current order`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val store = storeIn(paths)
        store.load("Pessoal")
        val work = store.add("Trabalho")
        val home = store.add("Casa")
        val extra = store.add("Extra")

        store.reorder(listOf(home.id))

        assertEquals(listOf(home.id, "default", work.id, extra.id), storeIn(paths).load().profiles.map { it.id })
    }

    @Test
    fun `reorder keeps an unknown field of a profile object`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"},{"id":"trabalho-1234","name":"Trabalho","configDir":null,"createdAt":"2026-12-13T12:00:00Z","x-extra":{"keep":true}}]}""",
        )

        storeIn(paths).reorder(listOf("trabalho-1234"))

        assertEquals(listOf("trabalho-1234", "default"), storeIn(paths).load().profiles.map { it.id })
        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("""{"keep":true}""", written["profiles"]?.jsonArray?.get(0)?.jsonObject?.get("x-extra").toString())
    }

    @Test
    fun `reorder throws on a corrupt profiles file and keeps it`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(paths.profilesFile, "{\"profiles\": [")

        assertThrows(CorruptJsonException::class.java) { storeIn(paths).reorder(listOf("default")) }

        assertEquals("{\"profiles\": [", Files.readString(paths.profilesFile))
    }

    @Test
    fun `reorder can move the default profile to the last position`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val store = storeIn(paths)
        store.load("Pessoal")
        val work = store.add("Trabalho")
        val home = store.add("Casa")

        store.reorder(listOf(work.id, home.id, "default"))

        val reloaded = storeIn(paths).load()
        assertEquals(listOf(work.id, home.id, "default"), reloaded.profiles.map { it.id })
        assertTrue(reloaded.profiles.last().isDefault)
    }

    @Test
    fun `setClaudePath stores null for a blank path`(@TempDir dir: Path) {
        val store = storeIn(pathsIn(dir))
        store.load("Pessoal")

        store.setClaudePath("/opt/claude")
        assertEquals("/opt/claude", store.load().claudePath)

        store.setClaudePath("  ")
        assertNull(store.load().claudePath)
    }

    /** Names of the files directly inside [dir]. */
    private fun namesIn(dir: Path): List<String> =
        Files.newDirectoryStream(dir).use { stream -> stream.map { it.fileName.toString() } }

    @Test
    fun `load throws on a corrupt profiles file and keeps it`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(paths.profilesFile, "{\"profiles\": [")
        val before = Files.readAllBytes(paths.profilesFile)

        assertThrows(CorruptJsonException::class.java) { storeIn(paths).load() }

        assertTrue(Files.readAllBytes(paths.profilesFile).contentEquals(before))
        assertEquals(0, namesIn(paths.profilesFile.parent).count { it.contains(".corrupt-") })
    }

    @Test
    fun `load throws when profiles is not an array`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(paths.profilesFile, """{"profiles": {}}""")

        assertThrows(CorruptJsonException::class.java) { storeIn(paths).load() }

        assertEquals("""{"profiles": {}}""", Files.readString(paths.profilesFile))
    }

    @Test
    fun `add throws on a corrupt profiles file`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(paths.profilesFile, "{\"profiles\": [")

        assertThrows(CorruptJsonException::class.java) { storeIn(paths).add("Trabalho") }

        assertEquals("{\"profiles\": [", Files.readString(paths.profilesFile))
    }

    @Test
    fun `legacy defaultProfileId field loads fine and is kept when the file is rewritten`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"defaultProfileId":"work","profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        val store = storeIn(paths)

        val loaded = store.load()
        assertEquals(listOf("default"), loaded.profiles.map { it.id })
        assertTrue(loaded.useIdeMcp)

        store.setUseIdeMcp(false)

        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("\"work\"", written["defaultProfileId"].toString())
        assertFalse(store.load().useIdeMcp)
    }

    @Test
    fun `promptSuggestions is off by default and survives a round trip`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val store = storeIn(paths)

        assertFalse(store.load("Pessoal").promptSuggestions)

        store.setPromptSuggestions(true)
        assertTrue(storeIn(paths).load().promptSuggestions)

        store.setPromptSuggestions(false)
        assertFalse(storeIn(paths).load().promptSuggestions)
    }

    @Test
    fun `a non-boolean promptSuggestions value loads as off`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        // Each value is written fresh, because a load can rewrite the file.
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"promptSuggestions":"yes","profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        assertFalse(storeIn(paths).load().promptSuggestions)

        Files.writeString(
            paths.profilesFile,
            """{"version":1,"promptSuggestions":1,"profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        assertFalse(storeIn(paths).load().promptSuggestions)
    }

    @Test
    fun `load moves a configDir under a legacy home to the current home and persists it`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val legacyConfigDir = CcAgentsSeatsForAirPaths.toPortable(
            dir.resolve(".air-claude-accounts").resolve("profiles").resolve("codebit-5770").resolve("claude"),
        )
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"},{"id":"codebit-5770","name":"Codebit","configDir":"$legacyConfigDir","createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        val expected = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("codebit-5770"))

        val loaded = storeIn(paths).load()

        assertEquals(expected, loaded.find("codebit-5770")?.configDir)
        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("\"$expected\"", written["profiles"]?.jsonArray?.get(1)?.jsonObject?.get("configDir").toString())
    }

    @Test
    fun `load leaves a configDir outside the legacy homes untouched and gives the default profile its own folder`(
        @TempDir dir: Path,
    ) {
        val paths = pathsIn(dir)
        val outside = CcAgentsSeatsForAirPaths.toPortable(dir.resolve("elsewhere").resolve("claude"))
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"},{"id":"fora-1234","name":"Fora","configDir":"$outside","createdAt":"2026-12-13T12:00:00Z"}]}""",
        )

        val loaded = storeIn(paths).load()

        val ownFolder = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("default"))
        assertEquals(ownFolder, loaded.find("default")?.configDir)
        assertEquals(outside, loaded.find("fora-1234")?.configDir)
        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("\"$outside\"", written["profiles"]?.jsonArray?.get(1)?.jsonObject?.get("configDir").toString())
    }

    @Test
    fun `a default profile with a null configDir is migrated once to its own folder`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","configDir":null,"createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        val expected = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("default"))

        val loaded = storeIn(paths).load()

        assertEquals(expected, loaded.find("default")?.configDir)
        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("\"$expected\"", written["profiles"]?.jsonArray?.get(0)?.jsonObject?.get("configDir").toString())
        val afterFirstLoad = Files.readString(paths.profilesFile)

        storeIn(paths).load()

        assertEquals(afterFirstLoad, Files.readString(paths.profilesFile))
    }

    @Test
    fun `a default profile without the configDir field gets its own folder`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        val expected = CcAgentsSeatsForAirPaths.toPortable(paths.profileConfigDir("default"))

        val loaded = storeIn(paths).load()

        assertEquals(expected, loaded.find("default")?.configDir)
        val written = Json.parseToJsonElement(Files.readString(paths.profilesFile)).jsonObject
        assertEquals("\"$expected\"", written["profiles"]?.jsonArray?.get(0)?.jsonObject?.get("configDir").toString())
    }

    @Test
    fun `a hand-edited configDir of the default profile is kept`(@TempDir dir: Path) {
        val paths = pathsIn(dir)
        val handEdited = CcAgentsSeatsForAirPaths.toPortable(dir.resolve("somewhere").resolve("claude"))
        Files.writeString(
            paths.profilesFile,
            """{"version":1,"profiles":[{"id":"default","name":"Pessoal","configDir":"$handEdited","createdAt":"2026-12-13T12:00:00Z"}]}""",
        )
        val before = Files.readString(paths.profilesFile)

        val loaded = storeIn(paths).load()

        assertEquals(handEdited, loaded.find("default")?.configDir)
        assertEquals(before, Files.readString(paths.profilesFile))
    }

    @Test
    fun `slugify removes accents and symbols and falls back to profile`() {
        assertEquals("acao-co", ProfileStore.slugify("Ação & Co"))
        assertEquals("profile", ProfileStore.slugify("***"))
    }
}
