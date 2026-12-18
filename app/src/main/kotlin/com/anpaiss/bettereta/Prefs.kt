package com.anpaiss.bettereta

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Preferenze utente. Stesso pattern di Prefs.kt in AxsRatio. */
class Prefs(ctx: Context) {

    val sp: SharedPreferences = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    // Own file, not in the RideStats backup: a restore must never switch the location back on
    private val consentSp: SharedPreferences = ctx.getSharedPreferences(CONSENT_NAME, Context.MODE_PRIVATE)

    /**
     * The rider's yes to using the Karoo's position, off until given in the app. Read live
     * everywhere (an in-memory read), so turning it off stops the extension at once.
     */
    var locationConsent: Boolean
        get() = consentSp.getBoolean(KEY_LOCATION_CONSENT, false)
        set(v) = consentSp.edit().putBoolean(KEY_LOCATION_CONSENT, v).apply()

    /** When the consent was given (epoch ms); 0 = never, or taken back. */
    var locationConsentAtMs: Long
        get() = consentSp.getLong(KEY_LOCATION_CONSENT_AT, 0L)
        set(v) = consentSp.edit().putLong(KEY_LOCATION_CONSENT_AT, v).apply()

    // Default PANEL (17/12/2026; before INK): the look shared by all our extensions.
    var tileStyle: EtaStyle
        get() {
            // Panels for whoever never chose a style; a saved style stays (Andrea 17/12/2026)
            val raw = sp.getString(KEY_TILE_STYLE, null) ?: return EtaStyle.PANEL
            return runCatching { EtaStyle.valueOf(raw) }.getOrDefault(EtaStyle.PANEL)
        }
        set(v) = sp.edit().putString(KEY_TILE_STYLE, v.name).apply()

