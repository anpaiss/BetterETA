package com.anpaiss.boschrange

import org.junit.Assert.assertEquals
import org.junit.Test

class ShownPctTest {

    // 21/11: the bike showed 74, the estimate had already run to 73.4 and the field said 73
    @Test fun bikeLiveShowsTheBikePercent() =
        assertEquals(74.0, DebugState(rideOpen = true, estimatedPct = 73.4, liveSoc = 74, bikeConnected = true).shownPct, 0.0)

    @Test fun bikeOffShowsTheEstimate() =
        assertEquals(73.4, DebugState(rideOpen = true, estimatedPct = 73.4, liveSoc = -1, bikeConnected = false).shownPct, 0.0)

    // Linked but no fresh % yet (liveSoc -1 when stale): the estimate
    @Test fun linkedWithoutFreshPercentShowsTheEstimate() =
        assertEquals(73.4, DebugState(rideOpen = true, estimatedPct = 73.4, liveSoc = -1, bikeConnected = true).shownPct, 0.0)
}
