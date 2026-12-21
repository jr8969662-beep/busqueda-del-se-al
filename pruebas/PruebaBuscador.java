import ar.buscasenal.app.*;
import java.io.*;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.*;

public class PruebaBuscador {
    static void ver(boolean ok, String q) { if (!ok) throw new AssertionError("FALLA: " + q); System.out.println("ok  " + q); }
    static String txt(Buscador.Lugar l) {
        return String.format("%s %.0f m, %d min, sube %d m, %.0f dBm, chance %d, antena %s%s %s a %.1f km", l.pueblo ? "PUEBLO" : "lugar", l.metros, l.minutos, l.sube, l.dbm, l.chance(), l.antena.tipo, l.antena.empresas, l.antena.nombre, l.kmAntena);
    }
    public static void main(String[] a) throws Exception {
        String A = "app/src/main/assets/";
        Terreno t = new Terreno(new RandomAccessFile(A + "relieve.bin", "r").getChannel().map(FileChannel.MapMode.READ_ONLY, 0, new File(A + "relieve.bin").length()));
        Buscador b = new Buscador(t, new InputStreamReader(new FileInputStream(A + "antenas.csv"), "UTF-8"));
        double[][] h = {{-24.7893, -65.4104, 1187}, {-25.1200, -66.1630, 2300}, {-24.2128, -66.3190, 3775}, {-26.0730, -65.9760, 1680}, {-22.7910, -65.2170, 2780}, {-23.1330, -64.3230, 340}};
        for (double[] p : h) {
            int e = t.altura((int) t.x(p[1]), (int) t.y(p[0]));
            ver(Math.abs(e - p[2]) < 130, "altura " + e + " (real aprox. " + (int) p[2] + ")");
        }
        ver(Math.abs(t.lat(t.y(-25.3)) + 25.3) < 1e-9 && Math.abs(t.lon(t.x(-65.2)) + 65.2) < 1e-9, "coordenadas ida y vuelta");
        ver(b.estimar(-24.789, -65.410, "C") > -90 && b.estimar(-24.789, -65.410, "P") > -90, "centro de Salta: señal fuerte");
        ver(b.estimar(-25.120, -66.163, "C") > -95, "Cachi: hay señal");
        Object[][] L = {{"Cuesta del Obispo", -25.180, -65.790}, {"Quebrada de San Lorenzo", -24.708, -65.525}, {"Iruya", -22.791, -65.217}, {"Cabra Corral sur", -25.36, -65.36},
                {"Quebrada de las Conchas", -25.850, -65.700}, {"Los Cardones", -25.20, -65.95}, {"El Rey", -24.70, -64.62}, {"Tolar Grande lejos", -24.75, -67.55}, {"Baritu", -22.55, -64.70}, {"Monte del Chaco", -24.40, -63.20}};
        for (Object[] l : L) for (String e : new String[]{"C", "P"}) {
            double la = (double) l[1], lo = (double) l[2];
            b.buscar(la, lo, e, new ArrayList<>());
            long ini = System.nanoTime();
            List<Buscador.Lugar> r = b.buscar(la, lo, e, Collections.singletonList(new double[]{la, lo}));
            System.out.printf("%n%s (%s) aca %.0f dBm  [%d ms]%n", l[0], e, b.estimar(la, lo, e), (System.nanoTime() - ini) / 1000000);
            for (Buscador.Lugar x : r) System.out.println("   " + txt(x));
        }
        for (Buscador.Lugar l : b.buscar(-25.36, -65.36, "C", new ArrayList<>())) ver(l.pueblo || t.altura((int) t.x(l.lon), (int) t.y(l.lat)) > 1040, "no propone puntos en el agua del dique");
        // Se corrige con la realidad: al marcar un lugar sin señal no lo vuelve a proponer
        List<double[]> sin = new ArrayList<>(); sin.add(new double[]{-25.36, -65.36});
        for (int i = 0; i < 4; i++) {
            List<Buscador.Lugar> r = b.buscar(-25.36, -65.36, "P", sin);
            Buscador.Lugar x = r.get(0); if (x.pueblo) break;
            for (double[] s : sin) if (Rastro.metros(s[0], s[1], x.lat, x.lon) < 170) throw new AssertionError("repite");
            sin.add(new double[]{x.lat, x.lon});
        }
        ver(true, "no repite lugares donde ya se probo sin suerte");
        ver(b.buscar(-34.6, -58.4, "C", sin).isEmpty(), "fuera de la zona no inventa nada");
    }
}
