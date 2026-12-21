package ar.buscasenal.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssMeasurementRequest;
import android.location.GnssMeasurementsEvent;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.telephony.CellIdentity;
import android.telephony.CellInfo;
import android.telephony.CellInfoCdma;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoTdscdma;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;

import java.io.File;
import java.util.List;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Mide la señal y la ubicación. Vive mientras la pantalla esté abierta o se esté grabando.
 * Todo corre en el hilo principal.
 */
public final class Motor {

    private static Motor unico;
    static Motor get(Context c) {
        if (unico == null) unico = new Motor(c.getApplicationContext());
        return unico;
    }

    /** Un cambio tiene que durar esto para avisar: evita avisos por parpadeos. */
    private static final long ESTABLE_MS = 4000;
    private static final float PRECISION_MAX_M = 50;

    private final Context ctx;
    private final TelephonyManager tel;
    private final LocationManager loc;
    private final Handler h = new Handler(Looper.getMainLooper());
    final Rastro rastro;

    boolean pantalla, grabando;
    private boolean activo;
    Runnable alCambiarAviso; // el servicio actualiza su notificación

    private int estadoServicio = -1;   // -1: todavía no se sabe
    private int nivelRadio = 0, dbmRadio = Rastro.SIN_DATO;
    private int nivelCelda = 0, dbmCelda = Rastro.SIN_DATO;
    private String red = "";
    private int antenasVisibles = 0;

    private Boolean senalEstable;
    private boolean candidata;
    private long candidataDesde;

    private Location ultima;
    private long ultimaMs;
    private final Filtro filtro = new Filtro();
    private boolean ultimaEsGps;
    private long gpsMs;                // última vez que respondió el GPS
    private int satelites = 0, satUsados = 0;
    private boolean dobleFrecuencia;
    private long ayudaPedida;
    private Object medicionCompleta;   // GnssMeasurementsEvent.Callback, desde Android 12

    private Object escuchaNueva; // TelephonyCallback, solo existe desde Android 12

    private Motor(Context c) {
        ctx = c;
        tel = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
        loc = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        rastro = new Rastro(new File(c.getFilesDir(), "rastro.csv"));
    }

    boolean permiso() {
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Prende o apaga los sensores según haga falta. */
    void actualizar() {
        boolean hace = (pantalla || grabando) && permiso();
        if (hace && !activo) prender();
        else if (!hace && activo) apagar();
    }

    @SuppressLint("MissingPermission")
    private void prender() {
        activo = true;
        estadoServicio = -1;
        senalEstable = null;
        try {
            if (Build.VERSION.SDK_INT >= 31) escucharNuevo();
            else tel.listen(escuchaVieja, PhoneStateListener.LISTEN_SERVICE_STATE | PhoneStateListener.LISTEN_SIGNAL_STRENGTHS);
        } catch (RuntimeException ignorado) { /* tablet sin módulo celular */ }
        try {
            if (loc.getAllProviders().contains(LocationManager.GPS_PROVIDER)) {
                pedirAyudaSatelital();
                if (Build.VERSION.SDK_INT >= 31) gpsMaximo();
                else loc.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, escuchaGps, Looper.getMainLooper());
                loc.registerGnssStatusCallback(escuchaSat, h);
            }
        } catch (RuntimeException ignorado) { /* sin GPS */ }
        h.post(latido);
    }

    private void apagar() {
        activo = false;
        h.removeCallbacks(latido);
        try {
            if (Build.VERSION.SDK_INT >= 31) dejarNuevo();
            else tel.listen(escuchaVieja, PhoneStateListener.LISTEN_NONE);
        } catch (RuntimeException ignorado) { }
        loc.removeUpdates(escuchaGps);
        loc.unregisterGnssStatusCallback(escuchaSat);
        if (Build.VERSION.SDK_INT >= 31) gpsNormal();
    }

    private final Runnable latido = new Runnable() {
        @Override public void run() {
            pedirCeldas();
            revisarCambio();
            h.postDelayed(this, pantalla ? 2000 : 5000);
        }
    };

    // ---------- Señal ----------

    @TargetApi(31)
    private final class EscuchaNueva extends TelephonyCallback
            implements TelephonyCallback.ServiceStateListener, TelephonyCallback.SignalStrengthsListener {
        @Override public void onServiceStateChanged(ServiceState s) { servicio(s); }
        @Override public void onSignalStrengthsChanged(SignalStrength s) { radio(s); }
    }

    @TargetApi(31)
    private void escucharNuevo() {
        EscuchaNueva e = new EscuchaNueva();
        tel.registerTelephonyCallback(ctx.getMainExecutor(), e);
        escuchaNueva = e;
    }

