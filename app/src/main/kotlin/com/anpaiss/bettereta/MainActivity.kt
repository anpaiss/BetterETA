package com.anpaiss.bettereta

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Schermata informativa dell'estensione.
 * Mostra anche il modello velocità appreso (sezione INFO), letto dallo
 * snapshot salvato nelle SharedPreferences a ogni pausa/stop dell'uscita
 * — quindi "ultimo noto", non in tempo reale.
 */
class MainActivity : AppCompatActivity() {


    private lateinit var prefs: Prefs
    private val styleValues = EtaStyle.values()
    private val styleLabels = styleValues.map { it.label }

    private companion object {
        // Promotion criterion for the shadow physics fallback, fixed before any
        // data was looked at. Mirrored in the README.
        /** Fresh install: the automatic import finds no storage permission and the app has to say what to do. */
        const val HISTORY_NO_STORAGE = "Ride history: your past rides can't be imported, the storage permission is missing. " +
            "Tap ALLOW READING OFFLINE MAPS above, then IMPORT RIDE HISTORY NOW (the import also retries by itself at the next start)."
        /** The past rides hold positions: they are read only with Location on. */
        const val HISTORY_NO_LOCATION = "Ride history: turn on \"Use my location\" at the top first."
        const val PROMOTE_MIN_RIDES   = 5
        const val PROMOTE_MIN_GAIN_PP = 2.0
        const val PROMOTE_MAX_LOSS_PP = 3
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        bindLocationConsent()
        bindStyleSpinner()
        bindWayHomeSpinners()
        val monthValues = listOf(3, 6, 12, 24, 0)
        val spMonths = findViewById<Spinner>(R.id.sp_history_months)
        spMonths.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("last 3 months", "last 6 months", "last 12 months", "last 24 months", "all rides"))
        spMonths.setSelection(monthValues.indexOf(prefs.historyMonths).coerceAtLeast(0), false)
        spMonths.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                prefs.historyMonths = monthValues[position]
                renderHistoryStatus()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        // Distruttivo: conferma esplicita, un tocco accidentale non deve azzerare il modello
        findViewById<Button>(R.id.btn_rebuild_history).setOnClickListener {
            val ext = BetterEtaExtension.instance
            if (ext == null) {
                findViewById<TextView>(R.id.tv_history_status).text = "Ride history: extension not running"
                return@setOnClickListener
            }
            // The rebuild clears the table, then the import would not run: nothing left
            if (!prefs.locationConsent) {
                findViewById<TextView>(R.id.tv_history_status).text = HISTORY_NO_LOCATION
                return@setOnClickListener
            }
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Rebuild model from history?")
                .setMessage("This clears the learned speed model and the per-way memory, then replays the rides in the chosen window. Needed only after changing the window or to undo polluted data.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Rebuild") { _, _ ->
                    ext.requestHistoryRebuild()
                    findViewById<TextView>(R.id.tv_history_status).text = "Ride history: rebuilding the model from history, see the log (HIST)"
                }
                .show()
        }
        // "Last ride: don't count it": puts back the photo taken before the first ride of that day
        findViewById<Button>(R.id.btn_forget_last_ride).setOnClickListener {
            val ext = BetterEtaExtension.instance ?: return@setOnClickListener
            val starts = ext.lastRideStarts()
            if (starts.isEmpty()) return@setOnClickListener
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Don't count the ride of ${lastRideLabel(starts)}?")
                .setMessage("The speed model, the per-way memory and the comparison history go back to how they were before that ride, and its FIT file will never be imported. This cannot be undone.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Don't count it") { _, _ ->
                    // Files and the model reloaded: not on the main thread (Gemini 13.A.5)
                    val status = findViewById<TextView>(R.id.tv_history_status)
                    status.text = "Ride history: working…"
                    Thread {
                        val r = ext.excludeLastRide()
                        runOnUiThread { if (!isDestroyed) { status.text = "Ride history: $r"; renderLastRide() } }
                    }.start()
                }
                .show()
        }
        findViewById<Button>(R.id.btn_import_history).setOnClickListener {
            val ext = BetterEtaExtension.instance
            if (ext == null) {
                findViewById<TextView>(R.id.tv_history_status).text = "Ride history: extension not running"
            } else if (!storageGranted()) {
                findViewById<TextView>(R.id.tv_history_status).text = HISTORY_NO_STORAGE
            } else if (!prefs.locationConsent) {
                findViewById<TextView>(R.id.tv_history_status).text = HISTORY_NO_LOCATION
            } else {
                ext.requestHistoryImport()
                findViewById<TextView>(R.id.tv_history_status).text = "Ride history: import started, see the log (HIST)"
            }
        }
        findViewById<Button>(R.id.btn_grant_storage).setOnClickListener {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
        findViewById<Button>(R.id.btn_grant_overlay).setOnClickListener {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        findViewById<Button>(R.id.btn_field_preview).setOnClickListener {
            startActivity(Intent(this, FieldPreviewActivity::class.java))
        }
        // The real popups with sample content and callbacks that do nothing: SET and DISMISS only close them
        fun testPopup(buttonId: Int, show: (BetterEtaLogger) -> Unit) = findViewById<Button>(buttonId).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                findViewById<TextView>(R.id.tv_overlay_status).text = "Overlay permission: NOT granted (tap the button above first)"
                return@setOnClickListener
            }
            val logger = BetterEtaLogger.shared ?: BetterEtaLogger(this, announce = false)
            window.decorView.postDelayed({ show(logger) }, 3_000L)
        }
        // One of each for the screen, closed with it: a new one at each tap left its receiver behind (Gemini 13.A.4)
        testPopup(R.id.btn_test_popup_mta) { logger ->
            (testMta ?: MtaPopupController(applicationContext, logger, onSet = { _, _ -> }, onDismiss = {}).also { testMta = it }).show(17, 30)
        }
        testPopup(R.id.btn_test_popup_plan) { logger ->
            (testPlan ?: PlanPopupController(applicationContext, logger).also { testPlan = it })
                .show("2:47", "Sample route (test)", listOf(Units.km1(33_500.0), Units.elevation(1235.0) + " D+", "± 9 min"))
        }
    }

    /** "Use my location": on stores the consent and its time; off takes it back and deletes what came from the position. */
    private fun bindLocationConsent() {
        val sw = findViewById<Switch>(R.id.sw_location_consent)
        val status = findViewById<TextView>(R.id.tv_location_status)
        sw.isChecked = prefs.locationConsent
        status.text = locationStatus()
        sw.setOnCheckedChangeListener { _, on ->
            if (on == prefs.locationConsent) return@setOnCheckedChangeListener
            if (on) {
                prefs.locationConsentAtMs = System.currentTimeMillis()
                prefs.locationConsent = true
                status.text = locationStatus()
                Toast.makeText(this, "Location on: BetterETA uses your position from now on", Toast.LENGTH_SHORT).show()
                // The automatic import at start was skipped without consent: now it can learn from past rides
                BetterEtaExtension.instance?.requestHistoryImport()
                return@setOnCheckedChangeListener
            }
            // Off deletes what was learned from the position: ask first. The consent stays on until confirmed,
            // so putting the switch back on comes through here as on == consent and does nothing.
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Turn off location?")
                .setMessage("BetterETA will stop using your position and delete what it learned from it:\n\n" +
                    "• what it learned about your speed on each road\n" +
                    "• the road surfaces saved around your routes\n" +
                    "• the copies of the routes you loaded\n" +
                    "• the ride logs\n" +
                    "• your last position\n" +
                    "• the copy that lets you undo your last ride (\"don't count it\")\n\n" +
                    "Your speed table (km/h per gradient and surface, no places in it), the ETA vs Karoo history " +
                    "and the settings are kept.\n\n" +
                    "This cannot be undone.")
                .setPositiveButton("Turn off and delete") { _, _ -> turnLocationOff(sw, status) }
                .setNegativeButton("Keep it on") { _, _ -> sw.isChecked = true }
                .setOnCancelListener { sw.isChecked = true }
                .show()
        }
    }

    /** Confirmed: consent off at once, then what came from the position deleted off the main thread. */
    private fun turnLocationOff(sw: Switch, status: TextView) {
        // Off first: the extension reads it live and stops using the position at once
        prefs.locationConsent = false
        prefs.locationConsentAtMs = 0L
        sw.isEnabled = false
        status.text = "Location off: deleting what was saved…"
        Thread {
            val ext = BetterEtaExtension.instance
            if (ext != null) ext.forgetLocationData() else BetterEtaExtension.deleteLocationFiles(applicationContext)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                sw.isEnabled = true
                status.text = locationStatus()
                renderLastRide()
                Toast.makeText(this, "Location off. Deleted: your speeds on each road, road surfaces, route copies and ride logs", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun locationStatus(): String =
        if (prefs.locationConsent) "On since " + java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date(prefs.locationConsentAtMs))
        else "Off: BetterETA does not use your position and the fields show \"Location off\"."

    // Stesso pattern del selettore stile di AxsRatio: i campi si ridisegnano
    // da soli via Prefs.styleFlow(), qui basta salvare la scelta.
    private fun bindWayHomeSpinners() {
        val spLimit = findViewById<Spinner>(R.id.sp_way_home_limit)
        spLimit.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("limit: civil dusk (still some light)", "limit: sunset"))
        spLimit.setSelection(if (prefs.wayHomeLimitSunset) 1 else 0, false)
        spLimit.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                prefs.wayHomeLimitSunset = position == 1
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        val marginValues = listOf(0, 10, 20, 30, 45, 60)
        val spMargin = findViewById<Spinner>(R.id.sp_way_home_margin)
        spMargin.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            marginValues.map { if (it == 0) "home right at the limit" else "home $it min before the limit" })
        spMargin.setSelection(marginValues.indexOf(prefs.wayHomeMarginMin).coerceAtLeast(0), false)
        spMargin.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                prefs.wayHomeMarginMin = marginValues[position]
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun bindStyleSpinner() {
        val sp = findViewById<Spinner>(R.id.sp_style)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, styleLabels)
        sp.setSelection(prefs.tileStyle.ordinal, false)
        renderStylePreview(prefs.tileStyle)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val newStyle = styleValues[position]
                if (prefs.tileStyle != newStyle) prefs.tileStyle = newStyle
                renderStylePreview(newStyle)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    /**
     * Anteprima dello stile: un campo singolo (senza stato, come ETA/REM) e il
     * delta "pace vs plan" nei quattro stati, con gli stessi colori dei campi
     * reali (EtaStyle.colorsFor).
     */
    private fun renderStylePreview(style: EtaStyle) {
        val container = findViewById<LinearLayout>(R.id.style_preview)
        container.removeAllViews()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        if (style.isPanel) { container.addView(panelPreview(style)); return }

        fun tile(c: FieldColors, caption: String, big: String, bigColor: Int) =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), dp(8))
                if (c.bgRes != null) setBackgroundResource(c.bgRes) else setBackgroundColor(c.bgColor ?: 0)
                addView(TextView(this@MainActivity).apply {
                    text = caption; textSize = 8f; setTextColor(c.label); maxLines = 1
                })
                addView(TextView(this@MainActivity).apply {
                    text = big; textSize = 13f; setTextColor(bigColor); maxLines = 1
                    setTypeface(typeface, Typeface.BOLD)
                })
            }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            .apply { setMargins(dp(2), 0, dp(2), 0) }

        val single = style.colorsFor(null)
        row.addView(tile(single, "ETA", "17:42", single.value), lp)
        val paces = listOf(
            Triple(Pace.EARLY, "EARLY", "-2m"),
            Triple(Pace.ON_PACE, "ON PACE", "+0m"),
            Triple(Pace.LATE, "LATE", "+3m"),
            Triple(Pace.UNKNOWN, "NO DATA", "--"),
        )
        for ((pace, caption, txt) in paces) {
            val c = style.colorsFor(pace)
            row.addView(tile(c, caption, txt, c.delta), lp)
        }
        container.addView(row)
    }

    /**
     * The panels' preview: the ETA field as on the Karoo (478x200 px, the sample ride: arrival, time and distance
     * to go, the route done), drawn by the same code and scaled to the screen.
     */
    private fun panelPreview(style: EtaStyle): View {
        val w = 478; val h = 200
        val s = EtaState.sample()
        val eta = android.text.format.DateFormat.getTimeFormat(this)
            .format(java.util.Date(System.currentTimeMillis() + s.remainingSeconds * 1000L))
        val data = EtaPanelData("ETA", eta, "00:00", listOf("TO GO" to EtaPanel.hm(s.remainingSeconds), "DIST" to Units.km1(s.remainingDistanceM)),
            EtaPanel.progress(s))
        val night = com.anpaiss.karoopanels.PanelTheme.isNight(resources.configuration)
        val host = FrameLayout(this)
        val page = FrameLayout(this)
        // the application's context: AppCompat would turn the ImageView into one RemoteViews refuse
        page.addView(EtaPanel.field(applicationContext, w, h, style, night, data).apply(applicationContext, page),
            FrameLayout.LayoutParams(w, h))
        host.addView(page, FrameLayout.LayoutParams(w, h))
        host.post {
            if (host.width <= 0) return@post
            val scale = host.width.toFloat() / w
            host.layoutParams = host.layoutParams.apply { height = (h * scale).toInt() }
            page.pivotX = 0f; page.pivotY = 0f; page.scaleX = scale; page.scaleY = scale
        }
        return host
    }

    // onResume così i dati si aggiornano riaprendo la schermata dopo un'uscita.
    private var testMta: MtaPopupController? = null
    private var testPlan: PlanPopupController? = null

    override fun onDestroy() {
        testMta?.close(); testMta = null
        testPlan?.close(); testPlan = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        bindLearnProfiles()   // profiles seen since the last visit
        renderModel()
        renderResults()
        findViewById<TextView>(R.id.tv_overlay_status).text =
            "Overlay permission: " + if (Settings.canDrawOverlays(this)) "granted" else "NOT granted"
        renderStorageStatus()
        renderHistoryStatus()
    }

    /** One box per ride profile seen on the Karoo: ticked = BetterETA learns from its rides (issue #1). */
    private fun bindLearnProfiles() {
        val box = findViewById<android.widget.LinearLayout>(R.id.ll_learn_profiles)
        box.removeAllViews()
        val seen = prefs.seenProfiles
        if (seen.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No ride profile seen yet: open one on the Karoo and it shows here."
                setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            })
            return
        }
        val indoor = prefs.indoorProfiles
        for ((id, name) in seen.entries.sortedBy { it.value.lowercase() }) {
            box.addView(android.widget.CheckBox(this).apply {
                if (id in indoor) {   // no GPS indoors: never learned from, nothing to choose
                    text = "$name (indoor)"; isChecked = false; isEnabled = false
                    setTextColor(0xFF888888.toInt()); textSize = 15f
                    return@apply
                }
                text = name
                setTextColor(0xFFFFFFFF.toInt()); textSize = 15f
                isChecked = id !in prefs.noLearnProfiles
                setOnCheckedChangeListener { _, on ->
                    prefs.noLearnProfiles = if (on) prefs.noLearnProfiles - id else prefs.noLearnProfiles + id
                }
            })
        }
    }

    private fun renderHistoryStatus() {
        val ext = BetterEtaExtension.instance
        val tv = findViewById<TextView>(R.id.tv_history_status)
        tv.text = if (ext == null) "Ride history: extension not running" else if (!storageGranted()) HISTORY_NO_STORAGE else {
            val all = ext.fitFiles().size
            val done = ext.importedFits().size
            "Ride history: $all FIT files in the chosen window, $done examined so far (rides under ${Units.km1(10_000.0)} are skipped)"
        }
        renderLastRide()
    }

    private fun storageGranted(): Boolean =
        checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** "14/10 10:33 + 1 more recording": the rides the button would undo. */
    private fun lastRideLabel(starts: List<Long>): String {
        val fmt = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault())
        return fmt.format(java.util.Date(starts.first())) +
            if (starts.size > 1) " + ${starts.size - 1} more recording${if (starts.size > 2) "s" else ""}" else ""
    }

    private fun renderLastRide() {
        val btn = findViewById<Button>(R.id.btn_forget_last_ride)
        val starts = BetterEtaExtension.instance?.lastRideStarts().orEmpty()
        btn.isEnabled = starts.isNotEmpty()
        btn.text = if (starts.isEmpty()) "Last ride: nothing to undo" else "Last ride ${lastRideLabel(starts)}: don't count it"
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        renderStorageStatus()
        renderHistoryStatus()
    }

    /**
     * Stato delle mappe offline con una lettura di prova: apre ogni file .map e
     * legge un tile al centro della sua area. Dice subito se permesso, file e
     * libreria funzionano, senza aspettare una route (log SURF nel file).
     */
    private fun renderStorageStatus() {
        val tv = findViewById<TextView>(R.id.tv_storage_status)
        val granted = checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) { tv.text = "Offline maps: storage permission NOT granted (tap the button)"; return }
        val dir  = java.io.File(android.os.Environment.getExternalStorageDirectory(), "offline/maps")
        val maps = dir.listFiles { f -> f.name.endsWith(".map") }?.sortedBy { it.name }.orEmpty()
        if (maps.isEmpty()) { tv.text = "Offline maps: none found in ${dir.absolutePath}"; return }
        tv.text = "Offline maps: ${maps.joinToString { it.name }} — probing…"
        Thread {
            val logger = BetterEtaLogger.shared ?: BetterEtaLogger(this, announce = false)
            val lines = maps.map { f ->
                runCatching {
                    val reader = org.mapsforge.map.reader.MapFile(f)
                    try {
                        val bb = reader.boundingBox()
                        // Punto di prova: l'ultimo fix GPS se dentro la mappa, altrimenti il
                        // centro dell'area (che per l'Italia cade in mare: zero way è normale)
                        val fixLat = prefs.lastFixLat; val fixLon = prefs.lastFixLon
                        val useFix = fixLat != 0.0 && bb.contains(fixLat, fixLon)
                        val cLat = if (useFix) fixLat else (bb.minLatitude + bb.maxLatitude) / 2
                        val cLon = if (useFix) fixLon else (bb.minLongitude + bb.maxLongitude) / 2
                        val src = MapsforgeSurfaceSource(this, logger, dir)
                        val fetch = src.fetchWays(listOf(listOf(cLat to cLon)))
                        val msg = "${f.name}: %.1f MB, ${fetch?.ways?.size ?: 0} highway ways [${fetch?.classCounts() ?: "-"}] in the tile at %.4f,%.4f (%s, ${fetch?.millis ?: 0} ms); tags: ${fetch?.tagKeys?.joinToString(" ") ?: "-"}"
                            .format(f.length() / 1e6, cLat, cLon, if (useFix) "last GPS fix" else "map center")
                        logger.log("SURF ", "Prova mappe offline — $msg")
                        msg
                    } finally { reader.close() }
                }.getOrElse { e ->
                    logger.logError("SURF ", "Prova mappe offline fallita su ${f.name}", e)
                    "${f.name}: ERROR ${e::class.simpleName}: ${e.message}"
                }
            }
            runOnUiThread { if (!isDestroyed) tv.text = "Offline maps:" + (10).toChar() + lines.joinToString((10).toChar().toString()) }
        }.start()
    }

    /** Storico confronto ETA vs Karoo: media in testa, poi le ultime uscite. */
    private fun renderResults() {
        val tvAvg  = findViewById<TextView>(R.id.tv_results_avg)
        val tvPhys = findViewById<TextView>(R.id.tv_results_physics)
        val tvList = findViewById<TextView>(R.id.tv_results_list)

        val prefs   = getSharedPreferences(BetterEtaExtension.RESULTS_PREFS, Context.MODE_PRIVATE)
        val raw     = prefs.getString(BetterEtaExtension.RESULTS_KEY, "").orEmpty()
        val entries = EtaResult.parseHistory(raw)

        // Parsing drops corrupt entries (see EtaResult.MAX_SANE_ERR_PCT); make
        // the cleanup permanent so they never come back.
        val cleaned = EtaResult.encodeHistory(entries)
        if (cleaned != raw) {
            prefs.edit().putString(BetterEtaExtension.RESULTS_KEY, cleaned).apply()
        }

        if (entries.isEmpty()) {
            tvAvg.text  = "No data yet"
            tvAvg.setTextColor(Color.parseColor("#666666"))
            tvPhys.text = ""
            tvList.text = ""
            return
        }

        val avg = entries.sumOf { it.diffPct }.toDouble() / entries.size
        tvAvg.text = "Avg: %.1f%% %s than Karoo ETA".format(
            kotlin.math.abs(avg), if (avg >= 0) "better" else "worse")
        // Rosso della palette condivisa (AxsRatio zoneAccent) al posto del RED puro
        tvAvg.setTextColor(if (avg >= 0) Color.parseColor("#4CAF50") else Color.parseColor("#F44336"))

        // Shadow physics fallback, judged on the same rides. Shown with the
        // promotion criterion applied (>= PROMOTE_MIN_RIDES rides, mean gain
        // >= PROMOTE_MIN_GAIN_PP, never worse than PROMOTE_MAX_LOSS_PP on one).
        val gains = entries.mapNotNull { it.physicsGainPct }
        if (gains.isEmpty()) {
            tvPhys.text = "Physics model (shadow): no data yet"
            tvPhys.setTextColor(Color.parseColor("#666666"))
        } else {
            val mean  = gains.average()
            val worst = gains.min()
            val ready = gains.size >= PROMOTE_MIN_RIDES && mean >= PROMOTE_MIN_GAIN_PP && worst >= -PROMOTE_MAX_LOSS_PP
            tvPhys.text = "Physics model (shadow): %+.1f pp vs buckets, worst %+d, %d ride%s%s".format(
                mean, worst, gains.size, if (gains.size == 1) "" else "s",
                if (ready) " — ready to promote" else "")
            tvPhys.setTextColor(Color.parseColor(if (ready) "#4CAF50" else "#888888"))
        }

        tvList.text = entries.joinToString("\n") { r ->
            val phys = r.physicsGainPct?.let { "  phys %+d".format(it) } ?: ""
            "%s  %s%d%%%s".format(r.date, if (r.diffPct >= 0) "+" else "", r.diffPct, phys)
        }
    }

    private fun renderModel() {
        // Stessi nomi usati da BetterEtaExtension.saveModel()
        val prefs = getSharedPreferences("better_eta_model", Context.MODE_PRIVATE)

        // Prefs ancora a cinque bucket (prima del primo salvataggio dopo l'update):
        // stessa migrazione del modello, così le etichette restano giuste
        val saved = prefs.getInt("bucket_layout", 5)
        fun emas(prefix: String)   = AdaptiveSpeedModel.migrateLegacy((0 until saved).map { prefs.getFloat("${prefix}${it}_ema", 0f) })
        fun counts(prefix: String) = AdaptiveSpeedModel.migrateLegacyCounts((0 until saved).map { prefs.getInt("${prefix}${it}_cnt", 0) })
        // Colonne: globale + i quattro fondi (stessi prefissi di BetterEtaExtension.saveModel)
        val columns = listOf("all" to "b", "paved" to "p", "gravel" to "u", "trail" to "t", "gnarly" to "g")
        val table = findViewById<android.widget.TableLayout>(R.id.table_model)
        table.removeAllViews()
        val d = resources.displayMetrics.density
        fun cell(text: String, color: Int, size: Float, bold: Boolean = false) = TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color); gravity = Gravity.CENTER
            setPadding((1 * d).toInt(), (3 * d).toInt(), (1 * d).toInt(), (3 * d).toInt())
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        val grey = Color.parseColor("#888888"); val accent = Color.parseColor("#FF5823"); val white = Color.WHITE
        table.addView(android.widget.TableRow(this).apply {
            addView(cell(Units.speedUnit(), grey, 10f))
            for ((name, _) in columns) addView(cell(name, grey, 10f, bold = true))
        })
        val allEmas = columns.map { emas(it.second) }
        val allCounts = columns.map { counts(it.second) }
        val shortLabels = listOf("Desc", "Gentle", "Flat", "Climb", "Steep", "Wall", "Wall+")
        shortLabels.forEachIndexed { i, label ->
            table.addView(android.widget.TableRow(this).apply {
                addView(cell(label, white, 11f))
                columns.indices.forEach { c ->
                    val n = allCounts[c].getOrElse(i) { 0 }
                    val v = Units.speed(allEmas[c].getOrElse(i) { 0f }.toDouble())
                    val nStr = when { n == 0 -> "-"; n >= 1000 -> "${n / 1000}k"; else -> "$n" }
                    addView(cell(if (n == 0) "-" else ("%.1f".format(v) + (10).toChar() + nStr), if (n > 0) accent else grey, 12f))
                }
            })
        }

        val overallSamples = prefs.getInt("overall_samples", 0)
        val overallEma     = prefs.getFloat("overall_ema", 0f)
        findViewById<TextView>(R.id.tv_model_overall).text = if (overallSamples > 0)
            "Overall: %.1f %s (%d samples)".format(Units.speed(overallEma.toDouble()), Units.speedUnit(), overallSamples)
            else "No data yet"

        // Physics model (shadow): learned effective power in the assisted and
        // unassisted regimes. Same keys as BetterEtaExtension.saveModel().
        val pLow  = prefs.getFloat("phys_low_ema", 0f)
        val nLow  = prefs.getInt("phys_low_cnt", 0)
        val pHigh = prefs.getFloat("phys_high_ema", 0f)
        val nHigh = prefs.getInt("phys_high_cnt", 0)
        val mass  = prefs.getFloat("phys_mass", 0f)
        findViewById<TextView>(R.id.tv_model_physics).text = if (nLow + nHigh > 0)
            "Physics (shadow): %.0f W <%s (%d) · %.0f W ≥%s (%d) · %.0f kg"
                .format(pLow, if (Units.imperialDistance) "15 mph" else "24 km/h", nLow, pHigh, if (Units.imperialDistance) "15 mph" else "24 km/h", nHigh, mass)
            else "Physics (shadow): no data yet"
    }
}
