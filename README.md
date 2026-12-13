# Velocímetro GPS

App Android (Kotlin, sin librerías externas) con:

- Velocímetro circular con GPS en tiempo real, en **km/h** o **mph**.
- Velocidad máxima, promedio, distancia, tiempo en movimiento, altitud y precisión del GPS.
- **Burbuja flotante** que se superpone a otras apps, se arrastra, se pega a los bordes,
  cambia de color según la velocidad, abre la app con un toque y se oculta con pulsación larga.
- **Alerta de velocidad**: define un límite con − / +; al superarlo el número y la burbuja se ponen
  en rojo y el teléfono vibra una vez.
- **Modo HUD**: refleja el velocímetro para usarlo sobre el parabrisas.
- La burbuja recuerda su posición y se reacomoda si giras la pantalla.
- Servicio en primer plano: sigue midiendo con la pantalla apagada o en otra app.

Requiere Android 8.0 (API 26) o superior.

## Cómo obtener el APK

### Opción A: GitHub (sin instalar nada)

1. Crea un repositorio y sube **todo el contenido de esta carpeta** (incluida `.github`).
2. Ve a la pestaña **Actions** → **Compilar APK** → *Run workflow* (o se ejecuta solo al subir).
3. Cuando termine (unos 3-5 minutos), entra a la ejecución y descarga **Velocimetro-GPS-APK**.
   Dentro está `app-release.apk`, ya firmado y listo para instalar.

### Opción B: Android Studio

1. Abre esta carpeta con Android Studio.
2. Espera a que sincronice Gradle y usa el menú **Build → Generate Signed App Bundle / APK → APK**
   (elige el keystore de la carpeta `keystore`), o en terminal con Gradle 8.9+: `gradle assembleRelease`.
3. El APK queda en `app/build/outputs/apk/release/app-release.apk`.

## Instalación y permisos

Al abrir la app pide:

- **Ubicación precisa** (obligatorio, para el GPS).
- **Notificaciones** (Android 13+, para el aviso del servicio).
- **Mostrar sobre otras apps** (solo para la burbuja): se activa desde el botón *Burbuja flotante*,
  que te lleva a los ajustes del sistema.

Para instalar el APK hay que permitir "instalar apps de orígenes desconocidos" para el navegador o
gestor de archivos desde el que lo abras.

## Firma

`keystore/velocimetro.jks` (clave `velocimetro123`, alias `velocimetro`) es una firma de uso personal.
Guárdala: si compilas futuras versiones con otra firma, Android no las dejará actualizar sobre la instalada.
Para publicar en Google Play conviene generar una clave propia y no subirla al repositorio.
