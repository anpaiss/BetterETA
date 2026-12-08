package com.anpaiss.bettereta

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Go Home (the Karoo navigating to its "Home" destination) against the real arrival: one GOHOME line in the log
 * with the prediction when it starts, one with the real time and the error when it ends. Ride of 8/12: 71 min
 * predicted with 15.9 km left, 34 real, found only by reading the whole log.
 *
 * The clock starts at the first prediction from a located position, not at the press of the button: the km left
 * of that line are the ones the minutes are for. The real time is the clock's, stops included. Error = predicted
 * minus real: positive means BetterETA was too pessimistic.
 */
class GoHomeLog(private val clock: SimpleDateFormat = SimpleDateFormat("HH:mm", Locale.getDefault())) {

    private var pending = false      // Go Home started, no prediction yet
    private var startMs = 0L         // time of the prediction, 0 = none
    private var predictedSec = -1L

    val active: Boolean @Synchronized get() = pending || startMs > 0L

    @Synchronized
    fun start() {
        if (!active) pending = true
    }

    /** The first located prediction after [start]: the line to log, else null. */
    @Synchronized
    fun predicted(nowMs: Long, remainingSec: Long, remainingM: Double, dayFactor: Double): String? {
        if (!pending || remainingSec <= 0L) return null
        pending = false
        startMs = nowMs
        predictedSec = remainingSec
        return "start: %.1f km left, predicted %.1f min, arrival %s, day factor %.2f".format(
            remainingM / 1000.0, remainingSec / 60.0, clock.format(Date(nowMs + remainingSec * 1000L)), dayFactor)
    }

    /** Arrival, navigation closed, another route or the ride over: the line to log, else null (no prediction made). */
    @Synchronized
    fun end(nowMs: Long, remainingM: Double, why: String): String? {
        val start = startMs
        val predicted = predictedSec
        pending = false
        startMs = 0L
        predictedSec = -1L
        if (start == 0L) return null
        val realSec = ((nowMs - start) / 1000.0).coerceAtLeast(1.0)
        val errSec = predicted - realSec
        return "end (%s) at %s: real %.1f min, predicted %.1f min, error %+.1f min (%+.0f %%), %.1f km left".format(
            why, clock.format(Date(nowMs)), realSec / 60.0, predicted / 60.0, errSec / 60.0, errSec * 100.0 / realSec,
            remainingM.coerceAtLeast(0.0) / 1000.0)
    }
}
