package br.com.ksfreitas.ccagentsseatsforair.bridge.claude

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Runs a real child JVM (single-file source launch) that echoes its stdin lines. */
class ClaudeProcessTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `echoes stdout lines in order`() {
        val lines = CopyOnWriteArrayList<String>()
        val exited = CountDownLatch(1)
        val runner = ClaudeProcess(launch())
        runner.start(onLine = { lines.add(it) }, onExit = { _, _ -> exited.countDown() })
        try {
            runner.writeLine("one")
            runner.writeLine("two")
            runner.writeLine("quit")
            assertTrue(exited.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "claude did not exit in time")
            assertEquals(listOf("echo:one", "echo:two", "echo:quit"), lines.toList())
        } finally {
            runner.stop()
        }
    }

    @Test
    fun `reports exit code and stderr tail`() {
        val exit = AtomicReference<Pair<Int, List<String>>>()
        val exited = CountDownLatch(1)
        val runner = ClaudeProcess(launch())
        runner.start(
            onLine = {},
            onExit = { code, tail ->
                exit.set(code to tail)
                exited.countDown()
            },
        )
        try {
            runner.writeLine("quit")
            assertTrue(exited.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "claude did not exit in time")
            val (code, tail) = exit.get()
            assertEquals(3, code)
            assertTrue(tail.any { it.contains("warn") }, "stderr tail was $tail")
        } finally {
            runner.stop()
        }
    }

    @Test
    fun `writeLine after exit throws IllegalStateException`() {
        val exited = CountDownLatch(1)
        val runner = ClaudeProcess(launch())
        runner.start(onLine = {}, onExit = { _, _ -> exited.countDown() })
        try {
            runner.writeLine("quit")
            assertTrue(exited.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "claude did not exit in time")
            assertFalse(runner.isAlive)
            assertThrows(IllegalStateException::class.java) { runner.writeLine("late") }
        } finally {
            runner.stop()
        }
    }

    @Test
    fun `stop terminates a running process and reports exit once`() {
        val exitCalls = AtomicInteger(0)
        val exited = CountDownLatch(1)
        val runner = ClaudeProcess(launch())
        runner.start(
            onLine = {},
            onExit = { _, _ ->
                exitCalls.incrementAndGet()
                exited.countDown()
            },
        )
        try {
            assertTrue(runner.isAlive)
            runner.stop()
            assertFalse(runner.isAlive)
            assertTrue(exited.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "onExit was not called")
            runner.stop()
            assertEquals(1, exitCalls.get())
        } finally {
            runner.stop()
        }
    }

    @Test
    fun `applies env and working directory`() {
        val lines = CopyOnWriteArrayList<String>()
        val exited = CountDownLatch(1)
        val runner = ClaudeProcess(launch())
        runner.start(onLine = { lines.add(it) }, onExit = { _, _ -> exited.countDown() })
        try {
            runner.writeLine("env")
            runner.writeLine("cwd")
            runner.writeLine("quit")
            assertTrue(exited.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "claude did not exit in time")
            assertEquals("env=1", lines[0])
            assertTrue(lines[1].startsWith("cwd="), "unexpected line: ${lines[1]}")
            assertEquals(tempDir.toRealPath(), Path.of(lines[1].removePrefix("cwd=")).toRealPath())
        } finally {
            runner.stop()
        }
    }

    /** Writes Echo.java into the temp dir (also the working dir) and returns the launch for it. */
    private fun launch(): ClaudeLaunch {
        val source = tempDir.resolve("Echo.java")
        Files.writeString(source, ECHO_SOURCE)
        return ClaudeLaunch(
            command = listOf(javaExecutable(), source.toString()),
            env = childEnv(),
            workDir = tempDir,
        )
    }

    private companion object {
        const val TIMEOUT_SECONDS = 20L
        val IS_WINDOWS = System.getProperty("os.name").startsWith("Windows")

        fun javaExecutable(): String =
            Path.of(System.getProperty("java.home"), "bin", if (IS_WINDOWS) "java.exe" else "java").toString()

        fun childEnv(): Map<String, String> = buildMap {
            put("MARKER", "1")
            // The child environment is cleared; keep SystemRoot on Windows so the JVM starts normally.
            if (IS_WINDOWS) System.getenv("SystemRoot")?.let { put("SystemRoot", it) }
        }

        // "quit" exits with code 3; "env" prints MARKER; "cwd" prints the working directory.
        val ECHO_SOURCE = """
            import java.io.BufferedReader;
            import java.io.InputStreamReader;
            import java.nio.charset.StandardCharsets;

            public class Echo {
                public static void main(String[] args) throws Exception {
                    BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                    String line;
                    while ((line = in.readLine()) != null) {
                        System.err.println("warn");
                        System.err.flush();
                        if (line.equals("env")) {
                            System.out.println("env=" + System.getenv("MARKER"));
                        } else if (line.equals("cwd")) {
                            System.out.println("cwd=" + System.getProperty("user.dir"));
                        } else {
                            System.out.println("echo:" + line);
                        }
                        System.out.flush();
                        if (line.equals("quit")) {
                            System.exit(3);
                        }
                    }
                }
            }
        """.trimIndent()
    }
}
