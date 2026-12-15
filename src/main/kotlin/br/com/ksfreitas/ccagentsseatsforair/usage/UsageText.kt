package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.RateLimitWindow
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Looks up a bundle message: the key, and the parameters that fill its `{n}` placeholders. */
typealias MessageLookup = (key: String, params: Array<out Any>) -> String

/**
 * Text of the usage status bar widget and of its tooltip, built from [UsageSnapshot]s. Pure: no file IO
 * and no IDE API. The messages come from the [MessageLookup] passed in, so the caller picks the bundle.
 *
 * A window whose reset time has passed at the `now` of the call has reset: it counts as 0 percent used and
 * has no status.
 */
object UsageText {
    private const val FIVE_HOUR = "five_hour"
    private const val SEVEN_DAY = "seven_day"
    private const val ALLOWED_WARNING = "allowed_warning"
    private const val REJECTED = "rejected"
    private const val UNKNOWN = "?"
    private const val WARNING_PREFIX = "⚠ "

    /** Window types in display order; any other type follows, sorted by name. */
    private val KNOWN_TYPES = listOf(FIVE_HOUR, SEVEN_DAY, "seven_day_opus", "seven_day_sonnet")

    /** Whole percent, rounded half up, or "?" when the value is missing. */
    fun percentText(value: Double?): String = value?.roundToInt()?.toString() ?: UNKNOWN

    /**
     * Whole percent left in a window that has [used] percent used: 100 minus [used], kept between 0 and 100
     * and rounded half up. "?" when the value is missing.
     */
    fun remainingText(used: Double?): String = percentText(used?.let { (100.0 - it).coerceIn(0.0, 100.0) })

    /**
     * Status bar text for the most recent [snapshot] as of [now]: the percentages left in its 5-hour and weekly
     * windows. The text gets a warning prefix while the 5-hour window is rejected and has not reset. Without a
     * snapshot it is the empty text.
     */
    fun widgetText(snapshot: UsageSnapshot?, message: MessageLookup, now: Instant = Instant.now()): String {
        if (snapshot == null) return message("usage.widget.empty", emptyArray<Any>())
        val fiveHour = snapshot.windows[FIVE_HOUR]
        val weekly = snapshot.windows[SEVEN_DAY]
        val text = message(
            "usage.widget.text",
            arrayOf(remainingText(usedAt(fiveHour, now)), remainingText(usedAt(weekly, now))),
        )
        val rejected = fiveHour != null && fiveHour.status == REJECTED && !hasReset(fiveHour, now)
        return if (rejected) WARNING_PREFIX + text else text
    }

    /**
     * HTML tooltip as of [now]: one block per snapshot (account name, a line per window with its status when it
     * has one and has not reset, the cost of the last session, the update time), then the footer. [names] maps
     * profile ids to account names; an id without a name is shown as it is.
     */
    fun tooltipHtml(
        snapshots: List<UsageSnapshot>,
        names: Map<String, String>,
        message: MessageLookup,
        now: Instant = Instant.now(),
    ): String {
        val blocks = snapshots.map { snapshot ->
            snapshotBlock(snapshot, names[snapshot.profileId] ?: snapshot.profileId, message, now)
        }
        val footer = escape(message("usage.tooltip.footer", emptyArray<Any>()))
        return "<html>" + (blocks + footer).joinToString("<br><br>") + "</html>"
    }

    private fun snapshotBlock(snapshot: UsageSnapshot, name: String, message: MessageLookup, now: Instant): String {
        val lines = mutableListOf("<b>${escape(name)}</b>")
        for (type in orderedTypes(snapshot)) {
            val window = snapshot.windows.getValue(type)
            lines.add(windowLine(type, window, message, now))
            // A window that has reset has no status: an old rejection or warning no longer applies.
            if (!hasReset(window, now)) statusText(window.status, message)?.let { lines.add(escape(it)) }
        }
        snapshot.sessionCostUsd?.let { cost ->
            lines.add(escape(message("usage.tooltip.cost", arrayOf(String.format(Locale.ROOT, "%.2f", cost)))))
        }
        val updated = formatEpochMillis(snapshot.updatedAtEpochMillis)
        lines.add(escape(message("usage.tooltip.updated", arrayOf(updated))))
        return lines.joinToString("<br>")
    }

    private fun windowLine(type: String, window: RateLimitWindow, message: MessageLookup, now: Instant): String {
        // "Left" is computed from the unrounded utilization, the same way the widget text computes it.
        val used = usedAt(window, now)
        val left = remainingText(used)
        val resets = window.resetsAtEpochSeconds?.let { formatEpochSeconds(it) } ?: UNKNOWN
        val args = arrayOf<Any>(label(type, message), percentText(used), left, resets)
        return escape(message("usage.tooltip.line", args))
    }

    /** True when the reset time of [window] is not after [now], so the window has reset since then. */
    private fun hasReset(window: RateLimitWindow, now: Instant): Boolean {
        val resetAt = window.resetsAtEpochSeconds ?: return false
        return resetAt <= now.epochSecond
    }

    /**
     * Percent used of [window] as of [now]: 0 once the window has reset, otherwise the utilization claude
     * reported. Null when there is no window or the utilization is unknown.
     */
    private fun usedAt(window: RateLimitWindow?, now: Instant): Double? {
        if (window == null) return null
        return if (hasReset(window, now)) 0.0 else window.utilizationPercent
    }

    /** Known window types first, in display order, then the others sorted by name. */
    private fun orderedTypes(snapshot: UsageSnapshot): List<String> {
        val known = KNOWN_TYPES.filter { it in snapshot.windows }
        val others = snapshot.windows.keys.filter { it !in KNOWN_TYPES }.sorted()
        return known + others
    }

    /** Label of a window type from the bundle; an unknown type is shown as it is. */
    private fun label(type: String, message: MessageLookup): String = when (type) {
        "five_hour" -> message("usage.window.five_hour", emptyArray<Any>())
        "seven_day" -> message("usage.window.seven_day", emptyArray<Any>())
        "seven_day_opus" -> message("usage.window.seven_day_opus", emptyArray<Any>())
        "seven_day_sonnet" -> message("usage.window.seven_day_sonnet", emptyArray<Any>())
        else -> type
    }

    /** Warning text of a window status, or null for a status that needs no warning. */
    private fun statusText(status: String, message: MessageLookup): String? = when (status) {
        ALLOWED_WARNING -> message("usage.status.allowed_warning", emptyArray<Any>())
        REJECTED -> message("usage.status.rejected", emptyArray<Any>())
        else -> null
    }

    /** Local date and time of [epochSeconds], or "?" when the value is outside the range of [Instant]. */
    private fun formatEpochSeconds(epochSeconds: Long): String =
        formatOrUnknown { Instant.ofEpochSecond(epochSeconds) }

    /** Local date and time of [epochMillis], or "?" when it cannot be shown. */
    private fun formatEpochMillis(epochMillis: Long): String =
        formatOrUnknown { Instant.ofEpochMilli(epochMillis) }

    /** Formats the instant made by [toInstant]; "?" when making or formatting it throws a [DateTimeException]. */
    private fun formatOrUnknown(toInstant: () -> Instant): String =
        try {
            formatInstant(toInstant())
        } catch (_: DateTimeException) {
            UNKNOWN
        }

    /** Local date and time in the short style of the default locale. */
    private fun formatInstant(instant: Instant): String =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault())
            .format(instant)

    /** Escapes the characters that have a meaning in HTML. */
    private fun escape(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
