#!/usr/bin/env python3
"""Georeference the FAA airport diagrams and write their pavement and taxiway names as map layers.

The FAA publishes one vector PDF per airport diagram (d-TPP). They carry no geodata, but every
diagram has latitude and longitude tick labels on its border (33°26.5'N ...). Labels of one kind
lie on a straight border line, so their positions are linear in their values; that gives the scale
and rotation, and where the two lines meet pins the diagram to the ground. The FAA's runway end
coordinates (NASR, from aviation.sqlite) then check the result: a diagram is kept only if its
runways land on its pavement.

Output (data/build/):  diagram_pavement.geojson   pavement polygons (runways, taxiways, aprons)
                       diagram_labels.geojson     taxiway names with their rotation
                       diagrams.json              what was placed and what was skipped, and why

Best effort: any airport that can't be placed is skipped, and nothing here stops the build.
Needs: pymupdf, shapely, pillow (pip install pymupdf shapely pillow).
"""
import argparse, json, math, os, re, sqlite3, sys, time, urllib.request
import xml.etree.ElementTree as ET

import numpy as np
import pymupdf
from shapely.geometry import Polygon, mapping
from shapely.ops import unary_union

UA = {"User-Agent": "flightplan-pipeline"}
LABEL_RX = re.compile(r"(\d{1,3})\s*°\s*(\d{1,2}(?:\.\d+)?)\s*['′’]?\s*([NSEW])")
TAXI_RX = re.compile(r"^[A-Z]{1,2}\d{0,2}$")
M_PER_DEG_LAT = 110574.0


def get(url, tries=3, timeout=60):
    for i in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=timeout) as r:
                return r.read()
        except Exception:
            if i == tries - 1:
                raise
            time.sleep(2 * (i + 1))


def dtpp_cycle():
    """The d-TPP cycle id (YYNN) of the current edition."""
    x = get("https://external-api.faa.gov/apra/dtpp/info?edition=current").decode()
    date = re.search(r"<editionDate>(\d+)/(\d+)/(\d+)</editionDate>", x)
    num = re.search(r"<editionNumber>(\d+)</editionNumber>", x)
    return f"{int(date[3]) % 100:02d}{int(num[1]):02d}"


def diagram_list(cycle):
    """[(icao, faa id, pdf name)] for every airport diagram in the cycle's metafile."""
    xml = get(f"https://aeronav.faa.gov/d-tpp/{cycle}/xml_data/d-TPP_Metafile.xml", timeout=180)
    root = ET.fromstring(xml.lstrip(b"\xef\xbb\xbf"))
    out = []
    for ap in root.iter("airport_name"):
        for rec in ap.iter("record"):
            if rec.findtext("chart_code") == "APD" and rec.findtext("chart_name") == "AIRPORT DIAGRAM":
                out.append((ap.get("icao_ident") or "", ap.get("apt_ident") or "", rec.findtext("pdf_name")))
    return out


# ---- georeferencing -----------------------------------------------------------------------

def tick_labels(page):
    out = []
    for b in page.get_text("dict")["blocks"]:
        for ln in b.get("lines", []):
            txt = "".join(s["text"] for s in ln["spans"]).strip().replace(" ", " ")
            m = LABEL_RX.fullmatch(txt)
            if not m:
                continue
            v = int(m[1]) + float(m[2]) / 60
            if m[3] in "SW":
                v = -v
            x0, y0, x1, y1 = ln["bbox"]
            out.append(("lat" if m[3] in "NS" else "lon", v, np.array([(x0 + x1) / 2, (y0 + y1) / 2])))
    return out


def _line(items):
    v = np.array([i[0] for i in items])
    P = np.array([i[1] for i in items])
    A = np.c_[v - v.mean(), np.ones(len(v))]
    sol = np.linalg.lstsq(A, P, rcond=None)[0]
    res = P - A @ sol
    return sol[0], sol[1] - sol[0] * v.mean(), float(np.sqrt((res ** 2).sum(1).mean()))


class Frame:
    """PDF points <-> metres east / north of (lat0, lon0)."""

    def __init__(self, lat0, lon0, s, e, n, P):
        self.lat0, self.lon0, self.s, self.e, self.n, self.P = lat0, lon0, s, e, n, P
        self.m_lon = 111320.0 * math.cos(math.radians(lat0))

    def to_pdf(self, lat, lon):
        E, N = (lon - self.lon0) * self.m_lon, (lat - self.lat0) * M_PER_DEG_LAT
        return self.P + self.s * (E * self.e + N * self.n)

    def to_ll(self, p):
        d = (np.asarray(p) - self.P) / self.s
        E, N = d @ self.e, d @ self.n
        return self.lon0 + E / self.m_lon, self.lat0 + N / M_PER_DEG_LAT


