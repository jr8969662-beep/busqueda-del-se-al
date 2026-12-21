package ar.buscasenal.app;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Relieve para usar sin internet: Salta y Jujuy vienen en la app y el resto se agrega por paquetes. Alturas cada 139 m, aproximadamente. */
public final class Terreno {
    public static final int FALTA = Integer.MIN_VALUE;
    private static final int L = 256;
    public final double mundo; // puntos en toda la vuelta al planeta

    /** Un rectángulo de cuadros; el índice dice dónde empieza cada uno y su largo es 0 si falta. */
    private static final class Bloque {
        final ByteBuffer datos;
        final int x0, y0, ancho, alto;
        Bloque(ByteBuffer b) {
            datos = b;
            if (b.getInt(0) != 0x52454C31) throw new IllegalArgumentException("relieve");
            x0 = b.getInt(8); y0 = b.getInt(12); ancho = b.getInt(16); alto = b.getInt(20);
        }
        int indice(int cx, int cy) {
            if (cx < x0 || cy < y0 || cx >= x0 + ancho || cy >= y0 + alto) return -1;
            int i = 24 + ((cy - y0) * ancho + cx - x0) * 8;
            return datos.getInt(i + 4) > 0 ? i : -1;
        }
    }

    private final List<Bloque> bloques = new ArrayList<>();
    private final Map<Integer, short[]> memoria = new LinkedHashMap<Integer, short[]>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, short[]> e) { return size() > 40; }
    };
    private int ultimo = -1;
    private short[] ultimoCuadro; // null: no hay relieve ahí

    public Terreno(ByteBuffer b) {
        mundo = Math.pow(2, b.getInt(4)) * L;
        agregar(b);
    }

    public void agregar(ByteBuffer b) {
        bloques.add(new Bloque(b));
        memoria.clear();
        ultimo = -1;
    }

    // Coordenadas en puntos del relieve
    public double x(double lon) { return (lon + 180) / 360 * mundo; }
    public double y(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * mundo;
    }
    public double lon(double x) { return x / mundo * 360 - 180; }
    public double lat(double y) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / mundo)))); }
    public double metrosPorPunto(double lat) { return 40075017 * Math.cos(Math.toRadians(lat)) / mundo; }

    public int altura(int x, int y) {
        int cx = Math.floorDiv(x, L), cy = Math.floorDiv(y, L), i = cy * 4096 + cx;
        if (i != ultimo) {
            short[] c = memoria.get(i);
            if (c == null && !memoria.containsKey(i)) memoria.put(i, c = abrir(cx, cy));
            ultimo = i;
            ultimoCuadro = c;
        }
        return ultimoCuadro == null ? FALTA : ultimoCuadro[Math.floorMod(y, L) * L + Math.floorMod(x, L)];
    }

    private short[] abrir(int cx, int cy) {
        ByteBuffer d = null;
        int pos = 0, n = 0;
        for (Bloque q : bloques) {
            int i = q.indice(cx, cy);
            if (i < 0) continue;
            d = q.datos.duplicate();
            pos = d.getInt(i);
            n = d.getInt(i + 4);
            break;
        }
        if (d == null) return null;
        byte[] c = new byte[n], b = new byte[L * L * 2];
        d.position(pos);
        d.get(c);
        Inflater f = new Inflater();
        try {
            f.setInput(c);
            for (int k = 0; k < b.length; ) {
                int r = f.inflate(b, k, b.length - k);
                if (r == 0) throw new IllegalStateException("relieve cortado");
                k += r;
            }
        } catch (DataFormatException e) {
            throw new IllegalStateException(e);
        } finally {
            f.end();
        }
        // Cada valor es la diferencia con el de la izquierda (o el de arriba, en la primera columna)
        short[] a = new short[L * L];
        for (int k = 0; k < a.length; k++) {
            int dif = (short) (b[k] << 8 | b[k + a.length] & 255);
            a[k] = (short) (dif + (k % L > 0 ? a[k - 1] : k > 0 ? a[k - L] : 0));
        }
        return a;
    }
}