    @TargetApi(31)
    private void dejarNuevo() {
        if (escuchaNueva != null) tel.unregisterTelephonyCallback((TelephonyCallback) escuchaNueva);
        escuchaNueva = null;
    }

    @SuppressWarnings("deprecation")
    private final PhoneStateListener escuchaVieja = new PhoneStateListener() {
        @Override public void onServiceStateChanged(ServiceState s) { servicio(s); }
        @Override public void onSignalStrengthsChanged(SignalStrength s) { radio(s); }
    };

    private void servicio(ServiceState s) {
        estadoServicio = s.getState();
        if (estadoServicio != ServiceState.STATE_IN_SERVICE) {
            // Que no queden números viejos de cuando había señal
            nivelRadio = nivelCelda = 0;
            dbmRadio = dbmCelda = Rastro.SIN_DATO;
            red = "";
        }
        revisarCambio();
    }

    private void radio(SignalStrength s) {
        nivelRadio = s.getLevel();
        dbmRadio = Rastro.SIN_DATO;
        if (Build.VERSION.SDK_INT >= 29) {
            for (CellSignalStrength c : s.getCellSignalStrengths()) {
                if (dbmValido(c.getDbm())) { dbmRadio = c.getDbm(); break; }
            }
        }
        revisarCambio();
    }

    private static boolean dbmValido(int d) { return d < -20 && d > -150; }

