# Novvan POS

Aplicación Android nativa para PAX A920 Pro con Android 10 o superior, desarrollada en Kotlin y Jetpack Compose. Integra los servicios REST de POS y el lector e impresora NeptuneLite.

## Funcionalidades

- Acceso numérico, apertura y recuperación de servicio con el serial real del terminal.
- Consulta de tarjeta, saldo y límites; Recarga y Venta con importe y confirmación para Operador y Supervisor, con permisos independientes `USER_RELOAD`, `USER_LOAD` y `USER_CONSULTA` recibidos del WS. El permiso de consulta autónoma no impide la lectura interna de una operación financiera autorizada.
- Detección de retiro o cambio de tarjeta, con limpieza de datos e importe antes de una nueva consulta.
- Impresión y reimpresión de tiquets de operaciones confirmadas y cierres de servicio.
- Herramientas con estadísticas de lectura, servicio actual, historial, declaraciones y consulta de impresora para los perfiles autorizados.
- Resumen previo, confirmación y resultado del cierre de servicio.
- Mantenimiento con acceso al sistema del equipo y cierre propio, y Consulta de saldo sólo con `USER_CONSULTA=1`; sin Venta, Recarga, Herramientas ni historial. Su cierre confirmado por WS usa un tiquet local distinto, sin operaciones ni importes, conservado para reimpresión.
- Aviso y bloqueo de batería configurables por WS mediante `BATTERY_ALARM` y `BATERRY_BLOCK`, con 20 % y 10 % como valores predeterminados. Mantenimiento recibe sólo el aviso; cierre y recuperación de operaciones iniciadas permanecen disponibles.
- Autorización por serie en `POSLogin`, con mensajes distintos para equipo no autorizado (`-704`) o bloqueado (`-705`), instrucciones y serie para solicitar soporte.
- Recuperación dentro de la operación confirmada; una nueva lectura conserva automáticamente la operación anterior como trunca.

En Venta, `LoadCard` recibe el saldo real y el WS decide si permite la operación con saldo previo. El soporte y el importe acreditado se muestran por separado y se confirman antes del envío.

El alcance incluye MIFARE Classic con UID de cuatro bytes. No incluye QR, EMV ni procesamiento de tarjetas bancarias.

El inicio automático y la lectura del serial real ya forman parte de la aplicación; el acceso restringido depende del aprovisionamiento descrito en [configuración del terminal](docs/terminal-provisioning.md). El tiempo de inactividad usa `TIMEOUT_LOGIN` válido del WS, entre 5 y 60 minutos; sin ese valor, Mantenimiento dispone de 60 minutos y los demás perfiles de 30. Los parámetros se conservan junto con la sesión para su recuperación.

La integración sigue el manual de fase 2 versión 2.0 y la revisión de `Recargas_POS_RET_Documento_Fase2` del 13/11/2026, además de los controladores entregados por Bruno. El WS valida la serie durante el login; aún no publica un endpoint para validarla antes de introducir credenciales. Login rechazado sin token, Login exitoso sin token utilizable y Recovery con `-704`, `-705`, `-710` o sin token local imprimen «SERVICIO INVÁLIDO» y vuelven al acceso tras conservar la evidencia pendiente. Los fallos de transporte conservan la apertura incierta o la sesión recuperable. Los mensajes priorizan la descripción recibida, después la configuración conservada y finalmente las instrucciones locales con la serie, sin inventar un contacto.

