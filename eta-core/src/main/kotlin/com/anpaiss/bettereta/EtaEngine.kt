package com.anpaiss.bettereta

/**
 * Calcola il tempo rimanente in secondi sommando il tempo stimato
 * per ciascun segmento rimanente del percorso.
 *
 *   tempo_segmento = distanza_m / velocità_prevista(pendenza)
 *
 * Restituisce -1L se non ci sono segmenti disponibili.
 *
 * @param fallback rung 3 of the speed cascade, for gradients with no learned
 *   data. Two engines on the same [AdaptiveSpeedModel] with different fallbacks
 *   are how a candidate fallback is judged against the production one on real
 *   rides: the learned buckets are shared, so the fallback is the only variable.
 * @param physicsFirst when given, every segment the physics model can answer
 *   (climbs and flats above its minimum gradient) takes its speed from the
 *   physics instead of the learned buckets; descents and unanswered segments
 *   fall through to the cascade above. This is the shadow engine's mode: the
 *   production engine never sets it, so its code path is unchanged.
 */
class EtaEngine(
    private val speedModel: AdaptiveSpeedModel,
    private val pipeline:   SegmentPipeline,
    private val fallback:   FallbackSpeedProvider = GradientFactorFallback,
    private val wayMemory:  WaySpeedMemory? = null,
    private val physicsFirst: PhysicsSpeedModel? = null,
) {
    /**
     * @param seconds               predicted moving time for the segments
     * @param fallbackDistanceShare fraction (0..1) of the distance whose speed
     *   came from the fallback rather than a learned bucket
     * @param memoryDistanceShare   fraction (0..1) of the distance on ways already
     *   ridden in this direction, where the remembered speed blended in
     * @param physicsDistanceShare  fraction (0..1) of the distance answered by
     *   [physicsFirst]; always 0 on the production engine
     */
    data class Breakdown(
        val seconds: Long,
        val fallbackDistanceShare: Double,
        val memoryDistanceShare: Double = 0.0,
        val physicsDistanceShare: Double = 0.0,
    )

    /** Versione suspend: fetcha i segmenti dalla pipeline. */
    suspend fun computeRemainingSeconds(): Long =
        computeFromSegments(pipeline.remainingSegments())

    /** Versione sincrona: accetta segmenti già fetchati — evita un secondo lock sulla pipeline. */
    fun computeFromSegments(segments: List<RouteSegment>): Long =
        computeBreakdown(segments).seconds

    /**
     * @param baseOnly no day factor anywhere, neither on the buckets nor on the
     *   way memory: the planning estimate of a route opened before the ride.
     */
    fun computeBreakdown(segments: List<RouteSegment>, baseOnly: Boolean = false): Breakdown {
        if (segments.isEmpty()) return Breakdown(-1L, 0.0)
        var totalSec = 0.0
        var totalM = 0.0
        var fallbackM = 0.0
        var memoryM = 0.0
        var physicsM = 0.0
        for (seg in segments) {
            val s = speedOf(seg, baseOnly)
            if (s.physics) physicsM += seg.distanceM
            if (s.memory) memoryM += seg.distanceM
            totalSec += seg.distanceM / s.speedMs
            totalM   += seg.distanceM
            if (s.fallback) fallbackM += seg.distanceM
        }
        return Breakdown(
            totalSec.toLong(),
            if (totalM > 0.0) fallbackM / totalM else 0.0,
            if (totalM > 0.0) memoryM / totalM else 0.0,
            if (totalM > 0.0) physicsM / totalM else 0.0,
        )
    }

    /**
     * The time to reach the end of each segment, in seconds from the start of [segments], with the same speeds as
     * [computeBreakdown]: `ends[i]` metres along [segments], reached after `seconds[i]`. For other extensions that
     * want to know when the rider gets where (RideSafe: the ice risk at the hour of arrival).
     */
    fun timeline(segments: List<RouteSegment>, baseOnly: Boolean = false): Timeline {
        val ends = DoubleArray(segments.size)
        val seconds = DoubleArray(segments.size)
        var m = 0.0
        var t = 0.0
        segments.forEachIndexed { i, seg ->
            m += seg.distanceM
            t += seg.distanceM / speedOf(seg, baseOnly).speedMs
            ends[i] = m; seconds[i] = t
        }
        return Timeline(ends, seconds)
    }

    class Timeline(val endsM: DoubleArray, val seconds: DoubleArray)

    private class SegmentSpeed(val speedMs: Double, val fallback: Boolean, val memory: Boolean, val physics: Boolean)

    private fun speedOf(seg: RouteSegment, baseOnly: Boolean): SegmentSpeed {
        // predict guarantees >= 0.5 m/s (coerceAtLeast in AdaptiveSpeedModel)
        val p = if (baseOnly) speedModel.predictBase(seg.gradePct, seg.surface, fallback)
                else speedModel.predict(seg.gradePct, seg.surface, fallback)
        val phys = physicsFirst?.predictSpeedMs(seg.gradePct, seg.surface)?.coerceAtLeast(0.5)
        var v = phys ?: p.speedMs
        // Memoria per tratto: velocità di base ricordata × fattore di giornata,
        // fusa col bucket pesando i passaggi (n/(n+1)). Il fattore è quello della
        // classe di fondo, lo stesso con cui closeWayPass ha normato la velocità
        // salvata: con quello per pendenza la memoria tornava scalata di
        // f_foglia/f_classe (17/10, replay: 2,3 % medio per passaggio).
        // In discesa quello della discesa (wayFactorFor, 08/12): la salita lenta
        // non rallenta più la velocità ricordata in discesa.
        val mem = if (seg.wayKey != 0L) wayMemory?.estimate(seg.wayKey) else null
        if (mem != null) {
            val w = mem.passes / (mem.passes + 1.0)
            val f = if (baseOnly) 1.0 else speedModel.wayFactorFor(seg.gradePct, seg.surface)
            v = (w * mem.speedMs * f + (1.0 - w) * v).coerceAtLeast(0.5)
        }
        return SegmentSpeed(v, p.fromFallback, mem != null, phys != null)
    }
}
