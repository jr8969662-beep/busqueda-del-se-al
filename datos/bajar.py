"""Baja antenas (OpenCelliD, CC BY-SA 4.0) y relieve (Terrain Tiles, AWS) y los recorta para la app."""
import gzip, io, json, math, struct, sys, urllib.request, zlib
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image

def bajar(u, h={}):
    for i in range(4):
        try: return urllib.request.urlopen(urllib.request.Request(u, headers={'User-Agent': 'busca-senal', **h}), timeout=120).read()
        except Exception as e:
            if i == 3: raise
            err = e
def tile(lat, lon, z):
    n = 2 ** z; r = math.radians(lat)
    return int((lon + 180) / 360 * n), int((1 - math.asinh(math.tan(r)) / math.pi) / 2 * n)

def relieve():
    # Salta y Jujuy, zoom 10: unos 139 m por punto
    Z = 10; x0, y0 = tile(-21.7, -68.7, Z); x1, y1 = tile(-26.5, -62.2, Z)
    def una(p):
        x, y = p
        a = np.asarray(Image.open(io.BytesIO(bajar(f'https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{Z}/{x}/{y}.png'))).convert('RGB')).astype(np.int32)
        return p, np.clip(np.rint((a[..., 0] * 256 + a[..., 1] + a[..., 2] / 256 - 32768)), 0, 7000).astype(np.int16)
    ps = [(x, y) for y in range(y0, y1 + 1) for x in range(x0, x1 + 1)]
    with ThreadPoolExecutor(16) as e: T = dict(e.map(una, ps))
    cuerpo, ind = b'', []
    for p in ps:
        a = T[p].astype(np.int32)
        d = a.copy(); d[:, 1:] -= a[:, :-1]; d[1:, 0] = a[1:, 0] - a[:-1, 0]
        d = d.astype('>i2')
        b = d.tobytes(); planos = b[0::2] + b[1::2]        # bytes altos y bajos separados: comprime mejor
        c = zlib.compress(planos, 9); ind.append((len(cuerpo), len(c))); cuerpo += c
    cab = struct.pack('>6i', 0x52454C31, Z, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    pos = len(cab) + 8 * len(ind)
    with open('app/src/main/assets/relieve.bin', 'wb') as f:
        f.write(cab); [f.write(struct.pack('>2i', pos + o, n)) for o, n in ind]; f.write(cuerpo)
    print('relieve', len(ps), 'cuadros', len(cuerpo) / 1e6, 'MB', 'max', max(int(t.max()) for t in T.values()))

relieve()
