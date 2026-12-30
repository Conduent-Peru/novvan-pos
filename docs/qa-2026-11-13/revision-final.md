# Revisión completa de la versión instalada — 13 de noviembre de 2026

La compilación completa, las pruebas unitarias y la regresión del PAX están aprobadas. El WS responde correctamente desde el terminal y reconoce el servicio guardado. Esta ronda conserva el control de volumen a la izquierda, el círculo alineado con la barra y el mantenimiento local sin conexión.

## Resultados nuevos

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Compilación sin caché | Correcta; 114 tareas ejecutadas con compilación incremental desactivada | [Registro](../../app/build/reports/qa-2026-11-13/final-review/build.log) |
| Unitarias PAX | 404 aprobadas; cero fallos, errores u omisiones | [Recuento](../../app/build/reports/qa-2026-11-13/final-review/unit-counts.json) |
| Unitarias standard | Las mismas 404 aprobadas; cero fallos, errores u omisiones | [Recuento](../../app/build/reports/qa-2026-11-13/final-review/unit-counts.json) |
| Regresión completa PAX | 92 aprobadas en 152,61 segundos; cero fallos u omisiones, incluyendo el diagnóstico físico activado expresamente | [Ronda completa](../../app/build/reports/qa-2026-11-13/final-review/pax-all-tests-stable.log) |
| Lint PAX final | Cero errores, 23 advertencias | [Registro](../../app/build/reports/qa-2026-11-13/final-review/final-lint.log) |
| Volumen físico | Panel izquierdo, círculo centrado con la barra; nivel original restaurado | [Captura final](../../app/build/reports/qa-2026-11-13/final-review/volume-final.png) |
| Hardware | A920 Pro disponible, impresora READY, batería observada al 79 %, tarjeta presente | [Diagnóstico incluido](../../app/build/reports/qa-2026-11-13/final-review/pax-all-tests-stable.log) |
| WS desde el PAX | GetVersion HTTP 200, versión `WS : 1.1.0.0 - 32`; recuperación del servicio con estado WS 0 e identidad coincidente | [Comprobación directa](../../app/build/reports/qa-2026-11-13/final-review/pax-final-hardware.log) |
| Impresora física | El SDK confirmó la impresión de un tiquet local marcado «PRUEBA DE IMPRESORA / SIN VALOR COMERCIAL» | [Salida confirmada](../../app/build/reports/qa-2026-11-13/final-review/pax-final-hardware.log) |

Las 92 pruebas instrumentadas son 91 de interfaz/renderer y un diagnóstico físico. La repetición detallada del diagnóstico y la impresión local es una comprobación adicional del mismo test, no otro caso distinto. Las unitarias standard repiten los escenarios del PAX.

## Corrección del entorno de pruebas

La primera ejecución encontró fallos al destruir las actividades temporales de AndroidX en el firmware PAX; las comprobaciones funcionales de esos casos habían terminado. Se detuvo esa ejecución tras repetirse el fallo. Su salida «Process crashed» corresponde al `am force-stop` con el que se detuvo expresamente el runner, no a una excepción espontánea del POS. Se conserva el [registro inicial](../../app/build/reports/qa-2026-11-13/final-review/pax-all-tests.log).

Se adoptó `ComponentActivity` con la rutina existente `closeTestActivity()` en las clases que todavía dependían del cierre temporal de AndroidX; también se añadió la limpieza faltante de `AndroidHomeAccessTest`. No se debilitaron las aserciones. La nueva ejecución completa pasó los 92 casos. Los cambios de esta ronda afectan al entorno de pruebas y al diagnóstico explícito; no cambian la lógica del APK del POS.

## Conexión y estado conservado

Las consultas desde la PC observaron inicialmente HTTP 500 y después vencimientos de 8 y 15 segundos. La [última comprobación desde la PC](../../app/build/reports/qa-2026-11-13/final-review/ws-host-recheck.json) se conserva como incidencia de esa ruta. No se concluye una caída general del WS: desde el PAX la comprobación directa obtuvo HTTP 200 y `POSRecoverTOKEN` validó el servicio.

El servicio **144**, Operador **5000**, continúa ACTIVE y con su bloqueo normal. El journal permanece READY, sin operación ni identificador de cobro. Los archivos cifrados de transacciones y tickets mantienen exactamente los mismos hashes [antes](../../app/build/reports/qa-2026-11-13/final-review/stores-before.txt) y [después](../../app/build/reports/qa-2026-11-13/final-review/stores-after.txt). El tiquet de prueba usa directamente el periférico y no altera dichos registros. No se confirmó ninguna Venta, Recarga ni cierre real.

Datos móviles habilitados y Wi-Fi deshabilitado, igual que al comenzar. Se retiró únicamente `com.novvan.pos.test`. El POS queda abierto en su pantalla de bloqueo. No se encontraron excepciones AndroidRuntime en el [tramo final consultado](../../app/build/reports/qa-2026-11-13/final-review/final-crash-log.txt).

## Artefacto verificado y límites

[APK de respaldo de esta revisión](../../app/build/reports/qa-2026-11-13/final-review/novvan-demo-reviewed-pax-debug.apk), firmado y verificado con esquema v2. Su [hash coincide con el APK instalado](../../app/build/reports/qa-2026-11-13/final-review/installed-apk-hash.txt): SHA-256 `F31DE1872115F7D4D465031C69E78BBEC13DF34EDCA188F41C4F680F50E7D867`.

Se pidió confirmar visualmente que el papel salió legible y sin cortes; está pendiente esa respuesta. La tarjeta se detectó físicamente, pero la lectura completa de saldo en la interfaz requiere desbloquear con la contraseña habitual. Se solicitó ese desbloqueo para terminar la comprobación sin confirmar movimientos de dinero. Las operaciones financieras de esta ronda se validaron con colaboradores simulados.
