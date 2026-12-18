package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.RateLimitWindow
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class UsageBarsTest {
    /** The time every test renders at, so the reset checks do not depend on the clock. */
    private val now: Instant = Instant.parse("2026-12-15T12:00:00Z")

    /** Tolerance for comparing fractions computed by division. */
    private val delta = 1e-9

    private val emptyBar = UsageBar(0.0, BarLevel.NORMAL)

    private fun window(type: String, status: String, percent: Double?, resetsAt: Long? = null): RateLimitWindow =
        RateLimitWindow(type, status, percent, resetsAt, 1L)

    private fun snapshot(vararg windows: RateLimitWindow): UsageSnapshot =
        UsageSnapshot(
            profileId = "p1",
            windows = windows.associateBy { it.type },
            sessionCostUsd = null,
            updatedAtEpochMillis = 1L,
        )

    @Test
    fun `the fraction is the percent used divided by 100`() {
        // The bars are filled by percent used: 25 and 35 used give 0.25 and 0.35.
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", 25.0), window("seven_day", "allowed", 35.0)),
            now,
        )

        assertEquals(0.25, model.fiveHour.fraction, delta)
        assertEquals(0.35, model.weekly.fraction, delta)
    }

    @Test
    fun `the fraction is kept between 0 and 1`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", 150.0), window("seven_day", "allowed", -20.0)),
            now,
        )

        assertEquals(1.0, model.fiveHour.fraction, delta)
        assertEquals(0.0, model.weekly.fraction, delta)
    }

    @Test
    fun `a null snapshot gives two empty bars`() {
        val model = UsageBars.model(null, now)

        assertEquals(emptyBar, model.fiveHour)
        assertEquals(emptyBar, model.weekly)
    }

    @Test
    fun `a missing weekly window gives an empty weekly bar`() {
        val model = UsageBars.model(snapshot(window("five_hour", "allowed", 40.0)), now)

        assertEquals(0.4, model.fiveHour.fraction, delta)
        assertEquals(emptyBar, model.weekly)
    }

    @Test
    fun `an unknown utilization gives a fraction of 0`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", null), window("seven_day", "allowed", Double.NaN)),
            now,
        )

        assertEquals(0.0, model.fiveHour.fraction, delta)
        assertEquals(0.0, model.weekly.fraction, delta)
        assertEquals(BarLevel.NORMAL, model.fiveHour.level)
        assertEquals(BarLevel.NORMAL, model.weekly.level)
    }

    @Test
    fun `a window that has reset is an empty normal bar even when it was rejected`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt), window("seven_day", "allowed", 60.0)),
            now,
        )

        assertEquals(emptyBar, model.fiveHour)
    }

    @Test
    fun `a rejected 5-hour window is a limit on the 5-hour bar only`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt), window("seven_day", "allowed", 60.0)),
            now,
        )

        assertEquals(UsageBar(1.0, BarLevel.LIMIT), model.fiveHour)
        assertEquals(UsageBar(0.6, BarLevel.NORMAL), model.weekly)
    }

    @Test
    fun `an allowed_warning weekly window is a warning on the weekly bar only`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", 30.0), window("seven_day", "allowed_warning", 90.0)),
            now,
        )

        assertEquals(UsageBar(0.9, BarLevel.WARNING), model.weekly)
        assertEquals(UsageBar(0.3, BarLevel.NORMAL), model.fiveHour)
    }

    @Test
    fun `a rejected window that has not reset yet keeps its limit`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", 10.0), window("seven_day", "rejected", 80.0, resetsAt = resetAt)),
            now,
        )

        assertEquals(UsageBar(0.8, BarLevel.LIMIT), model.weekly)
    }

    @Test
    fun `a window whose reset time is now has reset and gives an empty normal bar`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = now.epochSecond)),
            now,
        )

        assertEquals(emptyBar, model.fiveHour)
    }

    @Test
    fun `windows past their reset give empty normal bars whatever their status`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(
                window("five_hour", "allowed_warning", 90.0, resetsAt = resetAt),
                window("seven_day", "rejected", 100.0, resetsAt = resetAt),
            ),
            now,
        )

        assertEquals(emptyBar, model.fiveHour)
        assertEquals(emptyBar, model.weekly)
    }

    @Test
    fun `a rejected window with null utilization is a full limit bar`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("five_hour", "rejected", null, resetsAt = resetAt)),
            now,
        )

        assertEquals(UsageBar(1.0, BarLevel.LIMIT), model.fiveHour)
    }

    @Test
    fun `a rejected window with NaN utilization is a full limit bar`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("seven_day", "rejected", Double.NaN, resetsAt = resetAt)),
            now,
        )

        assertEquals(UsageBar(1.0, BarLevel.LIMIT), model.weekly)
    }

    @Test
    fun `a rejected window with unknown utilization that has reset is an empty normal bar`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(
                window("five_hour", "rejected", null, resetsAt = resetAt),
                window("seven_day", "rejected", Double.NaN, resetsAt = resetAt),
            ),
            now,
        )

        assertEquals(emptyBar, model.fiveHour)
        assertEquals(emptyBar, model.weekly)
    }

    @Test
    fun `an allowed_warning window at 100 used is a full warning bar`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val model = UsageBars.model(
            snapshot(window("seven_day", "allowed_warning", 100.0, resetsAt = resetAt)),
            now,
        )

        assertEquals(UsageBar(1.0, BarLevel.WARNING), model.weekly)
    }

    @Test
    fun `unknown status strings give a normal bar with the fraction of the utilization`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", 40.0), window("seven_day", "", 60.0)),
            now,
        )

        assertEquals(UsageBar(0.4, BarLevel.NORMAL), model.fiveHour)
        assertEquals(UsageBar(0.6, BarLevel.NORMAL), model.weekly)
    }

    @Test
    fun `an infinite utilization fills the bar`() {
        val model = UsageBars.model(
            snapshot(window("five_hour", "allowed", Double.POSITIVE_INFINITY)),
            now,
        )

        assertEquals(1.0, model.fiveHour.fraction, delta)
    }

    @Test
    fun `a snapshot with only seven_day leaves the 5-hour bar empty`() {
        val model = UsageBars.model(snapshot(window("seven_day", "allowed", 70.0)), now)

        assertEquals(UsageBar(0.0, BarLevel.NORMAL), model.fiveHour)
        assertEquals(UsageBar(0.7, BarLevel.NORMAL), model.weekly)
    }
}