def solve(labels, lat0, lon0):
    la = [(v, p) for k, v, p in labels if k == "lat"]
    lo = [(v, p) for k, v, p in labels if k == "lon"]
    if len(la) < 2 or len(lo) < 2:
        return None, "fewer than two latitude or longitude labels"
    vN, pN, rN = _line(la)
    vE, pE, rE = _line(lo)
    m_lon = 111320.0 * math.cos(math.radians(lat0))
    sN, sE = np.linalg.norm(vN) / M_PER_DEG_LAT, np.linalg.norm(vE) / m_lon
    n, e = vN / np.linalg.norm(vN), vE / np.linalg.norm(vE)
    if abs(sN - sE) / max(sN, sE) > 0.03:
        return None, f"north and east scales disagree ({sN:.4f} / {sE:.4f})"
    if n[0] * e[1] - n[1] * e[0] < 0.995:
        return None, "labels are not on perpendicular lines"
    P = np.linalg.solve(np.array([n, e]), np.array([n @ (pN + vN * lat0), e @ (pE + vE * lon0)]))
    return Frame(lat0, lon0, (sN + sE) / 2, e, n, P), ""


# ---- pavement ----------------------------------------------------------------------------

def _is_pavement(fill):
    return fill and abs(fill[0] - fill[1]) < 0.02 and abs(fill[1] - fill[2]) < 0.02 and 0.55 < fill[0] < 0.92


def _subpaths(items, steps=6):
    rings, cur = [], []
    for it in items:
        if it[0] in ("l", "c"):
            p0 = it[1]
            if cur and (abs(cur[-1][0] - p0.x) > 0.01 or abs(cur[-1][1] - p0.y) > 0.01):
                rings.append(cur)
                cur = []
            if not cur:
                cur = [(p0.x, p0.y)]
            if it[0] == "l":
                cur.append((it[2].x, it[2].y))
            else:
                a, b, c, d = it[1], it[2], it[3], it[4]
                for t in np.linspace(0, 1, steps + 1)[1:]:
                    u = 1 - t
                    cur.append((u ** 3 * a.x + 3 * u * u * t * b.x + 3 * u * t * t * c.x + t ** 3 * d.x,
                                u ** 3 * a.y + 3 * u * u * t * b.y + 3 * u * t * t * c.y + t ** 3 * d.y))
        elif it[0] == "re":
            r = it[1]
            rings.append([(r.x0, r.y0), (r.x1, r.y0), (r.x1, r.y1), (r.x0, r.y1)])
        elif it[0] == "qu":
            q = it[1]
            rings.append([(q.ul.x, q.ul.y), (q.ur.x, q.ur.y), (q.lr.x, q.lr.y), (q.ll.x, q.ll.y)])
    if cur:
        rings.append(cur)
    return [r for r in rings if len(r) >= 3]


def pavement(page):
    """Union of the diagram's gray fills as a shapely geometry in PDF points (holes kept)."""
    parts = []
    for d in page.get_drawings():
        if not _is_pavement(d.get("fill")):
            continue
        shape = None
        for ring in _subpaths(d["items"]):
            poly = Polygon(ring)
            if not poly.is_valid:
                poly = poly.buffer(0)
            if poly.is_empty:
                continue
            shape = poly if shape is None else shape.symmetric_difference(poly)  # even-odd: inner rings are holes
        if shape is not None and not shape.is_empty:
            parts.append(shape)
    return unary_union(parts) if parts else None


def taxi_names(page):
    """Taxiway designators: short A-Z / A-Z0-9 text. Returns (text, centre in PDF pts, direction)."""
    out = []
    for b in page.get_text("dict")["blocks"]:
        for ln in b.get("lines", []):
            for sp in ln["spans"]:
                t = sp["text"].strip()
                if TAXI_RX.match(t) and sp["size"] < 10.5 and not LABEL_RX.match(t):
                    x0, y0, x1, y1 = sp["bbox"]
                    out.append((t, np.array([(x0 + x1) / 2, (y0 + y1) / 2]), ln["dir"]))
    return out


def runways_of(con, icao, faa_id):
    row = con.execute("select site_no,lat,lon from airport where icao=?", (icao,)).fetchone() if icao else None
    row = row or con.execute("select site_no,lat,lon from airport where id=?", (faa_id,)).fetchone()
    if not row:
        return None, None, []
    ends = {}
    for rid, eid, la, lo in con.execute("select rwy_id,end_id,lat,lon from runway_end where site_no=?", (row[0],)):
        if la is not None and lo is not None:
            ends.setdefault(rid, []).append((la, lo))
    return row[1], row[2], [v for v in ends.values() if len(v) == 2]


