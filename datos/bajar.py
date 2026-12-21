"""Baja el relieve (Terrain Tiles, AWS) en paquetes, para todo el pais."""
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

def cuadro(p):
    x, y = p
    a = np.asarray(Image.open(io.BytesIO(bajar(f'https://s3.amazonaws.com/elevation-tiles-prod/terrarium/10/{x}/{y}.png'))).convert('RGB')).astype(np.int32)
    a = np.clip(np.rint(a[..., 0] * 256 + a[..., 1] + a[..., 2] / 256 - 32768), 0, 7000).astype(np.int32)
    d = a.copy(); d[:, 1:] -= a[:, :-1]; d[1:, 0] = a[1:, 0] - a[:-1, 0]
    b = d.astype('>i2').tobytes()
    return zlib.compress(b[0::2] + b[1::2], 9)   # bytes altos y bajos separados: comprime mejor

def paquete(archivo, x0, y0, w, h, T):
    """Cabecera, indice (posicion y largo de cada cuadro; largo 0 si falta) y los cuadros."""
    pos = 24 + 8 * w * h; ind = cuerpo = b''
    for y in range(y0, y0 + h):
        for x in range(x0, x0 + w):
            c = T.get((x, y), b''); ind += struct.pack('>2i', pos + len(cuerpo), len(c)); cuerpo += c
    d = struct.pack('>6i', 0x52454C31, 10, x0, y0, w, h) + ind + cuerpo
    open(archivo, 'wb').write(d); return d

# Un paquete cada 8 x 8 cuadros (unos 250 km). Salta y Jujuy ya vienen dentro de la app
import hashlib, os
bx0, by0, bw, bh = struct.unpack('>4i', open('app/src/main/assets/relieve.bin', 'rb').read(24)[8:])
C = [tuple(c) for c in json.load(open('datos/fuentes/cuadros.json')) if not (bx0 <= c[0] < bx0 + bw and by0 <= c[1] < by0 + bh)]
with ThreadPoolExecutor(24) as e: T = dict(zip(C, e.map(cuadro, C)))
os.makedirs('salida', exist_ok=True); L = []
for X, Y in sorted({(x // 8, y // 8) for x, y in C}):
    n = f'relieve-{X}-{Y}.bin'
    d = paquete('salida/' + n, X * 8, Y * 8, 8, 8, T)
    L.append(f'{n},{len(d)},{hashlib.sha256(d).hexdigest()},{X * 8 + 4},{Y * 8 + 4}')
open('salida/indice.txt', 'w').write('\n'.join(L) + '\n')
print(len(L), 'paquetes', sum(len(c) for c in T.values()) / 1e6, 'MB')
