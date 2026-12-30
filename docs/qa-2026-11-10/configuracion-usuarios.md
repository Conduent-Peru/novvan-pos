# Configuración por usuario y servicios de hoy — 10/11/2026

## Alcance confirmado

- Los permisos proceden de `POS_UserRole` y de los nombres de `POS_Params`, no del código de usuario ni de la posición de los parámetros.
- `USER_CONSULTA=0` oculta Consulta y bloquea la entrada interna al flujo. Venta y Recarga mantienen sus permisos independientes.
- Mantenimiento puede usar Consulta con `USER_CONSULTA=1`, por autorización expresa del usuario del 10/11. Nunca adquiere Venta, Recarga, Herramientas o historial, aunque esos flags financieros lleguen en `1`.
- La recuperación conserva la configuración autenticada: `POSTokenRecovery` no devuelve parámetros nuevos. Un cambio del WS se recibe en la siguiente apertura; recuperar un servicio abierto nunca hace otro login.
- «Servicios de hoy» cuenta únicamente servicios cerrados hoy, según fecha de cierre de Lima; excluye el servicio abierto. El servicio abierto se consulta por separado aunque haya empezado ayer, y no vence automáticamente al cambiar de día.
- Para Operador, la flecha del historial diario está deshabilitada con contador cero o desconocido, durante una consulta o con pantalla bloqueada. Supervisor conserva un acceso independiente a su historial amplio.

## Cambios y arquitectura

`SessionSnapshot` concentra capacidades efectivas y `SessionRepository` vuelve a exigirlas antes de permitir lecturas o movimientos financieros. Consulta usa un contexto de sólo lectura: no puede ejecutar Venta/Recarga ni recuperar transacciones monetarias de Mantenimiento.

Herramientas separa `onCurrentService` de `onHistory`. El destino `ACTIVE_SERVICE_TICKET` consulta directamente la declaración provisional autenticada, sin depender del listado del día ni ofrecer reimpresión. El destino heredado `CURRENT_TICKET` mantiene su normalización anterior. El historial diario filtra por fecha de cierre y vuelve a comprobarla al seleccionar e imprimir. Una actualización fallida elimina los resultados antiguos de la pantalla.

Los comentarios junto a estas reglas explican el motivo de los filtros y el cuidado con la fecha final provisional que el WS puede devolver para el token todavía activo. No se alteró el avance de papel de 210 puntos aceptado anteriormente.

## Verificación automatizada

- **389 pruebas unitarias aprobadas**, cero fallos, errores u omisiones. Incluyen login y recuperación por rol con Consulta `0/1`, parámetros reordenados, timeout del WS y desbloqueo del mismo servicio.
- Configuración alternativa de prueba: timeout 45 minutos, fuente 24, aviso de batería 30 % y bloqueo 12 %. La interfaz muestra el aviso real del componente con batería simulada de 25 %, demostrando que usa el umbral recibido.
- Mantenimiento con Consulta habilitada completa una consulta con el coordinador y hardware de prueba; no escribe tarjeta ni envía movimientos pagados. El acceso financiero forzado queda denegado.
- Fechas de Lima: iniciado ayer/cerrado hoy, abierto desde ayer con cero cierres hoy, exclusión del token activo aunque tenga una fecha final provisional, cambio de día al seleccionar o imprimir y fallo de actualización sin selección antigua.
- Lint PAX debug: **cero errores y 26 advertencias**.

Compilación y unitarias: [registro](../../app/build/reports/qa-2026-11-10/user-config/history-final-build.log). Los tests usan colaboradores aislados; las comprobaciones reales del equipo se documentan por separado.

## Equipo real

La regresión final del PAX terminó con **63 pruebas aprobadas y una omitida por activación explícita**, sin fallos. El runner muestra `OK (64 tests)`. La inspección real se ejecutó aparte, con activación expresa. [Regresión final](../../app/build/reports/qa-2026-11-10/user-config/full-pax-final-corrected.log).

