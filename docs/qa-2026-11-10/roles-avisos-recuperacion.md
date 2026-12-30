# QA de roles, avisos y recuperación

La versión PAX debug instalada usa el mismo componente de confirmación en Venta y Recarga: `AmountConfirmationButton`, con escala semántica `PosTypeScale` de **32 sp**, altura de línea 40 sp y negrita. El total visible incluye el soporte en Venta; el límite WS sigue aplicándose al importe recargado. TalkBack recibe la acción completa «Confirmar venta/recarga por…», conservando sólo el monto en pantalla.

## Roles comprobados

| Perfil | Consulta | Venta/Recarga | Herramientas e historial | Android/PAX |
| --- | --- | --- | --- | --- |
| Operador | Según `USER_CONSULTA` | Según cada bandera WS | Servicios iniciados hoy en su emplazamiento | No |
| Supervisor | Según `USER_CONSULTA` | Según cada bandera WS | Ventana amplia publicada por WS | No |
| Mantenimiento | No | No | No; sólo cierre propio dentro del POS | Acceso autorizado, desbloqueado |
| Desconocido | No | No | No; conserva cierre de una sesión antigua | No |

El rol procede de `POS_UserRole`, no del número de usuario. Las banderas habilitadas no amplían un perfil restringido. Se verificó también que el contexto `readOnly` no permita a Mantenimiento consultar tarjetas. Los aplicativos externos de diagnóstico del PAX son independientes de la Consulta del POS.

En el equipo real:

- Operador 5000 conservó el servicio 99, ejecutó la Venta de prueba y lo cerró por **4 operaciones/S/ 12,50**, incluyendo operaciones anteriores a esta ronda. Al reiniciar después de ese cierre apareció el login, sin consultar o reimprimir automáticamente el servicio anterior.
- Mantenimiento 8000 abrió/cerró el servicio **100**. No presentó Consulta, Recarga, Venta ni Herramientas. Al simular batería 10 % recibió sólo el aviso y conservó el cierre habilitado. Se restauró la batería real a 80 %. El resultado y ticket de mantenimiento no contienen operaciones ni montos.
- Supervisor 5100 abrió/cerró el servicio **101**, realizó una recarga y consultó saldo e historial: **92 servicios**, incluyendo fechas anteriores al día actual. Herramientas confirmó el perfil Supervisor y no ofreció configuración del equipo. Se corrigió además la etiqueta del menú, que lo llamaba Operador.
- Se dejó abierto el servicio **102**, Operador 5000. Su historial mostró únicamente **3 servicios iniciados hoy** (100–102), sin errores de otras pantallas en el menú.

Evidencias: [Mantenimiento](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/35-maintenance-home.png), [batería baja](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/36-maintenance-low-battery.png), [cierre sin importes](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/42-maintenance-closed.png), [perfil Supervisor](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/51-supervisor-tools.png), [historial Supervisor](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/54-supervisor-current.png), [historial Operador](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/86-operator-history.png).

## Operaciones reales y fallo encontrado

| Operación | ID | Importe acreditado | Soporte | Total | Saldo anterior → final |
| --- | --- | --- | --- | --- | --- |
| Venta, servicio 99 | 1365701 | S/ 0,50 | S/ 4,50 | S/ 5,00 | S/ 469,00 → S/ 469,50 |
| Recarga, servicio 101 | 1365705 | S/ 0,10 | — | S/ 0,10 | S/ 469,50 → S/ 469,60 |

**Gasto de esta ronda: S/ 5,10.** Ambas quedaron confirmadas y con «Tiquet impreso». Una Consulta posterior confirmó S/ 469,60.

La Venta encontró un fallo de acceso PAX después de su aceptación. La recuperación automática también falló y el journal conservó `RECOVERY_REQUIRED`, ID 1365701 y el importe original de 50 céntimos. No se volvió a llamar a `LoadCard`.

