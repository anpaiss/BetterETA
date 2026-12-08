#!/usr/bin/env python3
"""
Replay del fattore di giornata CON i fondi, per confrontare varianti del
fattore sui giri reali (17/09: fattore per fondo, globale meno reattivo).

Estende tools/replay_model.py (che resta il riferimento per la griglia a soli
bucket): stessa metrica — a ogni minuto, l'ETA che il modello darebbe se la
route fosse ciò che poi è stato pedalato — ma:
  - base per bucket (pendenza × fondo) come sul dispositivo, presa dal log del
    giorno (ultima riga "MODEL Salvato" prima del giro, con pav[/gravel[/...);
  - varianti del fattore: produzione (globale P=120 + per bucket S=120),
    globale lento, per fondo, gerarchia fondo→(fondo,bucket), asimmetrico;
  - metriche con segno: errore medio assoluto, medio con segno, estremo con
    segno nei primi 15 minuti (dove il fattore fa i danni), massimo assoluto;
  - "normalizzazione memoria": per ogni riga WAY del log, quanto il fattore
    usato al momento del passaggio differisce da quello di fine giro per lo
    stesso (fondo, bucket): media di |ln(f_pass / f_fine)|. È l'errore con cui
    la memoria tratti salva la velocità di base.

Uso:
  python tools/replay_factor.py --logs "logs/better_eta_2026-09-*.log" --from 2026-09-05 \
      logs/better_eta_samples_old_2026-09-05.csv logs/better_eta_samples_2026-09-17.csv
  --trace <nome variante>   stampa f globale / per fondo nel tempo
  --only <stringhe>         stampa solo le varianti il cui nome le contiene (CSV prima di --only)

17/10: varianti "pl0" (figli senza prior, media cumulativa + shrink: proposta
"doppio prior" di una revisione esterna, SCARTATA: 8,0 % = installata dallo
snapshot, 7,7 % contro 6,7 % in sequenza) e colonna "mis" = media per passaggio
di |ln(f_lettura / f_scrittura)| della memoria tratti, cioè lo scarto tra il
fattore di foglia con cui EtaEngine rileggeva e quello di classe con cui
closeWayPass salva (2,3 % medio, fino al 3,6 %): dal 17/10 la lettura usa la classe.
"""
import sys, re, glob, math, argparse
from datetime import datetime

# Giri esclusi da ogni replay: non rappresentano come pedala Andrea e sporcano
# le tarature. 2026-09-27: giro breve in famiglia, lento (modello ripristinato
# a mano sul k24 allo stato di prima del giro). La notte finta del 04/09 si
# esclude già con --from 2026-09-05.
EXCLUDED_DAYS = {'2026-09-27'}

# Come AdaptiveSpeedModel dal 19/09: sette bucket, muro diviso al 16 %.
# --legacy-six rifà i conti col layout precedente (confronto prima/dopo).
THRESHOLDS = [-6.0, -2.0, 2.0, 6.0, 10.0, 16.0]
FACTORS = [1.15, 1.10, 1.0, 0.80, 0.65, 0.50, 0.42]
NB = 7


def set_thresholds(extra, legacy_six=False):
    """--split 20: aggiunge soglie in salita; gli snapshot più corti vengono
    migrati duplicando l'ultimo bucket (come fa l'app)."""
    global THRESHOLDS, FACTORS, NB
    if legacy_six:
        THRESHOLDS, FACTORS = THRESHOLDS[:5], FACTORS[:6]
    for t in extra:
        THRESHOLDS.append(t); FACTORS.append(FACTORS[-1] * 0.85)
    NB = len(THRESHOLDS) + 1


def migrate(lst):
    lst = list(lst)
    while 0 < len(lst) < NB:
        lst.append(lst[-1])
    return lst
FLAT = 2
MIN_TRUSTED = 5
ALPHA_GRADE = 0.10
BASE_WINDOW = 21600
SURFACES = ('PAVED', 'GRAVEL', 'TRAIL', 'GNARLY')
RATIO_MIN, RATIO_MAX = 0.2, 3.0
DESCENT_PCT = -4.0


def bucket_index(g):
    for i, t in enumerate(THRESHOLDS):
        if g < t:
            return i
    return len(THRESHOLDS)


def surface_class(s):
    """Classe del fattore: asfalto / non asfalto; ignoto → None (usa il ramo senza fondo)."""
    if s == 'PAVED':
        return 'PAVED'
    if s in ('GRAVEL', 'TRAIL', 'GNARLY'):
        return 'UNPAVED'
    return None


