"""Routes OpenStreetMap autour de chaque radar fixe (35 m), calculées une fois à partir d'un extrait OSM.
Même calcul que Radar.fetchRoads dans l'appli. Sortie : une ligne par radar « n<TAB>route1~route2… »,
route = « noms|sensunique|cap|distance|limitation »."""
import sys, math, re, unicodedata, json, osmium

radars_file, boxes_out = sys.argv[1], sys.argv[2]
lines = [l.strip() for l in open(radars_file, encoding='utf-8') if l.strip() and not l.startswith('#')]
spots = []
for i, l in enumerate(lines):
    p = l.split(';')
    if len(p) >= 4: spots.append((i, float(p[2]), float(p[3])))

if len(sys.argv) == 3:   # étape 1 : carrés de 200 m autour des radars (pour osmium extract)
    polys = []
    for _, la, lo in spots:
        dy = 100 / 110540; dx = 100 / (111320 * math.cos(math.radians(la)))
        polys.append([[[lo-dx, la-dy], [lo+dx, la-dy], [lo+dx, la+dy], [lo-dx, la+dy], [lo-dx, la-dy]]])
    json.dump({"type": "Feature", "properties": {}, "geometry": {"type": "MultiPolygon", "coordinates": polys}}, open(boxes_out, 'w'))
    sys.exit(0)

HW = set("motorway motorway_link trunk trunk_link primary primary_link secondary secondary_link tertiary tertiary_link unclassified residential living_street road".split())
def norm(x):
    x = unicodedata.normalize('NFD', x.lower())
    x = re.sub(r'[̀-ͯ]+', '', x)
    return re.sub(r'[^a-z0-9]', '', x)

grid = {}
for s in spots: grid.setdefault((int(s[1] * 200), int(s[2] * 200)), []).append(s)
out = {}

class H(osmium.SimpleHandler):
    def way(self, w):
        t = w.tags
        hw = t.get('highway', '')
        if hw not in HW: return
        try: pts = [(n.lat, n.lon) for n in w.nodes]
        except osmium.InvalidLocationError: return
        if len(pts) < 2: return
        cells = set()
        for la, lo in pts:
            ci, cj = int(la * 200), int(lo * 200)
            for a in (-1, 0, 1):
                for b in (-1, 0, 1): cells.add((ci + a, cj + b))
        cand = [s for c in cells for s in grid.get(c, [])]
        if not cand: return
        ow = t.get('oneway', '')
        oneway = ow in ('yes', '1', 'true', '-1') or (ow != 'no' and (hw == 'motorway' or t.get('junction', '') in ('roundabout', 'circular')))
        names = ','.join(n for n in (norm(x) for x in (t.get('ref', '') + ';' + t.get('name', '')).split(';')) if n)
        ms = t.get('maxspeed', '').lower()
        m = re.match(r'\d+', ms)
        limit = int(m.group()) if m else (50 if 'urban' in ms else 80 if 'rural' in ms else 130 if 'motorway' in ms else 30 if 'zone30' in ms else None)
        for n, sla, slo in set(cand):
            kx = 111320 * math.cos(math.radians(sla)); ky = 110540
            best, cap = 1e18, 0.0
            for (a1, o1), (a2, o2) in zip(pts, pts[1:]):
                ax, ay = (o1 - slo) * kx, (a1 - sla) * ky
                bx, by = (o2 - slo) * kx, (a2 - sla) * ky
                dx, dy = bx - ax, by - ay; l2 = dx * dx + dy * dy
                u = 0.0 if l2 == 0 else max(0.0, min(1.0, -(ax * dx + ay * dy) / l2))
                d = math.hypot(ax + u * dx, ay + u * dy)
                if d < best: best, cap = d, (math.degrees(math.atan2(dx, dy)) + 360) % 360
            if best > 35: continue
            if ow == '-1': cap = (cap + 180) % 360
            out.setdefault(n, []).append(f"{names}|{1 if oneway else 0}|{round(cap)}|{round(best)}|{'' if limit is None else limit}")

H().apply_file(sys.argv[3], locations=True)
with open(boxes_out, 'w', encoding='utf-8') as f:
    f.write("# Routes OpenStreetMap (ODbL) à 35 m de chaque radar ; n° de radar<TAB>routes séparées par ~\n")
    for n, _, _ in spots:
        if n in out: f.write(f"{n}\t{'~'.join(sorted(set(out[n])))}\n")
print(len(out), "radars avec routes sur", len(spots))
