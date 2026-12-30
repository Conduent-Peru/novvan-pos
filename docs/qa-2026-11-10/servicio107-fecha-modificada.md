# Servicio 107: inicio modificado manualmente

Comprobación real del 10/11/2026, después de que el usuario cambiara la apertura del 107 al día anterior en BD.

## Actualización: alineación local autorizada y resultado correcto

El usuario propuso alinear la fecha guardada en el equipo. Se ejecutó una herramienta de QA exclusiva del APK de instrumentación, con activación explícita, limitada al servicio 107, agente 5000, emplazamiento 500 y las fechas exactas de esta prueba. No se modificó la recuperación de la app distribuida ni sus validaciones de identidad.

Antes de escribir, se comprobó el serial físico, la identidad devuelta por Recovery, la declaración provisional y la fila del listado con el mismo token. Se verificó que no hubiera operación monetaria pendiente ni Activity activa. Se guardó una copia **cifrada y privada** del registro previo en el PAX. Se comparó el contenido completo del registro sólo en memoria antes y después: cambió únicamente `startedAt`, de `20261110161056` a `20261109161056`. Se conservaron token, perfil, parámetros, verificador de contraseña, bloqueo y demás campos. [Ejecución aprobada](../../app/build/reports/qa-2026-11-10/service107/alignment.log).

Resultado real después de recuperar y desbloquear el mismo servicio:

- Herramientas muestra **8 cierres de hoy**, sin el aviso de datos inconsistentes.
- El historial muestra **8 resultados: 99–106**. Incluye 99, iniciado ayer y cerrado hoy; no incluye el 107 abierto.
- «Servicio actual» abre **107 / Servicio en curso**, con apertura **09 nov. 2026, 16:10**. No ofrece reimpresión final.
- Tras detener el proceso y abrir nuevamente la aplicación, recuperó **el mismo 107**, sin otro login de apertura, y Herramientas mantuvo **8 cierres**. Se dejó el equipo en el menú principal y se retiró sólo el APK de instrumentación. [Reinicio y comprobación](../../app/build/reports/qa-2026-11-10/service107/restart-ui.log).
- La consulta mantiene el ingreso de S/ 5,50 y una operación que ya tenía el servicio; esta ronda no ejecutó Venta, Recarga ni cierre.

Evidencias: [contador](../../app/build/reports/qa-2026-11-10/service107/evidence/107-aligned-tools-1.png), [historial](../../app/build/reports/qa-2026-11-10/service107/evidence/107-aligned-history.png), [declaración provisional](../../app/build/reports/qa-2026-11-10/service107/evidence/107-aligned-preview.png).

Este resultado valida el caso real de apertura ayer y servicio aún abierto, junto con el cierre 99 omitido inicialmente. No demuestra por sí solo que el filtro actualmente desplegado en Oracle incluya cualquier antigüedad de apertura: esa condición debe mantenerse en la función preparada y verificarse con datos apropiados.

## Resultado del WS

`POSGetListTicketService` respondió `estado_ws=0` e incluyó 107 con ventanas de 1, 20 y 365 días. También incluyó 99, que antes faltaba en la consulta diaria del Operador. El listado observado fue `95,107,96,97,98,99,100,101,102,103,104,105,106`.

Fechas saneadas del 107:

- Guardada por la app al abrir: `20261110161056`.
- Apertura devuelta ahora por WS: `20261109161056`.
- Fecha final devuelta en esa consulta: `20261110170419`; el endpoint usa `NVL` para el servicio abierto y ese campo por sí solo no demuestra cierre.

La fila del 107 sí llega. El rechazo de Herramientas ocurre porque `SessionRepository.isCurrentHistoryEntry` comprueba que token, número y apertura coincidan con el servicio autenticado guardado. La fecha modificada después del login rompe esa correspondencia. Recuperar conserva la fecha local válida y no elimina esta discrepancia.

La inspección explícita terminó aprobada. [Respuesta real sin tokens](../../app/build/reports/qa-2026-11-10/service107/probe.log) · [error observado](../../app/build/reports/qa-2026-11-10/service107/evidence/107-current-error.png).

## Petición para reproducir

`POST http://200.60.157.106:8780/acstxppos/api/WSLogin/POSGetListTicketService`

```json
{
  "pNumEmplazamiento": 500,
  "pNoDiasBusqueda": 1,
  "pTokenPOS": "<POS_SERVICIO_TOKEN del servicio 107>"
}
```

El token corresponde a `POS_RET_SERVICE.POS_SERVICIO_TOKEN` para emplazamiento 500 y servicio 107. El endpoint no recibe el número de servicio como parámetro.

En la primera inspección no se cambió ninguna fecha en BD ni en el PAX. Después se realizó exclusivamente la alineación local autorizada descrita arriba. No se abrió/cerró un servicio ni se ejecutaron movimientos financieros. Esta modificación artificial posterior al login no equivale a que un servicio auténtico continúe abierto al cambiar de día: en ese caso su apertura permanece idéntica en la app y en el WS.
