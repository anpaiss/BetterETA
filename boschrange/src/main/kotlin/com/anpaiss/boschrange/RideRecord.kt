package com.anpaiss.boschrange

import com.anpaiss.bettereta.Surface
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan
import kotlin.math.sin

/**
 * Road condition set by the rider in the app ("condizione", not "fondo"). Wet or muddy costs [factor] more battery:
 * x1.10 from Andrea's report of 7/12/2026 (1.05-1.15, one comparison only); mud x1.15, no data yet (Gemini 17.J.3).
 */
enum class Condition(val factor: Double) { DRY(1.0), WET(1.10), MUD(1.15) }

/**
 * A battery percentage entered during the ride, with what the model thought at
 * that moment: typed by the rider on a popup, or ([live]) received from the bike
 * over the Live Data Interface at every change of the displayed %.
 */
class ManualUpdate(val timeMs: Long, val distanceKm: Double, val estimatePct: Double, val enteredPct: Int, val live: Boolean = false) {
    fun toJson(): JSONObject = JSONObject()
        .put("time_ms", timeMs).put("km", r1(distanceKm)).put("estimate_pct", r1(estimatePct)).put("entered_pct", enteredPct).put("live", live)

    companion object {
        fun fromJson(o: JSONObject) = ManualUpdate(o.getLong("time_ms"), o.getDouble("km"), o.getDouble("estimate_pct"), o.getInt("entered_pct"), o.optBoolean("live", false))
    }
}

/**
 * One ride of the history: what the rider entered (start, arrival, manual
 * updates, condition), what the Karoo measured (distance, ascent, descent,
 * temperature), what we integrated (time per gradient band, km and ascent per
 * surface class, mechanical Wh) and what the model used (capacity, s). The
 * fields "to fill by hand from the Flow app" start null.
 *
 * Every % the rider enters also measures the s of the day ([sToday]): the
 * estimate and the forecast of the rest of the ride use it, blended with the
 * prior [sUsed] by the points consumed ([sForecast]). The mode of the day, the
 * wet and the cold enter the forecast this way, measured, not asked (Andrea, 19/10).
 *
 * Mutable while the ride is open; serialized to JSON on every save.
 */
