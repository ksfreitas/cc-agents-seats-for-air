package br.com.ksfreitas.ccagentsseatsforair.bridge

import java.nio.file.Path

/** Parsed command line of the bridge. */
data class BridgeArgs(val profile: String, val locale: String, val home: Path?) {
    companion object {
        private val KNOWN_FLAGS = setOf("--profile", "--locale", "--home")

        /**
         * Parses --profile <id> (required, the id of the fixed account profile), --locale <BCP47> (default "en"),
         * --home <path> (optional).
         * Unknown flags or missing values throw [IllegalArgumentException] with an English message.
         */
        fun parse(args: Array<String>): BridgeArgs {
            var profile: String? = null
            var locale = "en"
            var home: Path? = null
            var index = 0
            while (index < args.size) {
                val flag = args[index]
                if (flag !in KNOWN_FLAGS) {
                    throw IllegalArgumentException("Unknown argument: $flag")
                }
                val value = args.getOrNull(index + 1)
                if (value == null || value.isBlank() || value.startsWith("--")) {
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
            return BridgeArgs(resolvedProfile, locale, home)
        }
    }
}
