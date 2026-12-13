package com.anpaiss.boschrange

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The per-ride history and the ride in progress, as JSON files next to the
 * log (adb pull, edit the Flow fields by hand, adb push back):
 *   files/bosch_range_history.json   array of RideRecord, oldest first
 *   files/ride_current.json          the open ride, rewritten every minute so
 *                                    a restart of the extension mid-ride goes on
 */
class RideHistory(context: Context) {

    private val dir: File = context.getExternalFilesDir(null) ?: context.filesDir
    val historyFile = File(dir, "bosch_range_history.json")
    val currentFile = File(dir, "ride_current.json")

    /** Histories that could not be read, set aside by [load] (Gemini 3.9.B.5): the settings page warns about them. */
    fun brokenFiles(): List<File> = dir.listFiles { f -> f.name.startsWith(historyFile.name + ".broken-") }?.toList() ?: emptyList()

    @Synchronized
    fun saveCurrent(r: RideRecord) {
        writeAtomic(currentFile, r.toJson().toString(2))
    }

    /**
     * Written to a .tmp and renamed (Gemini, 6/12/2026): a Karoo switched off mid-write left a cut JSON, and the
     * next load read it as empty, so the whole history went with the next append. The history also keeps a .bak.
     */
    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) f.writeText(text) }
    }

    @Synchronized
    fun loadCurrent(): RideRecord? =
        runCatching { if (currentFile.isFile) RideRecord.fromJson(JSONObject(currentFile.readText())) else null }.getOrNull()

    @Synchronized
    fun clearCurrent() { currentFile.delete() }

    @Synchronized
    fun append(r: RideRecord) {
        // Neither the history nor its .bak reads: kept aside, never written over
        val arr = runCatching { loadArray() }.getOrElse {
            historyFile.renameTo(File(dir, historyFile.name + ".broken-" + System.currentTimeMillis())); JSONArray()
        }
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { arr.put(i, RideRecord.refreshed(it)) }
        arr.put(r.toJson())
        // The .bak only from a history that reads
        if (historyFile.isFile && runCatching { JSONArray(historyFile.readText()) }.isSuccess)
            historyFile.copyTo(File(dir, historyFile.name + ".bak"), overwrite = true)
        writeAtomic(historyFile, arr.toString(2))
        currentFile.delete()
    }

    @Synchronized
    fun load(): List<RideRecord> {
        val arr = runCatching { loadArray() }.getOrElse { JSONArray() }
        return (0 until arr.length()).mapNotNull { i -> runCatching { RideRecord.fromJson(arr.getJSONObject(i)) }.getOrNull() }
    }

    /** The history; when it does not read (cut by a switch-off), the .bak: never an empty history over a full one. */
    private fun loadArray(): JSONArray {
        if (!historyFile.isFile) return JSONArray()
        runCatching { return JSONArray(historyFile.readText()) }
        val bak = File(dir, historyFile.name + ".bak")
        return runCatching { JSONArray(bak.readText()) }.getOrElse { throw IllegalStateException("history unreadable, .bak too: not overwritten") }
    }
}
