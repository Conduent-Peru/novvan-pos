# Novvan POS

Aplicación Android nativa para terminales PAX, desarrollada en Kotlin con Jetpack Compose.

El proyecto reemplazará progresivamente la aplicación de referencia construida en .NET MAUI. Está orientado al PAX A920 Pro con Android 10 y se integrará directamente con el SDK del fabricante para operar el lector de tarjetas y la impresora.

## Estado actual

El repositorio contiene el proyecto Android base generado con **Empty Activity** y Jetpack Compose. Todavía no incluye integraciones con el SDK PAX ni con los servicios REST.

Configuración inicial:

| Propiedad | Valor |
| --- | --- |
| Nombre | Novvan POS |
| Application ID | `com.novvan.pos` |
| Lenguaje | Kotlin |
| Interfaz | Jetpack Compose y Material 3 |
| SDK mínimo | API 29 · Android 10 |
| SDK de compilación | API 37 |
| SDK objetivo | API 37 |
| Configuración Gradle | Kotlin DSL |

## Alcance de la primera versión

- Inicio y cierre de sesión del operador.
- Obtención automática del serial del terminal PAX.
- Lectura de tarjetas mediante el lector del PAX.
- Consulta de saldo y datos de tarjeta.
- Venta y activación de tarjetas.
- Recarga con escritura controlada de bloques.
- Verificación y recuperación de transacciones interrumpidas.
- Impresión y reimpresión de comprobantes.
- Historial y declaración de servicio.
- Comunicación con el nuevo servicio REST.

Esta fase no incluye recargas mediante QR, EMV ni procesamiento de tarjetas bancarias. QR está previsto como una funcionalidad posterior.

## Requisitos de desarrollo

- Android Studio estable.
- Android SDK Platform 29 instalado.
- Android SDK Platform 37 instalado para compilar el proyecto actual.
- Android SDK Build-Tools.
- Android SDK Platform-Tools, que incluye ADB.
- Terminal PAX A920 Pro habilitado para desarrollo y depuración USB.
- SDK PAX/NeptuneLite suministrado por el fabricante o proveedor.
- Acceso al ambiente de pruebas del servicio REST.
- Tarjetas destinadas exclusivamente a pruebas.

Android Studio incorpora el JDK y el soporte de Kotlin necesarios. No es necesario instalar Kotlin por separado.

## Abrir el proyecto

1. Iniciar Android Studio.
2. Seleccionar **Open**.
3. Elegir la carpeta raíz `novvan-pos`.
4. Esperar a que finalicen **Gradle Sync** e **Indexing**.
5. Confirmar que Android Studio no muestre errores de sincronización.

El archivo `local.properties` contiene la ruta local del Android SDK y no debe compartirse ni guardarse en Git.

## Compilar desde Android Studio

1. Abrir **Build > Make Project**.
2. Esperar el mensaje `BUILD SUCCESSFUL`.
3. No incorporar el SDK PAX ni otras integraciones mientras el proyecto base no compile correctamente.

También puede compilarse desde PowerShell en la raíz del proyecto:

```powershell
.\gradlew.bat assembleDebug
```

El APK de desarrollo se generará normalmente en:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Ejecutar en el PAX

1. Habilitar la depuración USB en el PAX.
2. Conectar el terminal a Windows mediante un cable USB de datos.
3. Aceptar en el PAX la autorización de depuración si aparece.
4. Seleccionar el PAX en la lista de dispositivos de Android Studio.
5. Pulsar **Run**.

Para verificar la conexión desde PowerShell:

```powershell
adb devices
```

El terminal debe aparecer con estado `device`. Si aparece `unauthorized`, debe aceptarse la autorización mostrada en el PAX. Si no aparece, usar **Tools > Troubleshoot Device Connections** en Android Studio.

## Arquitectura prevista

La aplicación utilizará MVVM con flujo unidireccional para la interfaz y puertos/adaptadores para aislar el hardware y los servicios externos. Se mantendrá una estructura directa, evitando capas o módulos que no aporten una separación real.

```text
Interfaz Compose
      ↓
ViewModel y UiState
      ↓
Casos de uso / motor de transacciones
      ↓
Puertos del dominio
 ├── CardReader
 ├── TransactionServer
 └── TicketPrinter
      ↓
Adaptadores
 ├── PAX / NeptuneLite
 ├── REST
 └── Impresora PAX
```

Estructura propuesta dentro del paquete `com.novvan.pos`:

```text
core/
├── common/
├── model/
├── network/
├── pax/
├── printing/
└── storage/

feature/
├── login/
├── home/
├── cardreading/
├── balance/
├── reload/
├── sale/
├── history/
└── serviceclosing/

transaction/
├── TransactionState
├── TransactionCoordinator
└── RecoveryManager
```

