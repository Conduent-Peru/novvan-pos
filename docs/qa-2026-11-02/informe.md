# Comprobación de POSGetListTicketService — 02/11/2026

Actualización tras revisar la definición de `pPreviewTicket` aportada por el usuario: la app estaba tratando al servicio vigente incluido en la lista como una declaración cerrada. Ese diagnóstico inicial fue incompleto: el rechazo al consultar un token vigente con `0` es coherente con el contrato. Se corrigió Android para distinguir el propio servicio activo autenticado (token, número y apertura) y consultarlo con `1`; los servicios cerrados mantienen `0`. El vigente aparece «En curso», con datos de servicio y sin fecha de cierre ni impresión final. Las observaciones y rechazos anteriores se conservan debajo como historial de la investigación.

El usuario informó de la corrección del servidor. Se verificó desde el PAX con Operador 5000, emplazamiento 500 y sesión autenticada del servicio 58. No se modificó Android ni el WS.

## Resultado

- **Corregida la consulta de lista:** Herramientas mostró «Servicios de hoy: 1». El historial mostró «Servicios encontrados: 1» y una fila de servicio 58. Ya no apareció el fallo HTTP 500 observado el 31/10.
- **Pendiente al seleccionar declaración:** al abrir esa fila, `POSTicketService` respondió «Token no existe». Se actualizó el historial y se repitió la selección; el resultado fue el mismo.
- Android construye la consulta de detalle con el `TokenServicio` de la fila seleccionada y `pPreviewTicket: 0` (`SessionRepository.historyTicket` → `readTicket`). La lista y el contador reciben `pTokenPOS` de la sesión autenticada. No se imprimieron ni guardaron tokens en este informe.
- La vista previa del servicio actual sí funcionó con el token de sesión y `pPreviewTicket: 1`: servicio 58, agente 5000, cero operaciones y S/0,00. La consulta seleccionada del historial y la vista previa son comprobaciones distintas.
- Observación adicional: el historial rotuló «Cerrado» el número 58 mientras el menú mostraba el número 58 abierto. La hora de cierre mostrada por esa fila cambió al actualizar. Esto requiere contrastar las filas y tokens que devuelve el servidor; no demuestra por sí solo su causa interna.

## Evidencia

- `evidence/operator-tools.png`: contador disponible.
- `evidence/operator-history.png` y `operator-history-refreshed.png`: lista antes y después de actualizar.
- `evidence/operator-service-detail.png` y `operator-service-detail-retry.png`: rechazo de detalle en ambos intentos.
- `evidence/verification-service-preview.png`: vista previa del servicio autenticado correcta.

La incidencia original de `POSGetListTicketService` queda cerrada para esta comprobación. La selección de declaración histórica queda pendiente por el rechazo «Token no existe».

Limpieza de la comprobación: servicio 58 cerrado con cero operaciones y S/0,00. La declaración de cierre propio se obtuvo correctamente con el token de esa sesión. No se realizaron ventas ni recargas durante esta comprobación.

Nuevo intento solicitado por el usuario: `POSLogin` rechazó el acceso con código `-702`, «Emplazamiento ya en uso» (diagnóstico del PAX: 02/11, 10:50:50). No se obtuvo una sesión autenticada para repetir el detalle histórico. Evidencia: `evidence/retry-home.png`. Este intento no permite confirmar si se corrigió el rechazo anterior de `POSTicketService`.

## Repetición tras liberar el acceso

En el siguiente intento solicitado por el usuario sí se inició sesión como Operador 5000, servicio 60. Herramientas y el historial devolvieron un servicio del día. El primer intento de detalle mostró un fallo genérico de consulta; tras actualizar el historial y seleccionar de nuevo la fila, `POSTicketService` volvió a responder «Token no existe». Evidencia: `evidence/retry2-history-fresh.png` y `evidence/retry2-declaration-again.png`.

Se dejó el servicio 60 abierto, en el historial, para permitir otra comprobación sin una nueva apertura. No se hicieron ventas, recargas ni impresiones en esta repetición. El problema de selección de declaración continúa pendiente.

Comprobación de token solicitada por el usuario: una consulta de sólo lectura desde el PAX confirmó que el `TokenServicio` devuelto para la fila 60 coincide exactamente con el token de la sesión activa 60. Por tanto, el listado está ofreciendo el token del servicio activo para una consulta de declaración final (`pPreviewTicket: 0`); el rechazo «Token no existe» no demuestra que Android esté omitiendo el token. El valor exacto se entregó al usuario en el chat y no se guarda en este informe. Se retiraron la sonda temporal y el paquete de pruebas tras la consulta; no se modificó la aplicación instalada.

