# Máximo de recarga cero válido — 13 de noviembre de 2026

Se aplicó la aclaración del usuario: `GetCardInfo.MaxReloadAmount = 0` es una respuesta válida que indica que no queda importe disponible para recargar según el límite configurado, incluso si el mínimo es positivo. No significa datos corruptos ni autoriza recarga ilimitada.

La lectura conserva los datos y el saldo verificados y publica READY. La interfaz muestra «Recarga no disponible», mantiene el saldo visible y deshabilita ingresar un importe. La preparación rechaza cualquier importe cuando el máximo es cero; una pantalla de confirmación antigua tampoco puede confirmar con ese máximo. La Venta, que incluye una primera recarga, conserva la misma restricción financiera. Las respuestas ausentes, negativas, fuera de rango o con rangos positivos incoherentes siguen rechazándose.

## Verificación

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Reproducción anterior | La nueva regresión falló antes del cambio al consultar una tarjeta con máximo cero | [Antes](../../app/build/reports/qa-2026-11-13/zero-maximum/regression-before.log) |
| Unitarias PAX | 405 aprobadas, sin fallos; incluye máximo cero con mínimos 0, 10 y 100 para Venta y Recarga y rechazo de preparación sin POST financiero ni escritura MIFARE | [Compilación y pruebas](../../app/build/reports/qa-2026-11-13/zero-maximum/build.log) |
| Unitarias standard | Las mismas 405 aprobadas | [Registro](../../app/build/reports/qa-2026-11-13/zero-maximum/standard-tests.log) |
| Instrumentación PAX | 93 de 94 aprobadas en la ronda completa; el caso restante esperaba por error «Saldo» también en Venta, cuya etiqueta es «Saldo inicial». Se corrigió esa aserción y la clase completa pasó sus dos pruebas; quedan verificados los 94 casos distintos | [Ronda](../../app/build/reports/qa-2026-11-13/zero-maximum/pax-tests.log), [repetición corregida](../../app/build/reports/qa-2026-11-13/zero-maximum/zero-ui-final.log) |
| Confirmación antigua | La nueva prueba de interfaz verifica que el importe no sea editable y que incluso una confirmación antigua quede deshabilitada con máximo cero | [Ronda](../../app/build/reports/qa-2026-11-13/zero-maximum/pax-tests.log) |
| Compilación y lint | Correctos; cero errores y 23 advertencias de lint | [Registro](../../app/build/reports/qa-2026-11-13/zero-maximum/build.log) |

El [APK instalado y de respaldo](../../app/build/reports/qa-2026-11-13/zero-maximum/novvan-demo-zero-maximum-pax-debug.apk) conserva la firma verificada y coincide con el [hash leído del PAX](../../app/build/reports/qa-2026-11-13/zero-maximum/installed-hash.txt): SHA-256 `24AB6CD5176848A6E10A18087BEB565B0BF97B846B77ECDEF8DB0996007A8786`.

## Comprobación física pendiente de conexión

Se inició una lectura real del Operador 5000, servicio 144, y se observó el rechazo anterior de datos. Tras instalar el ajuste, el WS dejó de responder con normalidad: el diagnóstico de esta ronda registró vencimientos tanto de GetVersion como de la recuperación del servicio. El desbloqueo normal tampoco pudo verificar la conexión. Por eso todavía no se presenta una lectura física completa posterior al cambio como aprobada. [Diagnóstico en la ronda](../../app/build/reports/qa-2026-11-13/zero-maximum/pax-tests.log), [fallo de conexión al desbloquear](../../app/build/reports/qa-2026-11-13/zero-maximum/unlock-latest.png).

No se confirmó ninguna Venta, Recarga ni cierre real. La confirmación visual del papel impreso en la ronda anterior permanece pendiente: el usuario indicó que no podía verlo en ese momento.
