# Revisión final — 31/10/2026

Actualización del 02/11/2026: se verificó que `POSGetListTicketService` ya responde con Operador. Al seleccionar una declaración apareció un rechazo distinto, «Token no existe». Véase [la comprobación posterior](../qa-2026-11-02/informe.md); las observaciones del 31/10 se conservan como historial.

## Alcance y ambiente

Revisión de Android y pruebas reales autorizadas por el usuario para la demostración del 02/11/2026. Terminal PAX A920Pro conectado, emplazamiento 500, tarjeta de prueba terminada en 4450. WS publicado en `http://200.60.157.106:8780/acstxppos/`. El proyecto WS sólo se consultó como referencia y no se modificó ni publicó.

Se conserva la opción explícita de demostración que permite Venta sobre la tarjeta de prueba con saldo en `paxDebug`. Mantiene el saldo real, las validaciones del WS y la confirmación de importe más soporte. `paxRelease` fuerza esta excepción a `false`.

## Cambios de Android

- Se separaron los errores de acceso, servicio, herramientas, historial, declaración seleccionada y vista previa de cierre. Un error de consulta no aparece en login/bloqueo ni en otro destino. Herramientas e historial mantienen su aviso local en color secundario. Las caídas HTTP de restauración, suspensión y reconexión, igual que las de red, no dejan una banda roja persistente; la sesión sigue protegida y se ofrece «Reintentar conexión» en el menú suspendido. Se conservan los errores de contraseña y los avisos críticos persistentes.
- Se corrigió el tamaño de fuente de reserva a 18, consistente con el parámetro inicial y el formato final.
- Se retiraron el renderer antiguo `TicketTextLayout`, sus pruebas obsoletas y los previews estáticos. Se retiró la dependencia de Compose tooling que ya no tiene consumidores.
- Se retiraron de los textos operativos las referencias a «prueba» y la etiqueta técnica de demo. No se cambió el motor financiero ni se añadieron reintentos financieros.
- El diagnóstico debug de fallos HTTP sólo registra endpoint y estado; no imprime token, contraseña ni cuerpo de solicitudes.
- Veinte carpetas históricas de calibraciones, capturas y sondas se trasladaron reversiblemente a `C:/Users/Manuel.lu/source/novvan-pos-qa-archive-20261031/docs`. Quedan las guías vigentes y las referencias del formato aprobado. Las pruebas útiles se conservan fuera del APK de distribución.

## Operaciones físicas confirmadas

Todas en el servicio 53, Operador. Cada importe acreditado es S/1. La venta añade S/4,50 de soporte al total cobrado, sin sumarlo al saldo.

| Caso | Tipo | ID del WS | Saldo anterior | Saldo final | Resultado de impresora |
| --- | --- | --- | --- | --- | --- |
| 1 | Recarga | 1365502 | S/453,00 | S/454,00 | Aceptado |
| 2 | Recarga | 1365504 | S/454,00 | S/455,00 | Aceptado |
| 3 | Venta | 1365506 | S/455,00 | S/456,00 | Aceptado |
| 4 | Recarga | 1365508 | S/456,00 | S/457,00 | Aceptado |
| 5 | Recarga | 1365510 | S/457,00 | S/458,00 | Aceptado |
| 6 | Recarga, APK actualizado | 1365512 | S/458,00 | S/459,00 | Aceptado |
| 7 | Venta, APK actualizado | 1365514 | S/459,00 | S/460,00 | Aceptado |

Total abonado: S/7,00. Soportes: S/9,00. Total de cobro esperado del servicio: S/16,00. Se hizo una copia manual de la primera recarga sin modificar el saldo. Una doble pulsación de la confirmación de la segunda recarga no generó una acreditación adicional. Una cancelación de confirmación conservó el importe y no ejecutó la operación. Cero y un importe superior al límite no permitieron avanzar. Cada nueva consulta mostró el saldo actualizado.

La primera consulta de tarjeta falló por comunicación; el botón explícito de nueva lectura permitió consultar después. No hubo un POST financiero en esa lectura fallida. Las siguientes operaciones finalizaron.

Aceptación física confirmada por el usuario el 02/11/2026: «Sí, salen bien», en respuesta a la comprobación de las muestras de recarga y venta. Confirmó texto completo, espaciado y negrita aprobados, y corte sin jalar el papel. Esta aceptación procede de su inspección del papel.

## Incidencia del ambiente que requiere atención

Con la sesión autenticada de Operador, `POST api/WSLogin/POSGetListTicketService` devolvió **HTTP 500**, tanto para el resumen de hoy como para el historial, reproducido al actualizar. Evidencia: `evidence/updated-operator-tools.png`, y diagnóstico debug a las 12:09 del 31/10/2026. Android envía `pNumEmplazamiento`, `pNoDiasBusqueda` y `pTokenPOS` según el contrato. La lectura de tarjeta, estadísticas de lectura, operaciones y vista previa del cierre sí funcionaron en esa sesión.

Con Supervisor 5100, servicio 54, la misma consulta sí devolvió 53 servicios y el contador de hoy devolvió 1. Se seleccionó la declaración del servicio 53 y se verificaron siete operaciones, S/7,00 de recarga y S/9,00 de soporte. Su copia manual también se imprimió. El contraste entre ambos perfiles delimita la incidencia a la consulta con Operador; no prueba por sí solo su causa interna en el servidor.