    @SuppressLint("MissingPermission")
    private void pedirCeldas() {
        if (!permiso()) return;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                tel.requestCellInfoUpdate(ctx.getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                    @Override public void onCellInfo(List<CellInfo> l) { celdas(l); }
                });
            } else {
                celdas(tel.getAllCellInfo());
            }
        } catch (RuntimeException ignorado) { /* sin módulo celular */ }
    }

    private void celdas(List<CellInfo> lista) {
        if (!activo) return;
        nivelCelda = 0;
        dbmCelda = Rastro.SIN_DATO;
        antenasVisibles = 0;
        if (lista == null) return;
        CellInfo mia = null;
        for (CellInfo c : lista) {
            CellSignalStrength f = fuerza(c);
            if (f == null || !dbmValido(f.getDbm())) continue;
            antenasVisibles++;
            if (c.isRegistered() && (mia == null || (!esMia(mia) && esMia(c)))) mia = c;
        }
        if (mia != null && enServicio()) {
            CellSignalStrength f = fuerza(mia);
            nivelCelda = f.getLevel();
            dbmCelda = f.getDbm();
            red = tipo(mia);
        }
        revisarCambio();
    }

    /** En teléfonos de dos chips, prefiere la antena de la línea principal. */
    private boolean esMia(CellInfo c) {
        if (Build.VERSION.SDK_INT < 30) return true;
        CellIdentity i = c.getCellIdentity();
        String op = null;
        if (i instanceof android.telephony.CellIdentityLte) op = ((android.telephony.CellIdentityLte) i).getMobileNetworkOperator();
        else if (i instanceof android.telephony.CellIdentityWcdma) op = ((android.telephony.CellIdentityWcdma) i).getMobileNetworkOperator();
        else if (i instanceof android.telephony.CellIdentityGsm) op = ((android.telephony.CellIdentityGsm) i).getMobileNetworkOperator();
        return op != null && op.equals(tel.getNetworkOperator());
    }

    private static CellSignalStrength fuerza(CellInfo c) {
        if (c instanceof CellInfoLte) return ((CellInfoLte) c).getCellSignalStrength();
        if (c instanceof CellInfoWcdma) return ((CellInfoWcdma) c).getCellSignalStrength();
        if (c instanceof CellInfoGsm) return ((CellInfoGsm) c).getCellSignalStrength();
        if (c instanceof CellInfoCdma) return ((CellInfoCdma) c).getCellSignalStrength();
        if (Build.VERSION.SDK_INT >= 29) {
            if (c instanceof CellInfoNr) return ((CellInfoNr) c).getCellSignalStrength();
            if (c instanceof CellInfoTdscdma) return ((CellInfoTdscdma) c).getCellSignalStrength();
        }
        return null;
    }

    private static String tipo(CellInfo c) {
        if (c instanceof CellInfoLte) return "4G";
        if (c instanceof CellInfoGsm || c instanceof CellInfoCdma) return "2G";
        if (Build.VERSION.SDK_INT >= 29 && c instanceof CellInfoNr) return "5G";
        return "3G";
    }

    private boolean enServicio() { return estadoServicio == ServiceState.STATE_IN_SERVICE; }

    boolean modoAvion() {
        return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
    }

    int dbm() { return dbmCelda != Rastro.SIN_DATO ? dbmCelda : dbmRadio; }
    int nivel() { return Math.max(0, Math.min(4, dbmCelda != Rastro.SIN_DATO ? nivelCelda : nivelRadio)); }

    /** Con llamadas por Wi-Fi el teléfono dice "en servicio" sin antena: por eso se pide medición. */
    boolean haySenal() {
        return enServicio() && !modoAvion() && (dbm() != Rastro.SIN_DATO || nivel() > 0);
    }

    private void revisarCambio() {
        if (!activo || estadoServicio == -1) return;
        boolean s = haySenal();
        long ahora = SystemClock.elapsedRealtime();
        if (s != candidata || candidataDesde == 0) {
            candidata = s;
            candidataDesde = ahora;
            h.postDelayed(this::revisarCambio, ESTABLE_MS + 100);
        }
        if (senalEstable != null && senalEstable == s) return;
        if (senalEstable != null && ahora - candidataDesde < ESTABLE_MS) return;
        boolean primera = senalEstable == null;
        senalEstable = s;
        if (!primera) {
            guardarPunto();
            avisar(s);
        }
        if (alCambiarAviso != null) alCambiarAviso.run();
    }

    private void avisar(boolean aparecio) {
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            v.vibrate(aparecio
                    ? VibrationEffect.createWaveform(new long[]{0, 250, 120, 250, 120, 500}, -1)
                    : VibrationEffect.createOneShot(700, VibrationEffect.DEFAULT_AMPLITUDE));
            if (aparecio) {
                ToneGenerator tono = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
                tono.startTone(ToneGenerator.TONE_PROP_BEEP2, 500);
                h.postDelayed(tono::release, 900);
            }
        } catch (RuntimeException ignorado) { /* sin sonido disponible */ }
    }

    // ---------- Ubicación ----------

    /** GPS en alta precisión, sin pausas de ahorro, más la ubicación combinada del sistema de respaldo. */
    @TargetApi(31)
    @SuppressLint("MissingPermission")
    private void gpsMaximo() {
        LocationRequest p = new LocationRequest.Builder(1000)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setMinUpdateIntervalMillis(500).build();
        loc.requestLocationUpdates(LocationManager.GPS_PROVIDER, p, ctx.getMainExecutor(), escuchaGps);
        try {
            if (loc.hasProvider(LocationManager.FUSED_PROVIDER))
                loc.requestLocationUpdates(LocationManager.FUSED_PROVIDER, p, ctx.getMainExecutor(), escuchaGps);
        } catch (RuntimeException ignorado) { /* queda solo el GPS */ }
        try {
            GnssMeasurementsEvent.Callback c = new GnssMeasurementsEvent.Callback() { };
            if (loc.registerGnssMeasurementsCallback(
                    new GnssMeasurementRequest.Builder().setFullTracking(true).build(), ctx.getMainExecutor(), c))
                medicionCompleta = c;
        } catch (RuntimeException ignorado) { /* el teléfono no lo permite */ }
    }

    @TargetApi(31)
    private void gpsNormal() {
        if (medicionCompleta != null)
            loc.unregisterGnssMeasurementsCallback((GnssMeasurementsEvent.Callback) medicionCompleta);
        medicionCompleta = null;
    }

    /** Le pide al sistema que baje la posición de los satélites: si hay internet, ubica mucho más rápido. */
    private void pedirAyudaSatelital() {
        long ahora = SystemClock.elapsedRealtime();
        if (ayudaPedida != 0 && ahora - ayudaPedida < 6 * 3600 * 1000L) return;
        ayudaPedida = ahora;
        for (String orden : new String[]{"force_time_injection", "force_xtra_injection", "force_psds_injection"}) {
            try { loc.sendExtraCommand(LocationManager.GPS_PROVIDER, orden, new Bundle()); }
            catch (RuntimeException ignorado) { /* orden que este teléfono no tiene */ }
        }
    }

    private void ubicar(Location l) {
        if (!activo || !l.hasAccuracy()) return;
        long ahora = SystemClock.elapsedRealtime();
        boolean gps = LocationManager.GPS_PROVIDER.equals(l.getProvider());
        if (gps) gpsMs = ahora;
        else if (gpsMs != 0 && ahora - gpsMs < 10000) return; // el respaldo solo si el GPS no responde
        if (ahora - l.getElapsedRealtimeNanos() / 1000000 > 15000) return; // posición vieja
        if (gps != ultimaEsGps) filtro.reiniciar();
        boolean vale = filtro.medir(l.getElapsedRealtimeNanos() / 1e9, l.getLatitude(), l.getLongitude(), l.getAccuracy(),
                l.hasSpeed() ? l.getSpeed() : -1, l.hasBearing() ? l.getBearing() : -1,
                l.hasSpeedAccuracy() ? l.getSpeedAccuracyMetersPerSecond() : -1);
        if (!vale) return;
        Location f = new Location(l);
        f.setLatitude(filtro.lat());
        f.setLongitude(filtro.lon());
        ultima = f;
        ultimaEsGps = gps;
        ultimaMs = ahora;
        guardarPunto();
    }

    private final LocationListener escuchaGps = new LocationListener() {
        @Override public void onLocationChanged(Location l) { ubicar(l); }
        // En Android 8 a 10 estos métodos son obligatorios
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    private final GnssStatus.Callback escuchaSat = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus s) {
            int n = 0, u = 0;
            boolean doble = false;
            for (int i = 0; i < s.getSatelliteCount(); i++) {
                if (s.getCn0DbHz(i) <= 0) continue;
                n++;
                if (!s.usedInFix(i)) continue;
                u++;
                if (s.hasCarrierFrequencyHz(i) && s.getCarrierFrequencyHz(i) < 1.3e9f) doble = true; // banda L5
            }
            satelites = n;
            satUsados = u;
            dobleFrecuencia = doble;
        }
    };

    private boolean ubicacionFresca() {
        return ultima != null && SystemClock.elapsedRealtime() - ultimaMs < 20000;
    }

    private void guardarPunto() {
        // Sin saber el estado de la red no se guarda nada: un punto falso te mandaría a un lugar equivocado
        if (!grabando || senalEstable == null || !ubicacionFresca()) return;
        if (!ultima.hasAccuracy() || ultima.getAccuracy() > PRECISION_MAX_M) return;
        if (haySenal() != senalEstable || modoAvion()) return; // cambiando o en modo avión: esperar
        rastro.agregar(System.currentTimeMillis(), ultima.getLatitude(), ultima.getLongitude(),
                senalEstable ? dbm() : Rastro.SIN_DATO, nivel(), senalEstable,
                Math.max(10, ultima.getAccuracy() * 0.7));
    }

    Location ubicacion() { return ultima; }

    boolean gpsPrendido() {
        try { return loc.isProviderEnabled(LocationManager.GPS_PROVIDER); }
        catch (RuntimeException e) { return false; }
    }

    String textoAviso() {
        if (estadoServicio == -1) return "Midiendo la señal…";
        return haySenal() ? "Hay señal. Guardando el recorrido." : "Sin señal. Abrí la app para ver hacia dónde volver.";
    }

    // ---------- Para la pantalla ----------

    JSONObject estado(String modo) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("permiso", permiso());
        o.put("grabando", grabando);
        o.put("listo", estadoServicio != -1);
        o.put("senal", haySenal());
        o.put("dbm", dbm() == Rastro.SIN_DATO ? JSONObject.NULL : dbm());
        o.put("nivel", nivel());
        o.put("red", red);
        o.put("empresa", haySenal() ? tel.getNetworkOperatorName() : "");
        o.put("avion", modoAvion());
        o.put("chip", tel.getSimState() != TelephonyManager.SIM_STATE_ABSENT);
        o.put("otras", !haySenal() && antenasVisibles > 0);
        o.put("gps", gpsPrendido());
        o.put("satelites", satelites);
        o.put("satUsados", satUsados);
        o.put("doble", dobleFrecuencia);
        o.put("puntos", rastro.cantidad());
        o.put("revision", rastro.revision());
        if (ultima != null) {
            JSONObject u = new JSONObject();
            u.put("lat", ultima.getLatitude());
            u.put("lon", ultima.getLongitude());
            u.put("precision", Math.round(ultima.getAccuracy()));
            u.put("altura", ultima.hasAltitude() ? Math.round(ultima.getAltitude()) : JSONObject.NULL);
            u.put("esGps", ultimaEsGps);
            u.put("edad", (SystemClock.elapsedRealtime() - ultimaMs) / 1000);
            if (ultima.hasBearing() && ultima.hasSpeed() && ultima.getSpeed() > 0.7f && ubicacionFresca())
                u.put("rumbo", ultima.getBearing());
            o.put("pos", u);
            Rastro.Guia g = rastro.guiar(ultima.getLatitude(), ultima.getLongitude(), modo);
            if (g != null) {
                JSONObject j = new JSONObject();
                j.put("lat", g.destino.lat);
                j.put("lon", g.destino.lon);
                j.put("t", g.destino.t);
                j.put("dbm", g.destino.dbm == Rastro.SIN_DATO ? JSONObject.NULL : g.destino.dbm);
                j.put("nivel", g.destino.nivel);
                j.put("metros", g.metrosDirecto);
                j.put("rumbo", g.rumboDirecto);
                j.put("hayCamino", g.hayCamino);
                j.put("metrosCamino", g.metrosCamino);
                j.put("rumboCamino", g.rumboCamino);
                o.put("guia", j);
            }
        }
        return o;
    }
}
