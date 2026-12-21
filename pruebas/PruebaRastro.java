import ar.buscasenal.app.Rastro;
import java.io.File;
import java.io.FileWriter;

public class PruebaRastro {
    static final double LA = -24.70, LO = -65.45;
    static double norte(double m) { return LA + m / 111195.0; }
    static double este(double m) { return LO + m / (111195.0 * Math.cos(Math.toRadians(LA))); }
    static int n = 0;
    static void ver(boolean ok, String q) {
        if (!ok) throw new AssertionError("FALLÓ: " + q);
        n++; System.out.println("ok  " + q);
    }
    static boolean cerca(double a, double b, double tol) { return Math.abs(a - b) <= tol; }

    public static void main(String[] a) throws Exception {
        File f = File.createTempFile("rastro", ".csv"); f.delete();
        Rastro r = new Rastro(f);
        ver(r.guiar(LA, LO, "ultimo") == null, "sin puntos no inventa destino");

        // Camino en L: 300 m al norte con señal que baja, después 200 m al este sin señal
        long t = 1000;
        for (int m = 0; m <= 300; m += 20) r.agregar(t += 5000, norte(m), LO, -80 - m / 10, 3, true);
        for (int m = 20; m <= 200; m += 20) r.agregar(t += 5000, norte(300), este(m), 0, 0, false);
        double la = norte(300), lo = este(200);

        Rastro.Guia g = r.guiar(la, lo, "ultimo");
        ver(cerca(g.metrosDirecto, 200, 3), "último punto con señal a 200 m");
        ver(cerca(g.rumboDirecto, 270, 2), "el rumbo de vuelta es al oeste");
        ver(g.hayCamino && cerca(g.metrosCamino, 200, 5), "vuelta por el rastro, 200 m");

        g = r.guiar(la, lo, "fuerte");
        ver(g.destino.dbm == -80, "el más fuerte es el del comienzo");
        ver(cerca(g.metrosDirecto, 360.5, 4) && cerca(g.metrosCamino, 500, 8), "directo 360 m, por el rastro 500 m");
        ver(cerca(g.rumboCamino, 270, 2) && cerca(g.rumboDirecto, 213.7, 2), "por el rastro sale al oeste; directo, al sudoeste");

        ver(!r.agregar(t += 5000, norte(302), este(200), 0, 0, false), "quieto no llena la memoria");
        ver(r.agregar(t += 5000, norte(302), este(200), -110, 1, true), "si aparece señal guarda aunque estés quieto");
        ver(r.guiar(la, lo, "cerca").metrosDirecto < 5, "la señal nueva pasa a ser la más cercana");
        r.agregar(t += 5000, norte(302), este(200), 0, 0, false);
        ver(cerca(r.guiar(la, lo, "cerca").metrosDirecto, 200, 20), "si ahí se volvió a perder, no manda a ese lugar");

        int antes = r.cantidad();
        try (FileWriter w = new FileWriter(f, true)) { w.write("99999,-24.7"); }
        Rastro r2 = new Rastro(f);
        ver(r2.cantidad() == antes, "se recupera del archivo aunque la última línea esté cortada");
        ver(r2.agregar(t + 9999, norte(900), LO, 0, 0, false), "sigue guardando después de reabrir");
        ver(!r2.guiar(norte(900), LO, "ultimo").hayCamino, "recorridos distintos: no promete un camino");
        ver(r2.guiar(norte(900), LO, "ultimo") != null, "pero sí da la dirección directa");
        ver(new Rastro(f).cantidad() == antes + 1, "todo quedó guardado");

        // Ida y vuelta por la misma senda: la guía no debe repetir todo el recorrido
        Rastro v = new Rastro(new File(f.getPath() + "v"));
        t = 1000;
        v.agregar(t, LA, LO, -90, 2, true);
        for (int m = 20; m <= 400; m += 20) v.agregar(t += 5000, norte(m), LO, 0, 0, false);
        for (int m = 380; m >= 100; m -= 20) v.agregar(t += 5000, norte(m), LO, 0, 0, false);
        g = v.guiar(norte(100), LO, "ultimo");
        ver(g.hayCamino && cerca(g.metrosCamino, 100, 25), "volviendo por la misma senda faltan 100 m, no 700");
        ver(cerca(g.rumboCamino, 180, 2), "y apunta al sur");

        long ini = System.nanoTime();
        Rastro big = new Rastro(new File(f.getPath() + "b"));
        for (int i = 0; i < 20500; i++) big.agregar(t += 5000, norte(i % 5000 * 15), este(i / 5000 * 60), -100, 1, i % 7 == 0);
        ver(big.cantidad() <= 20000, "no crece sin límite");
        ini = System.nanoTime();
        big.guiar(LA, LO, "cerca");
        System.out.println("guía con " + big.cantidad() + " puntos: " + (System.nanoTime() - ini) / 1000000 + " ms");
        big.borrar();
        ver(big.cantidad() == 0 && big.guiar(LA, LO, "cerca") == null, "borrar deja todo vacío");
        new File(f.getPath() + "v").delete(); f.delete();
        System.out.println(n + " pruebas bien");
    }
}