Repetición final con otro servicio autenticado de Operador 5000, servicio 56: resumen e historial volvieron a responder HTTP 500 a las 12:28, después de que ya existían los cierres 53, 54 y 55 del día. Evidencia: `evidence/operator56-tools.png`, `evidence/operator56-history.png`. Al volver al menú no apareció la advertencia de historial (`evidence/operator56-error-not-on-home.png`). Mantenimiento había consultado correctamente dos servicios cerrados del día durante el servicio 55.

No se convirtió una consulta fallida en cero servicios ni en un historial vacío exitoso. Este fallo impide dar por aprobada toda la demostración mientras el servidor siga devolviéndolo. La excepción interna del servidor no viene en la respuesta de Android.

## Verificación automatizada

Compilaron `paxDebug`, su APK de pruebas y `paxRelease` optimizado. Las 288 pruebas unitarias terminaron sin fallos ni errores. `lintPaxRelease`: 0 errores, 24 advertencias (principalmente versiones de dependencias y dibujos vectoriales grandes). No se actualizaron dependencias durante la estabilización de la demo.

La inspección del APK release confirmó `debuggable=false` y ausencia de JUnit, MockWebServer, previews de diseño y `TicketTextLayout`. El release sigue sin firma de distribución; la demostración usa el APK debug ya autorizado por este PAX.

La ejecución agrupada de interfaz produjo fallos de `ActivityScenario.close` al esperar `DESTROYED` y recibir `PAUSED`. Se detuvo esa corrida y se ejecutó cada caso en un proceso nuevo, sin alterar la lógica de producción para eludir el cierre de actividades. Los resultados de esa ejecución aislada se conservan en `isolated/results.json`, con el detalle de cada método.

## Comprobaciones de dispositivo

- Acceso incorrecto: rechazo de usuario/clave sin apertura. Acceso correcto de Operador: servicio 53, emplazamiento 500.
- Actualización conservando datos: mismo servicio 53. Contraseña incorrecta en bloqueo: aviso local. Contraseña correcta: regreso al mismo servicio sin un nuevo login.
- Reinicio: autoarranque del POS y pantalla de contraseña del agente 5000. Restricción verificada en `LOCKED_BOOT_COMPLETED`; gesto superior sin cortina. Desbloqueo conservó servicio 53 y no repitió las operaciones ni la impresión.
- Cierre 53: vista previa, cancelación sin cierre, vista previa final y doble confirmación. Declaración final aceptada e impresa: 7 operaciones, S/16,00.
- Supervisor 5100, servicio 54: historial amplio, consulta y copia del servicio 53, sin sección de configuración; cierre de servicio vacío por S/0,00 e impresión aceptada.
- Mantenimiento 8000, servicio 55: contador de hoy 2, sin sección de configuración en Herramientas. Botón Inicio visible abrió el launcher; desde él se abrió Calculadora y se volvió al POS por su icono, conservando servicio 55. Cierre vacío por S/0,00 e impresión aceptada. Al cerrar se revocó el acceso Android y el firmware confirmó los controles restringidos.
- Operador 5000, servicio 56: repetición del fallo de historial con sesión nueva, regreso al menú sin arrastrar el aviso, cierre vacío por S/0,00 e impresión aceptada.
- Los gestos superior/inferior de Operador y el superior de Supervisor mantuvieron el POS visible. Un comando privilegiado de ADB sí puede abrir Recientes; no representa el acceso mediante botones/gestos disponibles al usuario. El terminal no se convirtió en Device Owner y no se restableció.

No se provocaron escrituras incompletas ni fallos de papel/batería sobre la tarjeta real. Retiro/cambio de tarjeta, pérdidas de respuesta, corrupción y recuperación financiera se verifican con las pruebas aisladas; no se atribuyen a ensayos físicos que no se hicieron. Tampoco se certifica el bloqueo durante la pantalla de Android anterior a la ejecución de la aplicación: ese tramo requiere políticas del proveedor/administración del equipo.

Resultado de interfaz/raster: **31/31 pruebas aprobadas en ejecución aislada**, sin fallos de aserción ni teardown en esa modalidad. Cubren retiro/cambio de tarjeta con datos simulados, importes y confirmaciones, conservación de truncas, cierre y navegación, permisos, reconexión explícita, errores de otras pantallas ausentes en login/bloqueo y formato completo de Venta/Recarga/Servicio. Se desinstaló el paquete separado de pruebas `com.novvan.pos.test` al terminar; se conservó la aplicación y sus registros reales.

## APK instalado para demostración

Archivo: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`.

SHA-256: `3CB250D90EE379C8520B3393E279B91580B9AB776A45E0AEE9276553676EF312`.

La huella del APK instalado en el dispositivo coincide con la del archivo local. Se conserva Venta con saldo por la autorización expresa para la demo. La compilación release optimizada está en `app/build/outputs/apk/pax/release/app-pax-release-unsigned.apk`; requiere el certificado de distribución autorizado y no conserva la excepción de venta con saldo.

El historial de Operador sigue siendo la incidencia pendiente del servidor. Las demás comprobaciones descritas son resultados observados, no una certificación de escenarios físicos no ensayados ni de disponibilidad futura del WS.

Estado al terminar: servicios de prueba 53, 54, 55 y 56 cerrados; PAX en login limpio, sin credenciales escritas ni avisos rojos. Gestos superior e inferior en login mantuvieron únicamente la interfaz de `com.novvan.pos`. Tarjeta terminada en 4450 con último saldo leído/confirmado de S/460,00. No se dejó una transacción financiera en ejecución.
