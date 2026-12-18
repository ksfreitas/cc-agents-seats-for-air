package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.shared.RateLimitWindow
import br.com.ksfreitas.ccagentsseatsforair.shared.UsageSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class UsageTextTest {
    /** Answers with the key and the parameters, so the tests see which message and values were chosen. */
    private val lookup: MessageLookup = { key, params ->
        if (params.isEmpty()) key else "$key(${params.joinToString(",")})"
    }

    /** The time every test renders at, so the reset checks do not depend on the clock. */
    private val now: Instant = Instant.parse("2026-12-15T12:00:00Z")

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
    fun `percentages are rounded half up to whole numbers`() {
        assertEquals("42", UsageText.percentText(42.4))
        assertEquals("43", UsageText.percentText(42.5))
        assertEquals("100", UsageText.percentText(99.6))
        assertEquals("0", UsageText.percentText(0.0))
    }

    @Test
    fun `a missing percentage is shown as a question mark`() {
        assertEquals("?", UsageText.percentText(null))
    }

    @Test
    fun `remaining percentages are the percent left, kept between 0 and 100`() {
        assertEquals("?", UsageText.remainingText(null))
        assertEquals("100", UsageText.remainingText(0.0))
        assertEquals("0", UsageText.remainingText(100.0))
        assertEquals("0", UsageText.remainingText(105.0))
        assertEquals("100", UsageText.remainingText(-5.0))
        assertEquals("58", UsageText.remainingText(42.4))
    }

    @Test
    fun `window lines show the percent used and the percent left of the 5-hour and weekly windows`() {
        val html = UsageText.tooltipHtml(
            snapshot(window("five_hour", "allowed", 42.4), window("seven_day", "allowed", 7.5)),
            "Personal",
            lookup,
            now,
        )

        // 42.4 used leaves 57.6, which rounds to 58. 7.5 used rounds to 8 and leaves 92.5, which rounds half up to 93.
        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,42,58,?)"))
        assertTrue(html.contains("usage.tooltip.line(usage.window.seven_day,8,93,?)"))
    }

    @Test
    fun `a window with an unknown utilization shows question marks in its line`() {
        val html = UsageText.tooltipHtml(snapshot(window("seven_day", "allowed", null)), "Personal", lookup, now)

        assertTrue(html.contains("usage.tooltip.line(usage.window.seven_day,?,?,?)"))
    }

    @Test
    fun `a window that has reset is shown with 0 percent used and no status in the tooltip`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val html = UsageText.tooltipHtml(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt)),
            "Personal",
            lookup,
            now,
        )

        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,0,100,"))
        assertFalse(html.contains("usage.status.rejected"))
    }

    @Test
    fun `a rejected window that has not reset yet shows its status under its line`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val html = UsageText.tooltipHtml(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt)),
            "Personal",
            lookup,
            now,
        )

        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,100,0,"))
        assertTrue(html.contains("usage.status.rejected"))
    }

    @Test
    fun `the percent left comes from the unrounded utilization for a fractional utilization`() {
        val html = UsageText.tooltipHtml(snapshot(window("five_hour", "allowed", 33.5)), "Personal", lookup, now)

        // 33.5 used leaves 66.5, which rounds half up to 67. The used percent is rounded on its own: 34.
        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,34,67,?)"))
    }

    @Test
    fun `a reset time out of the Instant range is shown as a question mark`() {
        val usage = UsageSnapshot(
            profileId = "p1",
            windows = mapOf("five_hour" to window("five_hour", "allowed", 10.0, resetsAt = Long.MAX_VALUE)),
            sessionCostUsd = null,
            updatedAtEpochMillis = Long.MAX_VALUE,
        )

        val html = UsageText.tooltipHtml(usage, "Personal", lookup, now)

        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,10,90,?)"))
        assertTrue(html.contains("usage.tooltip.updated("))
    }

    @Test
    fun `the account name is escaped`() {
        val withSnapshot = UsageText.tooltipHtml(
            snapshot(window("five_hour", "allowed", 10.0)),
            "A & <B>",
            lookup,
            now,
        )
        val withoutSnapshot = UsageText.tooltipHtml(null, "A & <B>", lookup, now)

        assertTrue(withSnapshot.startsWith("<html><b>A &amp; &lt;B&gt;</b><br>"))
        assertTrue(withoutSnapshot.startsWith("<html><b>A &amp; &lt;B&gt;</b><br>"))
    }

    @Test
    fun `without a snapshot the tooltip is the account name, the no-usage line and the footer`() {
        val html = UsageText.tooltipHtml(null, "Personal", lookup, now)

        assertEquals("<html><b>Personal</b><br>usage.tooltip.none<br><br>usage.tooltip.footer</html>", html)
    }

    @Test
    fun `the tooltip of a snapshot shows only its own account`() {
        val html = UsageText.tooltipHtml(snapshot(window("five_hour", "allowed", 10.0)), "Personal", lookup, now)

        assertTrue(html.startsWith("<html><b>Personal</b><br>"))
        assertEquals(1, html.split("<b>").size - 1)
    }
}
