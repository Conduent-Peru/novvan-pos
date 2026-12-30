# Clave maestra en la contraseña habitual — 13 de noviembre de 2026

Se retiraron el botón flotante, el diálogo y la pantalla separada de mantenimiento. La caja «Contraseña» de bloqueo e inicio de sesión acepta la clave maestra local de ocho dígitos y la comprueba automáticamente al completar su escritura. No exige pulsar «Desbloquear» ni introducir usuario. Una contraseña normal de cuatro dígitos conserva su acción explícita habitual; el prefijo de la clave maestra no se envía al WS.

La autorización local muestra las barras del sistema y permite pulsar Inicio para abrir el menú de Android, sin desbloquear la sesión financiera ni sustituir su usuario. No depende de que el WS responda, y la recuperación de conexión no la interrumpe. Se revoca al apagar la pantalla, usar la contraseña normal o transcurrir diez minutos. Las operaciones financieras y de impresión en curso mantienen el bloqueo de acceso local.

## Validación

- 405 pruebas unitarias PAX y las mismas 405 standard aprobadas, sin fallos. [PAX](../../app/build/reports/qa-2026-11-13/inline-maintenance/build-final.log), [standard](../../app/build/reports/qa-2026-11-13/inline-maintenance/standard-tests.log).
- 96 pruebas instrumentadas aprobadas, sin fallos ni omisiones. Incluyen detección automática en bloqueo, inicio de sesión sin agente, conservación del acceso normal de cuatro dígitos, ausencia de diálogos/botones añadidos y bloqueo durante trabajo financiero. [Ronda completa](../../app/build/reports/qa-2026-11-13/inline-maintenance/pax-tests.log).
- Compilación y lint correctos: cero errores y 23 advertencias. [Registro](../../app/build/reports/qa-2026-11-13/inline-maintenance/build-final.log).
- Prueba física: se escribieron los ocho dígitos en la caja existente, sin pulsar el botón normal. Aparecieron «Acceso de mantenimiento» y las barras. [Captura](../../app/build/reports/qa-2026-11-13/inline-maintenance/granted.png).
- El botón Inicio abrió efectivamente `com.android.launcher3/.Launcher`, con las barras visibles. [Actividad](../../app/build/reports/qa-2026-11-13/inline-maintenance/home-activity.txt), [menú Android](../../app/build/reports/qa-2026-11-13/inline-maintenance/home.png).
- Al apagar/activar la pantalla se ocultaron las barras. En ese ensayo el Launcher permaneció visible; al volver al POS se comprobó la pantalla bloqueada y el permiso local revocado. No se afirma que el firmware aprovisionado obligue a volver automáticamente al POS desde cualquier aplicación. [Pantalla al volver](../../app/build/reports/qa-2026-11-13/inline-maintenance/returned.png).

El [APK de respaldo](../../app/build/reports/qa-2026-11-13/inline-maintenance/novvan-demo-inline-maintenance-pax-debug.apk) verifica su firma v2 y coincide con el [APK instalado](../../app/build/reports/qa-2026-11-13/inline-maintenance/installed-hash.txt): SHA-256 `D445AC56C71890942B633F39E66981553BBE84546F04C444FD1A2E2A6CF48398`.

Este flujo sustituye al acceso por botón documentado en rondas anteriores. No se confirmó ninguna Venta, Recarga ni cierre de servicio durante esta revisión.
