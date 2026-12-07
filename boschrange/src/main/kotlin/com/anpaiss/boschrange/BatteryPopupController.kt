package com.anpaiss.boschrange

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.anpaiss.karooswitches.popupturn.PopupTurn

/**
 * Overlay popup "Battery at start? / now? / at arrival?": one wheel 0..100 in
 * steps of 1 %, an optional DRY / WET / MUD row (the condition, recorded only)
 * and SET / SKIP; with the tyres on and more than one pair saved, a row with the
 * mounted pair that a tap moves to the next one; for a PowerMore owner a PowerMore ON / OFF row. Same mechanism as the MTA popup of BetterETA: upper band of
 * the screen, NOT_FOCUSABLE so touches outside go to the ride app; after
 * AUTO_DISMISS_MS the request's onTimeout runs (= onSkip unless given).
 * One popup at a time with the other extensions ([PopupTurn]): while another one
 * is on screen it waits as long as needed; [onShown] (the sound) and the timeout
 * start when it is really shown.
 */
class BatteryPopupController(
    private val context: Context,
    private val logger: BoschRangeLogger,
    private val onShown: () -> Unit = {},
) {
    class Request(
        val title: String,
        val initialPct: Int?,               // null = no % picker: the bike gives the %, only the choices below
        val condition: Condition?,          // null = no condition row
        val onSet: (pct: Int, condition: Condition?) -> Unit,
        val onSkip: () -> Unit,
        val onTimeout: () -> Unit = onSkip,   // the start popup takes the timeout as a confirmation
        val reminder: String? = null,          // extra row "<reminder> [DONE]"; DONE closes the popup only when it asks nothing else
        val onReminderDone: () -> Unit = {},
        val tyres: List<Pair<String, String>> = emptyList(),   // (pair id, label); empty = no tyre row
        val tyreId: String? = null,
        val onTyre: (String) -> Unit = {},                      // a tap on the row: the new mounted pair
        val powerMore: Boolean? = null,                         // null = no PowerMore row
        val onPowerMore: (Boolean) -> Unit = {},                // a tap on the row: mounted or not
        val mustTouch: Boolean = false,                         // SET only after the bar or −/+ moved: "-- %" until then
        val showMs: Long = AUTO_DISMISS_MS,                     // on screen at most this long
    )

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var currentView: View? = null
    private val turn = PopupTurn(context, "boschrange.battery") { logger.log("POPUP", it) }

    companion object {
        const val AUTO_DISMISS_MS = 45_000L
    }

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** Shows the popup; any thread. A popup already on screen is replaced (its request is skipped). */
    fun show(req: Request) { turn.request(PopupTurn.PRIORITY_BATTERY, req.showMs) { showOnMain(req) } }

    fun hide() { handler.post { removeCurrent() } }

    private fun showOnMain(req: Request) {
        if (!canShow()) { turn.done(); req.onSkip(); return }
        removeView()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val title = TextView(context).apply {
            text = req.title
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            setShadowLayer(dp(2f), 0f, dp(1f), 0xB3000000.toInt())
        }
        // A horizontal bar for the rough value, - / + for the exact one: two short rows instead of a tall wheel
        var pct = (req.initialPct ?: 0).coerceIn(0, 100)
        val value = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 28f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val bar = SeekBar(ContextThemeWrapper(context, android.R.style.Theme_Material)).apply {
            max = 100
            progress = pct
            setPadding(dp(16f).toInt(), dp(12f).toInt(), dp(16f).toInt(), dp(12f).toInt())
        }
        // Flow's number (Gemini 3.9.B.4): a SET without touching would save our own forecast as Flow's
        var touched = !req.mustTouch
        var btnSet: Button? = null
        fun setPct(p: Int, fromBar: Boolean = false) {
            pct = p.coerceIn(0, 100)
            value.text = if (touched) "$pct %" else "-- %"
            if (!fromBar) bar.progress = pct
            btnSet?.let { it.isEnabled = touched; it.alpha = if (touched) 1f else 0.4f }
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) { touched = true; setPct(p, fromBar = true) } }
            override fun onStartTrackingTouch(s: SeekBar?) { touched = true; setPct(pct, fromBar = true) }
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        fun step(label: String, d: Int) = Button(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 22f
            background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor("#424242")) }
            setOnClickListener { touched = true; setPct(pct + d) }
        }
        setPct(pct)
        val pickerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val lpStep = LinearLayout.LayoutParams(dp(64f).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            addView(step("−", -1), lpStep)
            addView(value, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(step("+", 1), LinearLayout.LayoutParams(lpStep))
        }

        var chosen = req.condition
        val conditionButtons = mutableMapOf<Condition, Button>()
        fun paintConditions() {
            for ((c, b) in conditionButtons) {
                b.background = GradientDrawable().apply {
                    cornerRadius = dp(6f)
                    setColor(Color.parseColor(if (c == chosen) "#1565C0" else "#424242"))
                }
            }
        }
        val conditionRow = if (req.condition == null) null else LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt(), 0)
            for (c in Condition.entries) {
                val b = Button(context).apply {
                    text = when (c) {
                        Condition.DRY -> context.getString(R.string.condition_dry)
                        Condition.WET -> context.getString(R.string.condition_wet)
                        Condition.MUD -> context.getString(R.string.condition_mud)
                    }
                    setTextColor(Color.WHITE)
                    textSize = 14f
                    setOnClickListener { chosen = c; paintConditions() }
                }
                conditionButtons[c] = b
                addView(b, LinearLayout.LayoutParams(lp))
            }
            paintConditions()
        }

        var tyreIdx = req.tyres.indexOfFirst { it.first == req.tyreId }.coerceAtLeast(0)
        val tyreRow = if (req.tyres.isEmpty()) null else Button(context).apply {
            fun paint() { text = context.getString(R.string.popup_tyres, req.tyres[tyreIdx].second) }
            paint()
            setTextColor(Color.WHITE)
            textSize = 14f
            isAllCaps = false
            maxLines = 1
            minHeight = 0; minimumHeight = 0
            setPadding(dp(8f).toInt(), dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt())
            background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor("#424242")) }
            setOnClickListener {
                tyreIdx = (tyreIdx + 1) % req.tyres.size
                paint()
                logger.log("POPUP", "${req.title}: gomme → ${req.tyres[tyreIdx].second}")
                req.onTyre(req.tyres[tyreIdx].first)
            }
        }

        var powerMore = req.powerMore ?: false
        val powerMoreRow = if (req.powerMore == null) null else Button(context).apply {
            fun paint() {
                text = context.getString(if (powerMore) R.string.popup_powermore_on else R.string.popup_powermore_off)
                background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor(if (powerMore) "#1565C0" else "#424242")) }
            }
            paint()
            setTextColor(Color.WHITE)
            textSize = 14f
            isAllCaps = false
            maxLines = 1
            minHeight = 0; minimumHeight = 0
            setPadding(dp(8f).toInt(), dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt())
            setOnClickListener {
                powerMore = !powerMore
                paint()
                logger.log("POPUP", "${req.title}: PowerMore → ${if (powerMore) "ON" else "OFF"}")
                req.onPowerMore(powerMore)
            }
        }

        val reminderRow = if (req.reminder == null) null else LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val label = TextView(context).apply {
                text = req.reminder
                setTextColor(Color.parseColor("#FFB74D"))
                textSize = 14f
                maxLines = 4
            }
            val btnDone = Button(context).apply {
                text = context.getString(R.string.popup_done)
                setTextColor(Color.WHITE)
                textSize = 14f
                background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor("#1565C0")) }
                setOnClickListener {
                    isEnabled = false
                    text = "\u2713"
                    label.setTextColor(Color.parseColor("#81C784"))
                    logger.log("POPUP", "${req.title}: ${req.reminder} → FATTO")
                    req.onReminderDone()
                    // A Flow reminder alone (battery from the bike): nothing else to answer, DONE closes it
                    if (req.initialPct == null && req.condition == null && req.tyres.isEmpty() && req.powerMore == null) {
                        removeCurrent()
                        req.onSet(0, null)
                    }
                }
            }
            val lpLabel = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lpLabel.setMargins(dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt(), 0)
            val lpBtn = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lpBtn.setMargins(dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt(), 0)
            addView(label, lpLabel)
            addView(btnDone, lpBtn)
        }

        btnSet = Button(context).apply {
            text = context.getString(R.string.popup_set)
            setTextColor(Color.WHITE)
            textSize = 16f
            background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor("#2E7D32")) }
            setOnClickListener {
                removeCurrent()
                logger.log("POPUP", "${req.title} → " + (if (req.initialPct == null) "OK" else "$pct %") + (chosen?.let { ", $it" } ?: ""))
                req.onSet(pct, chosen)
            }
        }
        val btnSkip = Button(context).apply {
            text = context.getString(R.string.popup_skip)
            setTextColor(Color.WHITE)
            textSize = 16f
            background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(Color.parseColor("#C62828")) }
            setOnClickListener {
                removeCurrent()
                logger.log("POPUP", "${req.title} → skip")
                req.onSkip()
            }
        }
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(4f).toInt(), dp(8f).toInt(), dp(4f).toInt(), 0)
            addView(btnSet, lp)
            setPct(pct)
            addView(btnSkip, LinearLayout.LayoutParams(lp))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12f).toInt()
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                cornerRadius = dp(10f)
                setColor(Color.parseColor("#FF1A1A1A"))
                setStroke(dp(2f).toInt(), Color.parseColor("#FF5823"))
            }
            addView(title)
            if (req.initialPct != null) {
                addView(pickerRow)
                addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            conditionRow?.let { addView(it) }
            for (row in listOfNotNull(tyreRow, powerMoreRow)) addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4f).toInt(), dp(6f).toInt(), dp(4f).toInt(), 0) })
            reminderRow?.let { addView(it) }
            addView(buttons)
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = dp(40f).toInt()
            horizontalMargin = 0.04f
        }

        runCatching { wm.addView(root, params) }
            .onSuccess {
                currentView = root
                logger.log("POPUP", "Mostrato: ${req.title}" + (req.initialPct?.let { " (default $it %)" } ?: ""))
                handler.postDelayed({
                    if (currentView === root) {
                        removeCurrent()
                        logger.log("POPUP", "${req.title} → chiuso per timeout")
                        req.onTimeout()
                    }
                }, req.showMs)
                onShown()
            }
            .onFailure { e ->
                logger.logError("POPUP", "addView fallita", e)
                turn.done()
                req.onSkip()
            }
    }

    private fun removeCurrent() {
        removeView()
        turn.done()
    }

    private fun removeView() {
        currentView?.let { v -> runCatching { windowManager?.removeView(v) } }
        currentView = null
    }

    private fun dp(v: Float): Float = v * context.resources.displayMetrics.density
}
