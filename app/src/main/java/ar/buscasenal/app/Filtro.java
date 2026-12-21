package ar.buscasenal.app;

/**
 * Filtro de Kalman para la ubicación: combina cada medición con la velocidad (que el GPS
 * mide mucho mejor que la posición), descarta saltos y, si estás quieto, promedia.
 * No usa nada de Android.
 */
public final class Filtro {
    private static final double M = 111195; // metros por grado de latitud

    private boolean hay;
    private double t, lat, lon;
    private double ve, vn;                 // velocidad este y norte, m/s
    private double pp, pv, vv;             // incertidumbre, igual para los dos ejes
    private int rechazos;

    public double lat() { return lat; }
    public double lon() { return lon; }
    public void reiniciar() { hay = false; }

    /**
     * t en segundos; precision en metros. velocidad &lt; 0 o rumbo &lt; 0 si el GPS no los dio.
     * Devuelve false si descartó la medición por ser un salto imposible.
     */
    public boolean medir(double t, double la, double lo, double precision,
                         double velocidad, double rumbo, double precVel) {
        double dt = t - this.t;
        if (!hay || dt > 30 || dt < 0) { empezar(t, la, lo, precision); return true; }
        if (dt == 0) return true;
        this.t = t;
        double cos = Math.cos(Math.toRadians(lat));

        // Predicción: cuánto pudo cambiar el movimiento desde la última vez
        boolean quieto = velocidad >= 0 && velocidad < 0.3;
        double q = quieto ? 0.05 : velocidad > 6 ? 3 : 1;
        double x = ve * dt, y = vn * dt;
        pp += 2 * dt * pv + dt * dt * vv + q * q * dt * dt * dt * dt / 4;
        pv += dt * vv + q * q * dt * dt * dt / 2;
        vv += q * q * dt * dt;

        // Posición
        double r = Math.pow(Math.max(3, precision), 2);
        double ix = (lo - lon) * M * cos - x, iy = (la - lat) * M - y;
        double s = pp + r;
        if ((ix * ix + iy * iy) / s > 16) {
            if (++rechazos <= 4) { mover(x, y, cos); return false; }
            empezar(t, la, lo, precision); // no era un salto: de verdad estás en otro lado
            return true;
        }
        rechazos = 0;
        double kp = pp / s, kv = pv / s;
        x += kp * ix; y += kp * iy; ve += kv * ix; vn += kv * iy;
        double pv0 = pv;
        pp *= 1 - kp; pv *= 1 - kp; vv -= kv * pv0;

        // Velocidad
        if (quieto || (velocidad >= 0 && rumbo >= 0)) {
            double me = quieto ? 0 : velocidad * Math.sin(Math.toRadians(rumbo));
            double mn = quieto ? 0 : velocidad * Math.cos(Math.toRadians(rumbo));
            double sv = vv + Math.pow(Math.max(0.3, precVel > 0 ? precVel : 1), 2);
            double kx = pv / sv, k = vv / sv, de = me - ve, dn = mn - vn;
            x += kx * de; y += kx * dn; ve += k * de; vn += k * dn;
            pp -= kx * pv; pv *= 1 - k; vv *= 1 - k;
        }
        mover(x, y, cos);
        return true;
    }

    private void mover(double x, double y, double cos) {
        lat += y / M;
        lon += x / (M * cos);
    }

    private void empezar(double t, double la, double lo, double precision) {
        hay = true; this.t = t; lat = la; lon = lo; ve = vn = 0;
        pp = Math.pow(Math.max(3, precision), 2); pv = 0; vv = 4; rechazos = 0;
    }
}
