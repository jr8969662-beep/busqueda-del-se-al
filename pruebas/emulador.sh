# Abre la app en un Android emulado, simula estar en Cabra Corral sin señal y prueba la actualización
A=ar.buscasenal.app; D=capturas/api$1; mkdir -p $D
foto() { adb exec-out screencap -p > $D/$1.png; }
ver() { adb shell dumpsys package $A | grep -m1 versionCode; }
adb install vieja.apk
adb shell pm grant $A android.permission.ACCESS_FINE_LOCATION; adb shell pm grant $A android.permission.ACCESS_COARSE_LOCATION
adb shell am start -n $A/.MainActivity; sleep 8; foto 1-abre
adb shell appops set $A REQUEST_INSTALL_PACKAGES allow
adb emu gsm voice unregistered; adb emu gsm data unregistered
for i in $(seq 12); do adb emu geo fix -65.36 -25.36 1100 12 >/dev/null; sleep 1.5; done; foto 2-sin-senal
for i in $(seq 25); do adb emu geo fix -65.36 -25.36 1100 12 >/dev/null; sleep 2; done; foto 3-bajada
adb emu gsm voice home; adb emu gsm data home; sleep 12; foto 4-con-senal
echo "ANTES $(ver)"; adb shell input keyevent HOME; sleep 20; foto 5-salio; echo "DESPUES $(ver)"
adb shell am start -n $A/.MainActivity; sleep 5; foto 6-vuelve
adb shell am force-stop com.none; adb logcat -d | grep -E "BuscaSenal|AndroidRuntime|FATAL|chromium.*(Error|error)" | tail -40
