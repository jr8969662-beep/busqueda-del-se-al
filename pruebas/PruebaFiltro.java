import ar.buscasenal.app.Filtro;
import ar.buscasenal.app.Rastro;
import java.util.Random;

/** Recorridos simulados con errores parecidos a los de un GPS bajo los árboles. */
public class PruebaFiltro {
    static final double LA = -24.70, LO = -65.45, C = Math.cos(Math.toRadians(LA));
    interface Camino { double[] en(double t); } // metros este, norte

    static double[] correr(String nombre, Camino c, double prec, double saltos) {
        double crudo = 0, filtrado = 0, peorC = 0, peorF = 0; int n = 0;
        for (int sem = 0; sem < 40; sem++) {
            Random r = new Random(sem);
            Filtro f = new Filtro();
            double ex = 0, ey = 0; // la parte del error que cambia lento
            for (int t = 0; t < 600; t++) {
                double[] p = c.en(t), s = c.en(t + .5), a = c.en(t - .5);
                ex = ex * .97 + r.nextGaussian() * prec * .12; ey = ey * .97 + r.nextGaussian() * prec * .12;
                double mx = p[0] + ex + r.nextGaussian() * prec * .5, my = p[1] + ey + r.nextGaussian() * prec * .5;
                if (r.nextDouble() < saltos) { mx += 90 * r.nextGaussian(); my += 90 * r.nextGaussian(); }
                double vx = s[0] - a[0] + r.nextGaussian() * .15, vy = s[1] - a[1] + r.nextGaussian() * .15;
                double v = Math.hypot(vx, vy), b = (Math.toDegrees(Math.atan2(vx, vy)) + 360) % 360;
                f.medir(t, LA + my / 111195, LO + mx / 111195 / C, prec, v, b, .4);
                if (t < 20) continue;
                double la = LA + p[1] / 111195, lo = LO + p[0] / 111195 / C;
                double e1 = Math.hypot(mx - p[0], my - p[1]), e2 = Rastro.metros(la, lo, f.lat(), f.lon());
                crudo += e1; filtrado += e2; n++; peorC = Math.max(peorC, e1); peorF = Math.max(peorF, e2);
            }
        }
        System.out.printf("%-22s error medio %.1f m -> %.1f m | peor %.0f m -> %.0f m%n", nombre, crudo / n, filtrado / n, peorC, peorF);
        return new double[]{crudo / n, filtrado / n, peorC, peorF};
    }
    static void ver(boolean ok, String q) { if (!ok) throw new AssertionError("FALLA: " + q); }

    public static void main(String[] x) {
        double[] a = correr("caminando, arboles", t -> new double[]{t * 1.2, 40 * Math.sin(t / 40)}, 15, .02);
        double[] b = correr("quieto, arboles", t -> new double[]{0, 0}, 15, .02);
        double[] c = correr("senda con esquinas", t -> { double d = t * 1.2 + 200, k = Math.floor(d / 200) * 100, m = d % 200; return m < 100 ? new double[]{k + m, k} : new double[]{k + 100, k + m - 100}; }, 8, 0);
        double[] d = correr("en auto", t -> new double[]{t * 16, 200 * Math.sin(t / 30)}, 5, .01);
        ver(a[1] < a[0] * .8 && a[3] < a[2] / 2, "caminando mejora y saca saltos");
        ver(b[1] < b[0] * .8 && b[3] < b[2] / 2, "quieto mejora");
        ver(c[1] < c[0] * 1.05, "no empeora en las esquinas");
        ver(d[1] < d[0] * 1.05, "no se atrasa en auto");
        Filtro f = new Filtro();
        for (int t = 0; t < 30; t++) f.medir(t, LA, LO, 5, 0, -1, .3);
        ver(!f.medir(30, LA + .01, LO, 5, 0, -1, .3), "rechaza un salto de 1 km");
        for (int t = 31; t < 36; t++) f.medir(t, LA + .01, LO, 5, 0, -1, .3);
        ver(Rastro.metros(LA + .01, LO, f.lat(), f.lon()) < 5, "si insiste, acepta el lugar nuevo");
        f.medir(500, LA, LO, 5, -1, -1, -1);
        ver(Rastro.metros(LA, LO, f.lat(), f.lon()) < 1, "tras un corte largo arranca de cero");
        System.out.println("filtro bien");
    }
}
