# Busca Señal

App Android que guarda por dónde pasaste y si había señal. Cuando te quedás sin señal, una flecha te lleva de vuelta al último lugar donde hubo. Funciona sin internet.

**Descargar:** [BuscaSenal.apk](https://github.com/jr8969662-beep/busqueda-del-se-al/releases/download/apk/BuscaSenal.apk) (Android 8 o más nuevo)

## Qué hace

- Mide la señal en vivo y muestra si mejora o baja.
- Guarda el recorrido aunque la pantalla esté apagada, y vibra cuando la señal se pierde o vuelve.
- Guía por el mismo camino de ida o en línea recta, hasta la última señal, la más cercana o la más fuerte.
- Brújula con norte verdadero que dice hacia dónde girar, y avisa si está imprecisa o hay metal cerca.
- GPS en máxima precisión, con un filtro que descarta saltos (`Filtro.java`).
- Manda tu ubicación y deja marcado el 911.

## Qué no hace

No detecta señal a distancia: solo conoce los lugares por donde pasaste grabando. No asegura que la señal siga ahí. No reemplaza a un comunicador satelital.

## Para seguir trabajándola

- Cada cambio en `main` arma el APK nuevo y lo deja en el enlace de descarga. Se instala encima del anterior.
- La pantalla es `app/src/main/assets/index.html`; los cálculos están en `Rastro.java` y se prueban con `pruebas/PruebaRastro.java`.
- También abre directo en Android Studio.
- La clave de firma (`app/debug.keystore`) está en el repositorio, así que es pública. Antes de repartir la app a mucha gente conviene cambiarla por una privada.