# ── base ────────────────────────────────────────────────────────────────

class Buckets:
    """Base come AdaptiveSpeedModel: bucket globali + per fondo, EMA lunga."""
    def __init__(self, snapshot, window=BASE_WINDOW):
        self.window = window
        self.ema = [0.0] * NB; self.cnt = [0] * NB
        self.surf = {s: ([0.0] * NB, [0] * NB) for s in SURFACES}
        self.overall, self.n = 0.0, 0
        self.smoothed = 0.0
        if snapshot:
            self.overall, self.n = snapshot['overall']
            for i, (e, c) in enumerate(migrate(snapshot['buckets'])):
                self.ema[i], self.cnt[i] = e, c
            for s in SURFACES:
                for i, (e, c) in enumerate(migrate(snapshot.get(s, []))):
                    self.surf[s][0][i], self.surf[s][1][i] = e, c

    def _step(self, ema, x, prev):
        a = 1.0 / min(prev + 1, self.window)
        return a * x + (1 - a) * ema

    def update(self, v, g, surface):
        self.smoothed = g if self.n == 0 else ALPHA_GRADE * g + (1 - ALPHA_GRADE) * self.smoothed
        i = bucket_index(self.smoothed)
        self.ema[i] = self._step(self.ema[i], v, self.cnt[i]); self.cnt[i] += 1
        if surface in self.surf:
            e, c = self.surf[surface]
            e[i] = self._step(e[i], v, c[i]); c[i] += 1
        self.overall = self._step(self.overall, v, self.n); self.n += 1
        return i

    def flat(self):
        if self.cnt[FLAT] >= MIN_TRUSTED: return self.ema[FLAT]
        if self.n > 0: return self.overall
        return 5.0

    def raw(self, i, surface):
        if surface in self.surf and self.surf[surface][1][i] >= MIN_TRUSTED:
            return self.surf[surface][0][i]
        if self.cnt[i] >= MIN_TRUSTED:
            return self.ema[i]
        return max(0.5, self.flat() * FACTORS[i])


# ── fattore di giornata ─────────────────────────────────────────────────

class Ema:
    __slots__ = ('f', 'n')
    def __init__(self): self.f, self.n = 1.0, 0
    def push(self, r, prior, window):
        a = 1.0 / min(self.n + prior + 1, window)
        self.f = a * r + (1 - a) * self.f
        self.n += 1


def shrink(leaf, parent_f, s):
    w = leaf.n / (leaf.n + s) if s > 0 else (1.0 if leaf.n > 0 else 0.0)
    return w * leaf.f + (1 - w) * parent_f


