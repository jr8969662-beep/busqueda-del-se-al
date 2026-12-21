package ar.buscasenal.app;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * La app se actualiza sola: al abrirla con Wi-Fi revisa si hay una versión nueva, la baja mientras
 * se usa y la instala cuando la persona sale, para no cortarle la pantalla.
 * Con la app cerrada no hace nada. Desde Android 12 no pide confirmación.
 */
public final class Actualizador {

    private static final String TAG = "BuscaSenal";
    private static final long CADA_MS = 10 * 60 * 1000L;

    @SuppressLint("StaticFieldLeak") // guarda el contexto de la aplicación
    private static Actualizador unico;
    static synchronized Actualizador get(Context c) {
        if (unico == null) unico = new Actualizador(c.getApplicationContext());
        return unico;
    }

    private final Context ctx;
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private final File apk;
    private long revisado = -CADA_MS;
    private volatile boolean trabajando;
    private volatile int avance = -1;      // 0 a 100 mientras baja
    private volatile int sesion = -1;      // instalación preparada, falta confirmarla
    private volatile long nueva;           // número de la versión preparada
    private volatile boolean conPregunta;  // Android quiere que la persona confirme
    private volatile Intent confirmar;
    private volatile boolean abriendo;
    volatile boolean enPantalla;

    private Actualizador(Context c) {
        ctx = c;
        apk = new File(c.getCacheDir(), "actualizacion.apk");
        conPregunta = Build.VERSION.SDK_INT < 31;
    }

