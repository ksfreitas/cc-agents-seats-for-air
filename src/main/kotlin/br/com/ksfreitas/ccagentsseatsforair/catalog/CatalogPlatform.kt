package br.com.ksfreitas.ccagentsseatsforair.catalog

/**
 * Maps the JVM's `os.name` and `os.arch` to the platform keys used by the
 * catalog, such as `windows-x86_64` or `darwin-aarch64`.
 */
object CatalogPlatform {
    /**
     * Returns the catalog key for the given OS name and architecture, or null
     * when either one is not supported. The OS name is matched
     * case-insensitively by substring; the architecture must match exactly.
     */
    fun key(osName: String, osArch: String): String? {
        val os = when {
            osName.contains("windows", ignoreCase = true) -> "windows"
            osName.contains("mac", ignoreCase = true) -> "darwin"
            osName.contains("linux", ignoreCase = true) -> "linux"
            else -> return null
        }
        val arch = when (osArch) {
            "amd64", "x86_64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> return null
        }
        return "$os-$arch"
    }

    /** Returns the catalog key of the running JVM, or null when it is not supported. */
    fun current(): String? = key(System.getProperty("os.name"), System.getProperty("os.arch"))
}
