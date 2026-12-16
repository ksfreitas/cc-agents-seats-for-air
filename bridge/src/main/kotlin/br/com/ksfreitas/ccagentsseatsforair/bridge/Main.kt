package br.com.ksfreitas.ccagentsseatsforair.bridge

import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpAgent
import br.com.ksfreitas.ccagentsseatsforair.bridge.acp.AcpConnection
import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import kotlin.system.exitProcess

/** Bridge entry point. stdout carries ACP only; diagnostics go to the log file and stderr. */
fun main(argv: Array<String>) {
    val parsed = try {
        BridgeArgs.parse(argv)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
    }

    val paths = parsed.home?.let { CcAgentsSeatsForAirPaths(home = it) } ?: CcAgentsSeatsForAirPaths()
    val sanitizedProfile = parsed.profile.filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }
    val log = BridgeLog(paths.logsDir.resolve("bridge-$sanitizedProfile.log"))

    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
        // Only the exception type is logged: its message may contain paths.
        log.error("uncaught exception in thread ${thread.name}: ${throwable.javaClass.simpleName}")
    }
    log.info(
        "bridge ${BridgeVersion.version} starting, profile=${parsed.profile}, " +
            "locale=${parsed.locale}, legacy=${parsed.legacy}, java=${System.getProperty("java.version")}",
    )

    val connection = AcpConnection(System.`in`, System.out, log = { log.info(it) })
    val agent = AcpAgent(connection, parsed, log, paths)
    // Stops the sessions when the JVM exits by any route; shutdown() is idempotent.
    Runtime.getRuntime().addShutdownHook(Thread({ runCatching { agent.shutdown() } }, "cc-agents-seats-for-air-shutdown"))
    agent.register()
    connection.start(onClose = {
        runCatching { agent.shutdown() }
        log.info("ACP input closed, exiting")
        // Exit from a separate thread to avoid deadlocking with the reader thread that runs onClose.
        Thread { exitProcess(0) }.start()
    })
}
