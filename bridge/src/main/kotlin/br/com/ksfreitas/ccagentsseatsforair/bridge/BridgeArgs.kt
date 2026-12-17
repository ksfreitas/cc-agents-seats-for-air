package br.com.ksfreitas.ccagentsseatsforair.bridge

import java.nio.file.Path

/**
 * Parsed command line of the bridge.
 *
 * @param legacy true when the bridge serves only the chats Air kept from before catalog mode (it lists nothing,
 * deletes no transcript and refuses new or reopened chats). Kept only for the acp.json entries written by plugin
 * versions 0.1.27 to 0.1.30, which Air may still start until the IDE restarts after the update; the plugin no
 * longer writes them.
 */
data class BridgeArgs(val profile: String, val locale: String, val home: Path?, val legacy: Boolean = false) {
    companion object {
        private val KNOWN_FLAGS = setOf("--profile", "--locale", "--home")
        private const val LEGACY_FLAG = "--legacy"

        /**
         * Parses --profile <id> (required, the id of the fixed account profile), --locale <BCP47> (default "en"),
         * --home <path> (optional), --legacy (no value, optional; see [BridgeArgs.legacy]).
         * Unknown flags or missing values throw [IllegalArgumentException] with an English message.
         */
        fun parse(args: Array<String>): BridgeArgs {
            var profile: String? = null
            var locale = "en"
            var home: Path? = null
            var legacy = false
            var index = 0
            while (index < args.size) {
                val flag = args[index]
                if (flag == LEGACY_FLAG) {
                    legacy = true
                    index += 1
                    continue
                }
                if (flag !in KNOWN_FLAGS) {
                    throw IllegalArgumentException("Unknown argument: $flag")
                }
                val value = args.getOrNull(index + 1)
                if (value.isNullOrBlank() || value.startsWith("--")) {
                    throw IllegalArgumentException("Missing value for $flag")
                }
                when (flag) {
                    "--profile" -> profile = value
                    "--locale" -> locale = value
                    "--home" -> home = Path.of(value)
                }
                index += 2
            }
            val resolvedProfile = profile
                ?: throw IllegalArgumentException("Missing required argument --profile <id>")
            return BridgeArgs(resolvedProfile, locale, home, legacy)
        }
    }
}
