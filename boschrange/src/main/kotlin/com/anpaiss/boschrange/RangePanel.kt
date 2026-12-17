package com.anpaiss.boschrange

import android.app.PendingIntent
import android.content.Context
import android.widget.RemoteViews
import com.anpaiss.bettereta.Units
import com.anpaiss.karoopanels.Align
import com.anpaiss.karoopanels.NumberFont
import com.anpaiss.karoopanels.PanelBar
import com.anpaiss.karoopanels.PanelLayout
import com.anpaiss.karoopanels.PanelModel
import com.anpaiss.karoopanels.PanelStyle
import com.anpaiss.karoopanels.PanelView

/**
 * boschRange in the panels' look (Andrea 17/12/2026, "stili COERENTI"): the battery at arrival as a level bar,
 * the margin's state as the edge and, when short or negative, the number's colour.
 */
object RangePanel {

    /** One panel's content: [level] the battery bar 0..1, [zone] 3 fits, 4 tight, 5 does not fit. */
    data class Data(val title: String, val text: String, val template: String,
                    val side: List<Pair<String, String>> = emptyList(), val level: Float? = null, val zone: Int? = null)

    /** The margin as a zone, as BigFields shows the same margin: under 0 red, under 10 points orange, otherwise no colour. */
    fun marginZone(s: DebugState): Int? = if (s.arrivalPct == null) null else when {
        s.marginPct < 0.0 -> 5
        s.marginPct < 10.0 -> 4
        else -> null
    }

    private fun levelZone(pct: Double): Int = if (pct <= 10) 5 else if (pct <= 20) 4 else 3

    /** A half cell has no room beside the number: the note goes to the title. */
    fun fitted(d: Data, w: Int): Data =
        if (w >= PanelLayout.SIDE_MIN_W || d.side.isEmpty()) d
        else d.copy(title = (listOf(d.title) + d.side.map { (k, v) -> "$k $v".trim() }).joinToString(" · "), side = emptyList())

    /** The battery bar: at arrival when there is a route, now otherwise. */
    fun level(s: DebugState): Float {
        val now = if (s.rideOpen) s.shownPct else s.planningPct.toDouble()
        return ((s.arrivalPct ?: now) / 100.0).toFloat().coerceIn(0f, 1f)
    }

    fun field(context: Context, w: Int, h: Int, style: PanelStyle, night: Boolean, d: Data, tap: PendingIntent?): RemoteViews {
        val m = model(fitted(d, w), style, night, w, h)
        return PanelView.field(context, m.copy(digitH = PanelView.digitHeight(context, m)), band = false, tap = tap)
    }

    fun page(context: Context, w: Int, h: Int, style: PanelStyle, night: Boolean, top: Data, bottom: Data, tap: PendingIntent?): RemoteViews {
        val gap = context.resources.getDimensionPixelSize(com.anpaiss.karoopanels.R.dimen.kp_row_gap)
        val rowH = ((h - gap) / 2).coerceAtLeast(1)
        val ms = listOf(top, bottom).map { model(it, style, night, w, rowH) }
        val digitH = ms.minOf { PanelView.digitHeight(context, it) }
        return PanelView.page(context, ms.map { it.copy(digitH = digitH) }, band = false, tap = tap)
    }

    private fun model(d: Data, style: PanelStyle, night: Boolean, w: Int, h: Int): PanelModel {
        // a battery keeps its coloured bar in Background panel too, as in BigFields: a level, not progress
        val bar = d.level?.let { PanelBar(it, levelZone(it * 100.0), null, "") }
        val wants = PanelLayout.Wants(side = d.side.isNotEmpty(), bar = bar != null, graph = false, edge = d.zone != null, split = false)
        return PanelModel(w = w, h = h, wants = wants, title = d.title, text = d.text, template = d.template,
            align = Align.CENTER, font = NumberFont.CONDENSED, digitH = 0f, textZone = d.zone?.takeIf { it >= 4 },
            missing = d.text.none { it.isDigit() }, side = d.side, bar = bar, graph = null, edge = d.zone, split = null,
            night = night)
    }

    /** The whole page: arrival over what is left to ride. */
    fun pageData(s: DebugState): Pair<Data, Data> {
        if (!s.enabled && !s.rideOpen) return Data("BOSCHRANGE", "OFF", "100 %") to Data("", "--", "000.0")
        val now = if (s.rideOpen) s.shownPct else s.planningPct.toDouble()
        val arrival = s.arrivalPct
        val top = when {
            arrival == null -> Data("BATTERY NOW · no route", "%.0f %%".format(now), "100 %", level = level(s))
            arrival < -0.5 -> Data("OUT OF RANGE BY · now %.0f %%".format(now), "%.0f %%".format(-arrival), "100 %",
                listOf("EXTRA CLIMB" to Units.elevationSigned(s.extraClimbM)), level(s), 5)
            else -> Data("NOW → ARRIVAL · ±%.0f".format(s.halfBandPct), "%.0f → %.0f".format(now, arrival), "100 → 100",
                listOf("MARGIN" to "%+d %%".format(Math.round(s.marginPct)), "EXTRA CLIMB" to Units.elevationSigned(s.extraClimbM)),
                level(s), marginZone(s))
        }
        val spent = if (s.rideOpen) "SPENT" to "%.0f Wh".format(s.whEstimated) else "START" to "%d %%".format(s.planningPct)
        val bottom = if (arrival == null) Data("TO GO", "--", "000.0", listOf(spent))
            else Data("TO GO", Units.km1(s.remainingKm * 1000.0), "000.0 km", listOf("D+" to Units.elevation(s.remainingAscentM), spent))
        return top to bottom
    }
}
