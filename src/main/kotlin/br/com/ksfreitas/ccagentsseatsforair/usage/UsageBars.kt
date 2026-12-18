package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.RateLimitWindow
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot
import java.time.Instant

/** Colour level of a usage bar: normal, a warning from claude, or a limit that claude has rejected. */
enum class BarLevel { NORMAL, WARNING, LIMIT }

/**
 * One usage bar: [fraction] of its window used, between 0.0 and 1.0, and its [level]. An empty bar has a fraction
 * of 0.0 and [BarLevel.NORMAL]; a `rejected` window with unknown utilization is full, at 1.0 and [BarLevel.LIMIT].
 */
data class UsageBar(val fraction: Double, val level: BarLevel)

/** The two bars of the chat usage widget: the 5-hour window and the weekly window. */
data class UsageBarsModel(val fiveHour: UsageBar, val weekly: UsageBar)

/**
 * Bars of the chat usage widget, built from a [UsageSnapshot]. Pure: no file IO and no IDE API.
 *
 * A window that is missing or has reset shows an empty bar. A window that has not reset shows its utilization
 * as the fraction, kept between 0 and 1. An unknown utilization (null or NaN) shows an empty bar, except for a
 * `rejected` window, which is full because claude has reached its limit. The level is [BarLevel.NORMAL] unless
 * the window exists and has not reset yet: then a `rejected` status is [BarLevel.LIMIT] and an
 * `allowed_warning` status is [BarLevel.WARNING].
 */
object UsageBars {
    /** Utilization is reported in percent; the bar needs a fraction. */
    private const val PERCENT = 100.0

    /** The bar shown when there is nothing to show: nothing used and no status. */
    private val EMPTY_BAR = UsageBar(0.0, BarLevel.NORMAL)

    /** Bars for the 5-hour and weekly windows of [snapshot] as of [now]. A null snapshot gives empty bars. */
    fun model(snapshot: UsageSnapshot?, now: Instant = Instant.now()): UsageBarsModel =
        UsageBarsModel(
            fiveHour = bar(snapshot?.windows?.get(UsageText.FIVE_HOUR), now),
            weekly = bar(snapshot?.windows?.get(UsageText.SEVEN_DAY), now),
        )

    /** The bar of one [window]; the empty bar when it is missing or has reset. */
    private fun bar(window: RateLimitWindow?, now: Instant): UsageBar {
        if (window == null || UsageText.hasReset(window, now)) return EMPTY_BAR
        val used = UsageText.usedAt(window, now)
        val level = levelOf(window.status)
        // An unknown utilization (null or NaN) shows an empty bar, except a rejected window, which is full.
        if (used == null || used.isNaN()) {
            val fraction = if (window.status == UsageText.REJECTED) 1.0 else 0.0
            return UsageBar(fraction, level)
        }
        return UsageBar((used / PERCENT).coerceIn(0.0, 1.0), level)
    }

    /** Level of a window that exists and has not reset, from its status. */
    private fun levelOf(status: String): BarLevel = when (status) {
        UsageText.REJECTED -> BarLevel.LIMIT
        UsageText.ALLOWED_WARNING -> BarLevel.WARNING
        else -> BarLevel.NORMAL
    }
}
