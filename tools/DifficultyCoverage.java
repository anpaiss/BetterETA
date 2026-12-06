import com.anpaiss.bettereta.OsmWay;
import com.anpaiss.bettereta.RouteWaypoint;
import com.anpaiss.bettereta.SlippyTiles;
import com.anpaiss.bettereta.Surface;
import com.anpaiss.bettereta.SurfaceTagClassifier;
import com.anpaiss.bettereta.SurfaceWayStore;
import kotlin.Pair;
import org.mapsforge.core.model.Tag;
import org.mapsforge.core.model.Tile;
import org.mapsforge.map.datastore.MultiMapDataStore.DataPolicy;
import org.mapsforge.map.datastore.MapReadResult;
import org.mapsforge.map.datastore.MultiMapDataStore;
import org.mapsforge.map.datastore.Way;
import org.mapsforge.map.reader.MapFile;

import java.io.File;
import java.util.*;

/**
 * Quanta parte dei giri veri ha la difficoltà MTB nelle mappe del Karoo: per
 * decidere se un campo "difficoltà del tratto" mostrerebbe un numero o "–".
 * Stesse classi dell'app (SurfaceTagClassifier.mtbDifficulty, SurfaceWayStore.match)
 * e stessi file .map del Karoo; traccia per traccia come SurfaceReplay.
 *
 * Uso (classpath come SurfaceReplay, più le tracce di tools/fit_to_track.py):
 *   java -cp "out;<classpath>" DifficultyCoverage <cartella tracce> italy.map [austria.map ...]
 * Stampa: km per fondo × livello 0..5 (0 = non mappato), copertura totale e
 * sullo sterrato, origine del livello, way distinte, e una riga per giro.
 */
public class DifficultyCoverage {

    static final int ZOOM = 16;

    record WayInfo(OsmWay way, int level, String source, String highway) {}

    static final Map<Long, List<WayInfo>> tileCache = new HashMap<>();
    static final Map<Long, WayInfo> byId = new HashMap<>();
    static final Map<String, Integer> tagKeys = new TreeMap<>();
    static MultiMapDataStore store;

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        store = new MultiMapDataStore(DataPolicy.RETURN_ALL);
        for (int i = 1; i < args.length; i++) store.addMapDataStore(new MapFile(new File(args[i])), false, false);

        int S = Surface.values().length;
        double[][] km = new double[S][6];
        double unmatched = 0, total = 0;
        Map<String, Double> sourceKm = new TreeMap<>();
        Set<Long> unpavedWays = new HashSet<>(), unpavedWaysLevel = new HashSet<>();
        List<String> rows = new ArrayList<>();

