package ar.buscasenal.app;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Calcula en qué lugares cercanos es más probable que haya señal: para cada punto del terreno
 * estima cuánta llega desde las antenas conocidas, según la distancia y los cerros que se cruzan.
 * No usa nada de Android.
 */
public final class Buscador {

    public static final class Antena {
        public double lat, lon;
        public String empresas; // C, M, P o ? si no se sabe
        public char tipo;       // c OpenCelliD, t/u torre de OpenStreetMap, l localidad (ENACOM)
        public String nombre = "", red = "";
        double x, y;
        int cima;               // altura del suelo + torre
        double castigo;         // dB que se le restan porque la realidad la desmintió
    }

    public static final class Lugar {
        public double lat, lon, metros, dbm;
        public int minutos, sube, altura;
        public Antena antena;
        public double kmAntena;
        public boolean pueblo;  // no es un cálculo: es ir hasta la localidad
        /** 3 alta, 2 media, 1 baja */
        public int chance() { return dbm >= ALTA ? 3 : dbm >= MEDIA ? 2 : 1; }
    }

    static final double ALTA = -99, MEDIA = -107, BAJA = -114;
    private static final double RADIO_TIERRA = 8500000; // con la curvatura que hace la señal
    private static final double ONDA = 0.35;            // metros, banda de 850 MHz
    private static final double ALCANCE_KM = 45;

    private final Terreno t;
    private final List<Antena> todas = new ArrayList<>();

    public Buscador(Terreno t, Reader lista) throws IOException {
        this.t = t;
        BufferedReader r = new BufferedReader(lista);
        for (String s; (s = r.readLine()) != null; ) {
            String[] c = s.split(",", -1);
            if (c.length < 5) continue;
            Antena a = new Antena();
            a.lat = Double.parseDouble(c[0]);
            a.lon = Double.parseDouble(c[1]);
            a.empresas = c[2];
            a.tipo = c[3].charAt(0);
            String[] n = c[4].split("\\|");
            a.nombre = n[0];
            if (n.length > 1) a.red = n[1];
            a.x = t.x(a.lon);
            a.y = t.y(a.lat);
            todas.add(a);
        }
    }

    public void agregarRelieve(java.nio.ByteBuffer b) { t.agregar(b); }

    public int cantidad() { return todas.size(); }

    /** empresa: C, M, P o "" si no se conoce. sinSenal: lugares {lat, lon} donde ya se midió que no hay. */
    public List<Lugar> buscar(double lat, double lon, String empresa, List<double[]> sinSenal) {
        List<Lugar> r = new ArrayList<>();
        double mpp = t.metrosPorPunto(lat), x0 = t.x(lon), y0 = t.y(lat);
        int cx = (int) Math.floor(x0), cy = (int) Math.floor(y0);
        if (t.altura(cx, cy) != Terreno.FALTA) {
            List<Antena> cerca = elegir(lat, lon, empresa);
            aprender(cerca, empresa, mpp, sinSenal);
            List<Lugar> c = recorrer(cerca, empresa, mpp, cx, cy, x0, y0, 4000, 1, sinSenal);
            if (c.isEmpty()) c = recorrer(cerca, empresa, mpp, cx, cy, x0, y0, 10000, 2, sinSenal);
            r.addAll(variados(c));
        }
        Lugar p = localidad(lat, lon, empresa);
        if (p != null) r.add(p);
        return r;
    }

    private static boolean sirve(Antena a, String empresa) {
        return empresa.isEmpty() || a.empresas.equals("?") || a.empresas.contains(empresa);
    }

