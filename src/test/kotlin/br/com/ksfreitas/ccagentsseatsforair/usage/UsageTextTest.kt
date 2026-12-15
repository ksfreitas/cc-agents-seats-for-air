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
    fun `widget text shows the percentages left in the 5-hour and weekly windows`() {
        val text = UsageText.widgetText(
            snapshot(window("five_hour", "allowed", 42.4), window("seven_day", "allowed", 7.5)),
            lookup,
        )

        // 7.5 used leaves 92.5, which rounds half up to 93.
        assertEquals("usage.widget.text(58,93)", text)
    }

    @Test
    fun `widget text uses a question mark for a missing weekly window`() {
        val text = UsageText.widgetText(snapshot(window("five_hour", "allowed", 42.4)), lookup)

        assertEquals("usage.widget.text(58,?)", text)
    }

    @Test
    fun `widget text without a snapshot is the empty text`() {
        assertEquals("usage.widget.empty", UsageText.widgetText(null, lookup))
    }

    @Test
    fun `widget text is prefixed with a warning while the 5-hour window is rejected`() {
        val text = UsageText.widgetText(
            snapshot(window("five_hour", "rejected", 100.0), window("seven_day", "allowed", 60.0)),
            lookup,
        )

        assertTrue(text.startsWith("⚠ "))
        assertEquals("⚠ usage.widget.text(0,40)", text)
    }

    @Test
    fun `widget text has no warning prefix for a warning or for a rejected weekly window`() {
        val warning = UsageText.widgetText(
            snapshot(window("five_hour", "allowed_warning", 90.0), window("seven_day", "rejected", 100.0)),
            lookup,
        )

        assertFalse(warning.startsWith("⚠"))
    }

    @Test
    fun `a rejected window whose reset time has passed is shown as reset`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val text = UsageText.widgetText(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt), window("seven_day", "allowed", 60.0)),
            lookup,
            now,
        )

        assertFalse(text.startsWith("⚠"))
        assertEquals("usage.widget.text(100,40)", text)
    }

    @Test
    fun `a rejected window that has not reset yet keeps its warning prefix`() {
        val resetAt = now.plusSeconds(3600).epochSecond

        val text = UsageText.widgetText(
            snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt), window("seven_day", "allowed", 60.0)),
            lookup,
            now,
        )

        assertEquals("⚠ usage.widget.text(0,40)", text)
    }

    @Test
    fun `a window that has reset is shown with 0 percent used and no status in the tooltip`() {
        val resetAt = now.minusSeconds(3600).epochSecond

        val html = UsageText.tooltipHtml(
            listOf(snapshot(window("five_hour", "rejected", 100.0, resetsAt = resetAt))),
            emptyMap(),
            lookup,
            now,
        )

        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,0,100,"))
        assertFalse(html.contains("usage.status.rejected"))
    }

    @Test
    fun `widget and tooltip show the same percent left for a fractional utilization`() {
        val usage = snapshot(window("five_hour", "allowed", 33.5))

        val widget = UsageText.widgetText(usage, lookup, now)
        val html = UsageText.tooltipHtml(listOf(usage), emptyMap(), lookup, now)

        // 33.5 used leaves 66.5, which rounds half up to 67, in the widget and in the tooltip alike.
        // The tooltip shows the used percent rounded on its own: 34.
        assertEquals("usage.widget.text(67,?)", widget)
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

        val html = UsageText.tooltipHtml(listOf(usage), emptyMap(), lookup, now)

        assertTrue(html.contains("usage.tooltip.line(usage.window.five_hour,10,90,?)"))
        assertTrue(html.contains("usage.tooltip.updated("))
    }
}