| Usuario | Perfil aplicado | Servicio nuevo | Inactividad | Consulta / Recarga / Venta efectivas |
| --- | --- | --- | --- | --- |
| 5300 | Operador | 103 | 5 minutos | Sí / Sí / Sí |
| 5100 | Supervisor | 104 | 10 minutos | Sí / Sí / Sí |
| 8000 | Mantenimiento | 105 | 60 minutos | Sí / No / No |
| 5000 | Operador | 106 | 5 minutos | Sí / Sí / Sí |

Los cuatro aplicaron fuente de ticket 18 y umbrales de batería 20/10. Son los parámetros aplicados y persistidos después de aperturas reales, no un volcado de la respuesta original. Se comprobó recuperación del mismo servicio y desbloqueo sin una nueva apertura. Las pruebas automatizadas verifican el vencimiento exacto con reloj controlado; no se esperaron 60 minutos en el equipo para cada caso. Inspecciones: [5300](../../app/build/reports/qa-2026-11-10/user-config/5300-inspection.log), [5100](../../app/build/reports/qa-2026-11-10/user-config/5100-inspection.log), [8000](../../app/build/reports/qa-2026-11-10/user-config/8000-inspection.log) y [5000](../../app/build/reports/qa-2026-11-10/user-config/5000-inspection.log), las cuatro aprobadas.

Mantenimiento completó una **Consulta real de saldo: S/ 469,60**, sin movimiento de dinero. Su menú sólo mostró Consulta y Cerrar servicio. Los cierres 102, 103, 104 y 105 se confirmaron con cero operaciones y se imprimieron; el de Mantenimiento no mostró montos ni cantidades. La declaración provisional de Supervisor 104 se abrió directamente y no ofreció reimpresión. Esta ronda no ejecutó ventas ni recargas adicionales: el objetivo fue verificar configuración, roles y navegación.

### Hallazgo pendiente en WS: búsqueda diaria incompleta

Con 5300 el listado diario y el contador mostraron 100–102. Faltaba 99, que comenzó ayer y cerró hoy. Luego se comprobó directamente la respuesta con Supervisor 5100:

- Un día: `103,102,101,100`; falta 99.
- Veinte días: incluye 99, con inicio `20261109190047` y cierre `20261110095940`.

Evidencia: [inspección del WS](../../app/build/reports/qa-2026-11-10/user-config/5100-inspection.log). Bruno debe ajustar `POSGetListTicketService`/`PKG_TXP_POS.TXP_GETSERVICIOS_EMPLAZAMIENTO` para que el día se determine por cierre e incluya servicios abiertos en días anteriores. El paquete Oracle no forma parte del código entregado. Android filtra correctamente las filas recibidas; no puede contar una fila omitida por el servidor. **Este caso impide dar por aprobada la integración completa del contador diario.**

El cambio futuro de Consulta para Operador también queda pendiente en la configuración del WS: en esta ronda sus accesos aún mostraron Consulta habilitada. La variante `USER_CONSULTA=0` está probada con respuestas controladas, sin codificar excepciones para 5000 o 5300.

En la última inspección de 5000, la respuesta diaria incluyó 100–106, con 106 todavía abierto. Android excluye 106 del contador por identidad del token vigente. El 99 continuó ausente, confirmando que la incidencia persiste también para Operador.

Estado final: **Operador 5000, servicio 106 abierto**, conservado tras recuperar la aplicación. [Menú final](../../app/build/reports/qa-2026-11-10/user-config/evidence/5000-final-home.png).

## Artefacto

APK PAX debug instalado conservando los datos: `07AD9EBAD94ADDAEF2EFEAB9468E709F009FC2EFF96759AAF080B632394E03B4` (SHA-256).

El APK extraído del PAX tiene el mismo SHA-256 que el compilado. Se retiró únicamente el paquete de instrumentación `com.novvan.pos.test`; la aplicación y sus datos permanecieron instalados.

Esta ronda verifica Android y su integración observable. No sustituye una certificación externa ni demuestra por sí sola los controles internos de Oracle. No se registran claves, tokens ni volcados de tarjeta.
