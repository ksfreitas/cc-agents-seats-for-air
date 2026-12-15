package br.com.ksfreitas.ccagentsseatsforair.shared

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ProcessRunnerTest {

    private val windows = ClaudeLocator.isWindowsOs()

    @Test
    fun `run returns exit code and output`() {
        val command = if (windows) listOf("cmd.exe", "/c", "echo hello") else listOf("sh", "-c", "echo hello")
        val result = ProcessRunner.run(command, System.getenv(), null, 10)
        assertEquals(0, result.exitCode)
        assertEquals("hello", result.stdout.trim())
        assertFalse(result.timedOut)
    }

    @Test
    fun `run kills the process on timeout and reports it`() {
        val command = if (windows) {
            listOf("powershell.exe", "-NoProfile", "-Command", "Start-Sleep 30")
        } else {
            listOf("sh", "-c", "sleep 30")
        }
        val started = System.nanoTime()
        val result = ProcessRunner.run(command, System.getenv(), null, 1)
        val elapsedMillis = (System.nanoTime() - started) / 1_000_000
        assertTrue(result.timedOut)
        assertTrue(elapsedMillis < 15_000, "The call took $elapsedMillis ms")
    }

    @Test
    fun `run with a missing executable throws IOException`() {
        // ProcessBuilder.start fails with IOException for a program that does not exist, on both Windows and Unix.
        assertThrows(IOException::class.java) {
            ProcessRunner.run(listOf("cc-agents-seats-for-air-missing-exe-xyz"), System.getenv(), null, 10)
        }
    }
}
