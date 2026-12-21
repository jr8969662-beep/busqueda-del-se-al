# Abre la app en un Android emulado, simula estar en Cabra Corral sin señal y prueba la actualización
A=ar.buscasenal.app; D=capturas/api$1; mkdir -p $D
foto() { adb exec-out screencap -p > $D/$1.png; }
ver() { adb shell dumpsys package $A | grep -m1 versionCode; }
tocar() { # texto, y si no aparece: x y
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; B=$(adb shell cat /sdcard/u.xml | grep -oiE "text=\"$1\"[^>]*bounds=\"[^\"]*" | head -1 | grep -oE '[0-9]+' | tail -4 | tr '\n' ' ')
  echo "tocar $1: $B"; set -- $2 $3 $B; if [ -n "$3" ]; then adb shell input tap $((($3+$5)/2)) $((($4+$6)/2)); else adb shell input tap $1 $2; fi; }
adb install vieja.apk
adb shell pm grant $A android.permission.ACCESS_FINE_LOCATION; adb shell pm grant $A android.permission.ACCESS_COARSE_LOCATION
adb shell am start -n $A/.MainActivity; sleep 8; foto 1-abre
adb shell appops set $A REQUEST_INSTALL_PACKAGES allow
adb emu gsm voice unregistered; adb emu gsm data unregistered
for i in $(seq 12); do adb emu geo fix -65.36 -25.36 1100 12 >/dev/null; sleep 1.5; done; foto 2-sin-senal
for i in $(seq 25); do adb emu geo fix -65.36 -25.36 1100 12 >/dev/null; sleep 2; done; foto 3-bajada
adb emu gsm voice home; adb emu gsm data home; sleep 12; foto 4-con-senal
# Cambia a Bariloche: el relieve se tiene que haber bajado solo
adb emu gsm voice unregistered; adb emu gsm data unregistered
for i in $(seq 40); do adb emu geo fix -71.49 -41.17 900 12 >/dev/null; sleep 2; done; foto 4a-bariloche
adb emu gsm voice home; adb emu gsm data home; sleep 12
echo "ANTES $(ver)"
if [ $1 -lt 31 ]; then tocar Instalar 940 500; sleep 14; foto 4b-confirma; tocar INSTALL 900 1400; sleep 20; fi
adb shell input keyevent HOME; sleep 20; foto 5-salio; echo "DESPUES $(ver)"
adb shell am start -n $A/.MainActivity; sleep 5; foto 6-vuelve
adb logcat -d | grep -E "BuscaSenal|AndroidRuntime|FATAL|chromium.*(Error|error)" | tail -40
adb logcat -d | grep -E "ANR in|Reason:|Load:|Blocked in|WATCHDOG" | tail -20
adb logcat -d | grep -E "PackageInstaller|INSTALL_FAILED|PackageManager.*buscasenal" | tail -15