def check_runways(frame, pav, rwys, page):
    """Fraction of runway centre-line samples that fall on (or within 3 pt of) the pavement."""
    from shapely.geometry import Point
    hit = tot = 0
    drawn = [Polygon([(a[0] + dy, a[1] - dx), (b[0] + dy, b[1] - dx), (b[0] - dy, b[1] + dx), (a[0] - dy, a[1] + dx)]) for a, b, L in pdf_runways(page) for dx, dy in [((b - a)[0] / L * 3, (b - a)[1] / L * 3)]]
    near = unary_union([pav.buffer(3)] + drawn)
    for a, b in rwys:
        A, B = frame.to_pdf(*a), frame.to_pdf(*b)
        for t in np.linspace(0.08, 0.92, 12):
            p = A + (B - A) * t
            tot += 1
            hit += near.contains(Point(p[0], p[1]))
    return hit / tot if tot else 0.0


def pdf_runways(page):
    """Runways as drawn: long thin black rectangles. Returns [(end A, end B, length)] in PDF points."""
    out = []
    for d in page.get_drawings():
        f = d.get("fill")
        if not f or max(f) > 0.05:
            continue
        for ring in _subpaths(d["items"]):
            pg = Polygon(ring)
            if pg.is_empty or pg.area < 30:
                continue
            xs, ys = pg.minimum_rotated_rectangle.exterior.coords.xy
            sides = [(math.hypot(xs[i + 1] - xs[i], ys[i + 1] - ys[i]), i) for i in range(2)]
            (L, i), (W, _) = max(sides), min(sides)
            if W < 1.2 or W > 12 or L < 15 or L / W < 8:
                continue
            j = i  # the long side runs from corner i to i+1; the centre line joins the midpoints of the short sides
            a = np.array([(xs[j] + xs[(j + 3) % 4]) / 2, (ys[j] + ys[(j + 3) % 4]) / 2])
            b = np.array([(xs[j + 1] + xs[(j + 2) % 4]) / 2, (ys[j + 1] + ys[(j + 2) % 4]) / 2])
            out.append((a, b, L))
    out.sort(key=lambda r: -r[2])
    return out


def rwy_numbers(page):
    """Printed runway numbers (7L, 25R, 08...) with their positions."""
    rx = re.compile(r"^\d{1,2}[LRC]?$")
    out = []
    for b in page.get_text("dict")["blocks"]:
        for ln in b.get("lines", []):
            for sp in ln["spans"]:
                t = sp["text"].strip()
                if rx.match(t) and 1 <= int(re.match(r"\d+", t)[0]) <= 36:
                    x0, y0, x1, y1 = sp["bbox"]
                    out.append((t.lstrip("0"), np.array([(x0 + x1) / 2, (y0 + y1) / 2])))
    return out


def _frame_from_pair(lat0, lon0, A, B, a_pdf, b_pdf):
    """Similarity (proper rotation + scale) taking ground vector A->B (metres E,N) onto PDF a->b."""
    zg = complex(B[0] - A[0], B[1] - A[1])
    zp = complex(b_pdf[0] - a_pdf[0], b_pdf[1] - a_pdf[1])
    s = abs(zp) / abs(zg)
    phi = math.atan2(zp.imag, zp.real) + math.atan2(zg.imag, zg.real)
    e = np.array([math.cos(phi), math.sin(phi)])
    n = np.array([math.sin(phi), -math.cos(phi)])
    P = np.asarray(a_pdf) - s * (A[0] * e + A[1] * n)
    return Frame(lat0, lon0, s, e, n, P)


