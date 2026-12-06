package com.anpaiss.bettereta

import java.util.Locale
import kotlin.math.roundToInt

/**
 * What the rider sees in the units chosen in the Karoo's profile (UserProfile.preferredUnit): distance (and speed)
 * and elevation each on its own, as BigFields does (no temperature is shown). Set by each app's extension from its UserProfile
 * consumer; the logs, the saved data and the thresholds stay metric.
 */
object Units {
    @Volatile var imperialDistance = false
    @Volatile var imperialElevation = false

    /** (distance, elevation) imperial, for the views to draw again at once when the rider changes them (Gemini 14.A.1). */
    val flow = kotlinx.coroutines.flow.MutableStateFlow(false to false)

    private const val M_TO_FT = 3.28084
    private const val M_PER_MI = 1609.344
    private const val MS_TO_MPH = 2.236936

    /** Sets the units; true when something changed. */
    fun set(distance: Boolean, elevation: Boolean): Boolean {
        val changed = distance != imperialDistance || elevation != imperialElevation
        imperialDistance = distance; imperialElevation = elevation
        flow.value = distance to elevation
        return changed
    }

    /** Always one decimal: "33.5 km" / "20.8 mi". */
    fun km1(m: Double): String = "${km1Value(m)} ${distanceUnit()}"

    /** The number alone, one decimal, in km or mi. */
    fun km1Value(m: Double): String = String.format(Locale.US, "%.1f", if (imperialDistance) m / M_PER_MI else m / 1000)

    fun distanceUnit(): String = if (imperialDistance) "mi" else "km"

    /** Elevation in metres or feet, the number alone, rounded. */
    fun elevationValue(m: Double): Long = Math.round(if (imperialElevation) m * M_TO_FT else m)

    fun elevationUnit(): String = if (imperialElevation) "ft" else "m"

    /** "1235 m" / "4052 ft". */
    fun elevation(m: Double): String = "${elevationValue(m)} ${elevationUnit()}"

    /** "+120 m" / "-394 ft". */
    fun elevationSigned(m: Double): String = String.format(Locale.US, "%+d %s", elevationValue(m), elevationUnit())

    /** Speed in km/h or mph, the number alone. */
    fun speed(ms: Double): Double = if (imperialDistance) ms * MS_TO_MPH else ms * 3.6

    fun speedUnit(): String = if (imperialDistance) "mph" else "km/h"
}
