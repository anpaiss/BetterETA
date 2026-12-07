package com.anpaiss.boschrange

import com.anpaiss.bettereta.RouteWaypoint
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The cold and the tyres in s (Andrea and Gemini, 6/12/2026). Below [KNEE_C] a Li-ion battery gives less, and the
 * rolling gets harder: one factor on s, not two (they cannot be told apart on a few rides):
 *
 *   s(T, tyres) = s15 × tyre factor × min([MAX_FACTOR], 1 + [K_T] × max(0, [KNEE_C] − T))
 *
 * s15 comes from the rides: each valid ride with a temperature, brought back to 15 °C, averaged.  * The tyre factor
 * is how far the rides on the mounted pair sit from that, pulled towards 1 while they are few (n / (n + 3)). s15 is
 * taken from the other pairs' rides when there are [MIN_RIDES] of them: with the mounted pair's rides inside, the
 * factor would shrink towards 1 as they grow (Gemini 3.9.B.1). A ride's temperature is the one after its first
 * minutes ([RideRecord.temperatureRideC]), the whole average for the rides before 6/12/2026.
 * With fewer than [MIN_RIDES] rides, s15 is the s of the settings (set at about [SETTINGS_TEMP_C]) brought to 15 °C.
 * K_T is fixed for now, +2 % per degree (was +1 % until 7/12/2026): to learn it the rides must span 8–10 °C on the
 * same tyres. Two views of the five rides of 18/10–7/12 (4–12 °C) agree on it: our own Wh real / Wh mechanical brought to
 * 15 °C is flattest at 0.015–0.020 (left out one at a time, 1.9 % off the energy against 2.8 % at 0.010), and Flow's
 * mechanical estimate, which knows nothing of the tyres, falls short by 11 % at 9 °C, 14 % at 6 °C, 21 % at 4 °C
 * (Andrea's report of 7/12/2026), flat at 0.020. The tyres are still mixed in (Kryptotal in the warmer rides, Red Claw
 * in the colder ones), and 7/12 had a long pause in the cold.
 */
object ColdModel {
    const val KNEE_C = 15.0
    const val K_T = 0.020
    const val MAX_FACTOR = 1.35
    const val MIN_RIDES = 3
    /** The s of the settings was set on the rides of 10 and 11 October, about 12 °C. */
    const val SETTINGS_TEMP_C = 12.0
    /** Rides with less mechanical energy than this measure s too roughly. */
    private const val MIN_WH_MECH = 50.0

    fun factor(tempC: Double?): Double = if (tempC == null) 1.0 else min(MAX_FACTOR, 1.0 + K_T * max(0.0, KNEE_C - tempC))

    class Fit(val s15: Double, val tyreFactor: Double, val rides: Int, val tyreRides: Int) {
        /** The s for a ride at [tempC]; without a temperature, the one of the settings' days. */
        fun s(tempC: Double?): Double = s15 * tyreFactor * factor(tempC ?: SETTINGS_TEMP_C)
    }

    private fun temp(r: RideRecord) = r.temperatureRideC ?: r.temperatureC

    fun fit(rides: List<RideRecord>, mounted: TyrePair?, settingsS: Double): Fit {
        val usable = rides.filter { it.validForRegression && it.whMech > MIN_WH_MECH && temp(it) != null && it.whReal != null }
        // a wet ride brought to a dry one too, or it would raise the dry days' s
        fun norm(r: RideRecord) = r.whReal!! / r.whMech / factor(temp(r)) / (r.condition?.factor ?: 1.0)
        val others = if (mounted == null) usable else usable.filter { it.tyres?.id != mounted.id }
        val base = if (others.size >= MIN_RIDES) others else usable
        val s15 = if (usable.size >= MIN_RIDES) base.map(::norm).average() else settingsS / factor(SETTINGS_TEMP_C)
        val onPair = if (mounted == null || usable.size < MIN_RIDES) emptyList() else usable.filter { it.tyres?.id == mounted.id }
        val tyre = if (onPair.isEmpty()) 1.0 else {
            val ratio = onPair.map(::norm).average() / s15
            val w = onPair.size / (onPair.size + 3.0)
            1.0 + w * (ratio - 1.0)
        }
        return Fit(s15, tyre, usable.size, onPair.size)
    }

    /**
     * Where to ask the air of a planned ride (Gemini 3.9.B.2): the point at half its length, at its mean height
     * weighted on the climbing (the climbs are where the battery goes), or on the distance where it is flat.
     * The middle vertex or the plain mean would follow the vertices, thick in the hairpins and the villages.
     */
    fun airPoint(wps: List<RouteWaypoint>): Triple<Double, Double, Double>? {
        if (wps.isEmpty()) return null
        if (wps.size == 1) return Triple(wps[0].lat, wps[0].lon, wps[0].elevationM)
        val d = DoubleArray(wps.size - 1) { distM(wps[it], wps[it + 1]) }
        val total = d.sum()
        var acc = 0.0; var mid = wps[wps.size / 2]
        for (i in d.indices) { acc += d[i]; if (acc >= total / 2) { mid = wps[i + 1]; break } }
        var climb = 0.0; var climbEle = 0.0; var distEle = 0.0
        for (i in d.indices) {
            val a = wps[i].elevationM; val b = wps[i + 1].elevationM
            val up = b - a
            if (up > 0) { climb += up; climbEle += (a + b) / 2 * up }
            distEle += (a + b) / 2 * d[i]
        }
        val ele = when {
            climb >= MIN_CLIMB_M -> climbEle / climb
            total > 0 -> distEle / total
            else -> wps.map { it.elevationM }.average()
        }
        return Triple(mid.lat, mid.lon, ele)
    }

    /** Below this the route is flat: the height weighted on the distance. */
    private const val MIN_CLIMB_M = 50.0

    private fun distM(a: RouteWaypoint, b: RouteWaypoint): Double {
        val la1 = Math.toRadians(a.lat); val la2 = Math.toRadians(b.lat)
        val dLa = la2 - la1; val dLo = Math.toRadians(b.lon - a.lon)
        val h = sin(dLa / 2) * sin(dLa / 2) + cos(la1) * cos(la2) * sin(dLo / 2) * sin(dLo / 2)
        return 2 * 6_371_000.0 * asin(sqrt(min(1.0, h)))
    }
}
