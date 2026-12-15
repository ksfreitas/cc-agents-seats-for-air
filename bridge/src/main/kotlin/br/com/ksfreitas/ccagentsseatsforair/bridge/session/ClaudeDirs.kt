package br.com.ksfreitas.ccagentsseatsforair.bridge.session

import br.com.ksfreitas.ccagentsseatsforair.shared.CcAgentsSeatsForAirPaths
import br.com.ksfreitas.ccagentsseatsforair.shared.Profile
import java.nio.file.Path

/** The claude config folder of [profile]: its configDir, or ~/.claude when it has none. */
internal fun claudeDirOf(profile: Profile, paths: CcAgentsSeatsForAirPaths): Path =
    profile.configDir?.let { Path.of(it) } ?: paths.userHome.resolve(".claude")