        File[] files = dir.listFiles((d, n) -> n.endsWith(".csv"));
        Arrays.sort(files);
        for (File f : files) {
            List<String[]> raw = new ArrayList<>();
            List<RouteWaypoint> track = readTrack(f, raw);
            if (track.size() < 30) continue;
            List<OsmWay> ways = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (RouteWaypoint p : subsample(track, 100.0)) {
                SlippyTiles.Tile t = SlippyTiles.INSTANCE.tileFor(p.getLat(), p.getLon(), ZOOM);
                for (WayInfo w : tile(t)) if (seen.add(w.way().getId())) ways.add(w.way());
            }
            SurfaceWayStore ws = new SurfaceWayStore(SurfaceWayStore.MAX_WAY_POINTS);
            List<Pair<Double, Double>> run = new ArrayList<>();
            for (RouteWaypoint p : track) run.add(new Pair<>(p.getLat(), p.getLon()));
            ws.add(new SurfaceWayStore.Batch(1L, List.of(run), ways));
            SurfaceWayStore.Match m = ws.match(track);
            List<Long> keys = m.getWayKeys();

            double rTot = 0, rUnp = 0, rUnpLvl = 0, rLvl = 0, rUnm = 0;
            double[] rLevel = new double[6];
            for (int i = 0; i < track.size() - 1; i++) {
                double d = dist(track.get(i), track.get(i + 1)) / 1000;
                if (d > 0.5) continue;   // salto GPS o pausa con spostamento: non è strada percorsa
                rTot += d;
                long k = keys.get(i);
                WayInfo w = k == 0 ? null : byId.get(k / 2);
                if (w == null) { rUnm += d; continue; }
                Surface s = w.way().getSurface();
                km[s.ordinal()][w.level()] += d;
                if (w.level() > 0) { rLvl += d; rLevel[w.level()] += d; sourceKm.merge(w.source(), d, Double::sum); }
                if (s != Surface.PAVED) {
                    rUnp += d; unpavedWays.add(w.way().getId());
                    if (w.level() > 0) { rUnpLvl += d; unpavedWaysLevel.add(w.way().getId()); }
                }
            }
            String only = System.getProperty("ride");
            if (only != null && raw.get(0)[0].startsWith(only)) {
                // tratti contigui con lo stesso livello, per confrontarli con il ricordo del giro
                double cum = 0, start = 0; int cur = -1; int startIdx = 0;
                for (int i = 0; i < track.size() - 1; i++) {
                    long k = keys.get(i);
                    WayInfo w = k == 0 ? null : byId.get(k / 2);
                    int lv = w == null ? -1 : w.level();
                    if (lv != cur) {
                        if (cur > 0 && cum - start > 0.05) System.out.printf("  %s km %5.2f-%5.2f  livello %d  %.0f m  da %.5f,%.5f%n", only, start, cum, cur, (cum - start) * 1000, track.get(startIdx).getLat(), track.get(startIdx).getLon());
                        cur = lv; start = cum; startIdx = i;
                    }
                    cum += dist(track.get(i), track.get(i + 1)) / 1000;
                }
            }
            total += rTot; unmatched += rUnm;
            rows.add(String.format("%s  %5.1f km  sterrato %3.0f%%  con livello: tutto %3.0f%%, sterrato %3.0f%%  non agganciato %3.0f%%  km per livello 1..5: %.1f %.1f %.1f %.1f %.1f",
                    raw.get(0)[0].substring(0, 10), rTot, pct(rUnp, rTot), pct(rLvl, rTot), pct(rUnpLvl, rUnp), pct(rUnm, rTot), rLevel[1], rLevel[2], rLevel[3], rLevel[4], rLevel[5]));
        }
        store.close();