class FactorModel:
    """
    mode:
      'none'    solo globale
      'bucket'  globale + per bucket (produzione dal 05/09)
      'surface' globale + per fondo (asfalto / non asfalto); fondo ignoto → per bucket
      'hier'    globale → per fondo → per (fondo, bucket); fondo ignoto → per bucket
    pg = prior del globale, pl = prior delle foglie, s = shrink, w = finestra EMA,
    up = prior del globale quando il rapporto è > 1 (asimmetrico), None = pg.
    warm_s / warm_m: warm-up, il fattore non impara finché il giro non ha
    questi secondi / metri in movimento (10/10: coda alle stanghe nei primi
    3 minuti → f=0.89 sull'asfalto per tutto il giro). La base impara sempre.
    """
    def __init__(self, snapshot, mode='bucket', pg=120, pl=120, s=120, w=900, up=None, name=None, base_window=BASE_WINDOW, carry_f=0.0, warm_s=0.0, warm_m=0.0, split=None, split_glob=False, desc=None):
        self.b = Buckets(snapshot, base_window)
        # desc (08/12): in discesa (<= DESCENT_PCT) il genitore del fattore del bucket
        # è 1.0 ('one') o max(1.0, classe/globale) ('max', produzione dall'08/12):
        # la salita lenta non rallenta la discesa
        self.desc = desc
        self.mode, self.pg, self.pl, self.s, self.w, self.up = mode, pg, pl, s, w, up
        # split (11/10): classe di fondo divisa per verso, 'UP' dai bucket >= split, 'DOWN' sotto
        # (il fattore asfalto imparato in salita non parla alla discesa e viceversa);
        # split_glob: anche il globale diviso per verso.
        self.split, self.split_glob = split, split_glob
        self.carry_f = carry_f   # quota del fattore globale finale riportata al giro dopo (0 = riparte da 1)
        self.warm_s, self.warm_m = warm_s, warm_m
        self.moved_s, self.moved_m = 0.0, 0.0
        self._reset_factors(1.0)
        self.name = name or f"{mode}(pg={pg},pl={pl},S={s}{',up=' + str(up) if up else ''})"

    def regime(self, i):
        return 'ALL' if self.split is None else ('UP' if i >= self.split else 'DOWN')

    def _reset_factors(self, start):
        regs = ('ALL',) if self.split is None else ('UP', 'DOWN')
        self.g = {r: Ema() for r in (regs if self.split_glob else ('ALL',))}
        for e in self.g.values(): e.f = start
        self.bk = [Ema() for _ in range(NB)]
        self.cls = {(c, r): Ema() for c in ('PAVED', 'UNPAVED') for r in regs}
        self.leaf = {'PAVED': [Ema() for _ in range(NB)], 'UNPAVED': [Ema() for _ in range(NB)]}

    def glob(self, i):
        return self.g[self.regime(i) if self.split_glob else 'ALL']

    def update(self, v, g, surface, dt=1.0):
        if v < 0.5:
            return
        gi = bucket_index(self.b.smoothed if self.b.n else g)
        base = self.b.raw(gi, surface)
        i = self.b.update(v, g, surface)
        self.moved_s += dt; self.moved_m += v * dt
        if base <= 0.0 or self.moved_s < self.warm_s or self.moved_m < self.warm_m:
            return
        r = max(RATIO_MIN, min(RATIO_MAX, v / base))
        prior_g = self.up if (self.up and r > 1.0) else self.pg
        self.glob(i).push(r, prior_g, self.w)
        self.bk[i].push(r, self.pl, self.w)
        c = surface_class(surface)
        if c and self.mode in ('surface', 'hier'):
            self.cls[(c, self.regime(i))].push(r, self.pl, self.w)
            self.leaf[c][i].push(r, self.pl, self.w)

    def factor(self, g, surface):
        i = bucket_index(g)
        c = surface_class(surface)
        gf = self.glob(i).f
        if self.mode == 'none':
            return gf
        descent = self.desc and g <= DESCENT_PCT
        if self.mode == 'bucket' or c is None:
            return shrink(self.bk[i], self._down(gf) if descent else gf, self.s)
        parent = shrink(self.cls[(c, self.regime(i))], gf, self.s)
        if descent:
            parent = self._down(parent)
        if self.mode == 'surface':
            return parent
        return shrink(self.leaf[c][i], parent, self.s)

    def _down(self, p):
        return 1.0 if self.desc == 'one' else max(1.0, p)

    def factor_class(self, g, surface):
        """Fattore con cui closeWayPass salva la memoria (dayFactorForSurface):
        classe di fondo, fondo ignoto → globale. In lettura EtaEngine usa factor()."""
        i = bucket_index(g)
        c = surface_class(surface)
        gf = self.glob(i).f
        if self.mode in ('none', 'bucket') or c is None:
            return gf
        return shrink(self.cls[(c, self.regime(i))], gf, self.s)

    def predict(self, g, surface):
        return max(0.5, self.b.raw(bucket_index(g), surface) * self.factor(g, surface))

    def new_ride(self):
        """Idle → Recording: fattori a 1, base conservata (come AdaptiveSpeedModel.newRide)."""
        start = 1.0 + self.carry_f * (self.g['ALL'].f - 1.0) if 'ALL' in self.g else 1.0
        self.moved_s, self.moved_m = 0.0, 0.0
        self._reset_factors(start)


# ── dati ────────────────────────────────────────────────────────────────

def load_rides(paths):
    rides, cur = [], None
    for p in paths:
        with open(p, encoding='utf-8') as fh:
            for line in fh:
                if line.startswith('# ride'):
                    day = line.split()[2]
                    if cur is None or cur['day'] != day:
                        cur = {'day': day, 'rows': []}
                        rides.append(cur)
                    continue
                if line.startswith('#') or line.startswith('t_ms') or cur is None:
                    continue
                c = line.rstrip('\n').split(',')
                try:
                    t = int(c[0]); state = c[1]; v = float(c[3]); g = float(c[4])
                except (ValueError, IndexError):
                    continue
                cur['rows'].append((t, state, v, g, c[5], c[8]))
    return rides


