package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class UsageStoreTest {
    /** Store rooted at [dir]; nothing is created up front. */
    private fun storeIn(dir: Path): UsageStore = UsageStore(CcAgentsSeatsForAirPaths(userHome = dir))

    private fun window(
        type: String,
        status: String = "allowed",
        percent: Double? = 42.5,
        updatedAt: Long = 1_000L,
    ): RateLimitWindow = RateLimitWindow(type, status, percent, 1_800_000_000L, updatedAt)

    @Test
    fun `round trip keeps the windows and the session cost`(@TempDir dir: Path) {
        val store = storeIn(dir)

        store.recordWindow("work-1a2b", window("five_hour", "allowed_warning", 87.0, 5_000L))
        store.recordWindow("work-1a2b", window("seven_day", "allowed", 12.5, 6_000L))
        store.recordCost("work-1a2b", 0.37)

        val snapshot = checkNotNull(store.load("work-1a2b"))
        assertEquals("work-1a2b", snapshot.profileId)
        assertEquals(setOf("five_hour", "seven_day"), snapshot.windows.keys)
        assertEquals(window("five_hour", "allowed_warning", 87.0, 5_000L), snapshot.windows.getValue("five_hour"))
        assertEquals(window("seven_day", "allowed", 12.5, 6_000L), snapshot.windows.getValue("seven_day"))
        assertEquals(0.37, checkNotNull(snapshot.sessionCostUsd), 1e-9)
        assertTrue(snapshot.updatedAtEpochMillis >= 6_000L)
    }

    @Test
    fun `recording a window of the same type replaces it`(@TempDir dir: Path) {
        val store = storeIn(dir)

        store.recordWindow("p1", window("five_hour", "allowed", 10.0, 1_000L))
        store.recordWindow("p1", window("seven_day", "allowed", 30.0, 1_500L))
        store.recordWindow("p1", window("five_hour", "rejected", 100.0, 2_000L))

        val snapshot = checkNotNull(store.load("p1"))
        assertEquals(setOf("five_hour", "seven_day"), snapshot.windows.keys)
        assertEquals("rejected", snapshot.windows.getValue("five_hour").status)
        assertEquals(100.0, checkNotNull(snapshot.windows.getValue("five_hour").utilizationPercent), 1e-9)
        assertEquals(2_000L, snapshot.windows.getValue("five_hour").updatedAtEpochMillis)
        assertEquals(2_000L, snapshot.updatedAtEpochMillis)
    }

    @Test
    fun `corrupt file loads as null and is not changed`(@TempDir dir: Path) {
        val paths = CcAgentsSeatsForAirPaths(userHome = dir)
        Files.createDirectories(paths.usageDir)
        Files.writeString(paths.usageFile("p1"), "{ not json")

        assertNull(UsageStore(paths).load("p1"))
        assertEquals("{ not json", Files.readString(paths.usageFile("p1")))
    }

    @Test
    fun `missing file loads as null`(@TempDir dir: Path) {
        assertNull(storeIn(dir).load("nobody"))
    }

    @Test
    fun `invalid profile id is rejected before any file is touched`(@TempDir dir: Path) {
        val store = storeIn(dir)

        assertThrows(IllegalArgumentException::class.java) { store.recordCost("../escape", 1.0) }
        assertThrows(IllegalArgumentException::class.java) { store.recordWindow("a/b", window("five_hour")) }
        assertThrows(IllegalArgumentException::class.java) { store.load("") }
        assertThrows(IllegalArgumentException::class.java) { store.load("with space") }
        assertFalse(Files.exists(CcAgentsSeatsForAirPaths(userHome = dir).usageDir))
    }

    @Test
    fun `normalizeUtilization reads fractions and percentages`() {
        assertEquals(42.0, checkNotNull(UsageStore.normalizeUtilization(0.42)), 1e-9)
        assertEquals(42.0, checkNotNull(UsageStore.normalizeUtilization(42.0)), 1e-9)
        assertEquals(100.0, checkNotNull(UsageStore.normalizeUtilization(1.0)), 1e-9)
        assertEquals(100.0, checkNotNull(UsageStore.normalizeUtilization(150.0)), 1e-9)
        assertEquals(0.0, checkNotNull(UsageStore.normalizeUtilization(-1.0)), 1e-9)
        assertNull(UsageStore.normalizeUtilization(null))
    }
}