    /**
     * Stile corrente come Flow: emette subito il valore attuale e poi a ogni
     * cambio dalle impostazioni, così i campi si ridisegnano senza aspettare
     * il prossimo tick del motore.
     */
    fun styleFlow(): Flow<EtaStyle> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_TILE_STYLE) trySend(tileStyle)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        send(tileStyle)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // MTA della route corrente, salvato perché l'estensione può ripartire a
    // metà giro. mtaRouteHash = hashCode della polyline a cui si riferisce
    // (anche quando l'utente ha risposto DISMISS: così non si richiede).
    var mtaEpochMs: Long
        get() = sp.getLong(KEY_MTA_EPOCH_MS, 0L)
        set(v) = sp.edit().putLong(KEY_MTA_EPOCH_MS, v).apply()

    var mtaRouteHash: Int
        get() = sp.getInt(KEY_MTA_ROUTE_HASH, 0)
        set(v) = sp.edit().putInt(KEY_MTA_ROUTE_HASH, v).apply()

    /**
     * Interruttore MTA (pagina Switches, 18/10): spento = niente popup al via,
     * niente MTA, niente margine. Persistente, non vale solo per il giro.
     */
    var mtaEnabled: Boolean
        get() = sp.getBoolean(KEY_MTA_ENABLED, true)
        set(v) = sp.edit().putBoolean(KEY_MTA_ENABLED, v).apply()

    /** Quando il popup è stato mostrato per mtaRouteHash: la stessa route un altro giorno richiede. */
    var mtaAskedAtMs: Long
        get() = sp.getLong(KEY_MTA_ASKED_AT_MS, 0L)
        set(v) = sp.edit().putLong(KEY_MTA_ASKED_AT_MS, v).apply()

    /** Ultimo fix GPS (per la prova delle mappe offline nella schermata dell'app); 0 = mai. */
    var lastFixLat: Double
        get() = sp.getFloat(KEY_LAST_FIX_LAT, 0f).toDouble()
        set(v) = sp.edit().putFloat(KEY_LAST_FIX_LAT, v.toFloat()).apply()
    var lastFixLon: Double
        get() = sp.getFloat(KEY_LAST_FIX_LON, 0f).toDouble()
        set(v) = sp.edit().putFloat(KEY_LAST_FIX_LON, v.toFloat()).apply()

    /** Location turned off: the last fix goes with the rest. */
    fun forgetLastFix() = sp.edit().remove(KEY_LAST_FIX_LAT).remove(KEY_LAST_FIX_LON).apply()

    /** Inizio (epoch ms) degli ultimi giri registrati con l'estensione in sella: il loro FIT non va reimportato. */
    var rideStartsMs: List<Long>
        get() = sp.getString(KEY_RIDE_STARTS, null).orEmpty().split(';').mapNotNull { it.toLongOrNull() }
        set(v) = sp.edit().putString(KEY_RIDE_STARTS, v.takeLast(RIDE_STARTS_KEPT).joinToString(";")).apply()

    /** Mesi di storico FIT da importare; 0 = tutto. */
    /** Starts (epoch ms) of the rides excluded with "last ride: don't count it": never trimmed, the FIT import skips them for good. */
    var excludedRideStartsMs: List<Long>
        get() = sp.getString(KEY_EXCLUDED_STARTS, null).orEmpty().split(';').mapNotNull { it.toLongOrNull() }
        set(v) = sp.edit().putString(KEY_EXCLUDED_STARTS, v.distinct().joinToString(";")).apply()

    /** The Karoo ride profiles seen (id to name), for the settings' "Learn from" list (issue #1). */
    var seenProfiles: Map<String, String>
        get() = sp.getString(KEY_SEEN_PROFILES, null).orEmpty().split(RS).filter { it.isNotEmpty() }
            .mapNotNull { r -> r.split(US).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
        set(v) = sp.edit().putString(KEY_SEEN_PROFILES, v.entries.joinToString(RS) { it.key + US + it.value }).apply()

    /** Ids of the ride profiles BetterETA does not learn from: their rides count like simulated ones. */
    var noLearnProfiles: Set<String>
        get() = sp.getString(KEY_NO_LEARN_PROFILES, null).orEmpty().split(RS).filter { it.isNotEmpty() }.toSet()
        set(v) = sp.edit().putString(KEY_NO_LEARN_PROFILES, v.joinToString(RS)).apply()

    /** Ids of the indoor ride profiles seen: never learned from (no GPS), shown greyed in the list. */
    var indoorProfiles: Set<String>
        get() = sp.getString(KEY_INDOOR_PROFILES, null).orEmpty().split(RS).filter { it.isNotEmpty() }.toSet()
        set(v) = sp.edit().putString(KEY_INDOOR_PROFILES, v.joinToString(RS)).apply()

    var historyMonths: Int
        get() = sp.getInt(KEY_HISTORY_MONTHS, 12)
        set(v) = sp.edit().putInt(KEY_HISTORY_MONTHS, v).apply()

    /** Way Home: the daylight limit is sunset instead of civil dusk (the default, ~30 min later). */
    var wayHomeLimitSunset: Boolean
        get() = sp.getBoolean(KEY_WAY_HOME_SUNSET, false)
        set(v) = sp.edit().putBoolean(KEY_WAY_HOME_SUNSET, v).apply()

    /** Way Home: minutes to be home before the daylight limit. */
    var wayHomeMarginMin: Int
        get() = sp.getInt(KEY_WAY_HOME_MARGIN_MIN, 20)
        set(v) = sp.edit().putInt(KEY_WAY_HOME_MARGIN_MIN, v).apply()

    companion object {
        private const val NAME = "better_eta_prefs"
        private const val CONSENT_NAME = "better_eta_consent"
        private const val KEY_LOCATION_CONSENT = "location_consent"
        private const val KEY_LOCATION_CONSENT_AT = "location_consent_at"
        private const val KEY_HISTORY_MONTHS = "history_months"
        private const val KEY_SEEN_PROFILES = "seen_profiles"
        private const val KEY_NO_LEARN_PROFILES = "no_learn_profiles"
        private const val KEY_INDOOR_PROFILES = "indoor_profiles"
        private const val RS = "\u001E"
        private const val US = "\u001F"
        private const val KEY_RIDE_STARTS = "ride_starts_ms"
        private const val KEY_EXCLUDED_STARTS = "excluded_ride_starts_ms"
        private const val RIDE_STARTS_KEPT = 30
        private const val KEY_LAST_FIX_LAT = "last_fix_lat"
        private const val KEY_LAST_FIX_LON = "last_fix_lon"
        const val KEY_TILE_STYLE = "tile_style"
        private const val KEY_MTA_EPOCH_MS   = "mta_epoch_ms"
        private const val KEY_MTA_ROUTE_HASH = "mta_route_hash"
        private const val KEY_MTA_ASKED_AT_MS = "mta_asked_at_ms"
        private const val KEY_MTA_ENABLED    = "mta_enabled"
        private const val KEY_WAY_HOME_SUNSET = "way_home_sunset"
        private const val KEY_WAY_HOME_MARGIN_MIN = "way_home_margin_min"
    }
}