SMOOTH_PRED = False   # --smooth-pred: pendenza smussata (come impara il modello) anche in previsione


def prepare(rows):
    out, prev_t, sg = [], None, None
    for t, state, v, g, surf, on_route in sorted(rows, key=lambda r: r[0]):
        dt = 1.0 if prev_t is None else min(2.0, max(0.0, (t - prev_t) / 1000.0))
        prev_t = t
        if state != 'Recording' or v < 0.5 or on_route != '1':
            continue
        sg = g if sg is None else ALPHA_GRADE * g + (1 - ALPHA_GRADE) * sg
        out.append((t, v, sg if SMOOTH_PRED else g, surf, v * dt, dt))
    return out


SNAP_RE = re.compile(r'^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)\.\d+ \[MODEL\] Salvato(?P<unit> \(km/h\))?: overall=(?P<ov>[\d.]+)(?:m/s)? n=(?P<on>\d+) \| (?P<rest>.*)')
BUCKET_RE = re.compile(r'b(\d)=([\d.]+)(?:m/s)?\(n=(\d+)\)')
SURF_RE = re.compile(r'(pav|gravel|trail|gnarly)\[([^\]]*)\]')
WAY_RE = re.compile(r'^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)\.\d+ \[WAY  \] way \S+ .: ([\d.]+)km/h su (\d+)m in (\d+)s → base ([\d.]+)km/h \(f=([\d.]+)\)')
SURF_KEY = {'pav': 'PAVED', 'gravel': 'GRAVEL', 'trail': 'TRAIL', 'gnarly': 'GNARLY'}


def parse_ts(s):
    return datetime.strptime(s, '%Y-%m-%d %H:%M:%S').timestamp() * 1000


def load_logs(pattern):
    """Snapshot (ts, dict) e passaggi way (ts, durata_s, f_usato) da tutti i log."""
    snaps, ways = [], []
    for p in sorted(set(glob.glob(pattern))):
        with open(p, encoding='utf-8', errors='replace') as fh:
            for line in fh:
                m = SNAP_RE.match(line)
                if m and 'pav[' in line:
                    k = 1 / 3.6 if m.group('unit') else 1.0
                    snap = {'overall': (float(m.group('ov')) * k, int(m.group('on')))}
                    b = {int(i): (float(e) * k, int(n)) for i, e, n in BUCKET_RE.findall(m.group('rest'))}
                    snap['buckets'] = [b.get(i, (0.0, 0)) for i in range(NB)]
                    for name, body in SURF_RE.findall(m.group('rest')):
                        vals = re.findall(r'([\d.]+)\(n=(\d+)\)', body)
                        snap[SURF_KEY[name]] = [(float(e) * k, int(n)) for e, n in vals]
                    snaps.append((parse_ts(m.group(1)), snap, p))
                    continue
                m = WAY_RE.match(line)
                if m:
                    ways.append((parse_ts(m.group(1)), int(m.group(4)), float(m.group(6))))
    snaps.sort(key=lambda x: x[0]); ways.sort(key=lambda x: x[0])
    # dedup: gli stessi log vengono scaricati più volte (le copie datate si sovrappongono)
    seen, uniq = set(), []
    for ts, snap, p in snaps:
        if ts not in seen:
            seen.add(ts); uniq.append((ts, snap, p))
    return uniq, sorted(set(ways))


def pick_snapshot(snaps, t0):
    before = [s for s in snaps if s[0] <= t0]
    if before:
        return before[-1], 'prima del giro'
    after = [s for s in snaps if s[0] > t0]
    return (after[0], 'PRIMO DISPONIBILE (dopo il giro)') if after else (None, 'nessuno')


# ── valutazione ─────────────────────────────────────────────────────────

