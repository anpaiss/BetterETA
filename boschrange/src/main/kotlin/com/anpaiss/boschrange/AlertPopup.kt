package com.anpaiss.boschrange

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.anpaiss.karooswitches.popupturn.PopupTurn

/**
 * A warning over the whole ride screen but the radar bar, as RideSafe's ice popup: a big title and a few short
 * lines, on [show]'s colour. The Karoo's InRideAlert is a strip at the top, too small to read riding (Andrea,
 * 8/12/2026: "turn back" on the way home, "written small"). One popup at a time with the other extensions
 * ([PopupTurn]); a tap closes it. Without the overlay permission [show] is false: the caller shows the InRideAlert.
 */
class AlertPopup(private val context: Context, name: String, log: (String) -> Unit) {

    companion object {
        /** The Karoo's radar bar on the left edge, or the right one where riders keep left (cars behind), stays visible: the side set on the Karoo cannot be read, both edges are kept free. */
        private const val RADAR_STRIP = 0.12f
    }

    private val main = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(WindowManager::class.java)
    private var current: View? = null
    private val turn = PopupTurn(context, name, log)

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** [title] big, each of [lines] below it, on [color] (ARGB) for [showMs]. Callable from any thread. */
    fun show(title: String, lines: List<String>, color: Int, priority: Int, showMs: Long, onShown: () -> Unit = {}): Boolean {
        if (!canShow()) return false
        turn.request(priority, showMs) { showOnMain(title, lines, color, showMs, onShown) }
        return true
    }

    private fun showOnMain(title: String, lines: List<String>, color: Int, showMs: Long, onShown: () -> Unit) {
        removeNow(done = false)   // an older one still there: this one has the turn already
        val width = context.resources.displayMetrics.widthPixels
        val usable = width - 2 * (width * RADAR_STRIP).toInt()
        fun text(s: String, sp: Float, bold: Boolean) = TextView(context).apply {
            text = s
            textSize = sp
            gravity = Gravity.CENTER
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFFFFFFFF.toInt())
            includeFontPadding = false
            // Light text on a bright map in full sun: the shadow keeps the edges
            setShadowLayer(4f, 0f, 2f, 0xB3000000.toInt())
            maxLines = 1
            setPadding(0, 8, 0, 8)
        }
        // each group of lines at one size, the largest at which its widest line fits: smaller rather than broken
        fun fit(views: List<TextView>) {
            var px = views.first().textSize
            while (views.any { it.paint.apply { textSize = px }.measureText(it.text.toString()) > usable * 0.92f } && px > 12f) px *= 0.92f
            views.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, px) }
        }
        // a long title on two lines, split at the space nearest its middle, not shrunk to nothing
        val t = title.uppercase()
        val probe = text(t, 46f, true)
        val titles = if (probe.paint.measureText(t) <= usable * 0.92f || ' ' !in t) listOf(t) else {
            val cut = t.indices.filter { t[it] == ' ' }.minBy { kotlin.math.abs(it - t.length / 2) }
            listOf(t.substring(0, cut), t.substring(cut + 1))
        }
        val titleViews = titles.map { text(it, 46f, true) }.also { fit(it) }
        val lineViews = lines.map { text(it, 34f, false) }.also { if (it.isNotEmpty()) fit(it) }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(color)
            titleViews.forEach { addView(it) }
            addView(View(context), LinearLayout.LayoutParams(1, 24))
            lineViews.forEach { addView(it) }
            setOnClickListener { removeNow() }
        }
        val params = WindowManager.LayoutParams(
            usable,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.OPAQUE,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        runCatching { wm.addView(root, params) }.onSuccess {
            current = root
            main.postDelayed({ if (current === root) removeNow() }, showMs)
            onShown()
        }.onFailure { turn.done() }
    }

    /** The extension stopping: the popup gone, the turn handed back, no more listening. Callable from any thread. */
    fun close() { main.post { removeNow(); turn.close() } }

    /** On the main thread; [done]: the turn handed back. */
    private fun removeNow(done: Boolean = true) {
        val v = current ?: return
        current = null
        runCatching { wm.removeView(v) }
        if (done) turn.done()
    }
}