    /** Las más cercanas, sin repetir muchas del mismo barrio: alcanza con una por cuadrado de 2 km. */
    private List<Antena> elegir(double lat, double lon, String empresa) {
        List<Antena> l = new ArrayList<>();
        for (Antena a : todas)
            if (sirve(a, empresa) && Rastro.metros(lat, lon, a.lat, a.lon) < (ALCANCE_KM + 5) * 1000) l.add(a);
        Collections.sort(l, Comparator.comparingDouble(a ->
                Rastro.metros(lat, lon, a.lat, a.lon) * (a.empresas.equals("?") ? 1.3 : 1)));
        List<Antena> r = new ArrayList<>();
        for (Antena a : l) {
            boolean repetida = false;
            for (Antena b : r) if (Rastro.metros(a.lat, a.lon, b.lat, b.lon) < 2000 && Rastro.metros(lat, lon, a.lat, a.lon) > 3000) { repetida = true; break; }
            if (repetida) continue;
            a.castigo = 0;
            // La posición es aproximada; las antenas se ponen en lo más alto de su alrededor
            int max = 0;
            for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++)
                max = Math.max(max, t.altura((int) a.x + i, (int) a.y + j));
            if (t.altura((int) a.x, (int) a.y) == Terreno.FALTA) continue; // del otro lado de un paquete que falta
            a.cima = max + 30;
            r.add(a);
            if (r.size() == 30) break;
        }
        return r;
    }

    /** Si en un lugar medido no hubo señal pero el cálculo decía que sí, esa antena vale menos. */
    private void aprender(List<Antena> l, String empresa, double mpp, List<double[]> sin) {
        for (Antena a : l) {
            double peor = 0;
            for (double[] p : sin) {
                int x = (int) t.x(p[1]), y = (int) t.y(p[0]);
                int h = t.altura(x, y);
                if (h != Terreno.FALTA) peor = Math.max(peor, llega(a, empresa, mpp, x, y, h) - (BAJA - 3));
            }
            a.castigo = Math.min(25, peor);
        }
    }

    /** Señal estimada, en dBm, que llega de una antena a un punto del relieve. */
    private double llega(Antena a, String empresa, double mpp, int x, int y, int h) {
        double dx = a.x - x, dy = a.y - y, puntos = Math.hypot(dx, dy), d = Math.max(150, puntos * mpp);
        if (d > ALCANCE_KM * 1000) return -200;
        double base = -76 - 25 * Math.log10(d / 1000) - a.castigo;
        if (!empresa.isEmpty() && a.empresas.equals("?")) base -= 4;
        if (a.tipo == 'u') base -= 5; // torre que quizás no es de celular
        if (base < BAJA) return base;

        // Método de Bullington: reemplaza todos los cerros del camino por un solo filo equivalente
        double yo = h + 1.5, aRecta = (a.cima - yo) / d, s1 = -1e9, s2 = -1e9, vMax = -1e9;
        int n = (int) Math.min(110, Math.max(2, puntos));
        for (int i = 1; i < n; i++) {
            double f = (double) i / n, d1 = d * f, d2 = d - d1;
            int g = t.altura((int) Math.round(x + dx * f), (int) Math.round(y + dy * f));
            if (g == Terreno.FALTA) continue;
            double s = g + d1 * d2 / (2 * RADIO_TIERRA);
            s1 = Math.max(s1, (s - yo) / d1);
            s2 = Math.max(s2, (s - a.cima) / d2);
            vMax = Math.max(vMax, (s - yo - aRecta * d1) * Math.sqrt(2 / ONDA * d / (d1 * d2)));
        }
        double v = vMax;
        if (s1 > aRecta) {
            double db = (a.cima - yo + s2 * d) / (s1 + s2);
            v = (yo + s1 * db - (yo * (d - db) + a.cima * db) / d) * Math.sqrt(2 / ONDA * d / (db * (d - db)));
        }
        if (v < -0.78) return base;
        double j = 6.9 + 20 * Math.log10(Math.sqrt((v - .1) * (v - .1) + 1) + v - .1);
        return base - j - (1 - Math.exp(-j / 6)) * (10 + d / 50000);
    }

    private Lugar evaluar(List<Antena> l, String empresa, double mpp, int x, int y, int h) {
        Lugar r = null;
        for (Antena a : l) {
            double s = llega(a, empresa, mpp, x, y, h);
            if (r == null || s > r.dbm) {
                if (r == null) r = new Lugar();
                r.dbm = s;
                r.antena = a;
            }
        }
        return r;
    }

    private List<Lugar> recorrer(List<Antena> l, String empresa, double mpp, int cx, int cy, double x0, double y0,
                                 double radio, int paso, List<double[]> sin) {
        List<Lugar> r = new ArrayList<>();
        if (l.isEmpty()) return r;
        int n = (int) (radio / mpp), h0 = t.altura(cx, cy);
        for (int j = -n; j <= n; j += paso) for (int i = -n; i <= n; i += paso) {
            double m = Math.hypot(cx + i + .5 - x0, cy + j + .5 - y0) * mpp;
            if (m > radio || m < 100) continue;
            int x = cx + i, y = cy + j, h = t.altura(x, y);
            if (h == Terreno.FALTA || pendiente(x, y, mpp) > 0.6 || agua(x, y, h)) continue;
            Lugar c = evaluar(l, empresa, mpp, x, y, h);
            if (c.dbm < BAJA) continue;
            c.lat = t.lat(y + .5);
            c.lon = t.lon(x + .5);
            boolean probado = false;
            for (double[] p : sin) if (Rastro.metros(c.lat, c.lon, p[0], p[1]) < 170) { probado = true; break; }
            if (probado) continue;
            c.metros = m;
            c.altura = h;
            c.sube = h - h0;
            c.kmAntena = Rastro.metros(c.lat, c.lon, c.antena.lat, c.antena.lon) / 1000;
            esfuerzo(c, cx, cy, x, y, mpp);
            if (c.minutos <= (c.chance() == 1 ? 60 : 120)) r.add(c);
        }
        return r;
    }

    /** En el relieve los diques y lagunas son exactamente planos. */
    private boolean agua(int x, int y, int h) {
        for (int j = -1; j <= 1; j++) for (int i = -1; i <= 1; i++) if (t.altura(x + i, y + j) != h) return false;
        return true;
    }

    public boolean hayRelieve(double lat, double lon) {
        return t.altura((int) t.x(lon), (int) t.y(lat)) != Terreno.FALTA;
    }

    private double pendiente(int x, int y, double mpp) {
        int a = t.altura(x - 1, y), b = t.altura(x + 1, y), c = t.altura(x, y - 1), d = t.altura(x, y + 1);
        if (a == Terreno.FALTA || b == Terreno.FALTA || c == Terreno.FALTA || d == Terreno.FALTA) return 0;
        return Math.hypot(b - a, d - c) / (2 * mpp);
    }

    /** Minutos a pie: 4 km por hora, más 1 hora cada 500 m de subida, más un recargo si hay tramos muy empinados. */
    private void esfuerzo(Lugar c, int cx, int cy, int x, int y, double mpp) {
        int n = (int) Math.max(1, Math.hypot(x - cx, y - cy));
        double sube = 0, abrupto = 0;
        int antes = t.altura(cx, cy);
        for (int i = 1; i <= n; i++) {
            int h = t.altura(cx + Math.round((x - cx) * (float) i / n), cy + Math.round((y - cy) * (float) i / n));
            if (h > antes) sube += h - antes;
            abrupto = Math.max(abrupto, Math.abs(h - antes) / mpp);
            antes = h;
        }
        double min = c.metros * 1.2 / 4000 * 60 + sube / 500 * 60;
        if (abrupto > 0.7) min *= 1 + (abrupto - 0.7) * 3;
        c.minutos = (int) Math.max(1, Math.round(min));
    }

    /** Hasta tres opciones distintas: la mejor relación entre esfuerzo y chance, y alternativas en otro lado. */
    private static List<Lugar> variados(List<Lugar> l) {
        Collections.sort(l, Comparator.comparingDouble(Buscador::costo));
        List<Lugar> r = new ArrayList<>();
        for (Lugar c : l) {
            boolean lejos = true;
            for (Lugar o : r) if (Rastro.metros(c.lat, c.lon, o.lat, o.lon) < Math.max(450, o.metros * .6)) { lejos = false; break; }
            if (lejos) r.add(c);
            if (r.size() == 3) break;
        }
        return r;
    }

    private static double costo(Lugar c) {
        // De mala a buena señal vale la pena caminar unos 35 minutos más
        return c.minutos + Math.max(0, ALTA + 4 - c.dbm) * 1.9;
    }

    private Lugar localidad(double lat, double lon, String empresa) {
        Antena m = null;
        double d = 120000;
        for (Antena a : todas) {
            double k = Rastro.metros(lat, lon, a.lat, a.lon);
            if (a.tipo == 'l' && k < d) { m = a; d = k; }
        }
        if (m == null || d < 700) return null;
        Lugar l = new Lugar();
        l.pueblo = true;
        l.lat = m.lat; l.lon = m.lon; l.metros = d; l.antena = m; l.dbm = MEDIA;
        l.minutos = (int) Math.round(d * 1.3 / 4000 * 60);
        return l;
    }

    /** Para probar: señal estimada en un lugar. */
    public double estimar(double lat, double lon, String empresa) {
        List<Antena> l = elegir(lat, lon, empresa);
        int x = (int) t.x(lon), y = (int) t.y(lat), h = t.altura(x, y);
        return l.isEmpty() || h == Terreno.FALTA ? -200 : evaluar(l, empresa, t.metrosPorPunto(lat), x, y, h).dbm;
    }
}
