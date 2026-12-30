# QA Android de fase 2 en PAX

Fecha: 9 de noviembre de 2026, hora de Lima.

Este informe conserva la evidencia física y la secuencia de calibración de ese día. El avance finalmente aceptado es **210 puntos**. Para el APK instalado y las pruebas posteriores, consultar la [validación del 10 de noviembre](../qa-2026-11-10/informe.md).

Las pruebas registradas confirman una recarga y una venta reales en el PAX A920 Pro, con impresión, reimpresión y actualización de los saldos y del resumen del servicio. Se corrigió durante la revisión el acceso independiente a Consulta de saldo y se redujo el avance final de papel. La aceptación completa sigue abierta para los casos señalados como pendientes.

## Ambiente y versión

- Terminal físico PAX A920 Pro, emplazamiento 500.
- Operador 5000, servicio 95, conservado durante la actualización de la aplicación.
- Tarjeta de prueba terminada en 8279; saldo inicial observado S/ 1,00.
- APK: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`.
- SHA-256 del APK final con ajuste de márgenes: `B6B2BD75BDB79BF8BEF98605AA338064D4DBD84E7CE68ADA935653AC7153910C`.

Las capturas, árboles de interfaz y registros de inspección física se encuentran en [la carpeta de evidencias](../../app/build/reports/qa-phase2-2026-11-09/evidence/). Los resultados automatizados están en [la carpeta de validación](../../app/build/reports/phase2-qa-2026-11-09/).

## Pruebas automáticas

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Pruebas unitarias | 360 aprobadas, sin fallos | [Compilación y pruebas finales](../../app/build/reports/phase2-qa-2026-11-09/build-unit-final.log) |
| Suite completa de interfaz | 39 pruebas aprobadas, sin errores ni omisiones | [Resultados XML](../../app/build/reports/phase2-qa-2026-11-09/instrumented-full-results.xml) |
| Revisión focalizada posterior a las correcciones | 7 pruebas de permisos y 1 de Consulta aprobadas | [Permisos](../../app/build/reports/phase2-qa-2026-11-09/permissions-final.log), [Consulta](../../app/build/reports/phase2-qa-2026-11-09/consultation-final.log) |
| Lint estándar y PAX | Sin errores; 25 y 26 advertencias, respectivamente | [Análisis estático](../../app/build/reports/phase2-qa-2026-11-09/lint-final.log) |
| APK y paquete instrumentado PAX tras el ajuste de papel | Compilación correcta | [Compilación final](../../app/build/reports/phase2-qa-2026-11-09/build-print-final.log) |

Las ocho ejecuciones focalizadas comprueban de nuevo los flujos afectados; no se suman a la suite completa como casos únicos adicionales. Estas pruebas usan colaboradores simulados para comprobar límites, permisos y fallos controlados. Se distinguen de las operaciones reales descritas a continuación.

## Pruebas reales del Operador

| Caso | Resultado observado | Evidencia |
| --- | --- | --- |
| Lectura inicial | Perfil anónimo y saldo S/ 1,00 | [Tarjeta inicial](../../app/build/reports/qa-phase2-2026-11-09/evidence/01-card-initial.png) |
| Cancelación de recarga | Se revisó una recarga de S/ 1,00 y se regresó sin confirmarla; la lectura posterior conservó S/ 1,00 | [Confirmación previa](../../app/build/reports/qa-phase2-2026-11-09/evidence/04-reload-one-review.png), [lectura después de cancelar](../../app/build/reports/qa-phase2-2026-11-09/evidence/06-card-after-cancel.png) |
| Estadística de una lectura | Tarjetas leídas pasó de 2 a 3; transacciones permaneció en 0 e ilegibles en 0 | [Antes](../../app/build/reports/qa-phase2-2026-11-09/evidence/08-stats-baseline.txt), [después](../../app/build/reports/qa-phase2-2026-11-09/evidence/12-stats-after-one-read.txt) |
| Recarga de S/ 1,00 | Operación 1365682 confirmada; saldo S/ 1,00 a S/ 2,00; impresión aceptada | [Resultado](../../app/build/reports/qa-phase2-2026-11-09/evidence/18b-reload-one-settled.png) |
| Reimpresión de recarga | Conservó operación 1365682 y saldo S/ 2,00; el contador posterior indicó una sola transacción | [Copia](../../app/build/reports/qa-phase2-2026-11-09/evidence/19b-reprint-settled-1.png), [estadísticas](../../app/build/reports/qa-phase2-2026-11-09/evidence/21-stats-after-reload-1.txt) |
| Servicio vigente desde historial | Servicio 95 identificado como «En curso», una operación y S/ 1,00; sin botón de impresión final | [Declaración vigente](../../app/build/reports/qa-phase2-2026-11-09/evidence/23-current-service-declaration.png) |
| Venta con recarga de S/ 1,00 | Operación 1365684 confirmada; soporte S/ 4,50 y total cobrado S/ 5,50; saldo S/ 2,00 a S/ 3,00; impresión aceptada | [Revisión](../../app/build/reports/qa-phase2-2026-11-09/evidence/30-sale-review.png), [resultado](../../app/build/reports/qa-phase2-2026-11-09/evidence/31-sale-result-4.png) |
| Estadísticas tras ambas operaciones | Dos transacciones, cinco lecturas y cero ilegibles | [Herramientas](../../app/build/reports/qa-phase2-2026-11-09/evidence/33-stats-after-sale-1.txt) |
| Preview y cancelación de cierre | Mostró dos operaciones, recargas por S/ 2,00, soporte por S/ 4,50 y total S/ 6,50; «Volver sin cerrar» mantuvo el servicio 95 abierto | [Preview](../../app/build/reports/qa-phase2-2026-11-09/evidence/35-close-preview.png), [regreso al servicio](../../app/build/reports/qa-phase2-2026-11-09/evidence/36-close-cancelled.png) |
| Inspección del dispositivo y parámetros | Hardware disponible; impresora `READY`; batería real 80 %, sin carga; servicio 95 activo; timeout 5 minutos, aviso 20 %, bloqueo 10 % y los tres permisos habilitados | [Inspección de sólo lectura](../../app/build/reports/qa-phase2-2026-11-09/evidence/37-operator-device-inspection.txt) |
| Actualización y bloqueo | La actualización conservó el servicio 95; se presentó el bloqueo del agente 5000 y se rechazó una contraseña incorrecta | [Bloqueo tras actualizar](../../app/build/reports/qa-phase2-2026-11-09/evidence/38-updated-home.png), [rechazo](../../app/build/reports/qa-phase2-2026-11-09/evidence/40b-unlock-wrong-settled-1.png) |

La recarga y la venta acreditaron en conjunto S/ 2,00 a la tarjeta; el soporte de la venta añadió S/ 4,50 al ingreso del servicio. La reimpresión conservó la operación original y no incrementó el número de transacciones observado. La lectura individual examinada incrementó el contador una sola vez; no se reprodujo un doble conteo en ese caso.

La venta se realizó sobre una tarjeta con saldo previo de S/ 2,00. Ese resultado no certifica por sí solo el alta de una tarjeta física virgen sin activar.

## Correcciones realizadas

### Consulta autónoma

La revisión detectó que `USER_CONSULTA` tenía un control interno, pero faltaba un acceso propio en la interfaz. Se añadió la acción Consulta y su pantalla de saldo y perfil, sin importe ni controles financieros. Respeta su permiso de forma independiente: una consulta habilitada funciona aunque Venta y Recarga estén deshabilitadas, y continúa disponible cuando la batería impide pagos. Mantenimiento conserva únicamente sus funciones autorizadas.

El flujo de Consulta utiliza un contexto de lectura que rechaza operaciones financieras. Los callbacks de preparar y confirmar no generan pagos. Las pruebas automatizadas comprueban el permiso, la lectura sin escrituras, la ausencia de controles de monto y el regreso al servicio. En el PAX se completó la consulta con saldo S/ 3,00, incluso manteniendo una lectura de batería simulada de 10 %, sin controles financieros: [consulta al 10 %](../../app/build/reports/qa-phase2-2026-11-09/evidence/56-query-completed-at-ten-2.png).

## Comprobaciones posteriores en el PAX

- La contraseña correcta recuperó el mismo servicio 95 después del rechazo de la incorrecta: [recuperación](../../app/build/reports/qa-phase2-2026-11-09/evidence/45-valid-unlock-result.png).
- Se ejecutaron las ocho pruebas del renderer PAX sobre el equipo físico: `OK (8 tests)`. [Registro](../../app/build/reports/qa-phase2-2026-11-09/evidence/46-pax-renderer-tests.txt).
- Supervisor 5100 abrió el servicio 96, con rol `SUPERVISOR`, timeout de 10 minutos y los tres permisos habilitados. El historial devolvió 87 servicios y permitió consultar la declaración cerrada 9: [inspección](../../app/build/reports/qa-phase2-2026-11-09/evidence/74-supervisor-inspection.txt), [historial](../../app/build/reports/qa-phase2-2026-11-09/evidence/77b-supervisor-current.png), [declaración](../../app/build/reports/qa-phase2-2026-11-09/evidence/78-supervisor-old-declaration.png).
- Un reinicio físico del PAX inició automáticamente `com.novvan.pos/.MainActivity` y recuperó el mismo servicio 96, sin operaciones nuevas: [recuperación después del arranque](../../app/build/reports/qa-phase2-2026-11-09/evidence/83-reboot-restored-service.png).
- Supervisor confirmó el cierre del servicio 96 sin operaciones y por S/ 0,00; la declaración se conservó sin papel.
- Mantenimiento 8000 abrió el servicio 97. El WS entregó rol `MAINTENANCE`, timeout 60 minutos, Venta/Recarga deshabilitadas y Consulta habilitada; las restricciones del perfil mantuvieron fuera de la interfaz todas las operaciones y Herramientas. A 10 % simulado sólo se mostró el aviso y el cierre siguió habilitado. [Parámetros](../../app/build/reports/qa-phase2-2026-11-09/evidence/91-maintenance-inspection.txt), [aviso de batería](../../app/build/reports/qa-phase2-2026-11-09/evidence/93-maintenance-low-battery.png).
- El perfil Mantenimiento pudo abrir el flujo de Ajustes de Android, pero el firmware solicitó una contraseña propia del PAX. No se certifica el acceso completo a la configuración porque la pantalla de contraseña permaneció visible después de un intento. No se cambiaron ajustes del sistema.
- El cierre de Mantenimiento 97 fue confirmado por WS y mostró sólo identificación y fechas, sin operaciones, importes ni totales, conservando el cierre sin papel. [Resultado](../../app/build/reports/qa-phase2-2026-11-09/evidence/102-maintenance-closed-2.png).
- Tras reponer el rollo, se reimprimió el mismo cierre 97 sin abrir ni cerrar otro servicio. La impresora devolvió «Tiquet impreso.». Esto completa la recuperación real desde `NO_PAPER` sin repetir operaciones. [Reimpresión recuperada](../../app/build/reports/qa-phase2-2026-11-09/evidence/104-maintenance-reprint-with-paper-1.png). La aceptación visual del nuevo margen queda a la confirmación del usuario.
- Se abrió el servicio 98 con Operador 5000 para probar importes sin ejecutar pagos. El saldo se leyó en S/ 3,00 y el WS devolvió rango S/ 0,10–647,00. Los importes cero, 0,09 y 647,01 mantuvieron deshabilitada la confirmación; 0,10 la habilitó. [Cero](../../app/build/reports/qa-phase2-2026-11-09/evidence/110-zero-default-actions.json), [debajo del mínimo](../../app/build/reports/qa-phase2-2026-11-09/evidence/111-below-minimum-actions.json), [exceso](../../app/build/reports/qa-phase2-2026-11-09/evidence/112-over-maximum-actions.json), [mínimo válido](../../app/build/reports/qa-phase2-2026-11-09/evidence/115-dot-minimum-input-actions.json).
- La confirmación local de 0,10 se preparó, sin pulsar el botón financiero final, para verificar el retiro físico de la tarjeta. No se ejecutó una nueva recarga: [confirmación pendiente](../../app/build/reports/qa-phase2-2026-11-09/evidence/116-card-removal-confirmation.png).
- El usuario retiró la tarjeta durante esa confirmación y el PAX regresó al lector: tarjeta y saldo vacíos, sin importe ni diálogo de confirmación y con «Esperando tarjeta». La recarga preparada no se ejecutó. [Retiro físico](../../app/build/reports/qa-phase2-2026-11-09/evidence/118-card-removed.png).
- Al volver a presentar la tarjeta, se leyó otra vez S/ 3,00 y el importe empezó en cero. Se ejecutó después una recarga nueva de S/ 0,10, operación 1365689: saldo S/ 3,00 a S/ 3,10. El original y su copia se imprimieron; las estadísticas conservaron una sola transacción en el servicio 98. [Resultado](../../app/build/reports/qa-phase2-2026-11-09/evidence/141-real-minimum-result-4.png), [estadísticas](../../app/build/reports/qa-phase2-2026-11-09/evidence/144-minimum-stats-1.txt).
- Se confirmó el cierre 98 por una operación y S/ 0,10. Tras el ajuste final solicitado por el usuario se instaló el APK conservando los datos y se reimprimió ese mismo cierre, con «Tiquet impreso.», sin repetir cobros. Se retiró del equipo el paquete auxiliar de pruebas. [Cierre](../../app/build/reports/qa-phase2-2026-11-09/evidence/148-close-98-result-2.png), [copia final](../../app/build/reports/qa-phase2-2026-11-09/evidence/150-final-margin-copy-2.png).
- Se verificó el rechazo real de un login con contraseña incorrecta antes de abrir el servicio de Supervisor: [rechazo](../../app/build/reports/qa-phase2-2026-11-09/evidence/70-invalid-login-result.png).
- El usuario retiró el rollo y la inspección real devolvió `NO_PAPER`, conservando el servicio 95: [sensor sin papel](../../app/build/reports/qa-phase2-2026-11-09/evidence/47-no-paper-inspection.txt).
- Se simularon lecturas del sistema Android, sin descargar físicamente la batería: a 21 % no hubo aviso; a 20 % apareció aviso con las operaciones habilitadas; a 10 %, incluso simulando carga, Venta y Recarga quedaron deshabilitadas, y Consulta y Cierre siguieron habilitados. [Estados al 10 %](../../app/build/reports/qa-phase2-2026-11-09/evidence/51-battery-10-charging-actions.json). Se ejecutó `dumpsys battery reset` en `finally` para restaurar la lectura real.
- Una desconexión USB interrumpió la prueba. Al reconectar se leyó primero la pantalla y se recuperó el servicio 95; no se repitió automáticamente el cierre. El cierre posterior quedó confirmado con dos operaciones y S/ 6,50, manteniendo esa declaración aunque la impresión falló sin papel: [cierre conservado](../../app/build/reports/qa-phase2-2026-11-09/evidence/65-close-result.png).

### Avance de papel

El usuario confirmó la legibilidad inicial y señaló exceso de papel. Se redujo el avance de 186 a 96 puntos y luego a 32. Al informar que se recortaba la parte inferior de las letras, se protegió el último bitmap con al menos cuatro filas blancas y una altura múltiplo de ocho. Las nueve pruebas del renderer en el PAX pasaron, incluida la protección de descendentes. El usuario indicó entonces que la reimpresión salía demasiado justa y solicitó una línea adicional en blanco. En esa etapa el avance quedó en 56 puntos (32 + 24 de margen), conservando todos los textos y la protección inferior. Ese APK intermedio fue instalado y se imprimió una copia. [Pruebas del renderer](../../app/build/reports/qa-phase2-2026-11-09/evidence/133-raster-tail-tests.txt), [compilación final](../../app/build/reports/phase2-qa-2026-11-09/build-final-margin56.log). El análisis PAX posterior a la corrección del bitmap pasó sin errores: [lint](../../app/build/reports/phase2-qa-2026-11-09/lint-raster-tail.log).

## Observaciones y pruebas pendientes

### Reapertura de la validación física del papel

El usuario aportó una fotografía posterior de una Venta del servicio 99. La foto muestra un blanco superior grande y el pie junto al borde dentado, sin la frase final completa visible. Por ello la validación del margen queda reabierta: el resultado del SDK «Tiquet impreso» no certifica que el papel haya avanzado hasta mostrar todo el contenido.

Se extrajo y renderizó el comprobante realmente conservado, sin alterar la sesión ni ejecutar otra venta. El raster mide 384 × 603 píxeles, comienza con tinta junto al borde superior y contiene completa la frase «El presente ticket emitido no tiene validez tributaria». [Raster real](../../app/build/reports/qa-phase2-2026-11-09/evidence/152-actual-receipt-raster.png). Esto permite distinguir el contenido del bitmap del recorrido físico del papel.

Se imprimió una regla de 384 puntos con marcas 00–23 cada 16 puntos, sin avance final, para medir la porción retenida antes del borde de salida. La lectura física del último número visible determinará el avance necesario, más una línea blanca de margen. Es una prueba de movimiento de papel, sin operación financiera: [registro](../../app/build/reports/qa-phase2-2026-11-09/evidence/153-paper-distance-calibration.txt). Se conserva el servicio 99 que el usuario tenía abierto.

El usuario informó que el último número completamente visible era el 17. Se ajustó el avance a 120 puntos: 384 − 18 × 16 = 96 puntos para despejar el borde, más 24 para una línea blanca. Se instaló el APK y se reimprimió el mismo comprobante del servicio 99 sin repetir la venta. El usuario confirmó que sale completa la frase final y queda el margen solicitado: «Sí, completa y con margen». [Reimpresión medida](../../app/build/reports/qa-phase2-2026-11-09/evidence/156-measured-feed-reprint.txt). El raster real comienza con tinta casi en el borde y no tiene filas blancas iniciales añadidas.

El usuario siguió señalando el blanco superior. Se revisó la documentación oficial incluida con el SDK: `step` negativo sí está descrito como retroceso, por lo que se corrigió la afirmación anterior de que no estaba documentado. Se imprimió una «MARCA A» y se probó la orden de forma independiente: `init()`, cola 0, `step(-64)`, cola −64, `start() = -2`, cola final 0. El resultado fue un rechazo, no una confirmación de movimiento físico. Se mantiene la impresión normal a 120 puntos. [Registro de retroceso](../../app/build/reports/qa-phase2-2026-11-09/evidence/162-standalone-backfeed.txt), [consulta técnica con versión del firmware](consulta-impresora-pax.md).

El usuario confirmó posteriormente que «MARCA A» permaneció en el mismo lugar. Queda comprobado que esa orden no produjo retroceso físico en el equipo probado. El margen superior no se declara resuelto: para reducirlo mediante retracción se requiere una alternativa compatible que confirme PAX para este firmware. Se retiró nuevamente el paquete auxiliar de pruebas; la aplicación conserva el avance de 120 puntos que dejó el pie completo y el margen inferior aceptado.

### Preferencia final de márgenes iguales

El usuario pidió que el margen inferior tuviera el mismo tamaño que el superior. Se imprimió una copia con avance 186; indicó que abajo sobraba una línea. Se restaron únicamente 24 puntos de avance, dejando 162, sin tocar el texto ni la protección del último bitmap. El primer intento quedó sin confirmar porque se terminó el papel; el usuario informó que repuso el rollo. La nueva copia del mismo comprobante se imprimió correctamente con `qa_reprint_result=Tiquet impreso`, manteniendo el servicio 99 y sin repetir la venta. [Recuperación y copia a 162](../../app/build/reports/qa-phase2-2026-11-09/evidence/167-equal-margin162-paper-restored.txt). El APK fue instalado y se retiró el paquete auxiliar de pruebas. Esta fue una etapa intermedia; la aceptación posterior quedó en 210 puntos, como se indica a continuación.

La fotografía completa posterior mostró el margen inferior más corto que el superior. Según esa referencia visual y la petición de ajustar sólo abajo, se aumentó el avance de 162 a 210 puntos, sin cambiar texto ni protección del raster. Compilación correcta e instalación conservando datos. Se reimprimió el mismo comprobante con impresora `READY` y resultado `Tiquet impreso`, manteniendo servicio 99; después se retiró el paquete auxiliar. [Copia a 210](../../app/build/reports/qa-phase2-2026-11-09/evidence/169-photo-margin210-copy.txt). El usuario confirmó físicamente «Arriba y abajo iguales». La configuración final aceptada es 210 puntos.

Estado posterior a esta corrección: servicio 99 del usuario conservado abierto, menú principal de Operador 5000 visible; no se ejecutaron ventas ni recargas durante esta calibración. Se retiró del PAX el paquete auxiliar de pruebas y los archivos temporales exportados. El avance final de 210 puntos y los márgenes iguales quedaron aceptados físicamente; 32, 56, 120, 162 y 186 corresponden a ensayos anteriores.

| Tema | Estado en esta revisión |
| --- | --- |
| Rango de recarga | La interfaz recibió y mostró S/ 0,10 a S/ 649,00 para la tarjeta con saldo inicial S/ 1,00. La referencia de negocio de S/ 100 general y S/ 50 preferencial requiere contrastarse con la configuración de WS/SRET; no se probó ni se confirmó una recarga por encima de esos importes. [Evidencia del rango](../../app/build/reports/qa-phase2-2026-11-09/evidence/05-reload-cancelled.txt). |
| Desbloqueo correcto y recuperación | Rechazo y recuperación correcta comprobados. Reinicio físico, arranque automático y recuperación del mismo servicio 96 aprobados. |
| Batería en el PAX | Lecturas reales 80/100 % y parámetros 20/10; umbrales 21/20/10 comprobados mediante simulación Android, incluida Consulta al 10 %. Mantenimiento al 10 % mostró sólo aviso y conservó el cierre. Lectura real restaurada al finalizar. |
| Supervisor y Mantenimiento | Perfiles, parámetros, historial de Supervisor y cierres reales comprobados. Mantenimiento sin controles financieros ni montos. Acceso completo a Ajustes pendiente de contraseña del firmware. |
| Cierre final | Confirmado servicio 95, dos operaciones y total S/ 6,50; declaración conservada pese al fallo de impresión sin papel. |
| Impresora y corte | `READY`, `NO_PAPER` y recuperación de impresión aprobados. Tras medir el recorrido físico se dejó avance final 120; el usuario confirmó la frase completa y una línea blanca de margen. |
| Retiro y cambio de tarjeta | Retiro durante confirmación y nueva presentación de la misma tarjeta aprobados; sin importe heredado y con saldo conservado. La sustitución física por otra tarjeta se cubre sólo con pruebas simuladas en esta ronda. |
| Serie bloqueada o no registrada | Requiere una configuración de prueba del WS que produzca los rechazos correspondientes; no se altera la lista del equipo para afirmar este caso. |
| Recuperación financiera y fallos de red | Cubiertos con fallos controlados en pruebas automáticas. No se afirma una recuperación real de una operación interrumpida en el PAX con estas evidencias. |

Estado final: los servicios de prueba 95, 96, 97 y 98 quedaron cerrados. En esas pruebas se ejecutaron dos recargas (S/ 1,00 y S/ 0,10) y una venta (S/ 1,00 acreditado más S/ 4,50 de soporte), con saldo observado S/ 3,10. El usuario abrió posteriormente el servicio 99, que se conservó activo durante la calibración del papel, sin repetir su venta. El PAX queda en el menú principal de ese servicio, con avance final de 210 puntos aceptado físicamente. No se declara una aceptación completa de los casos de WS/firmware que aún requieren las condiciones indicadas en la tabla.