Se detectó un defecto de UX y recuperación: el aviso indicaba volver a leer, pero esa lectura archivaba la operación. Se corrigió manteniendo el flujo confirmado, su tarjeta/contexto y un botón explícito **«Verificar operación pendiente»**. Retirar/presentar la tarjeta o un callback de sondeo no inicia otra operación dentro de ese flujo. El reintento utiliza exclusivamente `recoverClaim`, mantiene el mutex y valida vínculo con servicio/terminal/tarjeta. Su contexto no autoriza nuevas consultas, ventas o recargas, y puede completar un cobro aceptado aunque se hayan revocado permisos o bajado la batería.

Para resolver el caso ya persistido se usó el diagnóstico optativo con ID esperado **1365701**. El primer intento aislado encontró el token suspendido por el cambio a instrumentación. Tras verificar el servicio y reconectar el mismo token mediante el protocolo normal, se recuperó **el mismo ID**, se confirmó S/ 469,50 y se imprimió su comprobante. El helper no prepara operaciones ni dispone de una llamada a `LoadCard`/`ReloadCard`. La nueva acción de UI se verificó con escenarios aislados; la conciliación real de este incidente se realizó con ese diagnóstico técnico.

La causa exacta del primer fallo del SDK PAX no quedó determinada. La operación está resuelta; ese fallo no demuestra por sí mismo un problema de autorización del equipo. Se conserva la evidencia para diagnóstico del proveedor si se repite.

Registros: [pendiente original](../../app/build/reports/qa-2026-11-10/roles-messages/pending-details.log), [recuperación del mismo ID](../../app/build/reports/qa-2026-11-10/roles-messages/recover-sale-connected.log), [recarga confirmada](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/65-recharge-result.png), [consulta final](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/69-supervisor-consulta.png).

## Avisos y errores

`ContextNotice` presenta título, icono y mensaje legible en una tarjeta tonal, con anuncio accesible `liveRegion=Polite`. Se conserva en la pantalla correspondiente, sin caducar durante un fallo financiero o un estado pendiente. Los avisos globales representan el estado vigente del servicio o de la batería. Se corrigió Historial: un error anterior del ticket ya no oculta el contador ni altera la lista o sus acciones.

Se verificó un desbloqueo incorrecto real y la posterior recuperación, sin arrastrar ese error al menú. [Aviso real](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/05-invalid-pin-notice.png).

La decisión de mantener errores importantes visibles es propia de este flujo financiero. Como referencia de plataforma, [Android describe snackbar como una notificación breve](https://developer.android.com/develop/ui/compose/components/snackbar) y [documenta las propiedades semánticas para accesibilidad](https://developer.android.com/develop/ui/compose/accessibility/semantics).

## Resultados automáticos y artefacto

- **381 pruebas unitarias aprobadas**, sin fallos ni errores. Incluyen reintento tras un segundo fallo, ausencia de un segundo POST, mismo servicio/tarjeta, rechazo de otro contexto y retirada sin archivo automático. [Compilación y unitarias](../../app/build/reports/qa-2026-11-10/roles-messages/label-final-build.log).
- **56 instrumentadas PAX aprobadas y una omitida por activación explícita**, sin fallos, en la regresión completa de la corrección. [Registro](../../app/build/reports/qa-2026-11-10/roles-messages/final-pax-instrumentation.log).
- Después del último ajuste de etiqueta de Supervisor: **8 pruebas focalizadas de roles aprobadas** sobre el APK final. Son una repetición/ampliación de esa clase, no ocho funciones nuevas adicionales. [Registro](../../app/build/reports/qa-2026-11-10/roles-messages/final-role-label-tests.log).
- `lintPaxDebug`: **0 errores y 26 advertencias**. `git diff --check` correcto. Batería real restaurada y paquete auxiliar de pruebas retirado.

SHA-256 del APK PAX debug final, coincidente con el instalado:

`C8286EDA9B6E8F2532FF2F25EC3001E001CB80E36A72A2BCFAD415620090A8A1`

[Resumen JSON](../../app/build/reports/qa-2026-11-10/roles-messages/summary.json) · [Menú final: Operador, servicio 102](../../app/build/reports/qa-2026-11-10/roles-messages/evidence/88-final-home.png).

Esta validación funcional no sustituye la firma/autorización comercial del PAX ni HTTPS para producción. Siguen vigentes los pendientes externos del informe general, incluida la configuración de límites de tarjeta en WS/SRET y los fixtures de listas de equipos.
