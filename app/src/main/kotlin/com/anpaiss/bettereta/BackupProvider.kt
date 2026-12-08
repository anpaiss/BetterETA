package com.anpaiss.bettereta

import com.anpaiss.karooswitches.backup.ExtensionBackupProvider

/**
 * What RideStats backs up to the rider's Drive (KarooSwitches library): the
 * model, the way memory, the comparison history, the list of imported FITs
 * and the "don't count it" photo. Not surface_ways.txt, a leftover nobody reads.
 */
class BackupProvider : ExtensionBackupProvider() {
    override val prefsNames = listOf("better_eta_prefs", "better_eta_model", "better_eta_results")
    override val files = listOf("way_speeds.txt", "imported_fits.txt", "last_ride")
    // A restore brings back the per-road speeds: only while the rider allows the location
    override fun restoreRefusal() =
        if (context?.let { Prefs(it).locationConsent } != true) "Not now: Location is off in BetterETA"
        else BetterEtaExtension.instance?.restoreRefusal()
    override fun afterRestore() { BetterEtaExtension.instance?.reloadAfterRestore() }
}
