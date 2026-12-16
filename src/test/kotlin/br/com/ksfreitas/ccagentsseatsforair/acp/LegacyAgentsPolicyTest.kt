package br.com.ksfreitas.ccagentsseatsforair.acp

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.JsonFiles
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import br.com.ksfreitas.ccagentsseatsforair.shared.ProfilesConfig
import br.com.ksfreitas.ccagentsseatsforair.shared.obj
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.time.Duration
import java.time.Instant

class LegacyAgentsPolicyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val paths by lazy { CcAgentsSeatsForAirPaths(userHome = tmp.root.toPath()) }

    private val now: Instant = Instant.parse("2026-12-20T10:00:00Z")
    private val expectedUntil: Instant = Instant.parse("2027-01-03T10:00:00Z") // now + 14 days
    private val javaPath = "C:/jdk/bin/java.exe"
    private val bridgeJar = "C:/cc-agents-seats-for-air/bridge/cc-agents-seats-for-air-bridge.jar"

    private val threeDaysAgo = now.minus(Duration.ofDays(3)).toString()
    private val fiveMinutesAgo = now.minus(Duration.ofMinutes(5)).toString()

    private val pessoal = Profile("default", "Pessoal", null, threeDaysAgo)
    private val trabalho = Profile("work", "Trabalho", null, threeDaysAgo)
    private val novo = Profile("newone", "Novo", null, threeDaysAgo)

    private fun config(vararg profiles: Profile) = ProfilesConfig(
        claudePath = null,
        useIdeMcp = true,
        profiles = profiles.toList(),
    )

    private fun window(until: Instant, vararg ids: String) = LegacyAgentsPolicy.Window(until, ids.toSet())

    @Test
    fun noWindowAndOldDefaultProfileOpensFourteenDaysForAllProfiles() {
        val selection = LegacyAgentsPolicy.select(null, config(pessoal, trabalho), now)

        assertEquals(expectedUntil, selection.window.until)
        assertEquals(setOf("default", "work"), selection.window.profileIds)
        assertEquals(listOf(pessoal, trabalho), selection.profiles)
    }

    @Test
    fun noWindowAndFreshDefaultProfileOpensAnExpiredWindow() {
        val fresh = Profile("default", "Pessoal", null, fiveMinutesAgo)

        val selection = LegacyAgentsPolicy.select(null, config(fresh, trabalho), now)

        assertEquals(now, selection.window.until)
        assertEquals(setOf("default", "work"), selection.window.profileIds)
        assertEquals(emptyList<Profile>(), selection.profiles)
    }

    @Test
    fun noWindowAndUnreadableCreatedAtOpensTheWindow() {
        val broken = Profile("default", "Pessoal", null, "garbage")

        val selection = LegacyAgentsPolicy.select(null, config(broken), now)

        assertEquals(expectedUntil, selection.window.until)
        assertEquals(listOf(broken), selection.profiles)
    }

    @Test
    fun activeWindowKeepsOnlyStoredProfilesInConfigOrder() {
        val stored = window(now.plus(Duration.ofDays(1)), "default", "work")

        val selection = LegacyAgentsPolicy.select(stored, config(pessoal, trabalho, novo), now)

        assertEquals(stored, selection.window)
        assertEquals(listOf(pessoal, trabalho), selection.profiles)

        val withoutWork = LegacyAgentsPolicy.select(stored, config(pessoal, novo), now)

        assertEquals(listOf(pessoal), withoutWork.profiles)
    }

    @Test
    fun expiredWindowSelectsNothing() {
        val cfg = config(pessoal, trabalho)

        assertEquals(
            emptyList<Profile>(),
            LegacyAgentsPolicy.select(window(now, "default", "work"), cfg, now).profiles,
        )
        assertEquals(
            emptyList<Profile>(),
            LegacyAgentsPolicy.select(window(now.minusSeconds(1), "default", "work"), cfg, now).profiles,
        )
    }

    @Test
    fun entriesForSavesTheWindowOnceAndDoesNotReopenIt() {
        val cfg = config(pessoal, trabalho)

        val first = LegacyAgentsPolicy.entriesFor(paths, cfg, now, javaPath, bridgeJar, "pt-BR")

        assertEquals(2, first.size)
        assertEquals(expectedUntil, LegacyAgentsPolicy.read(paths)!!.until)

        val later = LegacyAgentsPolicy.entriesFor(
            paths,
            cfg,
            now.plus(Duration.ofDays(20)),
            javaPath,
            bridgeJar,
            "pt-BR",
        )

        assertEquals(emptyList<AcpAgentEntry>(), later)
        assertEquals(expectedUntil, LegacyAgentsPolicy.read(paths)!!.until)
    }

    @Test
    fun entriesForReturnsLegacyEntriesWithTheDesiredKeys() {
        val cfg = config(pessoal, trabalho)

        val legacy = LegacyAgentsPolicy.entriesFor(paths, cfg, now, javaPath, bridgeJar, "pt-BR")
        val desired = AcpJsonSync.desiredEntries(cfg, javaPath, bridgeJar, "pt-BR")

        assertEquals(desired.map { it.key }, legacy.map { it.key })
        legacy.forEach { assertEquals("--legacy", it.args.last()) }
    }

    @Test
    fun readReturnsNullForMissingOrMalformedState() {
        assertNull(LegacyAgentsPolicy.read(paths))

        Files.createDirectories(paths.stateFile.parent)
        Files.writeString(paths.stateFile, """{"legacyAgents": {"until": "x"}}""")

        assertNull(LegacyAgentsPolicy.read(paths))
    }

    @Test
    fun freshInstallWindowStaysClosedOnLaterCalls() {
        val fresh = Profile("default", "Pessoal", null, fiveMinutesAgo)
        val cfg = config(fresh, trabalho)

        val first = LegacyAgentsPolicy.entriesFor(paths, cfg, now, javaPath, bridgeJar, "pt-BR")

        assertEquals(emptyList<AcpAgentEntry>(), first)
        assertEquals(now, LegacyAgentsPolicy.read(paths)!!.until)

        val twoHoursLater = now.plus(Duration.ofHours(2))
        val later = LegacyAgentsPolicy.entriesFor(paths, cfg, twoHoursLater, javaPath, bridgeJar, "pt-BR")

        assertEquals(emptyList<AcpAgentEntry>(), later)
        assertEquals(now, LegacyAgentsPolicy.read(paths)!!.until)
    }

    @Test
    fun defaultProfileExactlyOneHourOldCountsAsFresh() {
        val oneHourOld = Profile("default", "Pessoal", null, now.minus(Duration.ofHours(1)).toString())
        val justOverAnHour = Profile(
            "default",
            "Pessoal",
            null,
            now.minus(Duration.ofHours(1)).minusSeconds(1).toString(),
        )

        assertEquals(now, LegacyAgentsPolicy.select(null, config(oneHourOld), now).window.until)
        assertEquals(expectedUntil, LegacyAgentsPolicy.select(null, config(justOverAnHour), now).window.until)
    }

    @Test
    fun secondWriteKeepsTheFirstWindow() {
        val first = window(expectedUntil, "default", "work")
        val second = window(now.plus(Duration.ofDays(30)), "default", "newone")

        assertEquals(first, LegacyAgentsPolicy.write(paths, first))
        assertEquals(first, LegacyAgentsPolicy.write(paths, second))
        assertEquals(first, LegacyAgentsPolicy.read(paths))
    }

    @Test
    fun readReturnsNullWhenProfilesAreMissingOrNotStrings() {
        Files.createDirectories(paths.stateFile.parent)
        Files.writeString(paths.stateFile, """{"legacyAgents": {"until": "2027-01-03T10:00:00Z"}}""")
        assertNull(LegacyAgentsPolicy.read(paths))

        Files.writeString(
            paths.stateFile,
            """{"legacyAgents": {"until": "2027-01-03T10:00:00Z", "profiles": [1]}}""",
        )
        assertNull(LegacyAgentsPolicy.read(paths))

        Files.writeString(
            paths.stateFile,
            """{"legacyAgents": {"until": "2026-12-01", "profiles": ["default"]}}""",
        )
        assertNull(LegacyAgentsPolicy.read(paths))
    }

    @Test
    fun writeThenReadRoundTripsUntilAndProfileIds() {
        val written = window(expectedUntil, "default", "work", "newone")

        LegacyAgentsPolicy.write(paths, written)

        assertEquals(written, LegacyAgentsPolicy.read(paths))
    }

    @Test
    fun noWindowAndNoDefaultProfileOpensTheWindow() {
        val selection = LegacyAgentsPolicy.select(null, config(trabalho, novo), now)

        assertEquals(expectedUntil, selection.window.until)
        assertEquals(setOf("work", "newone"), selection.window.profileIds)
        assertEquals(listOf(trabalho, novo), selection.profiles)
    }

    @Test
    fun activeWindowWithEmptyProfilesSelectsNothing() {
        val stored = window(now.plus(Duration.ofDays(1)))

        val selection = LegacyAgentsPolicy.select(stored, config(pessoal, trabalho), now)

        assertEquals(stored, selection.window)
        assertEquals(emptyList<Profile>(), selection.profiles)
    }

    @Test
    fun expiredWindowRemovesLegacyKeysWithoutChange() {
        val cfg = config(pessoal, trabalho)
        val legacy = LegacyAgentsPolicy.entriesFor(paths, cfg, now, javaPath, bridgeJar, "pt-BR")
        AcpJsonSync(paths).sync(legacy)
        assertEquals(legacy.map { it.key }.toSet(), acpServerKeys())

        val afterWindow = now.plus(Duration.ofDays(15))
        val entries = LegacyAgentsPolicy.entriesFor(paths, cfg, afterWindow, javaPath, bridgeJar, "pt-BR")
        val result = AcpJsonSync(paths).syncForCatalogMode(entries.takeIf { it.isNotEmpty() })

        assertEquals(emptyList<AcpAgentEntry>(), entries)
        assertFalse(result.changed)
        assertEquals(emptySet<String>(), acpServerKeys())
        assertEquals(window(expectedUntil, "default", "work"), LegacyAgentsPolicy.read(paths))
    }

    /** Keys of the servers in acp.json, read from the test's own home. */
    private fun acpServerKeys(): Set<String> =
        JsonFiles.readObject(paths.acpJsonFile) { JsonObject(emptyMap()) }.obj("agent_servers")!!.keys
}
