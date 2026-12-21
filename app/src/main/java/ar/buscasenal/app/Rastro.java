package ar.buscasenal.app;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * El recorrido guardado y los cálculos para volver a un lugar con señal.
 * No usa nada de Android, así se puede probar en cualquier computadora.
 */
public final class Rastro {

    public static final int SIN_DATO = 0;
    static final int MAX_PUNTOS = 20000;
    private static final long CORTE_MS = 15 * 60 * 1000L;
    private static final double CORTE_M = 400;

    public static final class Punto {
        public final long t;
        public final double lat, lon;
        public final int dbm;       // SIN_DATO si no se pudo medir
        public final int nivel;     // 0 a 4
        public final boolean senal;
        public final boolean inicio; // primer punto de un recorrido nuevo

        public Punto(long t, double lat, double lon, int dbm, int nivel, boolean senal, boolean inicio) {
            this.t = t; this.lat = lat; this.lon = lon; this.dbm = dbm;
            this.nivel = nivel; this.senal = senal; this.inicio = inicio;
        }

        String linea() {
            return String.format(Locale.US, "%d,%.6f,%.6f,%d,%d,%d,%d\n",
                    t, lat, lon, dbm, nivel, senal ? 1 : 0, inicio ? 1 : 0);
        }

        static Punto leer(String s) {
            String[] c = s.split(",");
            if (c.length != 7) return null;
            try {
                double lat = Double.parseDouble(c[1]), lon = Double.parseDouble(c[2]);
                if (!(Math.abs(lat) <= 90) || !(Math.abs(lon) <= 180)) return null;
                return new Punto(Long.parseLong(c[0]), lat, lon, Integer.parseInt(c[3]),
                        Integer.parseInt(c[4]), "1".equals(c[5]), "1".equals(c[6]));
            } catch (NumberFormatException e) {
                return null; // línea cortada (por ejemplo, se apagó el teléfono mientras escribía)
            }
        }
    }

    /** Hacia dónde ir. */
    public static final class Guia {
        public Punto destino;
        public double rumboDirecto, metrosDirecto;
        public boolean hayCamino;
        public double rumboCamino, metrosCamino;
    }

    private final File archivo;
    private final List<Punto> puntos = new ArrayList<>();
    private boolean proximoEsInicio = true;
    private int revision = 0;

    public Rastro(File archivo) {
        this.archivo = archivo;
        cargar();
    }

    public synchronized int cantidad() { return puntos.size(); }
    /** Cambia cuando la lista se rehace; si no cambió, solo se agregaron puntos al final. */
    public synchronized int revision() { return revision; }
    public synchronized List<Punto> desde(int i) {
        return new ArrayList<>(puntos.subList(Math.max(0, Math.min(i, puntos.size())), puntos.size()));
    }
    public synchronized void nuevoRecorrido() { proximoEsInicio = true; }

    public synchronized void borrar() {
        puntos.clear();
        proximoEsInicio = true;
        revision++;
        archivo.delete();
    }

    /** Guarda el punto si aporta algo nuevo. Devuelve true si lo guardó. */
    public boolean agregar(long t, double lat, double lon, int dbm, int nivel, boolean senal) {
        return agregar(t, lat, lon, dbm, nivel, senal, 12);
    }

    /** separacion: metros mínimos entre puntos; con mala precisión conviene más, para no dibujar garabatos. */
    public synchronized boolean agregar(long t, double lat, double lon, int dbm, int nivel, boolean senal, double separacion) {
        Punto u = puntos.isEmpty() ? null : puntos.get(puntos.size() - 1);
        boolean inicio = proximoEsInicio || u == null;
        if (!inicio) {
            double d = metros(u.lat, u.lon, lat, lon);
            if (t - u.t > CORTE_MS && d > 50 || d > CORTE_M || t < u.t) inicio = true;
            else if (d < separacion && u.senal == senal) return false;
        }
        Punto p = new Punto(t, lat, lon, dbm, nivel, senal, inicio);
        puntos.add(p);
        proximoEsInicio = false;
        if (puntos.size() > MAX_PUNTOS) {
            puntos.subList(0, MAX_PUNTOS / 4).clear();
            revision++;
            reescribir();
        } else {
            escribir(p.linea(), true);
        }
        return true;
    }

    /**
     * modo: "ultimo" (donde hubo señal por última vez), "cerca" (el más cercano)
     * o "fuerte" (el de mejor señal, sin irse demasiado lejos).
     */
    public Guia guiar(double lat, double lon, String modo) { return guiar(lat, lon, modo, 0, 0); }

    /** Solo lugares a más de lejosDe metros y con al menos nivelMin de señal. */
    public synchronized Guia guiar(double lat, double lon, String modo, double lejosDe, int nivelMin) {
        // Si pasaste dos veces por el mismo lugar vale la medición más nueva
        Map<Long, Integer> porCelda = new HashMap<>();
        for (int i = 0; i < puntos.size(); i++) porCelda.put(celda(puntos.get(i)), i);

        int mejor = -1;
        double puntaje = Double.MAX_VALUE;
        for (int i : porCelda.values()) {
            Punto p = puntos.get(i);
            if (!p.senal || p.nivel < nivelMin) continue;
            double d = metros(lat, lon, p.lat, p.lon), s;
            if (d < lejosDe) continue;
            if ("ultimo".equals(modo)) s = -(double) p.t;
            else if ("fuerte".equals(modo)) s = -fuerza(p) + d / 100; // 1 dB equivale a caminar 100 m
            else s = d;
            if (s < puntaje) { puntaje = s; mejor = i; }
        }
        if (mejor < 0) return null;

        Guia g = new Guia();
        g.destino = puntos.get(mejor);
        g.metrosDirecto = metros(lat, lon, g.destino.lat, g.destino.lon);
        g.rumboDirecto = rumbo(lat, lon, g.destino.lat, g.destino.lon);
        calcularCamino(g, mejor, lat, lon);
        return g;
    }