def solve_from_runways(page, con, icao, faa_id, pav=None, rwys=None):
    """Place a diagram without tick labels by matching its drawn runways to the FAA runway ends."""
    lat0, lon0, _ = runways_of(con, icao, faa_id)
    row = con.execute("select site_no from airport where icao=?", (icao,)).fetchone() if icao else None
    row = row or con.execute("select site_no from airport where id=?", (faa_id,)).fetchone()
    ends = {}
    for rid, eid, la, lo in con.execute("select rwy_id,end_id,lat,lon from runway_end where site_no=?", (row[0],)):
        if la is not None and lo is not None:
            ends.setdefault(rid, []).append((eid, la, lo))
    ref = Frame(lat0, lon0, 1, np.array([1.0, 0]), np.array([0, -1.0]), np.zeros(2))
    gr = []  # [(designators, A, B, length)] in metres
    for v in ends.values():
        if len(v) != 2:
            continue
        pa = [(lo - lon0) * ref.m_lon for _, la, lo in v], [(la - lat0) * M_PER_DEG_LAT for _, la, lo in v]
        A, B = (pa[0][0], pa[1][0]), (pa[0][1], pa[1][1])
        gr.append(((v[0][0].lstrip("0"), v[1][0].lstrip("0")), A, B, math.hypot(B[0] - A[0], B[1] - A[1])))
    pr = pdf_runways(page)
    if not gr or not pr:
        return None, "no runways found in the diagram"
    nums = rwy_numbers(page)

    cands = []
    for i in range(min(4, len(pr))):          # longest drawn runways
        a_pdf, b_pdf, Lp = pr[i]
        for des, A, B, Lg in gr:
            if Lg < 100:
                continue
            for flip in (False, True):
                (p, q) = (A, B) if not flip else (B, A)
                s = Lp / Lg
                if not 0.03 < s < 1.5:
                    continue
                fr = _frame_from_pair(lat0, lon0, p, q, a_pdf, b_pdf)
                matched = 0.0
                for des2, A2, B2, L2 in gr:
                    pa2, pb2 = fr.P + fr.s * (A2[0] * fr.e + A2[1] * fr.n), fr.P + fr.s * (B2[0] * fr.e + B2[1] * fr.n)
                    tol = max(4.0, 0.04 * L2 * fr.s)
                    for a2, b2, _ in pr:
                        if (np.linalg.norm(pa2 - a2) < tol and np.linalg.norm(pb2 - b2) < tol) or \
                           (np.linalg.norm(pa2 - b2) < tol and np.linalg.norm(pb2 - a2) < tol):
                            matched += L2
                            break
                # the printed runway numbers should sit just off the right end
                hits = 0
                for des2, A2, B2, L2 in gr:
                    for dnum, X in zip(des2, (A2, B2)):
                        px = fr.P + fr.s * (X[0] * fr.e + X[1] * fr.n)
                        hits += any(t == dnum and np.linalg.norm(c - px) < 30 for t, c in nums)
                cands.append((matched + 150 * hits, fr))
    if not cands:
        return None, "drawn runways don't match the FAA runways"
    cands.sort(key=lambda c: -c[0])
    top = cands[0]
    if top[0] <= 0:
        return None, "drawn runways don't match the FAA runways"

    def same(f, g):  # the same placement reached from another drawn segment
        return np.linalg.norm(f.P - g.P) < 6 and np.linalg.norm(f.e - g.e) < 0.03 and abs(f.s - g.s) / g.s < 0.03
    # Distinct placements that score (nearly) as well as the best one: symmetric layouts, a runway drawn
    # either way round, no readable runway numbers. Break the tie rather than give up.
    group = []
    for sc, fr in cands:
        if sc < top[0] * 0.98:
            break
        if not any(same(fr, g[1]) for g in group):
            group.append((sc, fr))
        if len(group) >= 8:
            break
    if len(group) == 1:
        return top[1], ""
    # 1) how well the runways land on the drawn pavement, 2) charts are drawn roughly north-up
    def key(c):
        fit = check_runways(c[1], pav, rwys, page) if pav is not None and rwys else 0.0
        return (round(fit, 1), -c[1].n[1] * 0.5 + 0.5, c[0])
    group.sort(key=key, reverse=True)
    best, rival = key(group[0]), key(group[1])
    if best[0] == rival[0] and abs(best[1] - rival[1]) < 0.05:
        return None, "ambiguous match (identical fit and the same orientation)"
    return group[0][1], ""


def place(pdf_bytes, con, icao, faa_id, min_fit=0.85):
    lat0, lon0, rwys = runways_of(con, icao, faa_id)
    if lat0 is None:
        return None, "airport not in the FAA database"
    if not rwys:
        return None, "no runway ends to check against"
    page = pymupdf.open(stream=pdf_bytes, filetype="pdf")[0]
    pav = pavement(page)
    if pav is None:
        return None, "no pavement fills"
    how = "tick labels"
    frame, why = solve(tick_labels(page), lat0, lon0)
    if frame is not None and check_runways(frame, pav, rwys, page) < min_fit:
        frame, why = None, "tick labels don't line the runways up"
    if frame is None:
        how = "runways"
        frame, why2 = solve_from_runways(page, con, icao, faa_id, pav, rwys)
        if frame is None:
            return None, f"{why}; {why2}"
    fit = check_runways(frame, pav, rwys, page)
    if fit < min_fit:
        return None, f"runways don't land on the pavement ({fit:.0%})"
    return (frame, pav, taxi_names(page), fit, page.rect, how), ""