Se comenzará con un único módulo Gradle, `app`. Solo se crearán módulos adicionales cuando exista una necesidad técnica comprobada.

## Reglas del flujo de tarjetas

- Toda escritura debe pasar por un único `TransactionCoordinator`.
- La interfaz nunca debe ejecutar comandos MIFARE directamente.
- El lector PAX no debe conocer pantallas ni llamadas REST.
- Una solicitud de venta o recarga no debe reintentarse automáticamente.
- Ante una interrupción, primero debe consultarse o recuperarse la operación en el servidor.
- Cada operación debe tener un identificador único e idempotente.
- Las acciones de escritura, incremento y decremento deben registrarse antes y después de su ejecución.
- Los registros no deben contener claves, tokens ni datos sensibles completos de la tarjeta.

Estas reglas buscan impedir escrituras duplicadas, saldos inconsistentes y corrupción de tarjetas durante una recuperación.

## Integración REST prevista

La comunicación se implementará con:

- Retrofit.
- OkHttp.
- Kotlin Serialization.
- Corrutinas de Kotlin.

Los contratos se separarán por responsabilidad:

- `SessionApi`: login, recuperación de token, keep-alive y cierre.
- `CardApi`: claves, información de tarjeta, venta, recarga y verificación.
- `DeviceApi`: estado y ciclo de conexión del terminal.

Las pantallas no llamarán directamente a Retrofit. El acceso seguirá el flujo:

```text
Screen → ViewModel → Repository → API
```

El transporte REST quedará detrás de una interfaz de dominio. Esto permitirá incorporar un adaptador SOAP para pruebas futuras sin mezclar SOAP y REST dentro de las pantallas o del motor de tarjetas.

## SDK PAX

El SDK del fabricante se mantiene fuera del repositorio hasta confirmar sus condiciones de distribución. No deben copiarse indiscriminadamente todas sus librerías.

Cuando se inicie la integración:

1. Identificar las librerías `.aar` o `.jar` estrictamente necesarias.
2. Confirmar la versión de NeptuneLite instalada en el terminal.
3. Verificar primero la lectura del serial.
4. Probar la detección y lectura de una tarjeta de prueba.
5. Ejecutar una escritura controlada en una tarjeta descartable.
6. Probar la impresora y el avance de papel.
7. Recién después integrar el flujo completo de transacciones.

## Diseño

El diseño de referencia se encuentra en Figma:

[Novvan POS en Figma](https://www.figma.com/design/3AhkxwRS2ncFM9JzqS1m5R/Novvan-POS)

Jetpack Compose debe implementar componentes reutilizables para:

- Lectura y espera de tarjeta.
- Ingreso de monto.
- Resumen de venta o recarga.
- Detalles de validación.
- Confirmación e impresión de comprobantes.

Las variantes de estado del prototipo no deben convertirse en pantallas duplicadas.

## Referencias de migración

- Proyecto anterior: `acsrecargasqrpvas`, desarrollado en .NET MAUI.
- SDK del fabricante: carpeta externa `PAX_SDK`.
- Contrato funcional: documentación REST de Recargas POS RET.

El proyecto MAUI se conserva como referencia del comportamiento conocido, comandos de tarjeta y formato de impresión. No debe convertirse en una dependencia del proyecto Android.

## Seguridad y archivos locales

No deben guardarse en Git:

- Usuarios y contraseñas.
- Tokens de sesión.
- Claves MIFARE.
- Contenido completo de tarjetas.
- `local.properties`.
- Keystores y contraseñas de firma.
- URLs privadas o credenciales de ambientes internos.
- Librerías propietarias cuya redistribución no esté autorizada.

Los valores por ambiente deberán configurarse fuera del código fuente o mediante propiedades locales excluidas de Git.

## Orden de implementación

1. Confirmar compilación y ejecución del proyecto vacío en el PAX.
2. Crear la estructura base MVVM y navegación.
3. Integrar NeptuneLite y obtener el serial del terminal.
4. Validar lectura completa de tarjeta y trazabilidad técnica.
5. Validar impresión.
6. Implementar sesión y comunicación REST.
7. Implementar consulta de tarjeta.
8. Implementar recarga con recuperación segura.
9. Implementar venta de tarjeta.
10. Implementar historial, cierre e impresión final.
11. Aplicar y verificar completamente el diseño de Figma.
12. Ejecutar pruebas reales comparativas contra el comportamiento conocido del proyecto MAUI.

## Próximo hito

El primer hito se considera cumplido cuando la aplicación base:

- Compila sin errores.
- Se instala mediante Android Studio.
- Se abre correctamente en el PAX A920 Pro.
- Puede consultarse mediante `adb logcat` sin cierres inesperados.