def evaluate(factory, samples, ways, step_s=60, min_remaining_s=300, early_s=900, model=None):
    n = len(samples)
    if n < 2 * min_remaining_s:
        return None
    model = model or factory()
    errs, early = [], []
    t_start = samples[0][0]
    # tempo in movimento reale rimanente = somma dei dt (i campioni non sono
    # esattamente uno al secondo: contarli sottostima il reale del 3-4 %)
    rem_after = [0.0] * (n + 1)
    for k in range(n - 1, -1, -1):
        rem_after[k] = rem_after[k + 1] + samples[k][5]
    next_eval = t_start
    # passaggi way dentro il giro: (ts, durata) → f al momento, calcolato sui campioni del passaggio
    ride_ways = [(ts, dur) for ts, dur, _ in ways if t_start <= ts <= samples[-1][0]]
    wi, pass_f = 0, []   # (fondo, bucket, f_pass)
    for k, (t, v, g, surf, d, _dt) in enumerate(samples):
        while wi < len(ride_ways) and ride_ways[wi][0] <= t:
            ts, dur = ride_ways[wi]; wi += 1
            win = [s for s in samples[max(0, k - dur):k + 1] if s[0] >= ts - dur * 1000]
            if win:
                gm = sum(s[2] for s in win) / len(win)
                sm = max(set(s[3] for s in win), key=[s[3] for s in win].count)
                pass_f.append((sm, gm, model.factor(gm, sm), model.factor_class(gm, sm)))
        if t >= next_eval:
            next_eval = t + step_s * 1000
            remaining = rem_after[k]
            if remaining >= min_remaining_s:
                pred = sum(dd / model.predict(gg, ss) for (_, _, gg, ss, dd, _) in samples[k:])
                e = (pred - remaining) / remaining
                errs.append(e)
                if t - t_start <= early_s * 1000:
                    early.append(e)
        model.update(v, g, surf, _dt)
    if not errs:
        return None
    mem = [abs(math.log(fp / model.factor(gm, sm))) for sm, gm, fp, _ in pass_f if fp > 0]
    mis = [abs(math.log(fp / fc)) for sm, gm, fp, fc in pass_f if fp > 0 and fc > 0]
    return dict(
        mean_abs=sum(abs(e) for e in errs) / len(errs),
        mean_signed=sum(errs) / len(errs),
        max_abs=max(abs(e) for e in errs),
        early_min=min(early) if early else 0.0,
        early_max=max(early) if early else 0.0,
        minutes=len(errs),
        mem=(sum(mem) / len(mem)) if mem else None,
        mis=(sum(mis) / len(mis)) if mis else None,
        passes=len(mem),
    )