Comparación directa posterior en el servidor público, con el mismo token 60 y sin modificar datos: `POSTicketService` con `pPreviewTicket: 1` devolvió HTTP 200, `estado_ws: 0`, servicio 60 y total cero. Con `pPreviewTicket: 0` devolvió HTTP 200, `estado_ws: -710`, «Token no existe». La captura de Postman del usuario utilizaba el primer valor. En la referencia local, el controlador llama a `PKG_TXP_POS.TXP_RESUMEN_SERVICIO_TOKEN` y convierte cualquier excepción del bloque en `-710`, por lo que ese mensaje no identifica por sí solo la excepción o condición interna del procedimiento.

## Corrección Android y resultado final

Se aplicó la definición documentada de `pPreviewTicket`. El propio servicio vigente se reconoce por fase activa, token, número y fecha de apertura de la sesión autenticada; se consulta con `1` aunque la lista incluya una fecha de fin. Una identidad inconsistente se rechaza antes de consultar. Los cerrados siguen usando `0`, incluso si la selección se conservó antes de cerrar el servicio. Se mantiene el filtro del día para Operador.

La lista muestra el vigente «En curso»; su detalle usa «Datos del servicio» y no presenta fecha de cierre ni impresión de declaración final. También se impide imprimir un preview desde el ViewModel. No se modificó el WS ni el formato de impresión.

Validación: 291 pruebas unitarias aprobadas; dos pruebas instrumentadas aisladas aprobaron la navegación del vigente a preview y del cerrado a declaración final. `lintPaxDebug`: cero errores, 24 advertencias. Compilaron `paxDebug`, su APK de pruebas y `paxRelease` optimizado.

Verificación real tras instalar conservando datos y desbloquear con contraseña: permaneció el servicio 60, Operador 5000; el historial lo mostró «En curso» y su detalle abrió correctamente con S/0,00, cero operaciones, sin error de token y sin botón de impresión final. Evidencia: `evidence/preview-fix-history.png` y `evidence/preview-fix-service60.png`. El rechazo observado queda resuelto con la distinción de modos en Android. No se realizaron ventas, recargas, cierres ni impresiones durante esta corrección. Se dejó abierto el servicio 60 en su preview.

APK instalado: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`. SHA-256: `FBEF835DFCF2D819504815DC346CF64A810DAE42D1673E0344F18BE810A575A5`. El paquete separado de pruebas se desinstaló al terminar.

## Ajuste posterior del teclado de acceso

A petición del usuario, Usuario y Contraseña del login, y la contraseña del bloqueo, solicitan `KeyboardType.Number` en lugar de `NumberPassword`. Se conserva el enmascarado de contraseña y el límite de cuatro dígitos. Se compiló e instaló `paxDebug` conservando los datos. La inspección visual en el PAX con LatinIME confirmó que ambos campos del login muestran números sin las letras ABC/DEF junto a las teclas; el teclado del sistema mantiene sus teclas auxiliares. Evidencia: `evidence/numeric-keyboard-user.png` y `evidence/numeric-keyboard-password.png`. Se conservó el servicio 60 ya cerrado y se dejó el login vacío; no se abrió otro servicio ni se hicieron operaciones.

APK posterior a este ajuste, SHA-256: `B088E39DDE1315BB7684353E8DD9CAB46973B9DD08A5B7CEA1AB37659B09EFE0`.

## Ajustes posteriores de ticket, lista y resumen de cierre

- Los tickets nuevos de Venta omiten la fila `[SALDO_INICIAL]`; Recarga la conserva. La misma selección de filas se usa para generar el texto y calcular el rango del bloque central, manteniendo encabezado, pie y separación. No se cambia el saldo real ni el registro financiero. Los comprobantes archivados conservan su contenido original al reimprimir.
- Se quitó el guion de relleno que aparecía antes de la flecha en las filas del historial. Se comprobó visualmente en el PAX con Mantenimiento 8000.
- En la vista previa de cierre se muestra cantidad, perfil/producto e importe: `1 - Soporte: S/4,50`. Este cambio corresponde al resumen en pantalla; el contenido de los consorcios sigue procediendo del WS.

Validación: 292 pruebas unitarias y las 7 pruebas de raster/formato de tickets aprobadas. Se comprobó que Venta no incluya saldo inicial, Recarga lo conserve, las cabeceras adicionales del WS se mantengan y los índices/separaciones del ticket sigan siendo coherentes. La suite de impresión usa datos aislados y no imprimió papel ni realizó operaciones reales. La vista previa real del servicio 71 se consultó correctamente, con cero operaciones; no había filas de perfiles para comprobar visualmente en esa sesión.

Se instaló el APK conservando el servicio 71 de Mantenimiento 8000 y se regresó al menú sin cerrar el servicio ni ejecutar transacciones. Se retiró el paquete de pruebas al terminar. APK actual, SHA-256: `5B1341F17B51F9A276F76B8737A897AE282A9AD4E5B2E0106FDE02F7D9CB6451`.

## Orden ascendente y reimpresión de la selección

Los servicios se presentan por número ascendente, conservando el índice interno que vincula cada fila con su token. Al seleccionar una declaración cerrada aparece «Reimprimir servicio» al final del detalle. Se habilita también para Operador sobre sus servicios consultables del día y emplazamiento; al pulsar se comprueban de nuevo selección, emplazamiento, estado final y fecha de Lima. Una selección conservada de ayer no permite imprimir después de medianoche. El propio cierre confirmado conserva su reimpresión. El servicio en curso mantiene el preview sin impresión final.

Validación: 294 pruebas unitarias sin fallos. Se añadieron comprobaciones de orden numérico con filas descartadas y selección correcta de token, y de límites de reimpresión al cambiar el día, emplazamiento o estado. Dos pruebas instrumentadas aisladas aprobaron: Operador navega a una declaración de hoy y su botón imprime exactamente la selección con un colaborador simulado; el vigente mantiene preview sin botón de declaración final. Los APK de aplicación y pruebas compilaron correctamente.

Se instaló conservando datos y se desbloqueó el servicio real 72, Operador 5300. «Servicios de hoy» devolvió 16 filas; se observaron 57, 58, 59, 60, 61 y 62 en orden ascendente. Se seleccionó la declaración cerrada 58 (Operador 5000, cero operaciones y S/0,00), se pulsó «Reimprimir servicio» y el PAX confirmó «Tiquet impreso.». No se abrieron/cerraron servicios ni se realizaron ventas o recargas; el servicio actual 72 permanece abierto. Evidencia: `evidence/ascending-history.png`, `evidence/ascending-selected-service.png`, `evidence/ascending-print-result.png`. Se retiró el paquete de pruebas y se dejó el detalle seleccionado.

APK instalado tras este cambio: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`. SHA-256: `10EA7591981D5421FE45F0D27B71C44BFF95E53772146CF0C550938F414C0E4B`.

