package ar.buscasenal.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;

public class MainActivity extends Activity implements SensorEventListener {

    private Motor motor;
    private WebView web;
    private SensorManager sensores;
    private Sensor brujula, iman;
    private SharedPreferences ajustes;
    private final Handler h = new Handler(Looper.getMainLooper());
    private volatile String modo = "ultimo";
    private boolean lista, visible;
    private long ultimoRumbo;
    private int calidadBrujula = SensorManager.SENSOR_STATUS_ACCURACY_HIGH;
    private double campo;                 // microteslas, suavizado
    private double declinacion, campoNormal;
    private Location lugarCampo;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        motor = Motor.get(this);
        ajustes = getSharedPreferences("ajustes", MODE_PRIVATE);
        sensores = getSystemService(SensorManager.class);
        brujula = sensores.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (brujula == null) brujula = sensores.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR);
        iman = sensores.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        web = new WebView(this);
        web.setBackgroundColor(0xFF101A17);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setTextZoom(100);
        // Solo carga la pantalla que viene dentro de la app; no hay permiso de internet
        web.addJavascriptInterface(new Puente(), "Telefono");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        if (!motor.permiso()) pedirPermisos();
    }

    private void pedirPermisos() {
        List<String> p = new ArrayList<>();
        p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        p.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(p.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) {
        super.onRequestPermissionsResult(c, p, r);
        if (r.length == 0) return;
        ajustes.edit().putBoolean("pidio", true).apply();
        motor.actualizar();
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        motor.pantalla = true;
        motor.actualizar();
        if (brujula != null) sensores.registerListener(this, brujula, SensorManager.SENSOR_DELAY_GAME);
        if (iman != null) sensores.registerListener(this, iman, SensorManager.SENSOR_DELAY_UI);
        web.onResume();
        h.post(pintar);
    }

    @Override protected void onStop() {
        visible = false;
        motor.pantalla = false;
        motor.actualizar();
        sensores.unregisterListener(this);
        h.removeCallbacks(pintar);
        web.onPause();
        super.onStop();
    }

    @Override protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }

    private final Runnable pintar = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (lista) {
                try {
                    web.evaluateJavascript("App.estado(" + motor.estado(modo) + ")", null);
                } catch (JSONException ignorado) { }
            }
            h.postDelayed(this, 1000);
        }
    };

    // ---------- Brújula ----------

    private final float[] m = new float[9], m2 = new float[9], o = new float[3];

    @Override public void onSensorChanged(SensorEvent e) {
        if (e.sensor == iman) {
            double c = Math.sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]);
            campo = campo == 0 ? c : campo * 0.95 + c * 0.05;
            return;
        }
        long ahora = SystemClock.elapsedRealtime();
        if (!lista || ahora - ultimoRumbo < 45) return;
        ultimoRumbo = ahora;
        SensorManager.getRotationMatrixFromVector(m, e.values);
        float[] usar = m;
        if (Math.abs(m[8]) < 0.6f) { // teléfono parado: vale hacia dónde mira la cámara
            SensorManager.remapCoordinateSystem(m, SensorManager.AXIS_X, SensorManager.AXIS_Z, m2);
            usar = m2;
        }
        SensorManager.getOrientation(usar, o);
        Location l = motor.ubicacion();
        if (l != null && (lugarCampo == null || l.distanceTo(lugarCampo) > 5000)) {
            GeomagneticField f = new GeomagneticField((float) l.getLatitude(), (float) l.getLongitude(),
                    (float) l.getAltitude(), System.currentTimeMillis());
            declinacion = f.getDeclination();
            campoNormal = f.getFieldStrength() / 1000;
            lugarCampo = l;
        }
        double g = Math.toDegrees(o[0]) + declinacion; // de norte magnético a norte verdadero
        // Un campo muy distinto al de la zona delata metal, un parlante o la funda con imán
        boolean interferencia = campoNormal > 0 && campo > 0 && Math.abs(campo - campoNormal) > campoNormal * 0.45;
        web.evaluateJavascript(String.format(Locale.US, "App.rumbo(%.1f,%d,%b)", (g + 360) % 360, calidadBrujula, interferencia), null);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { if (s == iman) calidadBrujula = a; }

    // ---------- Lo que la pantalla le puede pedir al teléfono ----------

    private final class Puente {
        @JavascriptInterface public void lista() { h.post(() -> { lista = true; h.removeCallbacks(pintar); h.post(pintar); }); }

        @JavascriptInterface public void modo(String s) { modo = s; }

        @JavascriptInterface public String puntos(int desde) {
            JSONArray a = new JSONArray();
            try {
                for (Rastro.Punto p : motor.rastro.desde(desde)) {
                    a.put(new JSONArray().put(p.lat).put(p.lon).put(p.senal ? 1 : 0).put(p.nivel).put(p.inicio ? 1 : 0));
                }
            } catch (JSONException ignorado) { }
            return a.toString();
        }

        @JavascriptInterface public void permisos() {
            h.post(() -> {
                boolean puedePreguntar = !ajustes.getBoolean("pidio", false)
                        || shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION);
                if (puedePreguntar) pedirPermisos();
                else abrir(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            });
        }

        @JavascriptInterface public void ajustesGps() {
            h.post(() -> abrir(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        }

        @JavascriptInterface public void grabar(boolean si) {
            h.post(() -> {
                Intent i = new Intent(MainActivity.this, GrabarService.class);
                if (si) { if (motor.permiso()) startForegroundService(i); }
                else stopService(i);
            });
        }

        @JavascriptInterface public void borrar() { h.post(() -> motor.rastro.borrar()); }

        /** Abre el teléfono con el número marcado; la llamada la hace la persona. */
        @JavascriptInterface public void emergencia() {
            h.post(() -> abrir(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:911"))));
        }

        /** Toque corto cuando quedás apuntando bien. */
        @JavascriptInterface public void toque() {
            h.post(() -> web.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS,
                    android.view.HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING));
        }

        @JavascriptInterface public void compartir() {
            h.post(() -> {
                Location l = motor.ubicacion();
                if (l == null) { Toast.makeText(MainActivity.this, "Todavía no hay ubicación", Toast.LENGTH_SHORT).show(); return; }
                String c = String.format(Locale.US, "%.6f,%.6f", l.getLatitude(), l.getLongitude());
                String hora = new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new java.util.Date(l.getTime()));
                String t = "Mi ubicación (" + hora + "): " + c + " https://maps.google.com/?q=" + c;
                abrir(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, t), "Mandar mi ubicación"));
            });
        }

        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (PackageManager.NameNotFoundException e) { return ""; }
        }
    }

    private void abrir(Intent i) {
        try { startActivity(i); }
        catch (RuntimeException e) { Toast.makeText(this, "Este teléfono no puede abrir eso", Toast.LENGTH_SHORT).show(); }
    }
}
