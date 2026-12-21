package ar.buscasenal.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Relieve de todo el país para usar sin internet. Con Wi-Fi y la app abierta se baja solo,
 * empezando por la zona donde está el teléfono. Si se corta, sigue la próxima vez.
 */
final class Paquetes {

    private static final class Paquete {
        String nombre, sha;
        long tam;
        int cx, cy;          // cuadro del centro; cada paquete tiene 8 x 8
        File archivo;
        volatile boolean listo;
        boolean tiene(int x, int y) { return x >= cx - 4 && x < cx + 4 && y >= cy - 4 && y < cy + 4; }
    }

    interface Aviso { void nuevo(MappedByteBuffer b); }

    private final Context ctx;
    private final List<Paquete> todos = new ArrayList<>();
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private final Aviso aviso;
    private volatile boolean trabajando, seguir;
    private volatile long proximo, van;  // van: bytes del paquete que se está bajando
    private volatile int zx = -1, zy;    // cuadro donde está el teléfono

    Paquetes(Context c, Aviso a) {
        ctx = c;
        aviso = a;
        File dir = new File(c.getFilesDir(), "relieve");
        dir.mkdirs();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("relieve.txt")))) {
            for (String s; (s = r.readLine()) != null; ) {
                String[] f = s.split(",");
                if (f.length != 5) continue;
                Paquete p = new Paquete();
                p.nombre = f[0];
                p.tam = Long.parseLong(f[1]);
                p.sha = f[2];
                p.cx = Integer.parseInt(f[3]);
                p.cy = Integer.parseInt(f[4]);
                p.archivo = new File(dir, p.sha.substring(0, 16) + ".bin");
                p.listo = p.archivo.length() == p.tam;
                todos.add(p);
            }
        } catch (IOException e) { Log.w("BuscaSenal", "Sin lista de relieve", e); }
        File[] viejos = dir.listFiles();
        if (viejos != null) for (File v : viejos) {
            boolean sirve = false;
            for (Paquete p : todos) sirve |= p.listo && p.archivo.equals(v);
            if (!sirve) v.delete();
        }
    }

    /** Los que ya están en el teléfono. */
    List<MappedByteBuffer> guardados() {
        List<MappedByteBuffer> l = new ArrayList<>();
        for (Paquete p : todos) if (p.listo) {
            try { l.add(abrir(p.archivo)); } catch (IOException e) { p.listo = false; }
        }
        return l;
    }

    private static MappedByteBuffer abrir(File f) throws IOException {
        try (FileInputStream i = new FileInputStream(f)) {
            return i.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, f.length());
        }
    }

    void ubicar(double lat, double lon) {
        double r = Math.toRadians(lat);
        zy = (int) ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * 1024);
        zx = (int) ((lon + 180) / 360 * 1024);
    }

    private Paquete zona() {
        if (zx >= 0) for (Paquete p : todos) if (p.tiene(zx, zy)) return p;
        return null;
    }

    private boolean red(boolean gratis) {
        ConnectivityManager c = ctx.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = c.getNetworkCapabilities(c.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                && (!gratis || n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
    }

    /** Se llama seguido con la app abierta. */
    void revisar() {
        seguir = true;
        if (trabajando || SystemClock.elapsedRealtime() < proximo || siguiente() == null || !red(true)) return;
        trabajando = true;
        hilo.execute(() -> {
            try {
                for (Paquete p; seguir && red(true) && (p = siguiente()) != null; ) bajar(p);
            } catch (Exception e) { falla(e); }
            trabajando = false;
        });
    }

    /** Botón para bajar solo la zona actual usando datos móviles. */
    void bajarZona() {
        Paquete p = zona();
        if (p == null || p.listo || trabajando) return;
        trabajando = true;
        hilo.execute(() -> {
            try { bajar(p); } catch (Exception e) { falla(e); }
            trabajando = false;
        });
    }

    void parar() { seguir = false; }

    private void falla(Exception e) {
        Log.w("BuscaSenal", "Relieve: " + e);
        proximo = SystemClock.elapsedRealtime() + 60000;
        van = 0;
    }

    /** El que falta más cerca del teléfono. */
    private Paquete siguiente() {
        Paquete m = null;
        double d = 0;
        int x = zx >= 0 ? zx : 325, y = zx >= 0 ? zy : 583; // sin ubicación: desde Salta
        for (Paquete p : todos) {
            if (p.listo) continue;
            double k = Math.hypot(p.cx - x, p.cy - y);
            if (m == null || k < d) { m = p; d = k; }
        }
        return m;
    }

    private void bajar(Paquete p) throws Exception {
        if (p.archivo.getParentFile().getUsableSpace() < p.tam + 150000000L) throw new IOException("poco espacio");
        File tmp = new File(p.archivo.getPath() + ".parte");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        van = 0;
        HttpURLConnection c = Actualizador.conectar(ctx.getString(R.string.origen_relieve) + p.nombre);
        try (InputStream i = c.getInputStream(); OutputStream o = new FileOutputStream(tmp)) {
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) {
                o.write(b, 0, n);
                sha.update(b, 0, n);
                van += n;
            }
        } finally { c.disconnect(); }
        StringBuilder s = new StringBuilder();
        for (byte b : sha.digest()) s.append(String.format("%02x", b));
        if (!s.toString().equals(p.sha) || !tmp.renameTo(p.archivo)) {
            tmp.delete();
            throw new IOException("paquete incompleto " + p.nombre);
        }
        van = 0;
        p.listo = true;
        aviso.nuevo(abrir(p.archivo));
    }

    JSONObject estado(boolean zonaIncluida) throws JSONException {
        long hay = van, total = 0;
        for (Paquete p : todos) { total += p.tam; if (p.listo) hay += p.tam; }
        Paquete z = zona();
        return new JSONObject().put("hay", hay).put("total", total).put("bajando", trabajando)
                .put("zona", zonaIncluida || z != null && z.listo)
                .put("falta", z != null && !zonaIncluida && !z.listo ? z.tam : 0)
                .put("conDatos", red(false));
    }
}
