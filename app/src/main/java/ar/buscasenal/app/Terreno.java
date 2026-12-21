package ar.buscasenal.app;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Relieve de Salta y Jujuy guardado en la app: alturas cada 139 m, aproximadamente. */
public final class Terreno {
    public static final int FALTA = Integer.MIN_VALUE;
    private static final int L = 256;
    private final ByteBuffer datos;
    private final int x0, y0, ancho, alto;
    public final double mundo; // puntos en toda la vuelta al planeta

    private final Map<Integer, short[]> memoria = new LinkedHashMap<Integer, short[]>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, short[]> e) { return size() > 40; }
    };
    private int ultimo = -1;
    private short[] ultimoCuadro;

    public Terreno(ByteBuffer b) {
        datos = b;
        if (b.getInt(0) != 0x52454C31) throw new IllegalArgumentException("relieve");
        mundo = Math.pow(2, b.getInt(4)) * L;
        x0 = b.getInt(8); y0 = b.getInt(12); ancho = b.getInt(16); alto = b.getInt(20);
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
        int cx = Math.floorDiv(x, L) - x0, cy = Math.floorDiv(y, L) - y0;
        if (cx < 0 || cy < 0 || cx >= ancho || cy >= alto) return FALTA;
        int i = cy * ancho + cx;
        if (i != ultimo) {
            short[] c = memoria.get(i);
            if (c == null) memoria.put(i, c = abrir(i));
            ultimo = i;
            ultimoCuadro = c;
        }
        return ultimoCuadro[Math.floorMod(y, L) * L + Math.floorMod(x, L)];
    }

    private short[] abrir(int i) {
        ByteBuffer d = datos.duplicate();
        int pos = d.getInt(24 + i * 8), n = d.getInt(28 + i * 8);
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
