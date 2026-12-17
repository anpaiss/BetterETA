package com.anpaiss.boschrange

import android.content.Context
import android.content.SharedPreferences
import com.anpaiss.karoopanels.PanelStyle
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** User settings. Same pattern as the other extensions. */
class Prefs(ctx: Context) {

    val sp: SharedPreferences = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** The fields' look, the same choice as in every extension of ours (Andrea 17/12/2026); Classic = the look before. */
    var style: PanelStyle
        get() = PanelStyle.of(sp.getString(KEY_STYLE, null))
        set(v) = sp.edit().putString(KEY_STYLE, v.name).apply()

    /** The style now and at every change, for the fields to redraw at once. */
    fun styleFlow(): Flow<PanelStyle> = callbackFlow {
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == KEY_STYLE) trySend(style) }
        sp.registerOnSharedPreferenceChangeListener(l)
        send(style)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(l) }
    }

    /** Master switch: off = no ride is opened, no popup, nothing recorded. */
    var enabled: Boolean
        get() = sp.getBoolean(KEY_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_ENABLED, v).apply()

    /** The rider owns a PowerMore 250 Wh range extender: whether it is on the bike today is set in the app (off by default). */
    var powerMoreOwned: Boolean
        get() = sp.getBoolean(KEY_POWER_MORE, false)
        set(v) = sp.edit().putBoolean(KEY_POWER_MORE, v).apply()

    /**
     * PowerMore on the bike, as last set in the app or a popup: the plan before the ride and the new ride start from it, so a
     * rider who rides with it sees the arrival with 1000 Wh, as Bosch Flow (Andrea, 6/12/2026: 5 % against Flow's 32).
     */
    var powerMoreLast: Boolean
        get() = sp.getBoolean(KEY_POWER_MORE_LAST, false)
        set(v) = sp.edit().putBoolean(KEY_POWER_MORE_LAST, v).apply()

    /** The capacity of the next ride: with the PowerMore if owned and on the bike at the last ride. */
    val plannedCapacityWh: Double get() = capacityWh(powerMoreOwned && powerMoreLast)

    /** Alert when the predicted battery at arrival drops below this. */
    var alertThresholdPct: Int
        get() = sp.getInt(KEY_THRESHOLD, 10)   // 10 %: the Bosch reserve (Andrea, 19/10)
        set(v) = sp.edit().putInt(KEY_THRESHOLD, v).apply()

    /**
     * Battery Wh per mechanical Wh in the assisted regime. Fixed at the
     * backtest value until the 5th valid ride; the regression that recomputes
     * it comes with the validation step.
     */
    var sCoefficient: Double
        get() = sp.getFloat(KEY_S, S_INITIAL.toFloat()).toDouble()
        set(v) = sp.edit().putFloat(KEY_S, v.toFloat()).apply()

    /** Rider mass from the Karoo profile, kept across restarts. */
    var riderKg: Double
        get() = sp.getFloat(KEY_RIDER_KG, 84f).toDouble()
        set(v) = sp.edit().putFloat(KEY_RIDER_KG, v.toFloat()).apply()

    /** Tyres switch: off = no tyre row in the popup, no tyre section in the app, nothing recorded about tyres. */
    var tyresEnabled: Boolean
        get() = sp.getBoolean(KEY_TYRES, false)
        set(v) = sp.edit().putBoolean(KEY_TYRES, v).apply()

    /** The ground of today's ride, set in the app (no more start popup, 7/12/2026): kept for the next rides until changed. */
    var conditionToday: Condition
        get() = runCatching { Condition.valueOf(sp.getString(KEY_CONDITION_TODAY, null)!!) }.getOrDefault(Condition.DRY)
        set(v) = sp.edit().putString(KEY_CONDITION_TODAY, v.name).apply()

    /** The tyre pairs the rider saved. */
    var tyrePairs: List<TyrePair>
        get() = TyrePair.listFromJson(sp.getString(KEY_TYRE_PAIRS, null))
        set(v) = sp.edit().putString(KEY_TYRE_PAIRS, TyrePair.listToJson(v)).apply()

    /** The pair on the bike now: every ride records it. */
    var mountedPairId: String?
        get() = sp.getString(KEY_MOUNTED, null)
        set(v) = sp.edit().putString(KEY_MOUNTED, v).apply()

    val mountedPair: TyrePair? get() = mountedPairId?.let { id -> tyrePairs.firstOrNull { it.id == id } }

    companion object {
        private const val NAME = "bosch_range_prefs"
        private const val KEY_TYRES      = "tyres_enabled"
        private const val KEY_CONDITION_TODAY = "condition_today"
        private const val KEY_TYRE_PAIRS = "tyre_pairs"
        private const val KEY_MOUNTED    = "tyre_mounted_pair"
        private const val KEY_ENABLED    = "enabled"
        private const val KEY_STYLE      = "field_style"
        private const val KEY_POWER_MORE = "power_more_owned"
        private const val KEY_POWER_MORE_LAST = "power_more_last"
        private const val KEY_THRESHOLD  = "alert_threshold_pct"
        private const val KEY_S          = "s_coefficient"
        private const val KEY_RIDER_KG   = "rider_kg"
        const val MAIN_WH      = 750.0
        const val POWERMORE_WH = 250.0

        /** Nominal capacity the Bosch percentage refers to (the display shows the total). */
        fun capacityWh(powerMore: Boolean): Double = if (powerMore) MAIN_WH + POWERMORE_WH else MAIN_WH
        /** Backtest 13/10/2026 on the rides of 10/10 and 11/10 with the surface classes: 1.25 / 1.24. */
        const val S_INITIAL    = 1.25
    }
}
