# Busca Señal

App Android que, cuando no hay señal de celular, calcula a qué lugar cercano conviene ir y te guía con una brújula. Busca sin internet y solo trabaja mientras está abierta; con Wi-Fi se actualiza sola. Cubre toda la Argentina.

**Descargar:** [BuscaSenal.apk](https://github.com/jr8969662-beep/busqueda-del-se-al/releases/download/apk/BuscaSenal.apk) (Android 8 o más nuevo)

## Cómo decide

1. Toma tu ubicación por GPS y la empresa del chip.
2. Para cada punto del terreno a menos de 4 km (o 10 si no encuentra) estima la señal que llega de las antenas conocidas, según la distancia y los cerros del medio.
3. Propone hasta tres lugares, comparando la probabilidad con el esfuerzo de llegar; más los lugares donde el teléfono ya midió señal y la localidad con 3G/4G más próxima.
4. Si llegás y no hay señal, descarta el lugar, le baja el peso a esa antena y propone otro.

Es una estimación, no una garantía: muchas antenas son datos de 2015, su posición es aproximada y pueden faltar las nuevas. No conoce ríos, alambrados ni sendas.

## Datos

- Antenas: [OpenCelliD](https://opencellid.org) (CC BY-SA 4.0) y Mozilla Location Service, por medio de [lacells](https://github.com/wvengen/lacells) y [yuiseki/opencellid](https://huggingface.co/datasets/yuiseki/opencellid)
- Torres: © colaboradores de [OpenStreetMap](https://www.openstreetmap.org/copyright) (ODbL)
- Localidades con 3G/4G: [ENACOM](https://indicadores.enacom.gob.ar/Mapas/conectividad)
- Relieve: [Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) (SRTM y otros)

El relieve de Salta y Jujuy viene en el APK. El del resto del país son 69 paquetes (106 MB) en la publicación `relieve`: la app los baja sola con Wi-Fi, empezando por la zona del teléfono (`Paquetes.java`).

`datos/armar.py` junta las fuentes de `datos/fuentes` en `antenas.csv`. `datos/enacom.py` y `datos/bajar.py` vuelven a bajar las localidades y el relieve; los corre el proceso «Preparar datos sin conexión». Si cambian los paquetes, copiar `indice.txt` a `app/src/main/assets/relieve.txt`.

## Para seguir trabajándola

- Se actualiza sola: al abrirla con Wi-Fi compara su número con `version.txt` del enlace de descarga, baja el APK y lo instala al salir (`Actualizador.java`).
- Cada cambio en `main` prueba los cálculos, arma el APK y lo deja en el enlace de descarga. Se instala encima del anterior.
- Pantalla: `app/src/main/assets/index.html`. Cálculos: `Buscador.java`, `Terreno.java`, `Filtro.java`, `Rastro.java`, con sus pruebas en `pruebas/`.
- La clave de firma (`app/debug.keystore`) está en el repositorio, así que es pública. Antes de repartir la app a mucha gente conviene cambiarla por una privada.
