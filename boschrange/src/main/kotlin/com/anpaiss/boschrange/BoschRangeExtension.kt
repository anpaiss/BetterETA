package com.anpaiss.boschrange

import com.anpaiss.bettereta.KarooSimState
import com.anpaiss.bettereta.MapsforgeSurfaceSource
import com.anpaiss.bettereta.PolylineDecoder
import com.anpaiss.bettereta.RouteWaypoint
import com.anpaiss.bettereta.SegmentPipeline
import com.anpaiss.bettereta.SimRideGuard
import com.anpaiss.bettereta.SimState
import com.anpaiss.bettereta.Surface
import com.anpaiss.bettereta.SurfaceClassifier
import com.anpaiss.bettereta.interpolateElevations
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.ActiveRidePage
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.InRideAlert
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.PlayBeepPattern
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * boschRange, step 2 (13/10/2026): collects the data the battery model will be
 * calibrated on. No data field yet.
 *
 *  - RideState of the SDK gives ride start (Idle → Recording), pauses and the
 *    end (→ Idle): no detector of our own, BetterETA does the same.
 *  - The route is decoded with eta-core, its surface classified ONCE at load
 *    (offline maps, Overpass as fallback); every 5 s the surface under the
 *    bike is read from the segment at the Karoo's own position along the
 *    route. No GPS snap of our own.
 *  - Each tick integrates the mechanical energy (EnergyModel) and the ride
 *    statistics into the open RideRecord, saved every minute.
 *  - Popups: start (100 % by default: the timeout confirms it, only SKIP or a
 *    different value change that, ride 18/10), after a stop of 5 min or more
 *    (prefilled with the estimate), end (arrival %). SKIP or timeout at the end
 *    leaves arrival null: the ride stays in the history but out of the regression.
 *  - Bike link (30/10): the % the bike shows arrives from the BoschData
 *    extension (its `bike_battery` stream, fed over Bluetooth by the Bosch
 *    Live Data Interface) at every change. Before the ride it is the planned
 *    start, at the start the measured one (no popup), during the ride every
 *    change re-anchors the estimate (no popup after a stop), at the end it is
 *    the arrival (no popup). The popups stay for a ride without the bike
 *    (BoschData not installed, bike not paired, bike off).
 */
class BoschRangeExtension : KarooExtension("bosch-range", BuildConfig.VERSION_NAME) {

    private lateinit var karooSystem: KarooSystemService
    private lateinit var logger: BoschRangeLogger
    private lateinit var prefs: Prefs
    private lateinit var history: RideHistory
    private lateinit var sampleLog: SampleLog
    private lateinit var popup: BatteryPopupController
    private lateinit var surfaceClassifier: SurfaceClassifier
    private lateinit var energy: EnergyModel
    private val pipeline = SegmentPipeline()
    // KarooSim (fake GPS for tests at home): forecast as usual, the ride stays out of the history
    private lateinit var simState: KarooSimState
    private val simGuard = SimRideGuard()

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val consumerIds = mutableListOf<String>()
    private var tickerJob: Job? = null
    private var subscribed = false
    private var startPopupJob: Job? = null

    private val debugState = MutableStateFlow(DebugState())
    private val visibleDataTypeIds = MutableStateFlow<Set<String>?>(null)
    private val lock = Any()
    private var ride: RideRecord? = null              // guarded by lock
    @Volatile private var rideState: RideState = RideState.Idle
    @Volatile private var pausedSinceMs = 0L
    @Volatile private var overlayAlertShown = false

    // Karoo streams, last value
    @Volatile private var speedMs = 0.0
    @Volatile private var gradePct = 0.0
    @Volatile private var distanceM = -1.0
    @Volatile private var ascentM = -1.0
    @Volatile private var descentM = -1.0
    @Volatile private var temperatureC: Double? = null
    @Volatile private var karooDistToDestM = -1.0
    @Volatile private var karooAscentRemM = -1.0

    // Route
    @Volatile private var routeTotalDistM = -1.0
    @Volatile private var routeAscentM = -1.0
    @Volatile private var routeName = ""
    private var classifyJob: Job? = null
    /** s from the cold and the tyres, fitted on the history ([ColdModel]); refitted when the history changes. */
    @Volatile private var coldFit = ColdModel.fit(emptyList(), null, Prefs.S_INITIAL)
    /** The tyre pair [coldFit] was made for: another one mounted (popup or settings) refits it (Gemini 3.9.A.5). */
    @Volatile private var coldFitPairId: String? = null
    /** The temperature planned for the ride (KarooSim's Forecast: Open-Meteo for the planned start), and when it came. */
    @Volatile private var plannedTempC: Double? = null
    @Volatile private var plannedTempMs = 0L
    /** RideSafe's air for the route followed, from its zone weather (no download): the middle of the route, its mean height. */
    @Volatile private var rideSafeTempC: Double? = null
    @Volatile private var rideSafeTempMs = 0L
    @Volatile private var routeMid: Triple<Double, Double, Double>? = null
    /** The temperature measured riding, smoothed, once the bike has left the warm garage ([RideRecord.COLD_AFTER_S]). */
    private var rideTempEma: Double? = null
    private var planJob: Job? = null
    @Volatile private var hasRoute = false
    @Volatile private var routeUnclassifiedPct = -1.0
    @Volatile private var surfaceComplete: Boolean? = null
    @Volatile private var routeSurfaceKm: List<Double>? = null    // per Surface.ordinal, from the classified segments
    @Volatile private var historyCounts = Triple(0, 0, 0)          // rides, valid, comparable with Flow
    private var lastRoutePolyline = ""
    // Stops seen from the speed stream, independent of the Karoo auto-pause
    @Volatile private var stoppedSinceMs = 0L
    @Volatile private var lastStopPopupMs = 0L
    // Forecast (step 3, 19/10): recomputed every tick, with or without a ride
    @Volatile private var forecast: RangeForecast.Result? = null
    @Volatile private var historyRelError = RangeForecast.UNCALIBRATED_REL_ERROR
    /** Start % the forecast plans from before the ride; a tap on a field sets it, a new ride within an hour starts from it. */
    @Volatile private var planningPct = 100
    @Volatile private var planningSetMs = 0L
    @Volatile private var lowAlertShown = false
    // Bike link: last % received from BoschData and when
    @Volatile private var liveSoc = -1
    @Volatile private var liveSocMs = 0L
    @Volatile private var bikeConnected = false
    // Rider power and cadence from BoschData, for the samples: the stream sends only changes, so the power
    // is averaged over the tick by time (value x ms since the last change)
    private val riderLock = Any()
    private var riderW: Double? = null           // guarded by riderLock
    private var riderSinceMs = 0L
    private var riderWms = 0.0
    private var riderMs = 0L
    @Volatile private var cadenceRpm: Double? = null