La coordinación mantiene los límites de tarjeta recibidos de `GetCardInfo` y excluye cupos adicionales por usuario, equipo o consorcio en esta etapa. Los máximos opcionales `MAX_RELOAD_AMOUNT*` se conservan sólo como compatibilidad con configuraciones legacy; no son parámetros oficiales de fase 2 ni implementan un nuevo saldo operativo. El cierre de servicios continúa siendo responsabilidad de cada consorcio, sin vencimiento automático al final del día. El alcance y las limitaciones restantes se detallan en [fase 2 Android](docs/phase-2-android.md).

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
pos.testing.base.url=https://testing.example.invalid/acstxppos/
pos.site.code=<EMPLAZAMIENTO>
pos.sale.support.price.cent=<PRECIO_SOPORTE_EN_CENTIMOS>
```

El emplazamiento es un número de tres dígitos. El precio del soporte debe coincidir con el WS. Usuario y contraseña se introducen en pantalla; no se guardan en el código ni en propiedades de compilación. El archivo local y los binarios propietarios están excluidos de Git.

Las direcciones deben apuntar a la raíz de cada servicio. El cliente agrega las rutas `api/...`. `pos.base.url` configura Producción y `pos.testing.base.url` configura Testing, el ambiente predeterminado de una instalación nueva. Una actualización conserva el ambiente guardado y la sesión local de Producción de las versiones anteriores. La compilación habilita HTTP para los hosts configurados con ese protocolo. Para conservar el acceso HTTP a una URL guardada antes del selector, añade su host a `pos.http.hosts` antes de compilar.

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

## Mantenimiento local

### Clave maestra en la contraseña habitual

La caja habitual «Contraseña» de bloqueo y de inicio de sesión admite hasta doce dígitos cuando está configurado el acceso local. En el login, usa el usuario `00` y confirma la clave maestra de ocho dígitos con el check del teclado o «Ingresar». En la pantalla bloqueada, confirma la clave con el check del teclado. La contraseña normal de cuatro dígitos conserva su botón y su acción de teclado habituales.

La comprobación de la clave es local y permite mostrar las barras del sistema y usar Inicio para volver al menú de Android, aunque el WS no responda. Mantiene el perfil, el token, los permisos financieros y los registros del servicio. Termina al apagar la pantalla, al usar de nuevo la contraseña normal o después de diez minutos; recuperar conexión no interrumpe este mantenimiento.

Se configura por instalación mediante `pos.maintenance.master.verifier` en `local.properties`, excluido de Git: un verificador PBKDF2-HMAC-SHA256 de 120 000 iteraciones, sal de 16 bytes y resultado de 32 bytes, ambos en Base64 y separados por `:`. Sin verificador configurado, los campos conservan el límite normal de cuatro dígitos. Cinco claves maestras incorrectas bloquean nuevos intentos durante treinta segundos. Preparar/confirmar una operación, cerrar un servicio o imprimir bloquea el acceso de mantenimiento mientras se completa ese trabajo. La autorización local no modifica ni elimina una operación incierta.

En el login, después de validar la clave local, «Ingresar» pasa a «Configuraciones del sistema». El selector muestra el ambiente activo y permite elegir Producción o Testing. «Guardar» aplica el cambio y vuelve al login. «Cancelar» vuelve al menú de mantenimiento. «Salir de super usuario» vuelve al acceso habitual. Hay que cerrar el servicio y resolver las operaciones pendientes antes de cambiar. Cada endpoint conserva sus propios registros de recuperación e impresión.

Para revisar el acceso desde un emulador, `pos.debug.serial=<SERIAL_DE_PRUEBA>` solo se utiliza en `standardDebug`. La variante PAX siempre consulta el serial real.

## Estructura y continuidad

`app` es el único módulo. `feature` contiene las pantallas y sus ViewModels; `core` contiene REST, sesión, transacciones, impresión y hardware. Las factories de `standard` y `pax` seleccionan el adaptador al compilar.

En `feature/card`, `CardFlowScreen` se encarga de la lectura, `CardAmountScreen` del importe y su confirmación, y `TransactionResult` comparte el resultado y su skeleton. El preview y sus acciones de reimpresión están en `feature/printing/TicketPreviewDialog`; el formato del ticket impreso permanece en `core/printing`.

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

- [Guía de arquitectura y flujo de una operación](docs/arquitectura.md).
- [Validación técnica actual y condiciones de liberación](docs/qa-2026-11-10/informe.md).
- [Contrato e integración REST](docs/rest-integration.md).
- [Parámetros y diferencias del contrato de fase 2](docs/ws-updated-contract.md).
- [Flujo y textos de la interfaz](docs/ui-flow.md).
- [Avances Android y dependencias de la fase 2](docs/phase-2-android.md).
- [Verificación de la integración del WS de fase 2](docs/phase-2-ws-validation.md).
- [Configuración y aceptación del PAX](docs/pax-validation.md).
- [Formato final de tickets](docs/tickets/formato.md).
- [Revisión final y pruebas físicas](docs/qa-2026-10-31/informe.md).
- [Auditoría general, correcciones y pendientes de QA](docs/qa-2026-11-03/auditoria/informe.md).