## Plantilla vigente de Venta y Recarga: consorcio y pie

Se consultaron ambas variantes de `POSGetTicketFormat` en el servidor publicado, sin credenciales ni cambios al WS/BD. La transacción devuelve 31 filas de BD y Servicio 34. Ambas contienen CONSORCIO TRANSPORTE AREQUIPA S.A., RUC 20562707108, NOVVAN PERU S.A. y la frase final «El presente ticket emitido no tiene validez tributaria.».

Causa de la diferencia observada: la fila de saldo inicial de la transacción incluye un LF real al final. La validación rechazaba el control dentro de la fila y descartaba la plantilla completa, utilizando el respaldo anterior. Servicio no tenía ese salto y sí aceptaba el formato nuevo. Se normalizan CRLF, CR y LF a filas físicas después de validar la cantidad de filas de BD; se mantienen límites y rechazo de otros controles. El saldo inicial sigue siendo visible en Recarga y omitido en Venta, incluso con la marca `[OP]` que ahora acompaña a ese campo. También se sincronizó el respaldo con el contenido publicado; no se copiaron cabeceras de un tipo al otro ni se alteraron los importes.

Validación: 296 pruebas unitarias sin fallos y 7 pruebas de raster en el PAX aprobadas. Nuevos casos usan las respuestas reales guardadas como fixtures sin datos de sesión; comprueban normalización, última plantilla válida ante controles inválidos, consorcio, pie e índices del bloque central. Las comprobaciones de raster validan cinco RUC en la cabecera, la frase final completa en una línea, formato y negritas de los tres tipos. Se inspeccionaron `evidence/db-current-sale.png`, `evidence/db-current-reload.png` y `evidence/db-current-service.png`.

Se imprimieron tres muestras identificadas «MUESTRA … - SIN OPERACION», con las plantillas consultadas desde el propio PAX y datos sintéticos. El SDK confirmó las tres impresiones. La comprobación no consulta ni modifica tarjetas, no envía ventas/recargas, no inicia/cierra servicios y no escribe muestras en el archivo de comprobantes reales. Se retiró el código temporal de muestras y el paquete de pruebas. Las reimpresiones archivadas mantienen el original.

APK instalado: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`. SHA-256: `A4054C4EDF1E6DE613A0F1CF60F95DF1C7F9EA5EE9B34B44D0EB7D347B381E94`.
