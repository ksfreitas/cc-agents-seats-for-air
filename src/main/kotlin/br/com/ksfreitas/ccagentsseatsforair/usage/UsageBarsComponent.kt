package br.com.ksfreitas.ccagentsseatsforair.usage

import br.com.ksfreitas.ccagentsseatsforair.icons.MascotIcons
import br.com.ksfreitas.ccagentsseatsforair.shared.MascotColor
import com.intellij.ui.JBColor
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBUI
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent

/**
 * Graphic of the usage status bar widget: the account's mascot, in the account's icon color, followed by two thin
 * bars, the 5-hour window on top and the weekly window below. Each bar is a track filled by the share of its window
 * that is used, in a colour that follows the [BarLevel]. The component paints only the model that [show] stored and
 * does no IO. A click calls [onClick]; the tooltip is the HTML text given to [show].
 */
internal class UsageBarsComponent(private val onClick: () -> Unit) : JComponent() {
    /** The bars last given to [show]; null until the first call, when only the logo is painted. */
    private var model: UsageBarsModel? = null

    /** The color of the logo given to the last [show]; orange until the first call. */
    private var logoColor: MascotColor = MascotColor.ORANGE

    init {
        isOpaque = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    onClick()
                }
            },
        )
    }

    /**
     * Stores [model] and [color] (the logo's color), sets [tooltip] as the HTML tooltip, then asks for a new layout and
     * paint. EDT only.
     */
    fun show(model: UsageBarsModel, tooltip: String, color: MascotColor) {
        this.model = model
        logoColor = color
        toolTipText = tooltip
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension = graphicSize()

    override fun getMinimumSize(): Dimension = graphicSize()

    override fun getMaximumSize(): Dimension = graphicSize()

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paintGraphic(g2)
        } finally {
            g2.dispose()
        }
    }

    /** Size of the whole graphic: the logo, the gap and the bars, plus the horizontal padding on both sides. */
    private fun graphicSize(): Dimension {
        val padding = JBUI.insets(0, PADDING)
        return Dimension(contentWidth() + padding.left + padding.right, JBUI.scale(LOGO_SIDE))
    }

    /** Width of the logo, its gap and the bars, without the padding. */
    private fun contentWidth(): Int = JBUI.scale(LOGO_SIDE) + JBUI.scale(LOGO_GAP) + JBUI.scale(BAR_WIDTH)

    /**
     * Paints the logo centred in the component, then the two bars centred on the same vertical line as the logo.
     * The bars are skipped until [show] has stored a model.
     */
    private fun paintGraphic(g2: Graphics2D) {
        val logoSide = JBUI.scale(LOGO_SIDE)
        val barWidth = JBUI.scale(BAR_WIDTH)
        val barHeight = JBUI.scale(BAR_HEIGHT)
        val barGap = JBUI.scale(BAR_GAP)
        val left = ((width - contentWidth()) / 2).coerceAtLeast(0)
        val logoY = (height - logoSide) / 2
        IconUtil.toSize(MascotIcons.of(logoColor), logoSide, logoSide).paintIcon(this, g2, left, logoY)

        val bars = model ?: return
        val barsX = left + logoSide + JBUI.scale(LOGO_GAP)
        val barsHeight = barHeight * 2 + barGap
        val barsY = logoY + (logoSide - barsHeight) / 2
        paintBar(g2, barsX, barsY, barWidth, barHeight, bars.fiveHour)
        paintBar(g2, barsX, barsY + barHeight + barGap, barWidth, barHeight, bars.weekly)
    }

    /**
     * Paints one bar: the track, then the fill. A bar with no use has no fill; any use shows at least one pixel so
     * that a small share is still visible.
     */
    private fun paintBar(g2: Graphics2D, x: Int, y: Int, barWidth: Int, barHeight: Int, bar: UsageBar) {
        val arc = barHeight.toFloat()
        g2.color = trackColor
        g2.fill(RoundRectangle2D.Float(x.toFloat(), y.toFloat(), barWidth.toFloat(), barHeight.toFloat(), arc, arc))
        if (bar.fraction > 0.0) {
            val fillWidth = (bar.fraction.coerceAtMost(1.0) * barWidth).coerceAtLeast(JBUI.scale(1).toDouble())
            g2.color = levelColor(bar.level)
            g2.fill(
                RoundRectangle2D.Float(x.toFloat(), y.toFloat(), fillWidth.toFloat(), barHeight.toFloat(), arc, arc),
            )
        }
    }

    private fun levelColor(level: BarLevel): JBColor = when (level) {
        BarLevel.NORMAL -> normalColor
        BarLevel.WARNING -> warningColor
        BarLevel.LIMIT -> limitColor
    }

    private companion object {
        /** Side of the logo before scaling, in pixels. */
        const val LOGO_SIDE = 16

        /** Gap between the logo and the bars, before scaling. */
        const val LOGO_GAP = 5

        /** Width of one bar, before scaling. */
        const val BAR_WIDTH = 52

        /** Height of one bar, before scaling. */
        const val BAR_HEIGHT = 4

        /** Gap between the two bars, before scaling. */
        const val BAR_GAP = 3

        /** Horizontal space on each side of the graphic, in unscaled pixels. */
        const val PADDING = 8

        val trackColor = JBColor(0xD5D7DB, 0x3C3F41)
        val normalColor = JBColor(0x3574F0, 0x548AF7)
        val warningColor = JBColor(0xE0A030, 0xE8B04A)
        val limitColor = JBColor(0xDB5860, 0xE06C75)
    }
}