    long instalada() {
        try { return numero(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0)); }
        catch (PackageManager.NameNotFoundException e) { return 0; }
    }

    private static long numero(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }

    boolean permitido() { return ctx.getPackageManager().canRequestPackageInstalls(); }

    private boolean wifi() {
        ConnectivityManager c = ctx.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = c.getNetworkCapabilities(c.getActiveNetwork());
        return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                && (n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
    }

    /** Se llama seguido con la app abierta; solo hace algo si hay Wi-Fi y pasó un rato. */
    void revisar() {
        long ahora = SystemClock.elapsedRealtime();
        if (trabajando || abriendo || confirmar != null || sesion != -1 || ahora - revisado < CADA_MS || !permitido() || !wifi()) return;
        revisado = ahora;
        trabajando = true;
        hilo.execute(() -> {
            try {
                long publicada = Long.parseLong(leer(ctx.getString(R.string.origen) + "version.txt"));
                if (publicada <= instalada()) { apk.delete(); return; }
                if (!valido()) {
                    avance = 0;
                    bajar();
                    if (!valido()) { apk.delete(); throw new IOException("el archivo bajado no es de esta app"); }
                }
                preparar();
            } catch (Exception e) { // sin internet, sin lugar, etc.: se intenta más tarde
                Log.w(TAG, "Actualización pendiente: " + e);
            } finally {
                avance = -1;
                trabajando = false;
            }
        });
    }

    /** Al salir de la app. En Android 11 o anterior hace falta la persona, así que espera al botón. */
    void alSalir() {
        if (sesion != -1 && !conPregunta) hilo.execute(this::instalar);
    }

    /** Botón "Instalar". */
    void instalarAhora() {
        Intent i = confirmar;
        if (i != null) {
            confirmar = null;
            abrir(i);
        } else hilo.execute(this::instalar);
    }

    private static HttpURLConnection conectar(String u) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setUseCaches(false);
        if (c.getResponseCode() != 200) { c.disconnect(); throw new IOException("respuesta " + c.getResponseCode()); }
        return c;
    }

    private static String leer(String u) throws IOException {
        HttpURLConnection c = conectar(u);
        try (InputStream i = c.getInputStream()) {
            byte[] b = new byte[32];
            int n = 0;
            for (int r; n < b.length && (r = i.read(b, n, b.length - n)) > 0; ) n += r;
            return new String(b, 0, n, "UTF-8").trim();
        } finally { c.disconnect(); }
    }

    private void bajar() throws IOException {
        File tmp = new File(apk.getPath() + ".parte");
        HttpURLConnection c = conectar(ctx.getString(R.string.origen) + "BuscaSenal.apk");
        long total = c.getContentLengthLong(), van = 0;
        try (InputStream i = c.getInputStream(); OutputStream o = new FileOutputStream(tmp)) {
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) {
                o.write(b, 0, n);
                van += n;
                if (total > 0) avance = (int) (van * 100 / total);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally { c.disconnect(); }
        apk.delete();
        if (total > 0 && van != total || !tmp.renameTo(apk)) { tmp.delete(); throw new IOException("bajada incompleta"); }
    }

    /** Tiene que ser esta misma app, más nueva y con la misma firma. */
    private boolean valido() throws PackageManager.NameNotFoundException {
        if (!apk.exists()) return false;
        PackageManager pm = ctx.getPackageManager();
        PackageInfo n = pm.getPackageArchiveInfo(apk.getPath(), 0);
        if (n == null || !ctx.getPackageName().equals(n.packageName) || numero(n) <= instalada()) return false;
        // Android 9 y 10 a veces no informan la firma de un archivo. En ese caso decide el instalador,
        // que igual rechaza cualquier APK firmado con otra clave
        Set<Signature> a = firmas(pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES));
        if (!a.isEmpty() && !a.equals(firmas(pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES)))) return false;
        nueva = numero(n);
        return true;
    }

    private static Set<Signature> firmas(PackageInfo p) {
        return p == null || p.signatures == null ? new HashSet<>() : new HashSet<>(Arrays.asList(p.signatures));
    }

    /** Copia el APK al instalador de Android; queda listo para terminar en un instante. */
    private void preparar() throws IOException {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo v : pi.getMySessions()) {
            try { pi.abandonSession(v.getSessionId()); } catch (RuntimeException ignorado) { }
        }
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(ctx.getPackageName());
        p.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id); InputStream i = new FileInputStream(apk);
             OutputStream o = s.openWrite("BuscaSenal.apk", 0, apk.length())) {
            byte[] b = new byte[65536];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
            s.fsync(o);
        }
        sesion = id;
        if (!enPantalla) alSalir(); // salió mientras se bajaba
    }

    private void instalar() {
        int id = sesion;
        if (id == -1) return;
        sesion = -1;
        abriendo = true;
        try (PackageInstaller.Session s = ctx.getPackageManager().getPackageInstaller().openSession(id)) {
            Intent i = new Intent(ctx, Respuesta.class).addFlags(Intent.FLAG_RECEIVER_FOREGROUND); // que no espere en la cola
            int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(ctx, id, i, f).getIntentSender());
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "No se pudo instalar", e);
            abriendo = false;
            revisado = SystemClock.elapsedRealtime() - CADA_MS + 60000;
        }
    }

    private void abrir(Intent i) {
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException e) { Log.w(TAG, "No se pudo abrir el instalador", e); }
    }

    /** Lo que contesta el instalador de Android. Si salió bien, la app ya fue reemplazada. */
    public static final class Respuesta extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            Actualizador a = get(c);
            a.abriendo = false;
            int e = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (e == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                a.conPregunta = true;
                Intent q = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (a.enPantalla && q != null) a.abrir(q);
                else a.confirmar = q; // se ofrece la próxima vez que abra la app
            } else if (e != PackageInstaller.STATUS_SUCCESS) {
                Log.w(TAG, "Instalación: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                a.confirmar = null;
                a.revisado = SystemClock.elapsedRealtime() - CADA_MS + 60000; // probar de nuevo en un minuto
            }
        }
    }

    JSONObject estado() throws JSONException {
        String f = !permitido() ? (wifi() ? "permiso" : "")
                : confirmar != null || sesion != -1 && conPregunta ? "lista"
                : abriendo ? "abriendo" : sesion != -1 ? "alSalir" : avance >= 0 ? "bajando" : "";
        return new JSONObject().put("fase", f).put("avance", avance).put("version", nueva);
    }
}