def variants(snap):
    return [
        lambda: FactorModel(snap, 'bucket', 120, 120, 120, name='PROD bucket pg120'),
        lambda: FactorModel(snap, 'bucket', 400, 120, 120, name='B    bucket pg400'),
        lambda: FactorModel(snap, 'surface', 120, 120, 120, name='A    surface pg120'),
        lambda: FactorModel(snap, 'surface', 400, 120, 120, name='A+B  surface pg400'),
        lambda: FactorModel(snap, 'hier', 120, 120, 120, name='H    hier pg120'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, name='H+B  hier pg400'),
        lambda: FactorModel(snap, 'hier', 400, 120, 60, name='H+B  hier pg400 S60'),
        lambda: FactorModel(snap, 'hier', 600, 120, 120, name='H+B  hier pg600'),
        lambda: FactorModel(snap, 'hier', 120, 120, 120, up=400, name='H+C  hier up400'),
        lambda: FactorModel(snap, 'bucket', 120, 120, 120, up=400, name='C    bucket up400'),
        lambda: FactorModel(snap, 'none', 120, 120, 120, name='none pg120'),
        lambda: FactorModel(snap, 'none', 100000, 120, 120, name='no factor'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_s=300, name='H+B  warm 5min'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_s=600, name='H+B  warm 10min'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, name='H+B  warm 1km'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=2000, name='H+B  warm 2km'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=3000, name='H+B  warm 3km'),
        lambda: FactorModel(snap, 'hier', 1000, 120, 120, name='H    hier pg1000'),
        lambda: FactorModel(snap, 'bucket', 400, 120, 120, warm_m=2000, name='B    warm 2km'),
        lambda: FactorModel(snap, 'none', 400, 120, 120, warm_m=2000, name='glob pg400 warm 2km'),
        lambda: FactorModel(snap, 'bucket', 400, 120, 120, warm_m=1000, name='B    warm 1km'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, split=3, name='H+B  w1km split@b3'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, split=4, name='H+B  w1km split@b4'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, split=3, split_glob=True, name='H+B  w1km split@b3 +glob'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, split=4, split_glob=True, name='H+B  w1km split@b4 +glob'),
        lambda: FactorModel(snap, 'bucket', 400, 120, 120, warm_m=1000, split=3, split_glob=True, name='B    w1km glob split@b3'),
        # 17/10: figli senza prior (media cumulativa), solo lo shrink verso il padre
        lambda: FactorModel(snap, 'hier', 400, 0, 120, warm_m=1000, name='H+B  w1km pl0'),
        lambda: FactorModel(snap, 'hier', 400, 0, 60, warm_m=1000, name='H+B  w1km pl0 S60'),
        lambda: FactorModel(snap, 'hier', 400, 0, 240, warm_m=1000, name='H+B  w1km pl0 S240'),
        lambda: FactorModel(snap, 'hier', 400, 30, 120, warm_m=1000, name='H+B  w1km pl30'),
        lambda: FactorModel(snap, 'bucket', 400, 0, 120, warm_m=1000, name='B    w1km pl0'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, desc='one', name='H+B  w1km desc one'),
        lambda: FactorModel(snap, 'hier', 400, 120, 120, warm_m=1000, desc='max', name='H+B  w1km desc max'),
    ]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('csv', nargs='+')
    ap.add_argument('--logs', default='', help='glob dei log (snapshot per giorno e righe WAY); assente = file condivisi dai tester: base vuota, --carry')
    ap.add_argument('--from', dest='from_day', default='')
    ap.add_argument('--trace', default='', help='traccia f nel tempo per la variante con questo nome')
    ap.add_argument('--legacy-six', action='store_true', help='layout a sei bucket (fino al 19/09)')
    ap.add_argument('--split', type=float, nargs='*', default=[], help='soglie di pendenza in più in salita, es. --split 20')
    ap.add_argument('--smooth-pred', action='store_true', help='pendenza smussata anche in previsione')
    ap.add_argument('--start', default='device', choices=['device', 'empty', 'nosurf'],
                    help='--carry: base di partenza = snapshot del dispositivo, vuota, o snapshot senza i bucket per fondo')
    ap.add_argument('--carry', action='store_true', help='in sequenza: parte dal primo snapshot e porta il modello di giro in giro, con finestre di base diverse')
    ap.add_argument('--only', nargs='*', default=[], help='stampa solo le varianti il cui nome contiene una di queste stringhe')
    args = ap.parse_args()
    global SMOOTH_PRED
    SMOOTH_PRED = args.smooth_pred
    set_thresholds(args.split, args.legacy_six)

    snaps, ways = load_logs(args.logs) if args.logs else ([], [])
    print(f"snapshot trovati: {len(snaps)}, passaggi way: {len(ways)}")
    if not snaps and not args.carry:
        print("senza log non c'è uno snapshot di partenza: usa --carry (base vuota, impara giro dopo giro)"); return
    if args.carry:
        return carry(args, snaps, ways)
    totals = {}
    for ride in load_rides(args.csv):
        if ride['day'] < args.from_day or ride['day'] in EXCLUDED_DAYS:
            continue
        samples = prepare(ride['rows'])
        if len(samples) < 900:
            continue
        picked, how = pick_snapshot(snaps, samples[0][0])
        if not picked:
            print(f"\n== {ride['day']}: nessuno snapshot, salto"); continue
        snap = picked[1]
        print(f"\n== giorno {ride['day']}  {len(samples)/60:.0f} min in movimento  snapshot {how}: "
              f"{datetime.fromtimestamp(picked[0]/1000):%Y-%m-%d %H:%M} (piano asfalto {snap.get('PAVED', [(0,0)]*3)[2][0]*3.6:.1f} km/h)")
        print(f"  {'variante':24s} {'|err|':>6s} {'segno':>6s} {'max':>6s} {'15min':>13s} {'mem':>6s} {'mis':>6s}")
        for cf in variants(snap):
            name = cf().name
            if args.only and not any(o in name for o in args.only):
                continue
            r = evaluate(cf, samples, ways)
            if not r:
                continue
            mem = f"{r['mem']*100:5.1f}%" if r['mem'] is not None else '   -  '
            mis = f"{r['mis']*100:5.1f}%" if r['mis'] is not None else '   -  '
            print(f"  {name:24s} {r['mean_abs']*100:5.1f}% {r['mean_signed']*100:+5.1f}% {r['max_abs']*100:5.1f}% "
                  f"{r['early_min']*100:+5.1f}..{r['early_max']*100:+5.1f}% {mem} {mis} ({r['passes']})")
            t = totals.setdefault(name, {'abs': [], 'signed': [], 'early': [], 'mem': [], 'mis': []})
            t['abs'].append(r['mean_abs']); t['signed'].append(r['mean_signed'])
            t['early'].append(max(abs(r['early_min']), abs(r['early_max'])))
            if r['mem'] is not None: t['mem'].append(r['mem'])
            if r['mis'] is not None: t['mis'].append(r['mis'])
        if args.trace:
            for cf in variants(snap):
                m = cf()
                if m.name.strip() != args.trace.strip():
                    continue
                print(f"  traccia {m.name}: min  f_glob  f_pav  f_unp  | foglie asfalto | foglie non asfalto")
                for k, (t, v, g, surf, d, _dt) in enumerate(samples):
                    m.update(v, g, surf)
                    if (k + 1) % 300 == 0:
                        pav = ' '.join(f"{shrink(m.leaf['PAVED'][i], shrink(m.cls[('PAVED', m.regime(i))], m.glob(i).f, m.s), m.s):.2f}" for i in range(NB))
                        unp = ' '.join(f"{shrink(m.leaf['UNPAVED'][i], shrink(m.cls[('UNPAVED', m.regime(i))], m.glob(i).f, m.s), m.s):.2f}" for i in range(NB))
                        gl = '/'.join(f"{e.f:.2f}" for e in m.g.values())
                        cp = '/'.join(f"{shrink(m.cls[k2], m.g.get(k2[1], m.g.get('ALL')).f, m.s):.2f}" for k2 in sorted(m.cls) if k2[0] == 'PAVED')
                        cu = '/'.join(f"{shrink(m.cls[k2], m.g.get(k2[1], m.g.get('ALL')).f, m.s):.2f}" for k2 in sorted(m.cls) if k2[0] == 'UNPAVED')
                        print(f"    {(k+1)//60:3d}  {gl}   {cp}   {cu}  | {pav} | {unp}")
    print("\n== media sui giorni")
    print(f"  {'variante':24s} {'|err|':>6s} {'segno':>6s} {'|15min|':>7s} {'mem':>6s} {'mis':>6s}")
    for name, t in sorted(totals.items(), key=lambda kv: sum(kv[1]['abs']) / len(kv[1]['abs'])):
        mem = f"{sum(t['mem'])/len(t['mem'])*100:5.1f}%" if t['mem'] else '   -  '
        mis = f"{sum(t['mis'])/len(t['mis'])*100:5.1f}%" if t['mis'] else '   -  '
        print(f"  {name:24s} {sum(t['abs'])/len(t['abs'])*100:5.1f}% {sum(t['signed'])/len(t['signed'])*100:+5.1f}% "
              f"{sum(t['early'])/len(t['early'])*100:6.1f}% {mem} {mis}")


