package br.com.ksfreitas.ccagentsseatsforair.catalog

/**
 * Static assets of the agent catalog: the agent icon and the README stored in the agent archive.
 */
object AgentAssets {

    private const val ICON_RESOURCE = "/agentIcon/cc-agents-seats.svg"

    private const val README_TEXT =
        "CC Agents Seats for Air runs the Claude Code CLI installed on your computer with one account per agent. " +
            "This archive only marks the agent as installed; the agent itself is the bridge shipped with the plugin. " +
            "Not affiliated with Anthropic or JetBrains."

    /**
     * Returns the bytes of the agent icon, read from the classpath resource [ICON_RESOURCE].
     *
     * @throws IllegalStateException if the resource is missing from the plugin.
     */
    fun icon(): ByteArray {
        val stream = AgentAssets::class.java.getResourceAsStream(ICON_RESOURCE)
            ?: throw IllegalStateException("Missing classpath resource $ICON_RESOURCE")
        return stream.use { it.readBytes() }
    }

    /**
     * Returns the text of the README.txt stored in the agent archive.
     */
    fun readme(): String = README_TEXT
}
