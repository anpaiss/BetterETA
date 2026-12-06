package com.anpaiss.boschrange

import kotlin.math.max
import kotlin.math.min

/**
 * The cold and the tyres in s (Andrea and Gemini, 6/12/2026). Below [KNEE_C] a Li-ion battery gives less, and the
 * rolling gets harder: one factor on s, not two (they cannot be told apart on a few rides):
 *
 *   s(T, tyres) = s15 × tyre factor × min([MAX_FACTOR], 1 + [K_T] × max(0, [KNEE_C] − T))
 *
 * s15 comes from the rides: each valid ride with a temperature, brought back to 15 °C, averaged. The tyre factor
 * is how far the rides on the mounted pair sit from that, pulled towards 1 while they are few (n / (n + 3)).
 * With fewer than [MIN_RIDES] rides, s15 is the s of the settings (set at about [SETTINGS_TEMP_C]) brought to 15 °C.
 * K_T is fixed for now, +1 % per degree: to learn it the rides must span 8–10 °C on the same tyres.
 */
object ColdModel {
    const val KNEE_C = 15.0
    const val K_T = 0.010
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

    fun fit(rides: List<RideRecord>, mounted: TyrePair?, settingsS: Double): Fit {
        val usable = rides.filter { it.validForRegression && it.whMech > MIN_WH_MECH && it.temperatureC != null && it.whReal != null }
        fun norm(r: RideRecord) = r.whReal!! / r.whMech / factor(r.temperatureC)
        val s15 = if (usable.size >= MIN_RIDES) usable.map(::norm).average() else settingsS / factor(SETTINGS_TEMP_C)
        val onPair = if (mounted == null || usable.size < MIN_RIDES) emptyList() else usable.filter { it.tyres?.id == mounted.id }
        val tyre = if (onPair.isEmpty()) 1.0 else {
            val ratio = onPair.map(::norm).average() / s15
            val w = onPair.size / (onPair.size + 3.0)
            1.0 + w * (ratio - 1.0)
        }
        return Fit(s15, tyre, usable.size, onPair.size)
    }
}
