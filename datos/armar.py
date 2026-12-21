"""Junta las fuentes en app/src/main/assets/antenas.csv: lat,lon,empresas,tipo,nombre
tipo: c = antena de OpenCelliD, t = torre de OpenStreetMap, l = localidad con 3G/4G segun ENACOM
empresas: C Claro, M Movistar, P Personal, ? sin confirmar"""
import csv, gzip, json, math, re
F = 'datos/fuentes/'
OP = {1: 'M', 7: 'M', 10: 'M', 70: 'M', 310: 'C', 320: 'C', 330: 'C', 34: 'P', 36: 'P', 340: 'P', 341: 'P'}
km = lambda a, b: math.hypot((a[0] - b[0]) * 111.2, (a[1] - b[1]) * 111.2 * math.cos(math.radians(a[0])))
pol = json.load(open(F + 'limite.json'))
def adentro(la, lo):
    r = False
    for (x1, y1), (x2, y2) in zip(pol, pol[1:]):
        if (y1 > la) != (y2 > la) and lo < (x2 - x1) * (la - y1) / (y2 - y1) + x1: r = not r
    return r
celdas = []
for r in csv.DictReader(gzip.open(F + 'opencellid-2015.csv.gz', 'rt')):
    o = OP.get(int(r['mnc']))
    if o: celdas.append((float(r['latitude']), float(r['longitude']), o, max(1, int(float(r['samples'])))))
for l in open(F + 'opencellid-2026.csv'):
    c = l.split(','); o = OP.get(int(c[2]))
    if o: celdas.append((float(c[7]), float(c[6]), o, max(1, int(c[9])) * 3))
# Las celdas de una misma antena quedan a pocos cientos de metros: se juntan
sitios = []
for la, lo, o, n in sorted(celdas, key=lambda c: -c[3]):
    if not adentro(la, lo): continue
    for s in sitios:
        if s[2] == o and km(s, (la, lo)) < .7: s[3] += n; break
    else: sitios.append([la, lo, o, n])
sitios = [s for s in sitios if s[3] > 1]
loc = []
for p in json.load(open(F + 'enacom.json')):
    for x in p['loc']:
        t = re.findall(r'<li><b>([^<]+)</b>', x['Contenido'])
        if not {'3G', '4G'} & set(t): continue
        n = re.sub(r'\s*\(.*', '', re.search(r'Localidad: </b>([^<]*)', x['Contenido']).group(1)).replace(',', ' ')
        la, lo = float(x['Position']['Lat']), float(x['Position']['Lng'])
        if -26.5 < la < -21.7 and -68.7 < lo < -62.2: loc.append((la, lo, n, '4G' if '4G' in t else '3G'))
torres = []
for e in json.load(open(F + 'osm.json'))['elements']:
    t = e['tags']; c = e.get('center', e)
    movil = t.get('communication:mobile_phone') == 'yes'
    if not (movil or t.get('tower:type') == 'communication' and not any(k.startswith('communication:') for k in t)): continue
    if not adentro(c['lat'], c['lon']) or any(km(x, (c['lat'], c['lon'])) < .4 for x in torres): continue
    op = (t.get('operator') or '').lower()
    torres.append((c['lat'], c['lon'], 'C' if 'claro' in op else 'P' if 'personal' in op or 'telecom' in op else 'M' if 'movistar' in op else '?', movil))
L = [f'{a[0]:.5f},{a[1]:.5f},{a[2]},c,' for a in sitios]
L += [f"{a[0]:.5f},{a[1]:.5f},{a[2]},{'t' if a[3] else 'u'}," for a in torres]
L += [f'{a[0]:.5f},{a[1]:.5f},?,l,{a[2]}|{a[3]}' for a in loc]
open('app/src/main/assets/antenas.csv', 'w').write('\n'.join(L) + '\n')
print(len(sitios), 'antenas,', len(torres), 'torres,', len(loc), 'localidades')