class RideRecord(
    val startMs: Long,
    var capacityWh: Double,
    val sUsed: Double,
) {
    var endMs: Long = 0L
    var routeName: String = ""
    var routeDistanceM: Double = -1.0
    /** Positive elevation of the route profile at load, from routeElevationPolyline. */
    var routeAscentM: Double = -1.0
    /** The Karoo's own ASCENT_REMAINING at ride start. */
    var karooAscentRemainingAtStartM: Double = -1.0
    /** Share of the route waypoints with no surface class after the classification at load; -1 = no route. */
    var routeUnclassifiedPct: Double = -1.0
    /** Classifier verdict at load: true = every part of the route answered, false = partial (offline), null = no route or no answer at all. */
    var surfaceComplete: Boolean? = null

    var startPct: Int = 100
    /** true until the rider presses SET on the start popup: a skipped or timed-out popup leaves the 100 % default, which is not a measurement. */
    var startAssumed: Boolean = true
    var arrivalPct: Int? = null
    var condition: Condition? = null
    /** The tyre pair mounted at the start (a copy: the stats keep it when the pair is deleted); null = tyres off. */
    var tyres: TyrePair? = null
    val manualUpdates = mutableListOf<ManualUpdate>()

    // Karoo streams at the last tick
    var distanceM: Double = 0.0
    var ascentM: Double = -1.0
    var descentM: Double = -1.0
    var temperatureSum: Double = 0.0
    var temperatureN: Int = 0
    /**
     * Only after [COLD_AFTER_S] of riding: the first minutes read the garage (Gemini 3.9.B.1, 6/12/2026). Weighted on
     * the mechanical energy of each tick: the cold counts where the battery works, on the climb, not on the descent
     * at 30 km/h nor at a stop (7/12/2026: 3.5 °C by ticks, 2.6 °C by energy, Andrea felt 0-2 °C on the climb).
     */
    var temperatureRideSum: Double = 0.0
    var temperatureRideW: Double = 0.0
    /** The rider's own energy (BoschData), Wh; null without it. Recorded only, to tell the assist from the cold later. */
    var riderWh: Double? = null

    // Integrated per tick while moving
    var movingS: Double = 0.0
    var ascentIntegratedM: Double = 0.0
    val secondsByGrade = DoubleArray(GRADE_BANDS.size)
    val kmBySurface = DoubleArray(Surface.entries.size)
    val ascentBySurface = DoubleArray(Surface.entries.size)
    var whMech: Double = 0.0

    // Anchor of the estimate: the last percentage the rider entered and the Wh at that moment
    var anchorPct: Double = 100.0
    var anchorWhMech: Double = 0.0

    // Calibration phase only (first 5-10 rides): read from the Flow summary screenshot
    // Andrea sends and written into the JSON on the PC; null when not available.
    var flowRiderSharePct: Double? = null
    var flowKmByMode: Map<String, Double>? = null
    // Flow's own arrival prediction (read from the Flow screenshots) and ours at the same km
    // (taken from the samples CSV), to compare the two on equal terms: see FlowComparison.
    // Flow's numbers are always its prediction in SPORT mode (Andrea, 8/12/2026): set Flow to SPORT before reading them.
    var flowPredStartPct: Int? = null      // arrival % Flow predicted when the track was loaded
    var flowPredMidPct: Int? = null        // arrival % Flow predicted mid-ride, when available
    var ourPredStartPct: Double? = null    // our arrival prediction at km 0
    var ourPredMidPct: Double? = null      // our arrival prediction at flowShotMidKm
    // When and where Andrea took the Flow screenshots, so the Flow prediction and ours are compared
    // at the same km; filled in by hand since the popup reminders went (8/12/2026). 0 = not taken.
    var flowShotStartMs: Long = 0L; var flowShotStartKm: Double = 0.0
    var flowShotMidMs: Long = 0L;   var flowShotMidKm: Double = 0.0
    var flowShotEndMs: Long = 0L
    var notes: String = ""

    val temperatureC: Double? get() = if (temperatureN > 0) temperatureSum / temperatureN else null
    val temperatureRideC: Double? get() = if (temperatureRideW > 0) temperatureRideSum / temperatureRideW else null
    /** The prior for the cold of the day ([ColdModel]): the planned temperature, then the one measured riding. Null = [sUsed]. */
    var sCold: Double? = null
    fun sPrior(): Double = (sCold ?: sUsed) * (condition?.factor ?: 1.0)
    val whEstimated: Double get() = whMech * sForecast()
    /** Battery actually spent, only when both ends were entered by the rider. */
    val whReal: Double? get() = if (startAssumed) null else arrivalPct?.let { (startPct - it) / 100.0 * capacityWh }
    /** Start confirmed with SET and arrival entered: the only rides the regression of s may use. */
    val validForRegression: Boolean get() = !startAssumed && arrivalPct != null
    /**
     * Battery spent and s (battery Wh / mechanical Wh) physically sensible: a stale start % (36 → 36, nothing spent)
     * is no measurement of s (18.E.4). Every fit or statistic of s takes only these rides.
     */
    val sensibleEnergy: Boolean get() {
        val real = whReal ?: return false
        return real > 0.0 && whMech > 0.0 && real / whMech in S_SENSIBLE_MIN..S_SENSIBLE_MAX
    }
    val distanceKm: Double get() = distanceM / 1000.0

    /** Battery % the model believes now: anchor minus what was spent since the anchor, at the s of the day. */
    fun estimatedPct(): Double = anchorPct - (whMech - anchorWhMech) * sForecast() / capacityWh * 100.0

    /**
     * s measured on this ride, from the start to the last manual entry: the points
     * the display lost over the mechanical Wh integrated until then. Null before
     * the first entry or when the start was not confirmed.
     */
    fun sToday(): Double? {
        if (startAssumed || anchorWhMech < 1.0) return null
        val points = startPct - anchorPct
        if (points < 1.0) return null
        return (points / 100.0 * capacityWh / anchorWhMech).coerceIn(S_TODAY_MIN, S_TODAY_MAX)
    }

    /** Weight of [sToday] against the prior: the points consumed at the entry over [S_TODAY_FULL_PCT], full beyond. */
    fun sTodayWeight(): Double = if (sToday() == null) 0.0 else ((startPct - anchorPct) / S_TODAY_FULL_PCT).coerceIn(0.0, 1.0)

    /** The s the estimate and the forecast use: the prior until the first entry, then blended with [sToday]. */
    fun sForecast(): Double {
        val today = sToday() ?: return sPrior()
        val w = sTodayWeight()
        return sPrior() * (1.0 - w) + today * w
    }

    /**
     * The battery of this ride changed (PowerMore on or off, said once already riding): our forecasts made with the
     * old one are moved to the new one, the same Wh spent as a share of the new capacity. 7/12/2026: the PowerMore
     * said at 10:41, five minutes in, left the start forecast at 10 % for 750 Wh against 32 % at the arrival on 1000
     * (Andrea: "c'era un problema dell'estensione"); on 1000 Wh the same forecast is 33 %.
     */
    fun changeCapacity(wh: Double) {
        if (wh == capacityWh) return
        fun moved(p: Double) = startPct - (startPct - p) * capacityWh / wh
        ourPredStartPct = ourPredStartPct?.let(::moved)
        ourPredMidPct = ourPredMidPct?.let(::moved)
        capacityWh = wh
    }

    /** The % read at the start: the anchor goes back to km 0 even when SET comes minutes later. */
    fun setStart(pct: Int, assumed: Boolean) {
        // Our forecast at the start was made from the start assumed: moved to the real one (25/10: 77 % from 100, start 70)
        ourPredStartPct = ourPredStartPct?.let { it + pct - startPct }
        startPct = pct; startAssumed = assumed
        anchorPct = pct.toDouble(); anchorWhMech = 0.0
    }

    fun anchor(pct: Int, nowMs: Long, live: Boolean = false) {
        manualUpdates += ManualUpdate(nowMs, distanceKm, estimatedPct(), pct, live)
        anchorPct = pct.toDouble(); anchorWhMech = whMech
    }

    /** One tick of the ride while recording. [dtSec] real elapsed time since the previous tick. */
    fun tick(speedMs: Double, gradePct: Double, surface: Surface, dtSec: Double, model: EnergyModel, temperatureC: Double?) {
        if (temperatureC != null) { temperatureSum += temperatureC; temperatureN++ }
        if (speedMs < MOVING_MS) return
        movingS += dtSec
        val d = speedMs * dtSec
        secondsByGrade[gradeBand(gradePct)] += dtSec
        kmBySurface[surface.ordinal] += d / 1000.0
        val dh = d * sin(atan(gradePct / 100.0))
        if (dh > 0.0) { ascentIntegratedM += dh; ascentBySurface[surface.ordinal] += dh }
        val wh = model.tickWh(speedMs, gradePct, surface, dtSec)
        whMech += wh
        if (temperatureC != null && movingS >= COLD_AFTER_S && wh > 0) { temperatureRideSum += temperatureC * wh; temperatureRideW += wh }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", FORMAT_VERSION)
        put("model", MODEL_VERSION)
        put("start_ms", startMs)
        put("end_ms", endMs)
        put("route_name", routeName)
        put("route_distance_m", r0(routeDistanceM))
        put("route_ascent_m", r0(routeAscentM))
        put("karoo_ascent_remaining_at_start_m", r0(karooAscentRemainingAtStartM))
        put("route_unclassified_pct", r1(routeUnclassifiedPct))
        put("surface_complete", surfaceComplete ?: JSONObject.NULL)
        put("capacity_wh", capacityWh)
        put("s_used", sUsed)
        put("s_cold", sCold ?: JSONObject.NULL)
        put("start_pct", startPct)
        put("start_assumed", startAssumed)
        put("arrival_pct", arrivalPct ?: JSONObject.NULL)
        put("valid_for_regression", validForRegression)
        put("condition", condition?.name ?: JSONObject.NULL)
        put("tyres", tyres?.toJson() ?: JSONObject.NULL)
        put("manual_updates", JSONArray().apply { manualUpdates.forEach { put(it.toJson()) } })
        put("distance_km", r1(distanceKm))
        put("moving_s", r0(movingS))
        put("ascent_karoo_m", r0(ascentM))
        put("descent_karoo_m", r0(descentM))
        put("ascent_integrated_m", r0(ascentIntegratedM))
        put("temperature_c", temperatureC?.let { r1(it) } ?: JSONObject.NULL)
        put("temperature_n", temperatureN)
        put("temperature_ride_c", temperatureRideC?.let { r1(it) } ?: JSONObject.NULL)
        put("temperature_ride_w", r1(temperatureRideW))
        put("rider_wh", riderWh?.let { r1(it) } ?: JSONObject.NULL)
        put("seconds_by_grade", JSONObject().apply { GRADE_BANDS.forEachIndexed { i, b -> put(b, r0(secondsByGrade[i])) } })
        put("km_by_surface", JSONObject().apply { Surface.entries.forEach { put(it.name, r1(kmBySurface[it.ordinal])) } })
        put("ascent_by_surface_m", JSONObject().apply { Surface.entries.forEach { put(it.name, r0(ascentBySurface[it.ordinal])) } })
        put("wh_mech", r1(whMech))
        put("wh_estimated", r1(whEstimated))
        put("wh_real", whReal?.let { r1(it) } ?: JSONObject.NULL)
        put("anchor_pct", r1(anchorPct))
        put("anchor_wh_mech", r1(anchorWhMech))
        put("s_today", sToday()?.let { r2(it) } ?: JSONObject.NULL)
        put("s_forecast", r2(sForecast()))
        put("flow_rider_share_pct", flowRiderSharePct ?: JSONObject.NULL)
        put("flow_km_by_mode", flowKmByMode?.let { m -> JSONObject().apply { m.forEach { (k, v) -> put(k, v) } } } ?: JSONObject.NULL)
        put("flow_pred_start_pct", flowPredStartPct ?: JSONObject.NULL)
        put("flow_pred_mid_pct", flowPredMidPct ?: JSONObject.NULL)
        put("our_pred_start_pct", ourPredStartPct ?: JSONObject.NULL)
        put("our_pred_mid_pct", ourPredMidPct ?: JSONObject.NULL)
        put("flow_shot_start_ms", flowShotStartMs); put("flow_shot_start_km", r1(flowShotStartKm))
        put("flow_shot_mid_ms", flowShotMidMs);     put("flow_shot_mid_km", r1(flowShotMidKm))
        put("flow_shot_end_ms", flowShotEndMs)
        put("notes", notes)
    }

    companion object {
        const val FORMAT_VERSION = 1
        /** Bumped whenever the energy model changes: the regression must not mix versions. */
        const val MODEL_VERSION = "2026-10-13 physics-s"
        const val MOVING_MS = 0.5
        /** Seconds of riding before the Karoo's sensor reads the air rather than the garage. */
        /** The Karoo's sensor takes half an hour to leave a 22 °C garage: 15 °C still at 10 min (7/12/2026). */
        const val COLD_AFTER_S = 1800.0
        /** Points of battery consumed at the entry that give [sToday] full weight: 20 points of 750 Wh, the display's ±0.5 is then 2.5 %. */
        const val S_TODAY_FULL_PCT = 20.0
        /** Bounds of [sToday], against a typo on the wheel. */
        const val S_TODAY_MIN = 0.8
        const val S_TODAY_MAX = 2.5
        /** Bounds of a ride's s for [sensibleEnergy]. */
        const val S_SENSIBLE_MIN = 0.5
        const val S_SENSIBLE_MAX = 3.0
        /** Gradient bands in %, lower edge inclusive. */
        val GRADE_BANDS = listOf("lt-6", "-6..-3", "-3..3", "3..6", "6..10", "10..15", "ge15")
        private val GRADE_EDGES = doubleArrayOf(-6.0, -3.0, 3.0, 6.0, 10.0, 15.0)

        fun gradeBand(gradePct: Double): Int {
            var i = 0
            while (i < GRADE_EDGES.size && gradePct >= GRADE_EDGES[i]) i++
            return i
        }

        /**
         * A saved ride written again through [RideRecord], so the values computed from others (wh_real,
         * valid_for_regression...) follow a start % corrected by hand: the 8/12 ride, saved 36 → 36 and set to
         * 100 → 36 afterwards, kept "wh_real": 0 in the file (Andrea, 13/12/2026). As it is when the round trip
         * would lose a field.
         */
        fun refreshed(o: JSONObject): JSONObject = runCatching {
            val n = fromJson(o).toJson()
            if (o.keys().asSequence().all { n.has(it) }) n else o
        }.getOrDefault(o)

        fun fromJson(o: JSONObject): RideRecord {
            val r = RideRecord(o.getLong("start_ms"), o.getDouble("capacity_wh"), o.getDouble("s_used"))
            r.endMs = o.optLong("end_ms", 0L)
            r.routeName = o.optString("route_name", "")
            r.routeDistanceM = o.optDouble("route_distance_m", -1.0)
            r.routeAscentM = o.optDouble("route_ascent_m", -1.0)
            r.karooAscentRemainingAtStartM = o.optDouble("karoo_ascent_remaining_at_start_m", -1.0)
            r.routeUnclassifiedPct = o.optDouble("route_unclassified_pct", -1.0)
            r.surfaceComplete = if (o.isNull("surface_complete")) null else o.getBoolean("surface_complete")
            r.startPct = o.optInt("start_pct", 100)
            r.startAssumed = o.optBoolean("start_assumed", true)
            r.arrivalPct = if (o.isNull("arrival_pct")) null else o.getInt("arrival_pct")
            r.condition = if (o.isNull("condition")) null else runCatching { Condition.valueOf(o.getString("condition")) }.getOrNull()
            r.tyres = o.optJSONObject("tyres")?.let { runCatching { TyrePair.fromJson(it) }.getOrNull() }
            o.optJSONArray("manual_updates")?.let { a -> for (i in 0 until a.length()) r.manualUpdates += ManualUpdate.fromJson(a.getJSONObject(i)) }
            r.distanceM = o.optDouble("distance_km", 0.0) * 1000.0
            r.movingS = o.optDouble("moving_s", 0.0)
            r.ascentM = o.optDouble("ascent_karoo_m", -1.0)
            r.descentM = o.optDouble("descent_karoo_m", -1.0)
            r.ascentIntegratedM = o.optDouble("ascent_integrated_m", 0.0)
            // The weight of the mean too: after a restart mid-ride one sample must not count as the hours before (Gemini)
            if (!o.isNull("temperature_c")) { r.temperatureN = o.optInt("temperature_n", 1).coerceAtLeast(1); r.temperatureSum = o.getDouble("temperature_c") * r.temperatureN }
            if (o.has("temperature_ride_c") && !o.isNull("temperature_ride_c")) {
                // the weight in Wh since 7/12/2026, before it a count of ticks: either keeps the mean on a restart
                r.temperatureRideW = o.optDouble("temperature_ride_w", o.optInt("temperature_ride_n", 1).toDouble()).coerceAtLeast(1e-6)
                r.temperatureRideSum = o.getDouble("temperature_ride_c") * r.temperatureRideW
            }
            if (o.has("rider_wh") && !o.isNull("rider_wh")) r.riderWh = o.getDouble("rider_wh")
            o.optJSONObject("seconds_by_grade")?.let { g -> GRADE_BANDS.forEachIndexed { i, b -> r.secondsByGrade[i] = g.optDouble(b, 0.0) } }
            o.optJSONObject("km_by_surface")?.let { g -> Surface.entries.forEach { r.kmBySurface[it.ordinal] = g.optDouble(it.name, 0.0) } }
            o.optJSONObject("ascent_by_surface_m")?.let { g -> Surface.entries.forEach { r.ascentBySurface[it.ordinal] = g.optDouble(it.name, 0.0) } }
            r.whMech = o.optDouble("wh_mech", 0.0)
            r.anchorPct = o.optDouble("anchor_pct", r.startPct.toDouble())
            r.anchorWhMech = o.optDouble("anchor_wh_mech", 0.0)
            r.sCold = if (o.isNull("s_cold")) null else o.optDouble("s_cold").takeIf { !it.isNaN() }
            r.flowRiderSharePct = if (o.isNull("flow_rider_share_pct")) null else o.getDouble("flow_rider_share_pct")
            r.flowKmByMode = o.optJSONObject("flow_km_by_mode")?.let { m -> m.keys().asSequence().associateWith { m.getDouble(it) } }
            r.flowPredStartPct = if (o.isNull("flow_pred_start_pct")) null else o.getInt("flow_pred_start_pct")
            r.flowPredMidPct = if (o.isNull("flow_pred_mid_pct")) null else o.getInt("flow_pred_mid_pct")
            r.ourPredStartPct = if (o.isNull("our_pred_start_pct")) null else o.getDouble("our_pred_start_pct")
            r.ourPredMidPct = if (o.isNull("our_pred_mid_pct")) null else o.getDouble("our_pred_mid_pct")
            r.flowShotStartMs = o.optLong("flow_shot_start_ms", 0L); r.flowShotStartKm = o.optDouble("flow_shot_start_km", 0.0)
            r.flowShotMidMs = o.optLong("flow_shot_mid_ms", 0L);     r.flowShotMidKm = o.optDouble("flow_shot_mid_km", 0.0)
            r.flowShotEndMs = o.optLong("flow_shot_end_ms", 0L)
            r.notes = o.optString("notes", "")
            return r
        }
    }
}

private fun r0(v: Double): Double = Math.round(v).toDouble()
private fun r1(v: Double): Double = Math.round(v * 10.0) / 10.0
private fun r2(v: Double): Double = Math.round(v * 100.0) / 100.0
