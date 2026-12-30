# Contador de cierres: comprobación completa pendiente del filtro Oracle

Revisión adicional del 10/11/2026, solicitada para no omitir servicios iniciados ayer y cerrados hoy.

## Resultado real reproducible

Con Operador 5000 y servicio 106 abierto, se consultó `POSGetListTicketService` con el mismo token autenticado y ventanas de 1, 20 y 365 días. Las tres devolvieron exactamente `100,101,102,103,104,105,106`. Falta 99. [Respuesta real saneada](../../app/build/reports/qa-2026-11-10/daily-counter/live-ws.log).

La inspección anterior con Supervisor 5100 demostró que 99 existe: inició `20261109190047` y cerró `20261110095940`. Su consulta de 20 días sí lo incluyó. [Evidencia del cierre omitido](../../app/build/reports/qa-2026-11-10/user-config/5100-inspection.log).

**Esperado: 7 cierres de hoy, servicios 99–105. Respuesta disponible para Operador: 6 cierres, 100–105. El 106 abierto no debe contarse.** El caso real del Operador sigue fallando; no se declara aprobado ni certificado.

## Ajuste Android y pruebas

- Contador y listado diario comparten el filtro por fecha de cierre de Lima, excluyendo el token del servicio abierto aunque el WS le asigne una fecha final provisional.
- Se probó ampliar la consulta a 365 días. **El WS actual ignora esa ampliación para Operador.** Al recibir el paquete Oracle se confirmó el motivo: la rama `vRol = 100` tiene un filtro fijo por apertura y no usa `pDiasBusqueda`. Se descartó esa ampliación en la versión final; Android pide un día con el contrato corregido por fecha de cierre. Esto permite incluir cualquier antigüedad de apertura, sin imponer un límite artificial de 365 días.
- Una fila duplicada no suma otro servicio. Identidades contradictorias se rechazan; una consulta fallida no se representa como cero.
- Se conserva la consulta independiente del servicio abierto de ayer, las flechas deshabilitadas con cero/desconocido y la comprobación de día al seleccionar o imprimir.
- La versión final aprobó **390 unitarias** y **16 pruebas instrumentadas focalizadas**, cero fallos. Verifican el contrato diario corregido con respuestas controladas, fechas anterior/siguiente, el servicio abierto y duplicados. [Build final](../../app/build/reports/qa-2026-11-10/daily-counter/final-build.log) · [Instrumentación final](../../app/build/reports/qa-2026-11-10/daily-counter/pax-final.log).

APK PAX debug final instalado conservando los datos: `0F3BB6B4006A9D26887DD6AE6FB8A9469404BE90ACF0D6DA3615B9ED30FC721F` (SHA-256). Se conserva Operador 5000 con servicio 106 abierto.

La captura real de Herramientas mostró **6**, y su historial mostró **6 resultados**, coincidentes entre sí pero incompletos respecto al cierre 99. [Registro UI](../../app/build/reports/qa-2026-11-10/daily-counter/ui.log). No se crearon ni cerraron servicios adicionales en esta comprobación; 106 permanece abierto.

## Corrección necesaria en el WS

El controlador entregado delega la selección en `PKG_TXP_POS.TXP_GETSERVICIOS_EMPLAZAMIENTO`, con emplazamiento, días y token. El usuario proporcionó después el cuerpo del paquete en el chat. Confirma que Operador usa `trunc(dthr_inicio_servicio) > trunc(sysdate - 1)` e ignora la ventana; Supervisor también filtra por apertura. Además, `NVL(dthr_fin_servicio,sysdate)` asigna una fecha final aparente al abierto.

Se preparó la [función corregida para sustituir dentro del paquete](../phase-2-validation/TXP_GETSERVICIOS_EMPLAZAMIENTO.sql). El filtro de cierres usa intervalos sobre la fecha real `dthr_fin_servicio`, sin `TRUNC` sobre la columna ni `NVL` en el filtro. Tras la aclaración sobre fechas NULL, la respuesta del Operador conserva además su servicio abierto actual por token, aunque haya empezado en otro día. Sólo el `SELECT` de esa rama mantiene `NVL(dthr_fin_servicio, SYSDATE)` por compatibilidad con el `Convert.ToDateTime` del WS. No modifica el NULL almacenado en BD; Android excluye ese token del contador y del historial diario de cerrados. Supervisor conserva su listado de servicios cerrados. No se modifican las demás rutinas. No se ha aplicado ni compilado en Oracle: falta ejecutar esa sustitución en el ambiente del WS. La BD debe conservar la hora operativa de Lima, como en las fechas reales observadas y en el paquete original con `SYSDATE`.

El contador diario y el historial de cerrados del Operador deben usar fecha de cierre en el intervalo de hoy en Lima, incluyendo cualquier fecha anterior de apertura y excluyendo servicios realmente abiertos. El listado bruto del WS puede incluir además el abierto actual, que se identifica por el token autenticado y se consulta por separado en la app. Se conserva validación de token, rol y emplazamiento. Cambiar el número de días solicitado desde Android no evita la restricción actual por rol.

## Casos de aceptación tras corregir Oracle

| Caso | Contador / historial diario |
| --- | --- |
| Inició ayer, cerró hoy | Incluir una vez |
| Inició hace varios días, cerró hoy | Incluir una vez |
| Inició hoy, cerró hoy | Incluir una vez |
| Cerró ayer o después del día consultado | Excluir |
| Abierto desde ayer o desde hoy | Excluir del contador; conservar acceso independiente al actual |
| Sin cierres de hoy | Cero y flecha diaria deshabilitada |
| Fallo o respuesta incompleta/inconsistente | No presentar como cero válido |
| Cambio de día con una selección antigua | Revalidar antes de consultar/imprimir |
| Operador y Supervisor consultando cierres de hoy del mismo emplazamiento | Mismo conjunto de cierres autorizados del día; Supervisor conserva además su historial amplio |

La validación integral requiere repetir estos casos contra el WS corregido. Las pruebas controladas aprobadas no sustituyen ese resultado real.
