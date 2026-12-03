# Fase 2 Android e integración del WS

La integración toma como referencia el manual `Recargas_POS_RET_Documento_Fase2.docx`, versión 2.0 del 05/11/2026, y los controladores y modelos entregados en `wstxpposretailer`. Las precisiones del segundo correo de alcance prevalecen sobre los puntos que el primer correo dejó pendientes. Este documento no sustituye la aceptación en el PAX y en el ambiente del WS.

Las comprobaciones anteriores y el APK de esa revisión se conservan en [el informe de validación](phase-2-validation/informe.md). Esos resultados no certifican por sí solos la integración del nuevo contrato.

La verificación de esta integración y la ubicación del nuevo APK se registran en [validación del WS de fase 2](phase-2-ws-validation.md).

## Cambios Android

Actualización autorizada el 10/11/2026: Consulta se controla por `USER_CONSULTA` también para Mantenimiento. Con `0` se oculta y se rechaza internamente; con `1` permite sólo la lectura. Mantenimiento conserva prohibidas Venta, Recarga, Herramientas e historial. Esta decisión amplía el alcance inicial de sólo cierre dentro del POS. El cambio futuro del WS para Operador no requiere identificar usuarios por código: se aplica el flag recibido en una nueva apertura.

- **Consulta de saldo:** acción independiente controlada por `USER_CONSULTA`, sin importes ni confirmación financiera. Permanece disponible cuando la batería bloquea Venta y Recarga y no exige que exista un importe de recarga disponible en una tarjeta llena. Mantenimiento puede recibir este permiso de sólo lectura.

- **Mantenimiento:** sin Venta, Recarga, Herramientas ni historial; conserva el acceso autorizado al sistema del equipo y el cierre propio. Los controles de sesión también rechazan operaciones financieras de este perfil. Aunque la descripción del rol 300 del manual menciona todos los tickets, se aplica la restricción del alcance acordado por correo.
- **Cierre de mantenimiento:** resumen y resultado sin operaciones, importes ni totales. Se conserva el cierre real mediante `POSLogoff` y la consulta final del servicio. El ticket local específico incluye equipo, emplazamiento, usuario, servicio y fechas confirmadas. Texto y tamaño se guardan antes de imprimir; el original se conserva al reiniciar y al reimprimir desde otro perfil si continúa en el registro local.
- **Inactividad:** el `TIMEOUT_LOGIN` válido del WS tiene prioridad. Sin valor válido, Mantenimiento usa 60 minutos y los demás perfiles 30. Si backend devuelve 30 a Mantenimiento, Android respeta esos 30; una hora debe configurarse enviando 60 al perfil correspondiente.
- **Batería:** el WS publica `BATTERY_ALARM` y `BATERRY_BLOCK` mediante `POS_Params`; se conserva la grafía `BATERRY_BLOCK` del contrato. Los valores predeterminados son 20 % para aviso y 10 % para impedir nuevas ventas/recargas. Mantenimiento sólo recibe el aviso. Cierre, reconexión y recuperación de operaciones ya iniciadas permanecen disponibles.
- **Permisos individuales:** `USER_RELOAD`, `USER_LOAD` y `USER_CONSULTA` controlan Recarga, Venta y consulta de saldo, respectivamente. Son independientes: la lectura interna de una venta o recarga utiliza el permiso de esa operación. Un parámetro de permiso no habilita operaciones que el perfil tenga prohibidas.
- **Autorización por serie:** `POSLogin` envía el serial real del terminal y distingue `-704` (equipo no autorizado/lista blanca) y `-705` (equipo bloqueado/lista negra). Los errores incluyen `desc_estado`; no se presupone que incluyan parámetros ni un teléfono de soporte.
- **Impresora:** consulta de estado de sólo lectura, incluida falta de papel, además del control existente al imprimir. El estado no representa porcentaje ni longitud de papel restante.

El serial real del PAX y el inicio automático ya estaban implementados. La restricción del sistema y el arranque dependen del aprovisionamiento del terminal; véase [configuración](terminal-provisioning.md).

## Alcance confirmado en la coordinación

