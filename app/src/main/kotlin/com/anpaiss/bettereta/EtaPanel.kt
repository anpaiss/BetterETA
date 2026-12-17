package com.anpaiss.bettereta

import android.content.Context
import android.content.res.Configuration
import android.widget.RemoteViews
import com.anpaiss.karoopanels.Align
import com.anpaiss.karoopanels.NumberFont
import com.anpaiss.karoopanels.PanelBar
import com.anpaiss.karoopanels.PanelLayout
import com.anpaiss.karoopanels.PanelModel
import com.anpaiss.karoopanels.PanelTheme
import com.anpaiss.karoopanels.PanelView
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf

/**
 * What a BetterETA field shows as a panel (styles Panels and Background panel, Andrea 17/12/2026): [title] and
 * [text] as in the classic field, [template] the widest text it may have (the digits keep their size), [side]
 * related values, [progress] the route done 0..1 (bar under the number, or the background), [zone] the state
 * (3 ahead: green edge only; 4 at risk, 5 late: edge and number orange or red).
 */
data class EtaPanelData(
    val title: String,
    val text: String,
    val template: String,
    val side: List<Pair<String, String>> = emptyList(),
    val progress: Float? = null,
    val zone: Int? = null,
)

/** The Karoo's day or night for the panels: set by the extension, live (Antigravity, Stili 02). */
object EtaNight {
    val flow = MutableStateFlow<Boolean?>(null)

    fun set(c: Configuration) { flow.value = PanelTheme.isNight(c) }

    /**
     * The extension's live value; a preview reads its own context: the app's field preview forces DARK or LIGHT on
     * a context of its own while the extension runs in the same process (Antigravity, Stili 03).
     */
    fun of(context: Context, preview: Boolean): Flow<Boolean> =
        if (preview || context !is io.hammerhead.karooext.extension.KarooExtension || flow.value == null)
            flowOf(PanelTheme.isNight(context.resources.configuration))
        else flow.filterNotNull()
}

object EtaPanel {

    /** One field as a panel. A two-line classic caption puts its second line beside the number. */
    fun field(context: Context, config: ViewConfig, style: EtaStyle, night: Boolean, d: EtaPanelData): RemoteViews =
        field(context, config.viewSize.first, config.viewSize.second, style, night, d)

    /** The same in a [w]×[h] px cell (the app's preview). */
    fun field(context: Context, w: Int, h: Int, style: EtaStyle, night: Boolean, d: EtaPanelData): RemoteViews {
        val m = model(d, style, night, w, h)
        return PanelView.field(context, m.copy(digitH = PanelView.digitHeight(context, m)), band = false)
    }

    /** Two panels one over the other (the dashboard), the same digit height in both. */
    fun page(context: Context, config: ViewConfig, style: EtaStyle, night: Boolean,
             top: EtaPanelData, bottom: EtaPanelData, wantsBand: Boolean): RemoteViews {
        val (w, h) = config.viewSize
        // the library's own band and line, the ones its layout uses (Antigravity, Stili 03)
        val bandPx = context.resources.getDimensionPixelSize(com.anpaiss.karoopanels.R.dimen.kp_banner_band)
        val gap = context.resources.getDimensionPixelSize(com.anpaiss.karoopanels.R.dimen.kp_row_gap)
        fun rowH(band: Boolean) = ((h - (if (band) bandPx else 0) - gap) / 2).coerceAtLeast(1)
        // the banner's band goes first, as in BigFields' pages: two rows matter more
        val band = wantsBand && rowH(true) >= MIN_ROW_H
        val rowH = rowH(band)
        // no estimate: the status big ("No Route"), as the classic dashboard
        if (top.text.none { it.isDigit() }) return field(context, w, h, style, night, bottom.copy(side = emptyList(), progress = null))
        // too low for two rows (a third of the page): one panel, arrival big and the time to go beside it,
        // as the classic dashboard does on one line
        if (rowH < MIN_ROW_H) return field(context, w, h, style, night,
            top.copy(title = top.title.substringBefore('\n'), side = listOf(bottom.title.substringBefore("  ") to bottom.text) + top.side,
                progress = bottom.progress))
        val ms = listOf(top, bottom).map { model(it, style, night, w, rowH) }
        val digitH = ms.minOf { PanelView.digitHeight(context, it) }
        return PanelView.page(context, ms.map { it.copy(digitH = digitH) }, band)
    }

    /** The lowest row the dashboard keeps two panels in. */
    private const val MIN_ROW_H = 100

    private fun model(d: EtaPanelData, style: EtaStyle, night: Boolean, w: Int, h: Int): PanelModel {
        val lines = d.title.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val side = (lines.drop(1).map { "" to it } + d.side).take(2)
        val fill = style == EtaStyle.PANEL_FILL && d.progress != null
        val wants = PanelLayout.Wants(side = side.isNotEmpty(), bar = d.progress != null && !fill, graph = false,
            edge = d.zone != null, split = false)
        val bar = d.progress?.let { PanelBar(it, null, null, "${(it * 100).toInt()} %") }
        return PanelModel(
            w = w, h = h, wants = wants, title = lines.firstOrNull() ?: "", text = d.text, template = d.template,
            align = Align.CENTER, font = NumberFont.CONDENSED, digitH = 0f,
            // a status in words ("No Route", "no climb") in grey, as a missing value (Antigravity, Stili 03)
            textZone = d.zone?.takeIf { it >= 4 }, missing = d.text.none { it.isDigit() },
            side = side, bar = bar, graph = null, edge = d.zone, split = null, night = night,
            fill = if (fill) d.progress else null,
        )
    }

    /** The route done, from the distance still to ride and the route's length. */
    fun progress(s: EtaState): Float? =
        if (s.status == "Plan") null   // before the start: nothing done yet, whatever the lengths say
        else if (s.routeDistanceM > 0 && s.remainingDistanceM >= 0) (1 - s.remainingDistanceM / s.routeDistanceM).toFloat().coerceIn(0f, 1f)
        else null

    /**
     * The margin to the mandatory arrival as a zone: 5 late, 4 within the estimate's ± (at risk), 3 ahead.
     * Antigravity (Stili 02): the orange's threshold is the estimate's own uncertainty.
     */
    fun marginZone(s: EtaState): Int? {
        val m = s.marginSeconds ?: return null
        return when {
            m < 0 -> 5
            s.uncertaintySeconds >= 0 && m < s.uncertaintySeconds -> 4
            else -> 3
        }
    }

    /** Pace against the plan: 5 more than a minute late, 3 more than a minute ahead, otherwise none. */
    fun paceZone(deltaSeconds: Long?): Int? = when (paceOf(deltaSeconds)) {
        Pace.LATE -> 5
        Pace.EARLY -> 3
        else -> null
    }

    /** h:mm, as the dashboard. */
    fun hm(seconds: Long): String { val min = (seconds + 30) / 60; return "%d:%02d".format(min / 60, min % 60) }
}
