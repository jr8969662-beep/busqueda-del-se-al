package ar.buscasenal.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Mantiene el grabado del recorrido con la pantalla apagada. */
public class GrabarService extends Service {

    static final String PARAR = "parar";
    private static final String CANAL = "grabado";
    private Motor motor;
    private PowerManager.WakeLock despierto;

    @Override public void onCreate() {
        super.onCreate();
        motor = Motor.get(this);
        NotificationChannel c = new NotificationChannel(CANAL, "Guardando recorrido", NotificationManager.IMPORTANCE_LOW);
        c.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(c);
    }

    @Override public int onStartCommand(Intent i, int f, int id) {
        if (i != null && PARAR.equals(i.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(1, aviso());
        } catch (RuntimeException e) { // sin permiso de ubicación
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!motor.grabando) {
            motor.rastro.nuevoRecorrido();
            motor.grabando = true;
            motor.alCambiarAviso = () -> getSystemService(NotificationManager.class).notify(1, aviso());
            despierto = ((PowerManager) getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "buscasenal:grabado");
            despierto.acquire(24 * 60 * 60 * 1000L);
        }
        motor.actualizar();
        return START_NOT_STICKY;
    }

    private Notification aviso() {
        PendingIntent abrir = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent parar = PendingIntent.getService(this, 1,
                new Intent(this, GrabarService.class).setAction(PARAR), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CANAL)
                .setSmallIcon(R.drawable.ic_aviso)
                .setContentTitle("Busca Señal")
                .setContentText(motor.textoAviso())
                .setContentIntent(abrir)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "Terminar", parar).build())
                .build();
    }

    @Override public void onDestroy() {
        motor.grabando = false;
        motor.alCambiarAviso = null;
        motor.actualizar();
        if (despierto != null && despierto.isHeld()) despierto.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
