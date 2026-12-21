"""Junta las fuentes de todo el pais en app/src/main/assets/antenas.csv: lat,lon,empresas,tipo,nombre
tipo: c = antena de OpenCelliD, t/u = torre de OpenStreetMap (u: no dice si es de celular), l = localidad con 3G/4G (ENACOM)
empresas: C Claro, M Movistar, P Personal, ? sin confirmar.   Necesita: pip install shapely"""
import csv, gzip, json, math, re
from collections import Counter, defaultdict
from shapely.geometry import MultiPolygon, Point, Polygon
from shapely.prepared import prep
F = 'datos/fuentes/'
OP = {1: 'M', 7: 'M', 10: 'M', 70: 'M', 310: 'C', 320: 'C', 330: 'C', 34: 'P', 36: 'P', 340: 'P', 341: 'P'}
km = lambda a, b: math.hypot((a[0] - b[0]) * 111.2, (a[1] - b[1]) * 111.2 * math.cos(math.radians(a[0])))
pais = MultiPolygon([Polygon(p) for p in json.load(open(F + 'limite.json'))]).buffer(0)
justo, holgado = prep(pais), prep(pais.buffer(.05))

class Cerca:
    """Busca vecinos sin comparar todo con todo."""
    def __init__(s, r): s.g = defaultdict(list); s.r = r; s.t = r / 60
    def k(s, a): return int(a[0] // s.t), int(a[1] // s.t)
    def buscar(s, a, f=lambda x: True):
        i, j = s.k(a)
        for u in range(i - 1, i + 2):
            for v in range(j - 1, j + 2):
                for x in s.g[u, v]:
                    if f(x) and km(x, a) < s.r: return x
    def poner(s, x): s.g[s.k(x)].append(x)

celdas = {}  # la fuente mas nueva pisa a la anterior
def poner(mnc, lac, cid, la, lo, n):
    if int(mnc) in OP: celdas[int(mnc), int(lac), int(cid)] = (la, lo, OP[int(mnc)], n)
for r in csv.DictReader(gzip.open(F + 'opencellid-2015.csv.gz', 'rt')):
    poner(r['mnc'], r['lac'], r['cid'], float(r['latitude']), float(r['longitude']), max(1, int(float(r['samples'] or 0))))
for l in gzip.open(F + 'opencellid-2024.gz', 'rt'):
    la, lo, p = json.loads(l); poner(p['net'], p['area'], p['cell'], la, lo, max(1, p['samples']) * 2)
for l in gzip.open(F + 'opencellid-2026.csv.gz', 'rt'):
    c = l.split(','); poner(c[2], c[3], c[4], float(c[7]), float(c[6]), max(1, int(c[9])) * 3)
# Las celdas de una misma antena quedan a pocos cientos de metros: se juntan
g, sitios = Cerca(.7), []
for la, lo, o, n in sorted(celdas.values(), key=lambda c: -c[3]):
    if not holgado.contains(Point(lo, la)): continue
    s = g.buscar((la, lo), lambda x: x[2] == o)
    if s: s[3] += n
    else: s = [la, lo, o, n]; g.poner(s); sitios.append(s)
sitios = [s for s in sitios if s[3] > 1]
loc = {}
for p in json.load(open(F + 'enacom.json')):
    for x in p['loc']:
        t = re.findall(r'<li><b>([^<]+)</b>', x['Contenido'])
        if not {'3G', '4G'} & set(t): continue
        n = re.sub(r'\s*\(.*', '', re.search(r'Localidad: </b>([^<]*)', x['Contenido']).group(1)).replace(',', ' ').replace('|', ' ').strip()
        la, lo = float(x['Position']['Lat']), float(x['Position']['Lng'])
        if holgado.contains(Point(lo, la)): loc[n, round(la, 3), round(lo, 3)] = (la, lo, n, '4G' if '4G' in t else '3G')
g, torres = Cerca(.4), []
for e in sorted(json.load(open(F + 'osm.json'))['elements'], key=lambda e: e['tags'].get('communication:mobile_phone') != 'yes'):
    t = e['tags']; c = e.get('center', e); a = (c['lat'], c['lon']); movil = t.get('communication:mobile_phone') == 'yes'
    if not (movil or t.get('tower:type') == 'communication' and not any(k.startswith('communication:') for k in t)): continue
    if not justo.contains(Point(a[1], a[0])) or g.buscar(a): continue
    op = (t.get('operator') or '').lower()
    x = (*a, 'C' if 'claro' in op else 'P' if 'personal' in op or 'telecom' in op else 'M' if 'movistar' in op or 'telef' in op else '?', movil)
    g.poner(x); torres.append(x)
L = [f'{a[0]:.4f},{a[1]:.4f},{a[2]},c,' for a in sitios]
L += [f"{a[0]:.4f},{a[1]:.4f},{a[2]},{'t' if a[3] else 'u'}," for a in torres]
L += [f'{a[0]:.4f},{a[1]:.4f},?,l,{a[2]}|{a[3]}' for a in loc.values()]
open('app/src/main/assets/antenas.csv', 'w').write('\n'.join(L) + '\n')
print(len(celdas), 'celdas:', len(sitios), 'antenas', Counter(s[2] for s in sitios), len(torres), 'torres', len(loc), 'localidades')