    companion object {
        private const val TICK_MS              = 5_000L
        // Popups never at the same time as BetterETA's MTA popup (same overlay, same
        // place on the screen): the MTA comes 10-210 s after the start (it waits for a
        // located ETA) and stays 45 s, so the start popup comes at 4.5 min; after a
        // stop of 5+ min the MTA is re-proposed at once, so ours waits 60 s.
        private const val START_POPUP_DELAY_MS = 270_000L
        private const val STOP_POPUP_DELAY_MS  = 60_000L
        private const val LONG_STOP_MS         = 5 * 60_000L
        private const val STOP_POPUP_DEDUP_MS  = 2 * 60_000L
        private const val SAVE_EVERY_MS        = 60_000L
        private const val RESUME_OPEN_RIDE_MS  = 6 * 3_600_000L   // an open ride older than this is a leftover
        private const val PLANNING_VALID_MS    = 3_600_000L       // a planned start % older than this is forgotten
        private const val LOW_ALERT_MIN_KM     = 0.5              // no "below threshold" alert before the ride has settled
        private const val LIVE_START_MAX_WH    = 5.0              // a first bike % with less mechanical Wh than this is still the start
        @Volatile var instance: BoschRangeExtension? = null
        const val BOSCH_DATA_PACKAGE = "com.anpaiss.boschdata"
        /** KarooSim's Forecast: the battery at arrival on routes it put in [PLAN_DIR] ([planRoutes]). */
        const val PLAN_ACTION = "com.anpaiss.boschrange.PLAN"
        const val PLAN_DIR = "plan"
        /** The sensor counts for the cold after this much riding: before, it still reads the house or the garage. */
        /** Smoothing of the sensor, per 5 s tick: about 4 minutes. */
        const val COLD_EMA = 0.02
        const val PLANNED_TEMP_VALID_MS = 4 * 60 * 60_000L
        /** KarooSim's temperature counts for the route followed only for a ride starting within this. */
        const val PLANNED_NEAR_MS = 2 * 60 * 60_000L
        /** The pace of a planned route, to place its middle in time. */
        const val PLAN_KMH = 15.0
        const val RIDESAFE_TEMP_EVERY_MS = 15 * 60_000L
        /** The battery stream of the BoschData extension: Streaming = bike on and talking, NotAvailable = bike off. */
        val BIKE_BATTERY_STREAM = DataType.dataTypeId("bosch-data", "bike_battery")
        val BIKE_POWER_STREAM   = DataType.dataTypeId("bosch-data", "bike_power")
        val BIKE_CADENCE_STREAM = DataType.dataTypeId("bosch-data", "bike_cadence")
    }

    override val types: List<DataTypeImpl> by lazy { listOf(
        RangeFieldDataType(extension, "compact", RangeFieldDataType.Kind.COMPACT, debugState, visibleDataTypeIds) { logger.log("FIELD", it) },
        RangeFieldDataType(extension, "margin", RangeFieldDataType.Kind.MARGIN, debugState, visibleDataTypeIds) { logger.log("FIELD", it) },
        RangeFieldDataType(extension, "extra_climb", RangeFieldDataType.Kind.EXTRA_CLIMB, debugState, visibleDataTypeIds) { logger.log("FIELD", it) },
        RangePageDataType(extension, debugState, visibleDataTypeIds),
        DebugFieldDataType(extension, state = debugState, visibleDataTypeIds = visibleDataTypeIds),
    ) }

    override fun onCreate() {
        super.onCreate()
        logger  = BoschRangeLogger(applicationContext)
        prefs   = Prefs(applicationContext)
        history = RideHistory(applicationContext)
        sampleLog = SampleLog(applicationContext)
        popup   = BatteryPopupController(applicationContext, logger, onShown = ::playPopupSound)
        energy  = EnergyModel(prefs.riderKg)
        surfaceClassifier = SurfaceClassifier(applicationContext, logger, MapsforgeSurfaceSource(applicationContext, logger))
        simState = KarooSimState(applicationContext, scope)
        simState.start()
        // Exported (KarooSim sends it with adb): it only reads route files from our own folder and writes a report there
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(planReceiver, android.content.IntentFilter(PLAN_ACTION), RECEIVER_EXPORTED)
        else registerReceiver(planReceiver, android.content.IntentFilter(PLAN_ACTION))
        instance = this

        runCatching {
            val pi = packageManager.getPackageInfo(packageName, 0)
            logger.log("SYS  ", "Versione: ${pi.versionName} (${pi.longVersionCode}); PowerMore ${if (prefs.powerMoreOwned) "posseduto" else "no"}, s=${prefs.sCoefficient}, " +
                "massa ${energy.totalMassKg} kg; storico ${history.historyFile.absolutePath}")
        }
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, t ->
            logger.logError("CRASH", "Eccezione non gestita su ${thread.name}", t)
            prevHandler?.uncaughtException(thread, t)
        }

        // A ride left open by a restart of the extension goes on; an old one is a leftover
        history.loadCurrent()?.let { r ->
            if (System.currentTimeMillis() - r.startMs < RESUME_OPEN_RIDE_MS) {
                synchronized(lock) { ride = r }
                logger.log("RIDE ", "Giro aperto ripreso dal file: iniziato ${r.startMs}, ${r.distanceKm} km, stima ${"%.1f".format(r.estimatedPct())} %")
            } else {
                logger.log("RIDE ", "Giro aperto vecchio (${(System.currentTimeMillis() - r.startMs) / 3_600_000} h) chiuso senza arrivo")
                r.endMs = r.startMs
                history.append(r)
            }
        }

        writeFlowReport()   // the JSON may have been filled in on the PC and pushed back since the last start
        // The debug field starts from DebugState() defaults (1000 Wh, empty history) and
        // nothing published it before the first ride/route event: after a restart it
        // showed "1.25 / 1000 Wh" and "history 0 / 0" for 750 Wh and one ride (18/10)
        publishDebug()