        System.out.printf("giri: %d, %.0f km, non agganciati a una way %.0f km (%.0f%%)%n%n", rows.size(), total, unmatched, pct(unmatched, total));
        System.out.println("km per fondo × livello MTB (0 = non mappato)");
        System.out.println("            0       1       2       3       4       5    con livello");
        double lvlAll = 0, matched = 0, unp = 0, unpLvl = 0;
        for (Surface s : Surface.values()) {
            double row = 0, lvl = 0;
            StringBuilder sb = new StringBuilder(String.format("%-8s", s));
            for (int l = 0; l < 6; l++) { sb.append(String.format("%8.0f", km[s.ordinal()][l])); row += km[s.ordinal()][l]; if (l > 0) lvl += km[s.ordinal()][l]; }
            if (row == 0) continue;
            sb.append(String.format("   %3.0f%% di %.0f km", pct(lvl, row), row));
            System.out.println(sb);
            lvlAll += lvl; matched += row;
            if (s != Surface.PAVED) { unp += row; unpLvl += lvl; }
        }
        System.out.printf("%ncopertura: tutto il percorso agganciato %.0f%%, sterrato (gravel+trail+gnarly) %.0f%% di %.0f km%n", pct(lvlAll, matched), pct(unpLvl, unp), unp);
        System.out.printf("way sterrate distinte percorse: %d, con livello %d (%.0f%%)%n", unpavedWays.size(), unpavedWaysLevel.size(), pct(unpavedWaysLevel.size(), unpavedWays.size()));
        System.out.println("origine del livello (km): " + sourceKm);
        System.out.println("chiavi di tag sulle way highway delle mappe (way lette): " + tagKeys);
        System.out.println("\nper giro:");
        rows.forEach(System.out::println);
    }

    static double pct(double a, double b) { return b == 0 ? 0 : 100 * a / b; }

    static List<WayInfo> tile(SlippyTiles.Tile t) {
        long key = ((long) t.getX() << 32) | t.getY();
        List<WayInfo> cached = tileCache.get(key);
        if (cached != null) return cached;
        List<WayInfo> out = new ArrayList<>();
        MapReadResult r = store.readMapData(new Tile(t.getX(), t.getY(), (byte) ZOOM, 256));
        if (r != null) for (Way w : r.ways) {
            Map<String, String> tags = new HashMap<>();
            for (Tag tag : w.tags) tags.put(tag.key, tag.value);
            if (!tags.containsKey("highway")) continue;
            Surface s = SurfaceTagClassifier.INSTANCE.classify(tags);
            if (s == null || w.latLongs.length == 0 || w.latLongs[0].length < 2) continue;
            for (String k : tags.keySet()) tagKeys.merge(k, 1, Integer::sum);
            List<Pair<Double, Double>> pts = new ArrayList<>();
            for (org.mapsforge.core.model.LatLong ll : w.latLongs[0]) pts.add(new Pair<>(ll.latitude, ll.longitude));
            long id = geometryId(pts);
            WayInfo info = byId.get(id);
            if (info == null) {
                int level = SurfaceTagClassifier.INSTANCE.mtbDifficulty(tags);
                String source = tags.containsKey("mtb_difficulty") ? "mtb_difficulty" : tags.containsKey("mtb:scale") ? "mtb:scale" : "-";
                info = new WayInfo(new OsmWay(id, s, pts), level, source, tags.get("highway"));
                byId.put(id, info);
            }
            out.add(info);
        }
        tileCache.put(key, out);
        return out;
    }

    static List<RouteWaypoint> readTrack(File f, List<String[]> raw) throws Exception {
        List<RouteWaypoint> out = new ArrayList<>();
        try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(f))) {
            String line = br.readLine();
            while ((line = br.readLine()) != null) {
                String[] c = line.split(",");
                raw.add(c);
                double alt = c.length > 5 && !c[5].isEmpty() ? Double.parseDouble(c[5]) : 0.0;
                out.add(new RouteWaypoint(Double.parseDouble(c[1]), Double.parseDouble(c[2]), alt));
            }
        }
        return out;
    }

    static List<RouteWaypoint> subsample(List<RouteWaypoint> pts, double spacingM) {
        List<RouteWaypoint> out = new ArrayList<>();
        out.add(pts.get(0));
        double acc = 0;
        for (int i = 1; i < pts.size(); i++) {
            acc += dist(pts.get(i - 1), pts.get(i));
            if (acc >= spacingM) { out.add(pts.get(i)); acc = 0; }
        }
        return out;
    }

    static double dist(RouteWaypoint a, RouteWaypoint b) {
        double dy = (b.getLat() - a.getLat()) * 111320.0;
        double dx = (b.getLon() - a.getLon()) * 111320.0 * Math.cos(Math.toRadians(a.getLat()));
        return Math.sqrt(dx * dx + dy * dy);
    }

    /** Stesso hash FNV-1a dell'app (MapsforgeSurfaceSource.geometryId). */
    static long geometryId(List<Pair<Double, Double>> pts) {
        long h = 0xcbf29ce484222325L;
        for (Pair<Double, Double> p : pts) {
            for (long v : new long[]{Math.round(p.getFirst() * 1e6), Math.round(p.getSecond() * 1e6)}) {
                long x = v;
                for (int k = 0; k < 8; k++) { h = (h ^ (x & 0xff)) * 0x100000001b3L; x >>>= 8; }
            }
        }
        long id = h & 0x3FFFFFFFFFFFFFFFL;
        return id == 0 ? 1 : id;
    }
}
