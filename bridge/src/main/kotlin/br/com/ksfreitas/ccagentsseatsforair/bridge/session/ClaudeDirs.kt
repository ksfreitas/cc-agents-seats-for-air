package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import java.nio.file.Path

/** The claude config folder of [profile]: its configDir, or ~/.claude when it has none. */
internal fun claudeDirOf(profile: Profile, paths: CcAgentsSeatsForAirPaths): Path =
    profile.configDir?.let { Path.of(it) } ?: paths.userHome.resolve(".claude")

/**
 * The legacy claude folder of [profile]: ~/.claude when [profile] is the default profile and has its own config folder,
 * null otherwise. Transcripts there are listed, copied from on session/load and deleted on session/delete; nothing else
 * is written there. Air's built-in Claude Code integration watches ~/.claude, so the default account no longer runs
 * claude on it.
 */
internal fun legacyClaudeDirOf(profile: Profile, paths: CcAgentsSeatsForAirPaths): Path? {
    if (!profile.isDefault) return null
    val legacy = paths.defaultClaudeDir
    val own = claudeDirOf(profile, paths)
    return if (own.toAbsolutePath().normalize() == legacy.toAbsolutePath().normalize()) null else legacy
}