- Los reportes del BO se adaptarán de los reportes TXP; el serial se manejará en un reporte separado para trazabilidad.
- Se reutilizan los emplazamientos TXP. Una serie puede tener historial de varios emplazamientos y consorcios, pero sólo un emplazamiento vigente. La asignación y exclusividad se resuelven en el WS; Android envía el emplazamiento elegido y conserva su vínculo con la sesión.
- No se incorpora un cupo mínimo/máximo adicional por consorcio, usuario o equipo en esta etapa. Los límites de tarjeta provienen de `GetCardInfo` (`MinReloadAmount`, `MaxReloadAmount`, en céntimos). La referencia de negocio es S/ 100 general y S/ 50 preferencial; Android no deduce el tipo de tarjeta a partir de nombres ni sustituye los valores recibidos.
- No hay cierre automático al finalizar el día. Cada consorcio es responsable de cerrar sus servicios.
- El diagnóstico técnico utiliza los aplicativos PAX y la interfaz Android habilitados en el aprovisionamiento del dispositivo.

## Límites del contrato entregado

| Tema | Definición o contrato requerido |
| --- | --- |
| Validación al arrancar | No existe un endpoint público de autorización por serie antes del login. La validación verificable ocurre dentro de `POSLogin`; no se usa un login ficticio para consultar listas porque abriría un servicio. Si se necesita validar antes de introducir credenciales, Bruno debe publicar ese contrato. |
| Mensajes de autorización | `ERR_EQUIPO_NOAUTH` y `ERR_EQUIPO_BLOQ` figuran en `POS_Params`, disponible sólo tras un login exitoso. El C# entregado retorna `estado_ws` y `desc_estado` en un rechazo de login. El WS debe incluir en esa descripción las instrucciones y contacto que correspondan para equipos sin registrar. |
| Bloqueo durante una sesión | Los controladores entregados no muestran una revalidación explícita de listas en Recovery/KeepAlive ni en las operaciones de tarjeta; parte de la lógica está en paquetes Oracle no incluidos. Se debe validar con backend cómo se revoca un equipo ya autenticado. |
| Parámetros de sesión | `POS_Params` se entrega al abrir sesión. `POSTokenRecovery` no devuelve rol ni parámetros; Android conserva los de la sesión recuperada. El WS no publica un mecanismo para refrescarlos durante esa sesión. Mantenimiento debe recibir `TIMEOUT_LOGIN=60` si se requiere una hora; un valor válido enviado por WS tiene prioridad. |
| Autorización por usuario | El C# no verifica explícitamente `USER_RELOAD`, `USER_LOAD` ni `USER_CONSULTA` en RetailerMF. Android aplica sus restricciones, pero debe comprobarse la aplicación equivalente en Oracle/SRET para impedir llamadas directas no autorizadas. |
| Ticket histórico de mantenimiento | `POSTicketService` debe identificar el rol o tipo del servicio para distinguirlo desde otro equipo o sin registro local. Si el formato será remoto, definir código y plantilla específicos: el contrato actual sólo publica `0` para transacción y `1` para declaración. Un importe cero no identifica Mantenimiento. |
| Saldo disponible/cupo operativo | No hay endpoint ni campos entregados para saldo operativo del consorcio, usuario o equipo. La coordinación excluye un control adicional de mínimos y máximos en esta etapa; cualquier cupo futuro necesita un contrato propio. |
| Back office y reportes | La adaptación de reportes TXP y el reporte separado de serial pertenecen al BO. Los controladores entregados no publican APIs de administración ni de esos reportes para implementarlos en Android. |

Las diferencias de nombres, respuestas y comportamiento observadas en las fuentes están documentadas en [integración REST](rest-integration.md). Deben comprobarse contra la versión desplegada al ejecutar las pruebas de extremo a extremo.

## Alcance de una etapa posterior

GPS y envío periódico de ubicación, pruebas de estrés y el portal de gestión para ACS y consorcios se mantienen fuera de esta etapa. El portal comprenderá gestión de usuarios y claves, listas blanca/negra, emplazamientos e historial de equipos. La consulta al proveedor sobre repuestos, accesorios y precios también queda como acción posterior.
