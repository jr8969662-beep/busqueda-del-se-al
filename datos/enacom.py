"""Localidades con 3G/4G según el mapa público de conectividad de ENACOM."""
import http.cookiejar, json, re, time, urllib.parse, urllib.request
B = 'https://indicadores.enacom.gob.ar'
op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
op.addheaders = [('User-Agent', 'busca-senal (github jr8969662-beep)')]
r = urllib.request.Request(B + '/Cascading.asmx/LoadProvincias', json.dumps({'knownCategoryValues': '', 'category': 'provinciaId'}).encode(), {'Content-Type': 'application/json; charset=utf-8'})
P = json.load(op.open(r, timeout=60))['d']; print([(p['name'], p['value']) for p in P])
res = []
for p in P:
    if p['name'].strip().upper() not in ('SALTA', 'JUJUY', 'TUCUMÁN', 'TUCUMAN', 'CATAMARCA'): continue
    h = op.open(B + '/Mapas/conectividad', timeout=90).read().decode()
    f = dict(re.findall(r'<input type="hidden" name="([^"]+)"[^>]*?value="([^"]*)"', h))
    f.update({'__EVENTTARGET': 'ctl00$MainContent$BtnBuscar', '__EVENTARGUMENT': '', 'ctl00$MainContent$ddlProvincia': p['value'],
              'ctl00$MainContent$cdlProvincia_ClientState': f"{p['value']}:::{p['name']}:::", 'ctl00$MainContent$ddlPartido': '', 'ctl00$MainContent$ddlLocalidad': '',
              'serviciosSelect': 'Servicios'})
    h = op.open(B + '/Mapas/conectividad', urllib.parse.urlencode(f).encode(), timeout=180).read().decode()
    m = re.search(r'var marcadores = (\[.*?\]);\s*\n', h, re.S)
    L = json.loads(m.group(1)) if m else []
    print(p['name'], len(L), L[:1]); res.append({'prov': p['name'], 'loc': L}); time.sleep(3)
json.dump(res, open('datos/fuentes/enacom.json', 'w'), ensure_ascii=False)
