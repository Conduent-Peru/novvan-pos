# Novvan POS

Aplicación Android nativa para PAX A920 Pro con Android 10 o superior, desarrollada en Kotlin y Jetpack Compose. Integra los servicios REST de POS y el lector e impresora NeptuneLite.

## Funcionalidades

- Acceso numérico, apertura y recuperación de servicio con el serial real del terminal.
- Consulta de tarjeta, saldo y límites; Recarga y Venta con importe y confirmación del operador.
- Detección de retiro o cambio de tarjeta, con limpieza de datos e importe antes de una nueva consulta.
- Impresión y reimpresión de tiquets de operaciones confirmadas y cierres de servicio.
- Herramientas con estadísticas de lectura, servicio actual, historial y declaraciones.
- Resumen previo, confirmación y resultado del cierre de servicio.
- Recuperación dentro de la operación confirmada; una nueva lectura conserva automáticamente la operación anterior como trunca.

El alcance incluye MIFARE Classic con UID de cuatro bytes. No incluye QR, EMV ni procesamiento de tarjetas bancarias.

## Requisitos

- Android Studio con su JDK y Android SDK Platform 37.
- Android SDK Platform-Tools para instalar por ADB.
- SDK autorizado NeptuneLite 4.27.00 para compilar la variante `pax`.
- Terminal PAX autorizado para la aplicación y acceso al WS del ambiente correspondiente.

## Configuración local

Crear `local.properties` en la raíz. Sustituir los marcadores por la configuración del ambiente:

```properties
sdk.dir=C:/Android/Sdk
pax.sdk.dir=C:/SDK/NeptuneLiteApi_V4.27.00_20260519
pos.base.url=https://pos.example.invalid/acstxppos/
pos.site.code=<EMPLAZAMIENTO>
pos.sale.support.price.cent=<PRECIO_SOPORTE_EN_CENTIMOS>
```

El emplazamiento es un número de tres dígitos. El precio del soporte debe coincidir con el WS. Usuario y contraseña se introducen en pantalla; no se guardan en el código ni en propiedades de compilación. El archivo local y los binarios propietarios están excluidos de Git.

La dirección base debe apuntar a la raíz del servicio; las rutas `api/...` se agregan en el cliente. Si se configura HTTP, la excepción de tráfico sin cifrar se limita al host de ese ambiente.

## Compilación y ejecución

Hay dos variantes que comparten `com.novvan.pos`:

- `pax`: lector e impresora reales, siempre con el serial obtenido del hardware.
- `standard`: permite revisar la interfaz sin SDK propietario; informa que las operaciones de tarjeta requieren un PAX.

Con el SDK propietario configurado, Android Studio selecciona `paxDebug` por defecto. Sin él, selecciona `standardDebug`.

```powershell
.\gradlew.bat assembleStandardDebug
.\gradlew.bat assemblePaxDebug
.\gradlew.bat assemblePaxRelease
```

En Android Studio, sincronizar Gradle, elegir la variante y seleccionar el dispositivo antes de ejecutar. Para instalar una actualización en el PAX conservando los datos:

```powershell
adb devices
adb install -r app/build/outputs/apk/pax/debug/app-pax-debug.apk
```

La compilación `paxRelease` genera un APK sin firma si no se ha configurado la firma de distribución. Configurar el certificado autorizado antes de distribuirlo; el SDK y el firmware pueden exigir autorización del application ID y del certificado. Véase la [integración del PAX](docs/pax-validation.md).

## Configuración de desarrollo

Para visualizar las pantallas en Android Studio, sincronizar Gradle, seleccionar una variante `debug` y abrir `app/src/debug/java/com/novvan/pos/preview/NovvanPreviews.kt`. Activar **Split** o **Design** y **Build & Refresh**. Los previews usan estados de ejemplo sin acceder al WS ni al hardware y quedan fuera de `release`. Los archivos de pruebas no contienen vistas `@Preview`.

Para revisar el acceso desde un emulador, `pos.debug.serial=<SERIAL_DE_PRUEBA>` solo se utiliza en `standardDebug`. La variante PAX siempre consulta el serial real.

La demo de Venta con saldo previo se activa con `pos.demo.sale.allow.balance=true` o `-PposDemoSaleAllowBalance=true`. Solo relaja la validación local de saldo cero en `debug`; envía el saldo real y mantiene las validaciones del WS. Está desactivada por defecto y `release` la fuerza a `false`.

## Estructura y continuidad

`app` es el único módulo. `feature` contiene las pantallas y sus ViewModels; `core` contiene REST, sesión, transacciones, impresión y hardware. Las factories de `standard` y `pax` seleccionan el adaptador al compilar.

La sesión y los registros de transacción e impresión se almacenan cifrados con Android Keystore, fuera de las copias de respaldo. El token queda vinculado al servidor, servicio y serial. El journal conserva la intención antes del POST financiero y de cada escritura; las operaciones inciertas no se reenvían automáticamente.

Una nueva lectura archiva automáticamente la evidencia de la operación anterior sin confirmar antes de liberar el registro activo. Los comandos válidos de cierre o nueva apertura también conservan una operación pendiente antes de cambiar de sesión. Un fallo al guardar esa evidencia detiene el cambio. El cierre solo se confirma con la respuesta aceptada de `POSLogoff`.

Las pruebas automáticas se mantienen en `src/test` y `src/androidTest`, separadas del código de la aplicación y fuera del APK de distribución. Cubren los contratos, persistencia, operaciones, impresión y navegación con datos aislados.

## Verificación

```powershell
.\gradlew.bat testStandardDebugUnitTest lintStandardDebug
.\gradlew.bat assemblePaxDebugAndroidTest lintPaxDebug
```

Las pruebas instrumentadas de interfaz deben ejecutarse en un dispositivo o emulador dedicado, con los colaboradores simulados de sus clases. La aceptación de lector, tarjeta e impresión se realiza por separado en el PAX; compilar las pruebas no ejecuta operaciones físicas.

## Documentación

- [Contrato e integración REST](docs/rest-integration.md).
- [Flujo y textos de la interfaz](docs/ui-flow.md).
- [Configuración y aceptación del PAX](docs/pax-validation.md).
