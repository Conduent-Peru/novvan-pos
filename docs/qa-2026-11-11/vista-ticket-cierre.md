# Vista del ticket de cierre — 11/11/2026

La tarjeta «Ticket de cierre / Disponible» era informativa y no tenía acción. Ahora toda la tarjeta abre una vista del comprobante guardado, con texto «Ver ticket →», desplazamiento y «Cerrar». Por el ajuste posterior solicitado por el usuario, el cuerpo de esta vista usa 10 sp e interlineado de 14 sp; no modifica la tipografía del ticket impreso. Mientras se consulta el cierre o se imprime, permanece deshabilitada.

## Implementación

- `TicketPrintRepository.servicePreview` lee el original cifrado vinculado a servidor, serial, emplazamiento, número y apertura, sin consultar plantillas, imprimir, guardar ni cambiar estados de impresión.
- `SessionViewModel.openTicketPreview` valida acceso al cierre confirmado y carga la vista de forma independiente. Un resultado tardío no reabre el diálogo si el usuario ya lo cerró o volvió al acceso.
- `TicketPreviewDialog` presenta el contenido original en un área blanca de texto monoespaciado, ajustado a la pantalla y desplazable. No es una captura raster de la impresora.
- Mantenimiento sólo puede abrir su formato de mantenimiento; no hay fallback a un comprobante financiero. Para otros perfiles, un original de mantenimiento guardado conserva su formato.
- Si no hay original o falla su lectura, se muestra un error dentro de la vista y un reintento. No se reconstruye ni imprime automáticamente.
- Reimprimir sigue siendo una acción independiente. El arranque después de un servicio cerrado continúa llevando al login.

## Validación

Limpieza posterior solicitada por el usuario: se quitó la instrucción «Abre un nuevo servicio para volver al menú principal». El mensaje de impresión se integra como detalle pequeño dentro de la tarjeta del ticket, conservando los mensajes de fallo. Reimprimir queda junto al ticket y Volver al acceso como última acción. La regresión focalizada de esta presentación aprobó **12 pruebas de interfaz**, incluida la permanencia de los errores y el orden de acciones. [Registro](../../app/build/reports/qa-2026-11-11/closed-screen-cleanup/ui-tests.log).

**392 unitarias y 11 instrumentadas aprobadas**, cero fallos. Lint PAX debug: 0 errores y 26 advertencias. Incluyen lectura sin imprimir ni volver a consultar declaración, original faltante, conservación del estado de impresión, aislamiento del formato de mantenimiento y descarte de respuestas tras cerrar el diálogo.

[Build y unitarias](../../app/build/reports/qa-2026-11-11/ticket-preview/build-final.log) · [Interfaz PAX](../../app/build/reports/qa-2026-11-11/ticket-preview/ui-tests.log).

La instalación conservó los datos. El cierre 109 ya estaba confirmado; al reiniciar se mostró correctamente el login. Para comprobar el flujo real se abrió y cerró el servicio **110**, Operador 5000, sin ventas ni recargas, con declaración S/ 0,00. Su impresión inicial se completó. Se abrió el ticket, se cerró la vista, se volvió a abrir y se desplazó el contenido. No se pulsó Reimprimir ni se repitió el cierre. El equipo queda en el resultado del cierre 110, con «Ver ticket →» disponible.

[Comprobación real](../../app/build/reports/qa-2026-11-11/ticket-preview/live-ui.log) · [Reapertura y desplazamiento](../../app/build/reports/qa-2026-11-11/ticket-preview/reopen-ui.log) · [Captura](../../app/build/reports/qa-2026-11-11/ticket-preview/evidence/ticket-preview.png).

APK PAX debug instalado, SHA-256: `9C53276D701D11231CBC2B8065CAF5E40FAC7668361EE3968C1ABAE7E63F8A42`. Se retiró únicamente el APK de instrumentación al terminar.