def carry(args, snaps, ways):
    rides = [r for r in load_rides(args.csv) if r['day'] >= args.from_day and r['day'] not in EXCLUDED_DAYS]
    rides = [(r['day'], prepare(r['rows'])) for r in rides]
    rides = [(d, s) for d, s in rides if len(s) >= 900]
    first, how = pick_snapshot(snaps, rides[0][1][0][0]) if snaps else ((0, None), 'nessun log: base vuota')
    print(f"partenza dallo snapshot {datetime.fromtimestamp(first[0]/1000):%Y-%m-%d %H:%M} ({how}), {len(rides)} giri in sequenza, base di partenza: {args.start}")
    if first[1] is None or args.start == 'empty':
        first = (first[0], None)
    elif args.start == 'nosurf':
        first = (first[0], {k: v for k, v in first[1].items() if k in ('overall', 'buckets')})
    configs = [
        ('PROD base 6h',      dict(mode='bucket', pg=120, base_window=21600)),
        ('B    base 6h pg400', dict(mode='bucket', pg=400, base_window=21600)),
        ('PROD base 3h',      dict(mode='bucket', pg=120, base_window=10800)),
        ('PROD base 2h',      dict(mode='bucket', pg=120, base_window=7200)),
        ('PROD base 1h',      dict(mode='bucket', pg=120, base_window=3600)),
        ('PROD base 30min',   dict(mode='bucket', pg=120, base_window=1800)),
        ('B    base 2h pg400', dict(mode='bucket', pg=400, base_window=7200)),
        ('H+B  base 2h pg400', dict(mode='hier',   pg=400, base_window=7200)),
        ('no factor base 2h', dict(mode='none',   pg=100000, base_window=7200)),
        ('no factor base 6h', dict(mode='none',   pg=100000, base_window=21600)),
        ('solo per bucket',   dict(mode='bucket', pg=100000, base_window=21600)),
        ('solo globale pg400', dict(mode='none',  pg=400, base_window=21600)),
        ('PROD f-carry 0.5',  dict(mode='bucket', pg=120, base_window=21600, carry_f=0.5)),
        ('PROD f-carry 1.0',  dict(mode='bucket', pg=120, base_window=21600, carry_f=1.0)),
        ('B    f-carry 0.5',  dict(mode='bucket', pg=400, base_window=21600, carry_f=0.5)),
        ('B    f-carry 1.0',  dict(mode='bucket', pg=400, base_window=21600, carry_f=1.0)),
        ('H+B  base 6h pg400', dict(mode='hier',   pg=400, base_window=21600)),
        ('H+B  warm 5min',    dict(mode='hier',   pg=400, base_window=21600, warm_s=300)),
        ('H+B  warm 10min',   dict(mode='hier',   pg=400, base_window=21600, warm_s=600)),
        ('H+B  warm 500m',    dict(mode='hier',   pg=400, base_window=21600, warm_m=500)),
        ('H+B  warm 1km',     dict(mode='hier',   pg=400, base_window=21600, warm_m=1000)),
        ('H+B  warm 1.5km',   dict(mode='hier',   pg=400, base_window=21600, warm_m=1500)),
        ('H+B  warm 2km',     dict(mode='hier',   pg=400, base_window=21600, warm_m=2000)),
        ('H+B  warm 3km',     dict(mode='hier',   pg=400, base_window=21600, warm_m=3000)),
        ('H    hier pg1000',  dict(mode='hier',   pg=1000, base_window=21600)),
        ('B    warm 2km',     dict(mode='bucket', pg=400, base_window=21600, warm_m=2000)),
        ('glob pg400 warm 2km', dict(mode='none', pg=400, base_window=21600, warm_m=2000)),
        ('B    warm 1km',      dict(mode='bucket', pg=400, base_window=21600, warm_m=1000)),
        ('H+B  w1km split@b3', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, split=3)),
        ('H+B  w1km split@b4', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, split=4)),
        ('H+B  w1km split@b3 +glob', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, split=3, split_glob=True)),
        ('H+B  w1km split@b4 +glob', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, split=4, split_glob=True)),
        ('B    w1km glob split@b3', dict(mode='bucket', pg=400, base_window=21600, warm_m=1000, split=3, split_glob=True)),
        ('H+B  w1km pl0',      dict(mode='hier', pg=400, pl=0, base_window=21600, warm_m=1000)),
        ('H+B  w1km pl0 S60',  dict(mode='hier', pg=400, pl=0, s=60, base_window=21600, warm_m=1000)),
        ('H+B  w1km pl0 S240', dict(mode='hier', pg=400, pl=0, s=240, base_window=21600, warm_m=1000)),
        ('H+B  w1km pl30',     dict(mode='hier', pg=400, pl=30, base_window=21600, warm_m=1000)),
        ('B    w1km pl0',      dict(mode='bucket', pg=400, pl=0, base_window=21600, warm_m=1000)),
        # 08/12: discesa col genitore a 1.0 / a max(1.0, genitore). Carry su 17 giri:
        # 'one' 27,5 % contro 25,8 (le giornate veloci, f > 1, ci perdono), 'max' 25,7;
        # senza l'11/14 (294 %): 'one' 10,8 %, produzione 9,1, 'max' 8,9
        ('H+B  w1km desc one', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, desc='one')),
        ('H+B  w1km desc max', dict(mode='hier', pg=400, base_window=21600, warm_m=1000, desc='max')),
    ]
    print(f"  {'variante':20s} " + ' '.join(f"{d[5:]:>12s}" for d, _ in rides) + "   media |err|  segno")
    for name, kw in configs:
        if args.only and not any(o in name for o in args.only):
            continue
        m = FactorModel(first[1], name=name, **kw)
        cells, abs_, sg = [], [], []
        for day, samples in rides:
            m.new_ride()
            r = evaluate(None, samples, ways, model=m)
            if r:
                cells.append(f"{r['mean_abs']*100:4.1f}%{r['mean_signed']*100:+5.1f}"); abs_.append(r['mean_abs']); sg.append(r['mean_signed'])
            else:
                cells.append('      -     ')
        print(f"  {name:20s} " + ' '.join(f"{c:>12s}" for c in cells) + f"   {sum(abs_)/len(abs_)*100:5.1f}% {sum(sg)/len(sg)*100:+5.1f}%")


if __name__ == '__main__':
    main()