    /** Lugares a menos de 12 km donde la última medición fue sin señal; los más cercanos primero. */
    public synchronized List<double[]> sinSenal(double lat, double lon) {
        Map<Long, Punto> porCelda = new HashMap<>();
        for (Punto p : puntos) porCelda.put(celda(p), p);
        List<double[]> r = new ArrayList<>();
        for (Punto p : porCelda.values()) {
            double d = metros(lat, lon, p.lat, p.lon);
            if (!p.senal && d < 12000) r.add(new double[]{p.lat, p.lon, d});
        }
        r.sort((a, b) -> Double.compare(a[2], b[2]));
        return r.size() > 150 ? new ArrayList<>(r.subList(0, 150)) : r;
    }

    /** Vuelta por donde se vino: solo si el destino está en el mismo recorrido, sin cortes. */
    private void calcularCamino(Guia g, int destino, double lat, double lon) {
        int desde = destino, hasta = destino;
        while (desde > 0 && !puntos.get(desde).inicio) desde--;
        while (hasta + 1 < puntos.size() && !puntos.get(hasta + 1).inicio) hasta++;

        int cerca = -1;
        double dCerca = 120; // más lejos que esto ya no estás sobre tu rastro
        for (int i = desde; i <= hasta; i++) {
            double d = metros(lat, lon, puntos.get(i).lat, puntos.get(i).lon);
            // A igual distancia, el tramo que queda más cerca del destino
            if (d < dCerca - 8 || (d <= dCerca + 8 && d < 120 && cerca >= 0
                    && Math.abs(i - destino) < Math.abs(cerca - destino))) {
                dCerca = Math.min(d, dCerca);
                cerca = i;
            }
        }
        if (cerca < 0) return;

        g.hayCamino = true;
        int paso = destino > cerca ? 1 : -1;
        Punto mira = puntos.get(cerca);
        double total = metros(lat, lon, mira.lat, mira.lon);
        boolean fijado = total > 30; // si te apartaste, primero volvé al rastro
        for (int i = cerca; i != destino; i += paso) {
            Punto a = puntos.get(i), b = puntos.get(i + paso);
            total += metros(a.lat, a.lon, b.lat, b.lon);
            if (!fijado) {
                mira = b;
                fijado = metros(lat, lon, b.lat, b.lon) > 30;
            }
        }
        g.metrosCamino = total;
        g.rumboCamino = rumbo(lat, lon, mira.lat, mira.lon);
    }

    private static double fuerza(Punto p) { return p.dbm != SIN_DATO ? p.dbm : -120 + p.nivel * 10; }

    private static long celda(Punto p) {
        // Cuadrados de unos 25 metros
        long y = Math.round(p.lat * 4400);
        long x = Math.round(p.lon * 4400 * Math.cos(Math.toRadians(Math.rint(p.lat))));
        return y * 4000000L + x;
    }

    public static double metros(double la1, double lo1, double la2, double lo2) {
        double dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double a = Math.pow(Math.sin(dLa / 2), 2) + Math.cos(Math.toRadians(la1))
                * Math.cos(Math.toRadians(la2)) * Math.pow(Math.sin(dLo / 2), 2);
        return 2 * 6371000 * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Grados desde el norte verdadero, en sentido horario. */
    public static double rumbo(double la1, double lo1, double la2, double lo2) {
        double a = Math.toRadians(la1), b = Math.toRadians(la2), d = Math.toRadians(lo2 - lo1);
        double r = Math.toDegrees(Math.atan2(Math.sin(d) * Math.cos(b),
                Math.cos(a) * Math.sin(b) - Math.sin(a) * Math.cos(b) * Math.cos(d)));
        return (r + 360) % 360;
    }

    private void cargar() {
        if (!archivo.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(archivo), StandardCharsets.UTF_8))) {
            for (String s; (s = r.readLine()) != null; ) {
                Punto p = Punto.leer(s);
                if (p != null) puntos.add(p);
            }
        } catch (IOException ignorado) { /* se sigue con lo que se pudo leer */ }
        // Deja el archivo prolijo por si la última línea quedó cortada
        reescribir();
    }

    private void reescribir() {
        StringBuilder b = new StringBuilder();
        for (Punto p : puntos) b.append(p.linea());
        File tmp = new File(archivo.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(b.toString());
        } catch (IOException e) {
            return; // sin lugar: queda el archivo anterior
        }
        tmp.renameTo(archivo);
    }

    private void escribir(String s, boolean agregar) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(archivo, agregar), StandardCharsets.UTF_8)) {
            w.write(s);
        } catch (IOException ignorado) { /* el punto igual queda en memoria */ }
    }
}
