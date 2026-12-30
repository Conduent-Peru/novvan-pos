# Revisión para la demo — 13 de noviembre de 2026

Versión instalada más reciente: [clave maestra en la caja de contraseña habitual](clave-en-contrasena.md), sin botón ni diálogo aparte y con regreso físico al menú Android comprobado.

Último ajuste: [máximo de recarga cero válido](maximo-cero.md), con 405 unitarias por variante y 94 casos instrumentados verificados después de la corrección de una aserción. La relectura física posterior queda pendiente de conexión con el WS.

Ronda previa: [revisión completa](revision-final.md), con 404 unitarias por variante, 92 instrumentadas aprobadas y comprobación del WS y de impresión desde el PAX.

Actualización posterior: se implementó e instaló el [mantenimiento local sin conexión](emergency-maintenance.md). Ese informe identifica el APK que reemplaza al de la ronda inicial descrita aquí.

Comprobaciones automatizadas y diagnóstico técnico aprobados. Se dejó instalado `paxDebug` en el PAX A920 Pro y una copia del APK verificado. La aceptación física completa sigue pendiente de una tarjeta de prueba y una impresión en papel.

## Resultados de esta ronda

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Unitarias PAX | 398 aprobadas; cero fallos, errores u omisiones | [Compilación final](../../app/build/reports/qa-2026-11-13/final-build.log) |
| Unitarias standard | Las mismas 398 aprobadas tras recompilar sin caché ni compilación incremental | [Recompilación completa](../../app/build/reports/qa-2026-11-13/standard-fresh-tests.log) |
| Interfaz y renderer en PAX | 89 aprobadas; cero fallos | [Instrumentación completa](../../app/build/reports/qa-2026-11-13/pax-ui-tests.log) |
| Diagnóstico físico explícito | Una prueba aprobada: hardware disponible, impresora READY, batería 80 %, 8,9 GB libres observados | [Diagnóstico](../../app/build/reports/qa-2026-11-13/pax-live-inspection.log) |
| Volumen dentro del ticket, APK final | Una prueba repetida y aprobada | [Regresión final](../../app/build/reports/qa-2026-11-13/final-volume-test.log) |
| Análisis estático PAX | Cero errores, 23 advertencias | [Lint](../../app/build/reports/lint-results-paxDebug.html) |
| WS GetVersion desde el equipo de desarrollo | HTTP 200, versión `1.1.0.0 - 32` | [Respuesta](../../app/build/reports/qa-2026-11-13/ws-version.json) |
| Firma del APK | Verificación correcta, esquema v2 | [Firma](../../app/build/reports/qa-2026-11-13/apk-signature.txt) |

El runner general muestra `OK (90 tests)`: incluye una omisión por precondición del diagnóstico físico. Después se activó expresamente ese diagnóstico y pasó. Por tanto, son 89 pruebas de interfaz/renderer y un diagnóstico físico aprobado; las 398 pruebas standard repiten las del PAX.

Se comprobaron acceso numérico, bloqueo, recuperación, navegación, permisos por usuario, Consulta, confirmaciones de Venta y Recarga, máximos, retiro y cambio de tarjeta, conservación de operaciones inciertas, cierre, previews y formato de tickets con colaboradores simulados. No se hicieron movimientos de dinero, escrituras de tarjeta ni cierres de servicio reales.

## Incidencias resueltas

La primera ejecución standard falló en 34 pruebas con `NoSuchMethodError` por clases antiguas que llamaban al constructor anterior de `SessionParameters`. La recompilación completa sin caché resolvió los 34 fallos sin cambiar la lógica del producto. Se conservó el [registro inicial](../../app/build/reports/qa-2026-11-13/initial-build.log).

Lint detectó tres errores de anotaciones en `MainActivity`. Se documentaron excepciones puntuales para el comportamiento de barras exclusivo de PAX Android 10 y para sobrescribir el callback público `Activity.dispatchKeyEvent`, heredado mediante la clase base restringida de AndroidX. No se alteró su comportamiento ni se actualizaron dependencias durante la revisión. Referencias: [constante de compatibilidad](https://developer.android.com/reference/androidx/core/view/WindowInsetsControllerCompat), [clase base AndroidX](https://android.googlesource.com/platform/frameworks/support/+/f2e05c341382db64d127118a13451dcaa554b702/core/core/src/main/java/androidx/core/app/ComponentActivity.java).

## Estado al terminar la ronda automatizada

- Servicio **141**, usuario **8000**, perfil **Mantenimiento** conservados. La pantalla queda bloqueada por inactividad y requiere su contraseña habitual. Mantenimiento tiene Consulta habilitada; Venta y Recarga están deshabilitadas.
- Los archivos cifrados de transacción y tickets mantienen exactamente los mismos hashes que al iniciar las comprobaciones. El registro de sesión cambia al persistir su ciclo de vida/bloqueo; no se reiniciaron datos.
- Se comprobó suspensión/activación de pantalla y el panel de volumen propio sin acceso a ajustes en la pantalla bloqueada. El arrastre táctil modificó realmente el volumen y después se restauró al nivel máximo anterior.
- No aparecen excepciones `AndroidRuntime` en el tramo final del log consultado. Se retiró exclusivamente el paquete auxiliar `com.novvan.pos.test`.
- Configuración de demo conservada: variante PAX real, emplazamiento 500, soporte S/ 4,50 y opción debug de Venta con saldo previo activada.

APK instalado y [copia de respaldo](../../app/build/reports/qa-2026-11-13/novvan-demo-pax-debug.apk): SHA-256 `2BE77678E7DF1A913DF0BAEC5086DC60D4DA9099A448873DDC700E1E53792EE7`. El [hash leído del APK instalado](../../app/build/reports/qa-2026-11-13/final-installed-apk-hash.txt) coincide. [Captura final](../../app/build/reports/qa-2026-11-13/ready-screen.png).

## Comprobación posterior con tarjeta de prueba

Después de que el usuario colocara la tarjeta, el diagnóstico confirmó **tarjeta presente**, hardware disponible e impresora READY. El equipo ya tenía el servicio **144**, Operador **5000**, desbloqueado y con Venta y Recarga habilitadas. La Consulta autónoma está deshabilitada por el WS en este perfil. [Diagnóstico con tarjeta](../../app/build/reports/qa-2026-11-13/card-presence-inspection.log), [menú observado](../../app/build/reports/qa-2026-11-13/card-check-before.png).

Se abrió Recarga exclusivamente para comprobar su lectura interna. La pantalla mostró «Leyendo tarjeta»; el PAX dejó de aparecer en ADB antes de poder observar el resultado. No se introdujo importe ni se confirmó operación alguna. La detección física está aprobada, pero la lectura completa y su respuesta WS todavía no están verificadas en esta ronda. [Última captura disponible](../../app/build/reports/qa-2026-11-13/live-recharge-read.png).

## Preparación pendiente de la demo

Reconectar el PAX por USB para terminar la lectura de la tarjeta de prueba. Comprobar una impresión física en papel. El estado READY y las pruebas del renderer no sustituyen esa salida física. El usuario confirmó que la demo incluirá Venta y Recarga; el perfil Operador observado ya tiene ambos permisos.