        karooSystem = KarooSystemService(applicationContext)
        // karoo-ext registers the consumers again by itself after a reconnect and calls this again: once only,
        // or every reconnect added a second set of consumers and a second ticker (as in BetterETA, Gemini 13.A.2)
        karooSystem.connect { connected ->
            if (!connected || synchronized(consumerIds) { subscribed.also { subscribed = true } }) return@connect
            consumerIds += karooSystem.addConsumer(RideState.Params, { _ -> }, {}) { state: RideState -> onRideState(state) }
            consumerIds += karooSystem.addConsumer(ActiveRidePage.Params, { _ -> }, {}) { ev: ActiveRidePage ->
                visibleDataTypeIds.value = ev.page.elements.map { it.dataTypeId }.toSet()
            }
            consumerIds += karooSystem.addConsumer(OnNavigationState.Params, { _ -> }, {}) { ev: OnNavigationState -> onNavigation(ev) }
            consumerIds += karooSystem.addConsumer(UserProfile.Params, { _ -> }, {}) { p: UserProfile ->
                val u = p.preferredUnit
                if (com.anpaiss.bettereta.Units.set(u.distance == UserProfile.PreferredUnit.UnitType.IMPERIAL,
                        u.elevation == UserProfile.PreferredUnit.UnitType.IMPERIAL)) scope.launch { publishDebug() }   // the fields in the new units
                val kg = p.weight.toDouble()
                if (kg > 20.0 && kg != prefs.riderKg) { prefs.riderKg = kg; energy.riderKg = kg
                    logger.log("MODEL", "UserProfile: peso $kg kg → massa totale ${energy.totalMassKg} kg") }
            }
            stream(DataType.Type.SPEED, DataType.Field.SPEED) { speedMs = it }
            stream(DataType.Type.ELEVATION_GRADE, DataType.Field.ELEVATION_GRADE) { gradePct = it }
            stream(DataType.Type.DISTANCE, DataType.Field.DISTANCE) { distanceM = it }
            stream(DataType.Type.ELEVATION_GAIN, DataType.Field.ELEVATION_GAIN) { ascentM = it }
            stream(DataType.Type.ELEVATION_LOSS, DataType.Field.ELEVATION_LOSS) { descentM = it }
            stream(DataType.Type.TEMPERATURE, DataType.Field.TEMPERATURE) { temperatureC = it }
            stream(DataType.Type.DISTANCE_TO_DESTINATION, DataType.Field.DISTANCE_TO_DESTINATION) { karooDistToDestM = it }
            stream(DataType.Type.ELEVATION_REMAINING, DataType.Field.ASCENT_REMAINING) { karooAscentRemM = it }
            consumerIds += karooSystem.addConsumer(OnStreamState.StartStreaming(BIKE_BATTERY_STREAM), { _ -> }, {}) { ev: OnStreamState ->
                when (val st = ev.state) {
                    is StreamState.Streaming -> {
                        if (!bikeConnected) { bikeConnected = true; logger.log("LDI  ", "BoschData: bici collegata") }
                        st.dataPoint.singleValue?.let { onLiveSoc(Math.round(it).toInt()) }
                    }
                    else -> if (bikeConnected) {
                        bikeConnected = false
                        logger.log("LDI  ", "BoschData: bici scollegata (${st::class.simpleName})")
                        publishDebug()
                    }
                }
            }

            consumerIds += karooSystem.addConsumer(OnStreamState.StartStreaming(BIKE_POWER_STREAM), { _ -> }, {}) { ev: OnStreamState ->
                onRiderPower((ev.state as? StreamState.Streaming)?.dataPoint?.singleValue)
            }
            consumerIds += karooSystem.addConsumer(OnStreamState.StartStreaming(BIKE_CADENCE_STREAM), { _ -> }, {}) { ev: OnStreamState ->
                cadenceRpm = (ev.state as? StreamState.Streaming)?.dataPoint?.singleValue
            }

            tickerJob = scope.launch { ticker() }
            logger.log("SYS  ", "Consumer registrati, ticker ${TICK_MS / 1000} s")
        }
    }

    private fun stream(type: String, field: String, onValue: (Double) -> Unit) {
        consumerIds += karooSystem.addConsumer(OnStreamState.StartStreaming(type), { _ -> }, {}) { ev: OnStreamState ->
            (ev.state as? StreamState.Streaming)?.dataPoint?.values?.get(field)?.let(onValue)
        }
    }

    // ── Bike link (the bike_battery stream of BoschData) ──────────────────

    private fun onRiderPower(w: Double?) = synchronized(riderLock) {
        val now = System.currentTimeMillis()
        riderW?.let { riderWms += it * (now - riderSinceMs); riderMs += now - riderSinceMs }
        riderW = w; riderSinceMs = now
    }

    /** Rider power averaged since the last call, null when the bike sent none (BoschData absent, bike off). */
    private fun riderPowerAverage(): Double? = synchronized(riderLock) {
        val now = System.currentTimeMillis()
        riderW?.let { riderWms += it * (now - riderSinceMs); riderMs += now - riderSinceMs }
        riderSinceMs = now
        val avg = if (riderMs > 0L) riderWms / riderMs else null
        riderWms = 0.0; riderMs = 0L
        avg
    }

    /**
     * The bike's % is the current one while BoschData streams it: the stream stays Streaming with the bike on even
     * when the % stands still (a pause), and turns NotAvailable when the bike goes. An age limit asked "Battery now?"
     * after every 10 min pause with the bike on (Panarotta, 7/12/2026; Gemini 17.D).
     */
    private fun liveFresh(): Boolean = bikeConnected && liveSoc >= 0

    /**
     * The % the bike displays, at every change. Without a ride it is the start the
     * forecast plans from; in a ride the start as long as nothing was spent yet,
     * then an anchor like a popup entry (every point measures the s of the day).
     */
    private fun onLiveSoc(pct: Int) {
        val now = System.currentTimeMillis()
        val changed = pct != liveSoc
        liveSoc = pct; liveSocMs = now
        if (!changed) return
        val r = synchronized(lock) { ride }
        when {
            r == null -> {
                planningPct = pct; planningSetMs = now
                logger.log("LDI  ", "Batteria dalla bici: $pct % → partenza pianificata")
            }
            r.startAssumed && r.whMech < LIVE_START_MAX_WH -> {
                synchronized(lock) { r.setStart(pct, assumed = false) }
                // a PowerMore owner still gets it, without the %; during the Flow study it keeps the Flow reminder only
                if (!prefs.powerMoreOwned && !flowStudyOpen()) startPopupJob?.cancel()
                logger.log("LDI  ", "Batteria dalla bici: $pct % = partenza misurata a ${"%.1f".format(r.distanceKm)} km" +
                    if (prefs.powerMoreOwned) "" else ", popup di partenza annullato")
            }
            else -> {
                val before = r.estimatedPct()
                synchronized(lock) { r.anchor(pct, now, live = true) }
                logger.log("LDI  ", "Batteria dalla bici: $pct % a ${"%.1f".format(r.distanceKm)} km, stima era ${"%.1f".format(before)} %" +
                    (r.sToday()?.let { "; s di oggi ${"%.2f".format(it)} (peso ${"%.0f".format(r.sTodayWeight() * 100)} %)" } ?: ""))
            }
        }
        saveCurrent()
        scope.launch { updateForecast(); publishDebug() }
    }

    /** For the app screen. */
    fun bikeSummary(): String = when {
        runCatching { packageManager.getPackageInfo(BOSCH_DATA_PACKAGE, 0) }.isFailure -> "BoschData not installed: the popups ask the battery %"
        bikeConnected -> "connected via BoschData" + (if (liveSoc >= 0) ", battery $liveSoc %" else "")
        liveSoc >= 0 -> "bike off, last $liveSoc % ${(System.currentTimeMillis() - liveSocMs) / 60_000} min ago"
        else -> "bike off or not paired (see the BoschData app)"
    }

    // ── Ride state ────────────────────────────────────────────────────────

    private fun onRideState(state: RideState) {
        val prev = rideState
        rideState = state
        if (prev::class == state::class) return
        logger.log("RIDE ", "${prev::class.simpleName} → ${state::class.simpleName}")
        if (!prefs.enabled && synchronized(lock) { ride } == null) {
            logger.log("RIDE ", "boschRange OFF nelle impostazioni: nessun giro aperto, nessun popup")
            publishDebug()
            return
        }
        when {
            prev !is RideState.Recording && state is RideState.Recording ->
                if (prev is RideState.Idle) onRideStart() else onRideResume()
            prev is RideState.Recording && state !is RideState.Recording -> {
                pausedSinceMs = System.currentTimeMillis()
                saveCurrent()
                if (state is RideState.Idle) onRideEnd()
            }
            prev is RideState.Paused && state is RideState.Idle -> onRideEnd()
        }
    }

    private fun onRideStart() {
        val now = System.currentTimeMillis()
        val r = synchronized(lock) {
            ride?.let { open ->
                // The extension restarted during this ride: go on with the open record
                logger.log("RIDE ", "Recording con giro già aperto: continuo (${open.distanceKm} km)")
                return
            }
            RideRecord(now, prefs.plannedCapacityWh, prefs.sCoefficient).also {
                ride = it; rideTempEma = null
                it.sCold = coldFit.s(plannedTemp())
            }   // PowerMore as at the last ride until the popup says otherwise
        }
        if (simGuard.newRide(simState.active())) onSimRide()
        r.routeName = routeName; r.routeDistanceM = routeTotalDistM; r.routeAscentM = routeAscentM
        r.karooAscentRemainingAtStartM = karooAscentRemM
        r.routeUnclassifiedPct = routeUnclassifiedPct; r.surfaceComplete = surfaceComplete
        // The bike's own % when it is talking; else 100 %, or the start % tapped in before the ride,
        // "assumed" until SET or timeout on the popup
        val live = liveFresh()
        val plannedStart = if (live) liveSoc else if (planningSetMs > 0L && now - planningSetMs < PLANNING_VALID_MS) planningPct else 100
        planningSetMs = 0L
        lowAlertShown = false
        r.setStart(plannedStart, assumed = !live)
        if (prefs.tyresEnabled) r.tyres = prefs.mountedPair
        sampleLog.ride(r)
        saveCurrent()
        publishDebug()
        logger.log("RIDE ", "Nuovo giro: capacità ${r.capacityWh} Wh, s=${r.sUsed}, partenza $plannedStart %${if (live) " dalla bici" else ""}, route '${routeName}' D+ ${routeAscentM.toInt()} m" +
            (if (prefs.tyresEnabled) ", gomme ${r.tyres?.name() ?: "non impostate"}" else ""))
        startPopupJob?.cancel()
        if (live && !prefs.powerMoreOwned && !flowStudyOpen()) return
        startPopupJob = scope.launch {
            delay(START_POPUP_DELAY_MS)
            // Paused when the delay ran out (standing at the start, 24/10/2026): the popup used to be dropped
            // and the start stayed unconfirmed for the whole ride. Wait for the ride to move again instead.
            while (rideState !is RideState.Recording) delay(1_000L)
            // The bike gives the start %: only the PowerMore question is left
            if (synchronized(lock) { ride?.startAssumed } == false) {
                // During the Flow study: Flow's number itself, with the PowerMore row (Andrea, 6/12/2026)
                if (flowStudyOpen() && r.flowPredStartPct == null) { askFlowStart(r, withPowerMore = true); return@launch }
                if (!prefs.powerMoreOwned) return@launch
                askBattery(getString(R.string.popup_title_powermore), null, withCondition = false, withPowerMore = true) { _, _ -> }
                return@launch
            }
            askBattery(getString(R.string.popup_title_start), plannedStart, withCondition = prefs.tyresEnabled && prefs.conditionEnabled, withTyres = true,
                withPowerMore = true,
                onTimeout = {
                    logger.log("RIDE ", "Partenza $plannedStart % confermata per timeout")
                    synchronized(lock) { ride?.setStart(plannedStart, assumed = false) }
                    saveCurrent()
                    publishDebug()
                }) { pct, cond ->
                synchronized(lock) { ride?.let { it.setStart(pct, assumed = false); if (cond != null) it.condition = cond } }
                saveCurrent()
                publishDebug()
                if (flowStudyOpen() && r.flowPredStartPct == null) askFlowStart(r, withPowerMore = false)
            }
        }
    }

    /**
     * Flow's own forecast at the start, in Sport, as the rider read it in the Flow app (Andrea, 6/12/2026): the
     * comparison with Flow needs that number, and screenshots were never typed in. The slider starts on our own
     * forecast; a timeout or a skip saves nothing.
     */
    private fun askFlowStart(r: RideRecord, withPowerMore: Boolean) {
        val ours = forecast?.arrivalPct
        askBattery(getString(R.string.popup_title_flow_pct), (ours?.let { Math.round(it).toInt() } ?: 50).coerceIn(0, 100),
            withCondition = false, withPowerMore = withPowerMore, mustTouch = true) { pct, _ ->
            synchronized(lock) { r.flowPredStartPct = pct; r.flowShotStartMs = System.currentTimeMillis(); r.flowShotStartKm = r.distanceKm }
            logger.log("FLOW ", "Flow Sport alla partenza: $pct % (nostra ${ours?.let { "%.0f".format(it) } ?: "?"} %)")
            saveCurrent()
            publishDebug()
        }
    }

    private fun onRideResume() {
        val pauseMs = if (pausedSinceMs > 0L) System.currentTimeMillis() - pausedSinceMs else 0L
        pausedSinceMs = 0L
        stoppedSinceMs = 0L
        if (pauseMs >= LONG_STOP_MS) askAfterStop("pausa Karoo di ${pauseMs / 60_000} min")
    }

    /**
     * "Battery now?" after a long stop, whether the Karoo paused (auto-pause or
     * button) or only the speed stayed at zero (auto-pause off): the ticker
     * calls this too. One popup per stop.
     */
    private fun askAfterStop(reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastStopPopupMs < STOP_POPUP_DEDUP_MS) return
        val r = synchronized(lock) { ride } ?: return
        if (startPopupJob?.isActive == true) return   // the start popup is still to come and asks first
        if (liveFresh()) {                             // the bike says it itself: only the Flow reminder, while the study is open
            if (!flowStudyOpen() || r.flowShotMidMs != 0L) return
            lastStopPopupMs = now
            scope.launch {
                delay(STOP_POPUP_DELAY_MS)
                if (rideState !is RideState.Recording || synchronized(lock) { ride } !== r) return@launch
                askBattery(getString(R.string.popup_title_flow), null, withCondition = false,
                    reminder = getString(R.string.reminder_flow_mid),
                    onReminderDone = { flowShot(r) { it.flowShotMidMs = System.currentTimeMillis(); it.flowShotMidKm = it.distanceKm
                        it.ourPredMidPct = forecast?.arrivalPct } }) { _, _ -> }
            }
            return
        }
        lastStopPopupMs = now
        logger.log("RIDE ", "Ripresa ($reason): chiedo la % attuale fra ${STOP_POPUP_DELAY_MS / 1000} s")
        scope.launch {
            delay(STOP_POPUP_DELAY_MS)
            if (rideState !is RideState.Recording || synchronized(lock) { ride } !== r) return@launch
            // the bike, off in the long stop, came back on in the meantime: it says the % itself
            if (liveFresh()) { logger.log("LDI  ", "Bici ricollegata dopo la sosta, nessun popup"); return@launch }
            askBattery(getString(R.string.popup_title_now), Math.round(r.estimatedPct()).toInt().coerceIn(0, 100), withCondition = false,
            reminder = getString(R.string.reminder_flow_mid),
            onReminderDone = { flowShot(r) { it.flowShotMidMs = System.currentTimeMillis(); it.flowShotMidKm = it.distanceKm
                it.ourPredMidPct = forecast?.arrivalPct } }) { pct, _ ->
                manualUpdate(pct)
            }
        }
    }

    private fun onRideEnd() {
        startPopupJob?.cancel()
        val r = synchronized(lock) { ride } ?: return
        r.endMs = System.currentTimeMillis()
        captureStreams(r)
        saveCurrent()
        val est = Math.round(r.estimatedPct()).toInt().coerceIn(0, 100)
        logger.log("RIDE ", "Fine giro: ${"%.1f".format(r.distanceKm)} km, D+ Karoo ${r.ascentM.toInt()} m (integrato ${r.ascentIntegratedM.toInt()}), " +
            "Wh meccanici ${"%.0f".format(r.whMech)} → stimati ${"%.0f".format(r.whEstimated)}, stima arrivo $est %")
        if (liveFresh()) {
            val soc = liveSoc
            if (!flowStudyOpen()) {
                logger.log("LDI  ", "Arrivo $soc % dalla bici, nessun popup")
                finish(r, soc)
                return
            }
            logger.log("LDI  ", "Arrivo $soc % dalla bici: solo il promemoria Flow")
            askBattery(getString(R.string.popup_title_flow), null, withCondition = false,
                reminder = flowEndReminder(r),
                onReminderDone = { flowShot(r) { it.flowShotEndMs = System.currentTimeMillis() } },
                onSkip = { finish(r, soc) }) { _, _ -> finish(r, soc) }
            return
        }
        val reminder = flowEndReminder(r)
        askBattery(getString(R.string.popup_title_end), est, withCondition = false,
            reminder = reminder,
            onReminderDone = { flowShot(r) { it.flowShotEndMs = System.currentTimeMillis() } },
            onSkip = { finish(r, null) }) { pct, _ -> finish(r, pct) }
    }

    /** The arrival reminder: the ride summary, plus the screenshots still missing. */
    private fun flowEndReminder(r: RideRecord): String {
        val missing = listOfNotNull(
            if (r.flowShotStartMs == 0L) getString(R.string.reminder_flow_start) else null,
            if (r.flowShotMidMs == 0L) getString(R.string.reminder_flow_mid) else null)
        return getString(R.string.reminder_flow_end) +
            if (missing.isEmpty()) "" else "\n" + getString(R.string.reminder_missing, missing.joinToString("; "))
    }

    /**
     * The Flow comparison is still collecting rides: fewer than [FlowComparison.MIN_RIDES] comparable
     * ones. Only then the Flow reminders show when the battery comes from the bike (14/11/2026).
     * Research tooling for Andrea only: never in a release for users (remove or hide it first).
     */
    private fun flowStudyOpen(): Boolean = historyCounts.third < FlowComparison.MIN_RIDES

    /** FATTO on a popup: marks when/where a Flow screenshot was taken. */
    private fun flowShot(r: RideRecord, mark: (RideRecord) -> Unit) {
        mark(r)
        logger.log("FLOW ", "Screenshot Flow segnato a ${"%.1f".format(r.distanceKm)} km")
        if (synchronized(lock) { ride === r }) saveCurrent()
        publishDebug()
    }

    private fun finish(r: RideRecord, arrivalPct: Int?) {
        synchronized(lock) { if (ride !== r) return; ride = null }
        r.arrivalPct = arrivalPct
        if (!simGuard.learning) {
            history.clearCurrent()
            publishDebug()
            logger.log("RIDE ", "Simulated ride (KarooSim): not saved in the history, arrival ${arrivalPct?.toString() ?: "not entered"}")
            return
        }
        history.append(r)
        publishDebug()
        val real = r.whReal
        logger.log("RIDE ", "Giro salvato nello storico: partenza ${r.startPct} %${if (r.startAssumed) " (NON confermata)" else ""}, " +
            "arrivo ${arrivalPct?.toString() ?: "non inserito"}, ${if (r.validForRegression) "valido" else "ESCLUSO"} per la regressione" +
            (real?.let { ", Wh reali ${"%.0f".format(it)} vs stimati ${"%.0f".format(r.whEstimated)}: s reale ${"%.2f".format(it / r.whMech.coerceAtLeast(1.0))}" } ?: ""))
        writeFlowReport()
    }

    /** files/flow_comparison_report.txt, rewritten whenever the history holds enough rides compared with Flow. */
    private fun writeFlowReport() {
        runCatching {
            val rides = history.load()
            historyCounts = Triple(rides.size, rides.count { it.validForRegression }, FlowComparison.comparable(rides).size)
            historyRelError = RangeForecast.relativeError(rides)
            coldFit = ColdModel.fit(rides, fitPair(), prefs.sCoefficient)
            coldFitPairId = fitPair()?.id
            logger.log("COLD ", String.format(java.util.Locale.ROOT, "s a 15 °C %.3f (%d giri con temperatura), gomme ×%.3f (%d giri), a 5 °C s %.2f",
                coldFit.s15, coldFit.rides, coldFit.tyreFactor, coldFit.tyreRides, coldFit.s(5.0)))
            val text = FlowComparison.report(rides)
            val file = java.io.File(history.historyFile.parentFile, "flow_comparison_report.txt")
            if (text == null) {
                logger.log("FLOW ", "Confronto con Flow: ${FlowComparison.comparable(rides).size}/${FlowComparison.MIN_RIDES} giri confrontabili, report non ancora generato")
            } else {
                file.writeText(text)
                logger.log("FLOW ", "Report confronto con Flow scritto in ${file.absolutePath}:\n$text")
            }
        }.onFailure { logger.logError("FLOW ", "Report confronto con Flow fallito", it) }
    }

    /** Called from the popups and from the app (TEST / manual entry). */
    fun manualUpdate(pct: Int) {
        val r = synchronized(lock) { ride } ?: return
        val before = r.estimatedPct()
        r.anchor(pct, System.currentTimeMillis())
        saveCurrent()
        publishDebug()
        logger.log("RIDE ", "Aggiornamento manuale a ${"%.1f".format(r.distanceKm)} km: inserito $pct %, stima era ${"%.1f".format(before)} %" +
            (r.sToday()?.let { "; s di oggi ${"%.2f".format(it)} (peso ${"%.0f".format(r.sTodayWeight() * 100)} %), s per il resto ${"%.2f".format(r.sForecast())}" }
                ?: "; s di oggi non misurabile (partenza non confermata)"))
        scope.launch { updateForecast(); publishDebug() }
    }

    /**
     * Tap on any boschRange field or on the page ([BatteryTapReceiver]): during
     * a ride "Battery now?" prefilled with the estimate; before the ride
     * "Battery at start?" sets the % the forecast plans from (and the start of
     * a ride begun within the hour).
     */
    fun onFieldTap() {
        val r = synchronized(lock) { ride }
        if (r != null) {
            logger.log("POPUP", "Tap sul campo: chiedo la % attuale (stima ${"%.1f".format(r.estimatedPct())} %)")
            askBattery(getString(R.string.popup_title_now), Math.round(r.estimatedPct()).toInt().coerceIn(0, 100), withCondition = false) { pct, _ ->
                manualUpdate(pct)
            }
        } else {
            logger.log("POPUP", "Tap sul campo senza giro: chiedo la % di partenza per la previsione (ora $planningPct %)")
            askBattery(getString(R.string.popup_title_start), planningPct, withCondition = false) { pct, _ ->
                planningPct = pct; planningSetMs = System.currentTimeMillis()
                logger.log("RIDE ", "Partenza pianificata: $pct %")
                scope.launch { updateForecast(); publishDebug() }
            }
        }
    }

    private fun askBattery(title: String, initial: Int?, withCondition: Boolean, withTyres: Boolean = false, withPowerMore: Boolean = false,
                           mustTouch: Boolean = false,
                           reminder: String? = null, onReminderDone: () -> Unit = {},
                           onSkip: () -> Unit = {}, onTimeout: (() -> Unit)? = null, onSet: (Int, Condition?) -> Unit) {
        if (!popup.canShow()) {
            logger.log("POPUP", "Permesso overlay assente: '$title' non chiesto")
            if (!overlayAlertShown) {
                overlayAlertShown = true
                karooSystem.dispatch(InRideAlert("bosch-range-overlay", R.drawable.ic_launcher,
                    getString(R.string.alert_overlay_title), getString(R.string.alert_overlay_text), 8_000L,
                    R.color.alert_bg, R.color.alert_text))
            }
            onSkip(); return
        }
        val cond = if (withCondition) (synchronized(lock) { ride?.condition } ?: Condition.DRY) else null
        // The tyre row only when there is a choice: tyres on and at least two pairs saved
        val pairs = if (withTyres && prefs.tyresEnabled) prefs.tyrePairs else emptyList()
        val labels = TyrePair.labels(pairs)
        val tyres = if (pairs.size < 2) emptyList() else pairs.map { it.id to labels.getValue(it.id) }
        val powerMore = if (withPowerMore && prefs.powerMoreOwned) synchronized(lock) { ride?.capacityWh }?.let { it > Prefs.MAIN_WH } else null
        popup.show(BatteryPopupController.Request(title, initial, cond, onSet, onSkip, onTimeout ?: onSkip, reminder, onReminderDone,
            tyres, prefs.mountedPairId, { id ->
                prefs.mountedPairId = id
                synchronized(lock) { ride?.tyres = prefs.mountedPair }
                saveCurrent()
            }, powerMore, { on ->
            synchronized(lock) { ride?.capacityWh = Prefs.capacityWh(on) }
            prefs.powerMoreLast = on
            logger.log("RIDE ", "PowerMore ${if (on) "montato" else "non montato"}: capacità ${Prefs.capacityWh(on).toInt()} Wh")
            sampleLog.note(System.currentTimeMillis(), "powermore=${if (on) "on" else "off"} capacity=${Prefs.capacityWh(on)}")
            saveCurrent()
            scope.launch { updateForecast(); resetStartPrediction(); publishDebug() }
        }, mustTouch))
    }

    /** Our forecast at the start follows what changed it while still there: surfaces, PowerMore, tyres (Gemini). */
    private fun resetStartPrediction() {
        forecast?.let { f -> synchronized(lock) { ride?.let { if (it.distanceKm < 0.5) it.ourPredStartPct = f.arrivalPct } } }
    }

    /** The pair the cold model is fitted for: none with the tyres off in the settings (Gemini 3.11). */
    private fun fitPair(): TyrePair? = if (prefs.tyresEnabled) prefs.mountedPair else null

    /** Another tyre pair mounted, or the tyres turned off: the tyre factor follows, for the ride open too. */
    private suspend fun refitCold() {
        val pair = fitPair()
        coldFitPairId = pair?.id
        val rides = withContext(Dispatchers.IO) { runCatching { history.load() }.getOrNull() } ?: return
        coldFit = ColdModel.fit(rides, pair, prefs.sCoefficient)
        logger.log("COLD ", String.format(java.util.Locale.ROOT, "Gomme cambiate: gomme ×%.3f (%d giri), s a 5 °C %.2f",
            coldFit.tyreFactor, coldFit.tyreRides, coldFit.s(5.0)))
        synchronized(lock) { ride?.let { it.sCold = coldFit.s(rideTempEma ?: plannedTemp()) } }
        updateForecast()
        resetStartPrediction()
        saveCurrent()
    }

    /**
     * boschRange's own sound: two falling pairs (1200→900, twice). BetterETA's MTA
     * popup is three rising notes (600/800/1000), PoiAhead two equal 800 Hz beeps.
     */
    fun playPopupSound() {
        runCatching {
            karooSystem.dispatch(PlayBeepPattern(listOf(
                PlayBeepPattern.Tone(1200, 120), PlayBeepPattern.Tone(null, 40),
                PlayBeepPattern.Tone(900, 160), PlayBeepPattern.Tone(null, 160),
                PlayBeepPattern.Tone(1200, 120), PlayBeepPattern.Tone(null, 40),
                PlayBeepPattern.Tone(900, 160),
            )))
        }.onFailure { logger.logError("POPUP", "Suono popup fallito", it) }
    }

    // ── Route ─────────────────────────────────────────────────────────────

    private fun onNavigation(ev: OnNavigationState) {
        val nav = ev.state
        val (poly, elev, name, dist) = when (nav) {
            is OnNavigationState.NavigationState.NavigatingRoute ->
                Quad(nav.routePolyline.orEmpty(), nav.routeElevationPolyline.orEmpty(), nav.name, nav.routeDistance)
            is OnNavigationState.NavigationState.NavigatingToDestination ->
                Quad(nav.polyline.orEmpty(), nav.elevationPolyline.orEmpty(), nav.destination.name ?: "destination", -1.0)
            else -> { if (hasRoute) logger.log("ROUTE", "Navigazione chiusa: route in memoria"); return }
        }
        if (poly.isBlank() || poly == lastRoutePolyline) return
        lastRoutePolyline = poly
        // A new route: the Karoo's distance/ascent to destination still belong to the previous one
        // (19/10: 'Sopra Susà' loaded after 'Forestali' kept its 21.4 km, forecast from km 9). Whole route until it emits again.
        karooDistToDestM = -1.0; karooAscentRemM = -1.0
        val coords  = PolylineDecoder.decodeLatLng(poly)
        val samples = PolylineDecoder.decodeDistanceElevation(elev)
        val elevs   = interpolateElevations(coords, samples)
        val wps     = coords.mapIndexed { i, c -> RouteWaypoint(c.first, c.second, elevs[i]) }
        val ascent  = samples.zipWithNext().sumOf { (a, b) -> (b.second - a.second).coerceAtLeast(0.0) }
        routeName = name; routeTotalDistM = dist; routeAscentM = ascent
        routeMid = ColdModel.airPoint(wps)
        rideSafeTempMs = 0L
        synchronized(lock) { ride?.let { if (it.routeAscentM < 0) { it.routeName = name; it.routeDistanceM = dist; it.routeAscentM = ascent } } }
        logger.log("ROUTE", "'$name': ${wps.size} waypoint, ${(dist / 1000).let { "%.1f".format(it) }} km, D+ profilo ${ascent.toInt()} m")
        // A route loaded right after another: the older one's surfaces must not land on the new one (Gemini, 6/12/2026)
        classifyJob?.cancel()
        classifyJob = scope.launch {
            pipeline.setRoute(wps)
            hasRoute = wps.size >= 2
            // A destination route has no routeDistance: the forecast and the position on the route need the length
            if (dist < 0) routeTotalDistM = pipeline.remainingSegmentsFrom(0.0).sumOf { it.distanceM }
            updateForecast()
            publishDebug()
            val r = surfaceClassifier.classify(wps)
            ensureActive()
            val unclassified: Double
            if (r != null) {
                pipeline.applySurfaces(r.surfaces, r.wayKeys)
                unclassified = r.surfaces.count { it == Surface.UNKNOWN } * 100.0 / r.surfaces.size.coerceAtLeast(1)
                surfaceComplete = r.complete
                logger.log("SURF ", "Fondo applicato ai segmenti: ${if (r.complete) "completo" else "PARZIALE (offline)"}, " +
                    "${"%.1f".format(unclassified)} % dei waypoint senza classe")
            } else {
                unclassified = 100.0
                surfaceComplete = null
                logger.log("SURF ", "Fondo NON classificabile (niente mappe, niente rete, niente cache): tutta la route UNKNOWN, Crr 0,012")
            }
            routeUnclassifiedPct = unclassified
            routeSurfaceKm = pipeline.remainingSegmentsFrom(0.0).let { segs ->
                val km = DoubleArray(Surface.entries.size)
                segs.forEach { km[it.surface.ordinal] += it.distanceM / 1000.0 }
                km.toList()
            }
            synchronized(lock) { ride?.let { it.routeUnclassifiedPct = unclassified; it.surfaceComplete = surfaceComplete } }
            updateForecast()
            // Our forecast at the start, set at the first tick, was still without the surfaces: the one with them (Gemini)
            resetStartPrediction()
            publishDebug()
        }
    }

    private data class Quad(val poly: String, val elev: String, val name: String, val dist: Double)

    /** Surface of the segment under the bike, from the Karoo's position along the route. */
    private suspend fun currentSurface(): Surface {
        if (!hasRoute || routeTotalDistM <= 0.0 || karooDistToDestM < 0.0) return Surface.UNKNOWN
        val pos = (routeTotalDistM - karooDistToDestM).coerceIn(0.0, routeTotalDistM)
        pipeline.locateAt(pos)
        return pipeline.currentSurface()
    }

    // ── Ticker ────────────────────────────────────────────────────────────

    private suspend fun ticker() {
        var lastMs = System.currentTimeMillis()
        var lastSaveMs = lastMs
        while (true) {
            delay(TICK_MS)
            val now = System.currentTimeMillis()
            val dt = ((now - lastMs) / 1000.0).coerceIn(1.0, 15.0)
            lastMs = now
            val riderAvg = riderPowerAverage()   // every tick, so the first sample of a ride averages only its own 5 s
            if (fitPair()?.id != coldFitPairId) refitCold()
            val simActive = simState.active()    // cached, re-read in the background
            val r = synchronized(lock) { ride }
            if (rideState is RideState.Recording && r != null) {
                if (simGuard.observe(simActive)) onSimRide()
                val v = speedMs; val g = gradePct
                // Long standstill seen from the speed, for riders with the auto-pause off
                if (v < RideRecord.MOVING_MS) {
                    if (stoppedSinceMs == 0L) stoppedSinceMs = now
                } else if (stoppedSinceMs > 0L) {
                    val stopMs = now - stoppedSinceMs
                    stoppedSinceMs = 0L
                    if (stopMs >= LONG_STOP_MS) askAfterStop("fermo ${stopMs / 60_000} min dal GPS")
                }
                val surface = currentSurface()
                synchronized(lock) {
                    r.tick(v, g, surface, dt, energy, temperatureC)
                    riderAvg?.let { w -> r.riderWh = (r.riderWh ?: 0.0) + w * dt / 3600.0 }
                    captureStreams(r)
                    // The cold of the day from the Karoo's sensor, once out of the warm garage, smoothed (Gemini, 6/12/2026)
                    val t = temperatureC
                    if (t != null && r.movingS >= RideRecord.COLD_AFTER_S) {
                        val ema = rideTempEma?.let { it + COLD_EMA * (t - it) } ?: t
                        rideTempEma = ema
                        r.sCold = coldFit.s(ema)
                    }
                }
                updateForecast()
                val f = forecast
                if (f != null && r.ourPredStartPct == null && r.distanceKm < 0.5) r.ourPredStartPct = f.arrivalPct
                maybeLowAlert(r, f)
                sampleLog.record(now, v, g, surface, distanceM, karooDistToDestM, karooAscentRemM, temperatureC, r, f?.arrivalPct,
                    riderAvg, cadenceRpm, if (liveFresh()) liveSoc else null)
                if (now - lastSaveMs >= SAVE_EVERY_MS) { lastSaveMs = now; saveCurrent() }
            } else {
                updateForecast()   // before the ride: the plan of the whole route from the start %
            }
            publishDebug()
        }
    }

    /**
     * Battery at arrival from the rest of the route (RangeForecast): the position
     * on the route is the Karoo's own (routeDistance − DISTANCE_TO_DESTINATION),
     * the whole route when it is not navigating yet. Without a route: null.
     */
    private suspend fun updateForecast() {
        if (!hasRoute) { forecast = null; return }
        val r = synchronized(lock) { ride }
        if (r == null) askRideSafeTemp()
        val total = routeTotalDistM
        // Before the ride the whole route: on a loop the Karoo at home sits on the route's end, and the plan was
        // "0.0 km, arrival 100 %" (Palù Redebus, 6/12/2026)
        val pos = if (r != null && total > 0.0 && karooDistToDestM >= 0.0) (total - karooDistToDestM).coerceIn(0.0, total) else 0.0
        val segments = pipeline.remainingSegmentsFrom(pos)
        val s = r?.sForecast() ?: coldFit.s(plannedTemp())
        val capacity = r?.capacityWh ?: prefs.plannedCapacityWh
        val nowPct = r?.estimatedPct() ?: planningPct.toDouble()
        forecast = RangeForecast.forecast(segments, energy, nowPct, capacity, s, prefs.alertThresholdPct,
            historyRelError, RangeForecast.whPerClimbM(r, s))
        if (r == null) forecast?.let { logPlan(it, s, capacity) }
    }

    private val planReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) {
            // Anyone can send it (it is exported for adb): only a plain id, at most 30 routes, a start between 0 and 100
            val id = i.getStringExtra("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,40}")) } ?: return
            val count = i.getIntExtra("count", 0).coerceIn(0, 30)
            val startPct = i.getIntExtra("start", 100).coerceIn(0, 100)
            // The temperature of the planned ride (KarooSim, from Open-Meteo, on the route open there) and its start
            val tempC = i.getFloatExtra("temp_c", Float.NaN).takeIf { !it.isNaN() && it in -40f..50f }?.toDouble()
            val now = System.currentTimeMillis()
            val startMs = i.getLongExtra("start_ms", 0L).takeIf { it > 0L } ?: now
            // For the route followed only a ride about to start: tomorrow's cold must not change today's (Gemini 3.9.A.2)
            if (tempC != null && kotlin.math.abs(startMs - now) <= PLANNED_NEAR_MS) {
                plannedTempC = tempC; plannedTempMs = now
                scope.launch { updateForecast(); publishDebug() }
            }
            // A new Forecast stops the one before: the two would write the same plan.txt
            planJob?.cancel()
            planJob = scope.launch(Dispatchers.IO) { planRoutes(id, count, startPct, startMs, tempC) }
        }
    }

    /**
     * KarooSim's Forecast of the recent routes (Andrea, 6/12/2026): for each route file `<id>_<n>.txt` in [PLAN_DIR]
     * (name, polyline, elevation: the Karoo's own route), the battery at arrival from [startPct], with the route's
     * surfaces and the s of the settings, as the field plans it before a ride. Report in `plan.txt`, written after
     * every route: `id=`, `total=`, `done=`, then `route=n|arrival %|± %|battery Wh|°C`.
     * Each route's cold is its own (Gemini 3.9.A.1): RideSafe's zone air at its [ColdModel.airPoint] at mid-ride
     * (from [startMs], at [PLAN_KMH]); KarooSim's [tempC], of the route open there, outside the zone.
     */
    private suspend fun planRoutes(id: String, count: Int, startPct: Int, startMs: Long, tempC: Double?) {
        val dir = java.io.File(getExternalFilesDir(null), PLAN_DIR).apply { mkdirs() }
        val out = java.io.File(dir, "plan.txt")
        val rows = ArrayList<String>()
        val temp = tempC
        val s = coldFit.s(temp)
        val capacity = prefs.plannedCapacityWh
        fun write(done: Int) = runCatching {
            val tmp = java.io.File(dir, "plan.tmp")
            // capacity=: the battery the rows are for, so KarooSim shows them with or without the PowerMore
            tmp.writeText("id=$id\ntotal=$count\ndone=$done\nstart=$startPct\ncapacity=${capacity.toInt()}\n" + (temp?.let { "temp=$it\n" } ?: "") +
                String.format(java.util.Locale.ROOT, "s=%.3f\n", s) + rows.joinToString("") { "$it\n" })
            tmp.renameTo(out)
        }
        write(0)
        for (n in 0 until count) {
            kotlin.coroutines.coroutineContext.ensureActive()
            val f = java.io.File(dir, "${id}_$n.txt")
            runCatching {
                val lines = f.readLines()
                val coords = PolylineDecoder.decodeLatLng(lines[1])
                val elevs = interpolateElevations(coords, PolylineDecoder.decodeDistanceElevation(lines[2]))
                val wps = coords.mapIndexed { k, c -> RouteWaypoint(c.first, c.second, elevs[k]) }
                val p = SegmentPipeline()
                p.setRoute(wps)
                surfaceClassifier.classify(wps)?.let { p.applySurfaces(it.surfaces, it.wayKeys) }
                val segs = p.remainingSegmentsFrom(0.0)
                val km = segs.sumOf { it.distanceM } / 1000.0
                val own = ColdModel.airPoint(wps)?.let { (la, lo, el) -> rideSafeTemp(la, lo, el, startMs + (km / 2 / PLAN_KMH * 3_600_000L).toLong()) }
                val t = own ?: temp
                val sr = coldFit.s(t)
                val f0 = RangeForecast.forecast(segs, energy, startPct.toDouble(), capacity, sr,
                    prefs.alertThresholdPct, historyRelError, RangeForecast.DEFAULT_WH_PER_CLIMB_M)
                rows += String.format(java.util.Locale.ROOT, "route=%d|%.1f|%.1f|%.0f|%s", n, f0.arrivalPct, f0.halfBandPct, f0.remainingWhMech * sr,
                    t?.let { String.format(java.util.Locale.ROOT, "%.1f", it) } ?: "")
                logger.log("PLAN ", String.format(java.util.Locale.ROOT, "KarooSim %d/%d '%s': arrivo %.0f %% ± %.0f da %d %%, s %.2f (%s)",
                    n + 1, count, lines[0].trim(), f0.arrivalPct, f0.halfBandPct, startPct, sr,
                    t?.let { "%.0f °C".format(it) + if (own != null) " RideSafe" else " KarooSim" } ?: "senza temperatura"))
            }.onFailure { logger.logError("PLAN ", "KarooSim: percorso $n non letto", it) }
            f.delete()
            write(n + 1)
        }
    }

    /** The planned temperature while it is fresh ([PLANNED_TEMP_VALID_MS]): an old Forecast says nothing of today. */
    private fun plannedTemp(): Double? = plannedTempC?.takeIf { System.currentTimeMillis() - plannedTempMs < PLANNED_TEMP_VALID_MS }
        ?: rideSafeTempC?.takeIf { System.currentTimeMillis() - rideSafeTempMs < RIDESAFE_TEMP_EVERY_MS * 2 }

    /**
     * Before a ride, RideSafe's air in an hour at the middle of the route followed, at its mean height (Andrea,
     * 6/12/2026): the Karoo's own sensor reads the house. Asked again every [RIDESAFE_TEMP_EVERY_MS], and at a new
     * route. Nothing without RideSafe or outside its zone: then the settings' s, as before.
     */
    private suspend fun askRideSafeTemp() {
        val now = System.currentTimeMillis()
        if (now - rideSafeTempMs < RIDESAFE_TEMP_EVERY_MS) return
        rideSafeTempMs = now
        val (lat, lon, ele) = routeMid ?: return
        val t = rideSafeTemp(lat, lon, ele, now + 3_600_000L)
        if (t != rideSafeTempC) logger.log("COLD ", "Temperatura da RideSafe per '$routeName': ${t?.let { "%.1f °C".format(it) } ?: "nessuna (fuori zona o senza meteo)"}")
        rideSafeTempC = t
    }

    /** RideSafe's zone air at a point and height, at [atMs]; null without RideSafe or outside its zone. On IO (Gemini 3.9.B.3). */
    private suspend fun rideSafeTemp(lat: Double, lon: Double, ele: Double, atMs: Long): Double? = withContext(Dispatchers.IO) {
        val uri = android.net.Uri.parse(String.format(java.util.Locale.ROOT,
            "content://com.anpaiss.ridesafe.weather/temp?lat=%.5f&lon=%.5f&ele=%.0f&t=%d", lat, lon, ele, atMs / 1000))
        runCatching { contentResolver.query(uri, null, null, null, null)?.use { c -> if (c.moveToFirst()) c.getDouble(0) else null } }
            .onFailure { logger.log("COLD ", "RideSafe non risponde: ${it.message}") }.getOrNull()
    }

    /** The last plan written ([logPlan]): the same one is not written again at every update. */
    private var lastPlanLog = ""

    /**
     * Before the ride, the forecast for the whole route, in the log: KarooSim's Forecast reads the last one
     * ("[PLAN ] 'name': ...", Andrea 6/12/2026), with the route's own surfaces, as the field shows it.
     */
    private fun logPlan(f: RangeForecast.Result, s: Double, capacity: Double) {
        val line = String.format(java.util.Locale.ROOT, "'%s': partenza %.0f %% → arrivo %.0f %% ± %.0f, %.1f km, D+ %.0f m, " +
            "%.0f Wh mecc × s %.2f = %.0f Wh di %.0f, %s", routeName, f.nowPct, f.arrivalPct, f.halfBandPct, f.remainingKm,
            f.remainingAscentM, f.remainingWhMech, s, f.remainingWhMech * s, capacity,
            plannedTemp()?.let { String.format(java.util.Locale.ROOT, "%.0f °C", it) } ?: "senza temperatura")
        if (line == lastPlanLog) return
        lastPlanLog = line
        logger.log("PLAN ", line)
    }

    /** One in-ride alert per ride when the predicted arrival drops below the threshold of the settings. */
    private fun maybeLowAlert(r: RideRecord, f: RangeForecast.Result?) {
        if (f == null || lowAlertShown || r.distanceKm < LOW_ALERT_MIN_KM) return
        val threshold = prefs.alertThresholdPct
        if (f.arrivalPct >= threshold) return
        lowAlertShown = true
        val pct = Math.round(f.arrivalPct).toInt()
        logger.log("ALERT", "Arrivo previsto $pct % sotto la soglia $threshold % a ${"%.1f".format(r.distanceKm)} km")
        runCatching {
            karooSystem.dispatch(InRideAlert("bosch-range-low", R.drawable.ic_launcher,
                getString(R.string.alert_low_title, pct), getString(R.string.alert_low_text, threshold), 10_000L,
                R.color.alert_bg, R.color.alert_text))
            playPopupSound()
        }.onFailure { logger.logError("ALERT", "Avviso sotto soglia fallito", it) }
    }

    private fun captureStreams(r: RideRecord) {
        if (distanceM >= 0.0) r.distanceM = distanceM
        if (ascentM >= 0.0) r.ascentM = ascentM
        if (descentM >= 0.0) r.descentM = descentM
    }

    /**
     * The ride is simulated (at the start or as soon as KarooSim turns on): one log line, the
     * open-ride file deleted and no longer written, so neither [finish] nor a restart puts it in the history.
     */
    private fun onSimRide() {
        logger.log("SIM  ", SimState.LOG_LINE)
        sampleLog.note(System.currentTimeMillis(), "sim=1 ${SimState.LOG_LINE}")
        runCatching { history.clearCurrent() }
    }

    private fun saveCurrent() {
        if (!simGuard.learning) return
        val r = synchronized(lock) { ride } ?: return
        runCatching { history.saveCurrent(r) }.onFailure { logger.logError("RIDE ", "Salvataggio giro aperto fallito", it) }
    }

    /** The debug field reads this; cheap enough to call on every tick and event. */
    private fun publishDebug() {
        val r = synchronized(lock) { ride }
        val (nRides, nValid, nComparable) = historyCounts
        val f = forecast
        val base = DebugState(enabled = prefs.enabled, sUsed = prefs.sCoefficient, capacityWh = synchronized(lock) { ride?.capacityWh } ?: prefs.plannedCapacityWh,
            hasRoute = hasRoute, routeKm = routeTotalDistM / 1000.0, routeAscentM = routeAscentM,
            karooDistToDestKm = if (karooDistToDestM >= 0) karooDistToDestM / 1000.0 else -1.0, karooAscentRemM = karooAscentRemM,
            routeUnclassifiedPct = routeUnclassifiedPct, surfaceComplete = surfaceComplete, routeSurfaceKm = routeSurfaceKm,
            arrivalPct = f?.arrivalPct, halfBandPct = f?.halfBandPct ?: 0.0, marginPct = f?.marginPct ?: 0.0,
            extraClimbM = f?.extraClimbM ?: 0.0, remainingKm = f?.remainingKm ?: 0.0, remainingAscentM = f?.remainingAscentM ?: 0.0,
            thresholdPct = prefs.alertThresholdPct, planningPct = planningPct,
            liveSoc = if (liveFresh()) liveSoc else -1, bikeConnected = bikeConnected,
            historyRides = nRides, historyValid = nValid, historyComparable = nComparable, units = com.anpaiss.bettereta.Units.flow.value)
        val lastUpdate = r?.manualUpdates?.lastOrNull()
        debugState.value = if (r == null) base else base.copy(
            rideOpen = true, startPct = r.startPct, startAssumed = r.startAssumed, condition = r.condition,
            estimatedPct = r.estimatedPct(), whMech = r.whMech, whEstimated = r.whEstimated, sUsed = r.sForecast(), capacityWh = r.capacityWh,
            sToday = r.sToday(), sTodayWeight = r.sTodayWeight(),
            manualUpdates = r.manualUpdates.size,
            lastUpdateKm = lastUpdate?.distanceKm ?: -1.0, lastUpdatePct = lastUpdate?.enteredPct ?: -1,
            lastUpdateAgeMin = lastUpdate?.let { ((System.currentTimeMillis() - it.timeMs) / 60_000L).toInt() } ?: -1,
            distanceKm = r.distanceKm, ascentKarooM = r.ascentM, movingS = r.movingS, temperatureC = r.temperatureC,
            routeUnclassifiedPct = r.routeUnclassifiedPct, surfaceComplete = r.surfaceComplete,
            flowShotStart = r.flowShotStartMs != 0L, flowShotMid = r.flowShotMidMs != 0L, flowShotEnd = r.flowShotEndMs != 0L)
    }

    /** Snapshot for the app screen. */
    fun openRideSummary(): String? {
        val r = synchronized(lock) { ride } ?: return null
        val u = com.anpaiss.bettereta.Units
        return "Open ride: ${u.km1(r.distanceKm * 1000.0)}, D+ ${u.elevation(r.ascentIntegratedM)}, " +
            "${"%.0f".format(r.whEstimated)} Wh estimated, now ${"%.0f".format(r.estimatedPct())} % (start ${r.startPct} %)" +
            (forecast?.let { ", arrival ${"%.0f".format(it.arrivalPct)} ± ${"%.0f".format(it.halfBandPct)} %" } ?: ", no route")
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(planReceiver) }
        startPopupJob?.cancel()
        tickerJob?.cancel()
        consumerIds.forEach { karooSystem.removeConsumer(it) }
        popup.hide()
        saveCurrent()
        simState.stop()
        scope.cancel()
        karooSystem.disconnect()
        instance = null
        logger.log("SYS  ", "Estensione fermata")
        super.onDestroy()
    }
}
