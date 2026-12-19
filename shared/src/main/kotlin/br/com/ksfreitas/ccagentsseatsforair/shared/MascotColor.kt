package br.com.ksfreitas.ccagentsseatsforair.shared

/**
 * The colors an account's mascot icon can have. profiles.json stores [key], never [hex], so the hex values can be tuned
 * later without migrating files. The declaration order is also the order of automatic assignment.
 */
enum class MascotColor(val key: String, val hex: String) {
    ORANGE("orange", "#D4704F"),
    BLUE("blue", "#2F80ED"),
    GREEN("green", "#2B8C1A"),
    PURPLE("purple", "#B852A8"),
    ROSE("rose", "#D63E6E"),
    GRAY("gray", "#8C8C8C");

    /** Message bundle key of the color's name, for example `mascot.color.blue`. */
    val bundleKey: String get() = "mascot.color.$key"

    companion object {
        /** Returns the color stored under [key], or null for a null or unknown key. */
        fun fromKey(key: String?): MascotColor? = entries.firstOrNull { it.key == key }

        /** Returns the first color, in palette order, that is not in [used]; [ORANGE] when all of them are used. */
        fun firstUnused(used: Collection<MascotColor>): MascotColor =
            entries.firstOrNull { it !in used } ?: ORANGE
    }
}
