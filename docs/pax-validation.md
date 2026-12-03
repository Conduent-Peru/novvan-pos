# Integración del PAX A920 Pro

La variante `pax` integra NeptuneLite para consultar el serial, operar MIFARE Classic e imprimir tiquets. La variante `standard` permite revisar la interfaz sin las librerías propietarias y no simula operaciones físicas.

## SDK externo

Obtener del proveedor el SDK autorizado y conservarlo fuera del repositorio. Configurar en `local.properties`:

```properties
pax.sdk.dir=C:/SDK/NeptuneLiteApi_V4.27.00_20260519
```

También puede indicarse con `-PpaxSdkDir=C:/SDK/NeptuneLiteApi_V4.27.00_20260519`. Debe contener:

```text
libs/NeptuneLiteApi_V4.27.00_20260519.jar
jniLibs/armeabi/libDeviceConfig.so
jniLibs/arm64-v8a/libDeviceConfig.so
```

Gradle usa el JAR externo y copia las bibliotecas a un directorio generado. La biblioteca ARM32 del proveedor se empaqueta como `armeabi-v7a`; el APK también incluye ARM64. No se incorporan las bibliotecas del escáner.

`jniLibs.useLegacyPackaging = true` permite que NeptuneLite encuentre `libDeviceConfig.so` extraída en `applicationInfo.nativeLibraryDir`. Mantener esta configuración al generar la entrega.

## Compilación e instalación

Usar el JDK de Android Studio y Android SDK Platform 37. La aplicación requiere Android 10/API 29 o superior.

```powershell
.\gradlew.bat assemblePaxDebug
.\gradlew.bat assemblePaxRelease
adb devices
adb install -r app/build/outputs/apk/pax/debug/app-pax-debug.apk
```

En Android Studio, sincronizar Gradle, seleccionar `paxDebug` en Build Variants y elegir el PAX físico. No instalar la variante `standard` sobre un terminal operativo: comparten application ID, pero tienen adaptadores distintos.

`paxRelease` queda sin firma de distribución mientras no se configure un certificado. La aplicación y su certificado deben estar autorizados por el proveedor del terminal antes de distribuir el APK firmado.

## Permisos y hardware

El manifest PAX declara `com.pax.permission.PICC` y `com.pax.permission.PRINTER`, además del permiso de Internet común. El serial procede de `getTermInfo()[ETermInfoKey.SN]`. El firmware puede exigir habilitación de módulos y autorización de aplicación.

Se utiliza PICC interno con NeptuneLite; no se activa en paralelo el modo lector de `Android.Nfc`. El motor admite UID de cuatro bytes, 16 claves de seis bytes y un dump de 64 bloques. No escribe el bloque 0, los trailers ni el bloque 60. Las escrituras y operaciones de valor se verifican por lectura.

La presencia de tarjeta se comprueba entre operaciones. Un retiro o reemplazo invalida la consulta y la confirmación todavía no enviada. Los sondeos no escriben, no llaman al WS y no cuentan como lecturas de estadísticas. Se detienen al salir de la pantalla y se pausan durante operaciones de tarjeta e impresión.

## Aceptación manual

En el ambiente autorizado, comprobar:

1. Acceso y recuperación del mismo servicio con el serial real, sin pedir datos técnicos al operador.
2. Consulta de saldo, perfil y límites; retiro, reemplazo y nueva presentación sin datos o importes heredados.
3. Recarga y Venta con confirmación explícita, saldo real, soporte separado y resultado verificado.
4. Comprobar la recuperación de `VerifyClaimID: -301` dentro de la misma operación, sin otro `ReloadCard`/`LoadCard`. Retirar la tarjeta tras confirmar y presentarla de nuevo: la nueva lectura debe archivar automáticamente la operación anterior como trunca, sin preguntas ni menú de verificación, y limpiar importe y confirmación. Repetir al cambiar entre Recarga y Venta.
5. Herramientas, estadísticas, historial, resumen previo y cierre confirmado con su declaración final.
6. Tiquets y reimpresión, falta de papel y recuperación tras reinicio sin repetir cobros ni escrituras.

La impresión solo se confirma con el resultado aceptado de la impresora. Ante un resultado incierto, revisar el papel antes de solicitar una copia manual. El cierre imprime la respuesta final del WS y conserva la evidencia de operaciones truncas.

## Pruebas automáticas

```powershell
.\gradlew.bat testStandardDebugUnitTest lintStandardDebug
.\gradlew.bat assemblePaxDebugAndroidTest lintPaxDebug
```

Las pruebas instrumentadas retenidas usan backend y hardware simulados y deben ejecutarse en un emulador o dispositivo dedicado. No sustituyen la aceptación manual del periférico. No hay pruebas automáticas que deban cobrar, escribir una tarjeta real, cerrar un servicio real o modificar sus registros de operación.
