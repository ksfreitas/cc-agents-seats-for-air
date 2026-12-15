package br.com.ksfreitas.ccagentsseatsforair.bridge

/** Identity of the bridge, reported to the ACP client in `initialize`. */
object BridgeVersion {
    const val NAME = "cc-agents-seats-for-air"
    const val TITLE = "CC Agents Seats for Air"

    /** Implementation version from the jar manifest; "0.1.0" when running outside a packaged jar. */
    val version: String = BridgeVersion::class.java.`package`?.implementationVersion ?: "0.1.0"
}