def to_features(icao, frame, pav, names, rect):
    feats, lab = [], []
    geoms = list(pav.geoms) if hasattr(pav, "geoms") else [pav]
    for g in geoms:
        if g.area < 4:  # specks
            continue
        g = g.simplify(0.15, preserve_topology=True)
        if g.is_empty:
            continue
        for poly in (list(g.geoms) if hasattr(g, "geoms") else [g]):
            if poly.geom_type != "Polygon" or poly.is_empty:
                continue
            ring = lambda r: [list(map(lambda v: round(v, 7), frame.to_ll(p))) for p in r.coords]
            coords = [ring(poly.exterior)] + [ring(i) for i in poly.interiors]
            feats.append({"type": "Feature", "properties": {"icao": icao}, "tippecanoe": {"minzoom": 11},
                          "geometry": {"type": "Polygon", "coordinates": coords}})
    inside = pav.buffer(25)
    from shapely.geometry import Point
    for text, p, d in names:
        if not inside.contains(Point(p[0], p[1])):
            continue
        # text angle on the ground: direction of the PDF line expressed against north
        ang = math.degrees(math.atan2(d[1], d[0]))
        east_ang = math.degrees(math.atan2(frame.e[1], frame.e[0]))
        rot = (ang - east_ang) % 360
        rot = round(rot - 180 if 90 < rot <= 270 else rot, 1)  # never upside down
        lon, lat = frame.to_ll(p)
        lab.append({"type": "Feature", "properties": {"icao": icao, "text": text, "rot": rot}, "tippecanoe": {"minzoom": 13},
                    "geometry": {"type": "Point", "coordinates": [round(lon, 7), round(lat, 7)]}})
    return feats, lab


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--db", default="data/build/aviation.sqlite")
    ap.add_argument("--out", default="data/build")
    ap.add_argument("--cache", default="data/raw/diagrams", help="downloaded PDFs (deleted afterwards unless --keep)")
    ap.add_argument("--only", help="comma-separated ICAO ids (testing)")
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--keep", action="store_true")
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)
    os.makedirs(a.cache, exist_ok=True)
    con = sqlite3.connect(f"file:{a.db}?mode=ro", uri=True)

    cycle = dtpp_cycle()
    lst = diagram_list(cycle)
    if a.only:
        want = set(a.only.split(","))
        lst = [x for x in lst if x[0] in want or x[1] in want]
    if a.limit:
        lst = lst[: a.limit]
    print(f"d-TPP cycle {cycle}: {len(lst)} airport diagrams")

    pav, labs, report = [], [], {"cycle": cycle, "placed": {}, "skipped": {}}
    for i, (icao, faa_id, pdf) in enumerate(lst, 1):
        name = icao or faa_id
        path = os.path.join(a.cache, pdf)
        try:
            if not os.path.exists(path):
                with open(path, "wb") as f:
                    f.write(get(f"https://aeronav.faa.gov/d-tpp/{cycle}/{pdf}"))
            res, why = place(open(path, "rb").read(), con, icao, faa_id)
        except Exception as ex:  # one bad PDF must not stop the rest
            res, why = None, f"{type(ex).__name__}: {ex}"
        if res is None:
            report["skipped"][name] = why
            print(f"[{i}/{len(lst)}] {name}: skipped, {why}")
            continue
        frame, p, names, fit, rect, how = res
        f, l = to_features(name, frame, p, names, rect)
        pav += f
        labs += l
        report["placed"][name] = {"fit": round(fit, 2), "by": how, "scale_m_per_pt": round(1 / frame.s, 2), "labels": len(l)}
        print(f"[{i}/{len(lst)}] {name}: ok ({how}), runway fit {fit:.0%}, {len(f)} polygons, {len(l)} names")

    for fn, feats in (("diagram_pavement", pav), ("diagram_labels", labs)):
        with open(os.path.join(a.out, fn + ".geojson"), "w") as f:
            json.dump({"type": "FeatureCollection", "features": feats}, f, separators=(",", ":"))
    json.dump(report, open(os.path.join(a.out, "diagrams.json"), "w"), indent=1)
    print(f"placed {len(report['placed'])}, skipped {len(report['skipped'])}")
    if not a.keep:
        for fn in os.listdir(a.cache):
            os.remove(os.path.join(a.cache, fn))


if __name__ == "__main__":
    sys.exit(main())
