package com.anpaiss.bettereta

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * When the rider gets where on the route being navigated, for our other extensions (RideSafe: the ice risk at the
 * hour of arrival): the times of [EtaEngine.timeline], kept here by [BetterEtaExtension].
 *
 *  - [base]: the whole route from its start, at the learned speeds without the day factor (the plan of a route opened
 *    before the ride);
 *  - [live]: from where the rider is, with the day factor, updated during the ride.
 */
object RouteTimes {
    /** Reached `fromM + endsM[i]` metres along the route after `seconds[i]` from `fromM`, as worked out at [atMs]. */
    class Data(val routeM: Double, val fromM: Double, val atMs: Long, val endsM: DoubleArray, val seconds: DoubleArray)

    @Volatile var base: Data? = null
    @Volatile var live: Data? = null

    fun clear() { base = null; live = null }

    val COLUMNS = arrayOf("route_m", "from_m", "at_ms", "along_m", "seconds")
}

/**
 * `content://com.anpaiss.bettereta.routetimes/base` and `/live`: one row per segment end (see [RouteTimes]), none
 * without a route. Read only, and only by our extensions (permission ROUTE_TIMES, same signature): distances and
 * seconds, no position.
 */
class RouteTimesProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(RouteTimes.COLUMNS)
        val d = when (uri.lastPathSegment) { "base" -> RouteTimes.base; "live" -> RouteTimes.live; else -> null } ?: return c
        for (i in d.endsM.indices) c.addRow(arrayOf<Any>(d.routeM, d.fromM, d.atMs, d.fromM + d.endsM[i], d.seconds[i]))
        return c
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
