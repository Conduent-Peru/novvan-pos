# Integración Android del WS de fase 2

Fecha de revisión: 9 de noviembre de 2026.

La versión instalada y la regresión más recientes están identificadas por hash en el [informe del 10 de noviembre](qa-2026-11-10/informe.md): 372 unitarias, 50 pruebas PAX y 41 en Android 16 aprobadas. Los resultados y hashes siguientes pertenecen a la validación histórica del 9 de noviembre.

La ronda ampliada de QA, las operaciones reales y el APK final con Consulta independiente y menor avance de papel están documentados en [QA del PAX](qa-2026-11-09/informe.md). Las diez pruebas de interfaz de la validación inicial que se detallan abajo se ampliaron posteriormente a 39 casos completos, ocho comprobaciones focalizadas y ocho pruebas del renderer en el PAX.

Se integró el contrato del manual `Recargas_POS_RET_Documento_Fase2.docx`, versión 2.0 del 5 de noviembre, contrastado con los controladores y modelos de `wstxpposretailer`. Las precisiones del segundo correo determinan el alcance funcional. Se conservaron los cambios que ya existían en el proyecto Android.

## Cambios verificados

- `POS_Params` se interpreta por nombre, sin depender de sus índices. `TIMEOUT_LOGIN` acepta de 5 a 60 minutos; el valor predeterminado de Mantenimiento es 60.
- `BATTERY_ALARM` y `BATERRY_BLOCK` configuran el aviso y el bloqueo de nuevas operaciones. Sin configuración válida se usan 20/10. Mantenimiento recibe sólo el aviso.
- `USER_RELOAD`, `USER_LOAD` y `USER_CONSULTA` restringen sus acciones independientemente y no amplían los permisos del perfil. La lectura interna de una venta o recarga utiliza el permiso de esa operación. Los controles se repiten antes del POST financiero; no interrumpen la recuperación de una operación ya enviada.
- Los errores de autorización `-704` y `-705` muestran su condición, la descripción del WS, la serie y las instrucciones para registrar el equipo o revisar el bloqueo. Si falta la descripción, se usa la configuración anterior disponible. No se fija un contacto que negocio aún no haya proporcionado.
- Un rechazo definitivo de una apertura nueva permite corregir y reintentar el acceso. Un rechazo posterior a una apertura incierta conserva el marcador original para evitar perder un posible servicio abierto.
- Los parámetros y permisos se guardan junto a la sesión y se conservan al recuperarla. No se hace un segundo login para actualizarlos.

Mantenimiento conserva su cierre y ticket sin importes, el acceso autorizado al sistema y la exclusión de Venta, Recarga y Herramientas. Los límites de tarjeta siguen procediendo de `GetCardInfo`; no se agregan cupos operativos ni cierres automáticos al terminar el día.

## Verificación automática

`testStandardDebugUnitTest`: **360 pruebas, cero fallos, errores u omisiones** en la ronda final de QA. Incluye contrato HTTP, configuración, batería, permisos, rechazos por serie, recuperación de sesión y regresiones de transacciones e impresión.

`assemblePaxDebug` y `assemblePaxDebugAndroidTest`: compilación correcta.

`lintStandardDebug` y `lintPaxDebug`: comprobaciones correctas, sin errores; los informes conservan 25 y 26 advertencias, respectivamente.

**10 pruebas instrumentadas aprobadas** en el emulador Android 16 `pixel_7_-_api_36_0`, iniciado sin guardar cambios en su imagen:

| Clase | Pruebas | Resultado |
| --- | --- | --- |
| `ToolsPermissionsTest` | 6 | Correctas: permisos independientes, batería, roles y reconexión |
| `MaintenanceServiceScreensTest` | 2 | Correctas: confirmación y resultado de cierre sin importes |
| `AndroidBatteryMonitorTest` | 2 | Correctas: lectura del sistema y ciclo del monitor |

Las seis pruebas de permisos se ejecutaron con `connectedStandardDebugAndroidTest`. Las otras dos clases se ejecutaron individualmente con `adb shell am instrument -w -r -e class <clase> com.novvan.pos.test/androidx.test.runner.AndroidJUnitRunner` sobre los mismos APK estándar compilados. Ambas finalizaron con `OK (2 tests)`. Los registros adicionales se conservan en `app/build/reports/phase2-ui-maintenance.txt` y `app/build/reports/phase2-ui-battery.txt`.

## APK

Archivo generado: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`.

SHA-256 del APK final con ajuste de márgenes: `B6B2BD75BDB79BF8BEF98605AA338064D4DBD84E7CE68ADA935653AC7153910C`.

Es la variante PAX de depuración, con la configuración local de este proyecto. El 9 de noviembre se instaló en el PAX A920 Pro mediante `adb install -r`, conservando los datos; Android confirmó la actualización a las 12:43 (hora de Lima). No se publicó como distribución.

Tras la primera instalación se conservó el servicio 94 ya cerrado y se abrió el servicio 95 con Operador 5000. Posteriormente, con autorización expresa para QA real, se completaron una recarga y una venta, y se confirmó el cierre 95 por S/ 6,50. La actualización final conservó los datos y las pruebas posteriores se registran en el informe QA enlazado arriba.

## Aceptación en el ambiente

Las pruebas automáticas utilizan colaboradores simulados y servidores HTTP locales. La instalación y el acceso de Operador se comprobaron adicionalmente con el WS desplegado y el PAX físico. Queda por validar el rechazo de una serie bloqueada o no registrada; los parámetros de cada perfil; la impresión sin papel; y el arranque según el aprovisionamiento del equipo.

El WS entregado valida la serie en `POSLogin`. No publica una consulta previa a las credenciales, ni una actualización de parámetros durante la sesión, ni campos de saldo operativo. La revocación de un equipo ya autenticado y la exclusividad de su emplazamiento requieren comprobar las reglas Oracle/SRET que no están incluidas en las fuentes. Los detalles y las diferencias entre manual y C# se encuentran en [integración REST](rest-integration.md).

Los reportes TXP y la trazabilidad de series pertenecen al BO. GPS, pruebas de estrés y el portal de gestión permanecen en la etapa posterior acordada.
