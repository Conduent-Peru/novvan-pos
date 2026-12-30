# Confirmaciones de Venta y Recarga

La acción final de ambas confirmaciones muestra únicamente el monto a cobrar, en **32 sp y negrita**, junto a «Volver» de 16 sp. Venta conserva primera recarga, precio de tarjeta y total a cobrar; ya no presenta «Saldo actual» ni «Saldo total». Recarga mantiene sus saldos y no repite una fila «Recarga: …».

En Venta, el botón cobra **tarjeta + primera recarga**. El máximo recibido en `GetCardInfo.MaxReloadAmount` limita el importe recargado; el precio del soporte se suma después para informar el total a cobrar. Se conserva la validación del coordinador antes del POST financiero. No se introdujeron límites fijos por nombre de perfil ni se cambió el contrato del WS.

## Verificación e instalación

- **376 pruebas unitarias aprobadas**, sin fallos ni errores. Nueva regresión de Venta y Recarga con máximos WS de S/ 50, S/ 100 y S/ 181: acepta el máximo, rechaza un céntimo adicional y mantiene el soporte fuera del importe recargado. [Registro](../../app/build/reports/qa-2026-11-10/sale-adjustment/build-unit.log).
- **9 pruebas de `CardAmountScreenTest` aprobadas en el PAX**. Verifican ambos diálogos, tamaño doble y disposición al costado de Volver, ausencia de saldos en Venta, límites WS, cancelación y restricciones de batería. [Registro](../../app/build/reports/qa-2026-11-10/sale-adjustment/pax-amount-tests.log).
- `lintPaxDebug`: **0 errores, 26 advertencias**. [Registro](../../app/build/reports/qa-2026-11-10/sale-adjustment/lint.log).
- Comprobación real sin cobro: para la tarjeta presente, el WS indicó máximo S/ 181,00; ingresar S/ 181,01 dejó deshabilitado «Confirmar venta». Luego se preparó S/ 1,00 y se capturó la confirmación por S/ 5,50, sin ejecutar la acción financiera. [Límite](../../app/build/reports/qa-2026-11-10/sale-adjustment/evidence/11-above-ws-limit.png), [acciones deshabilitadas](../../app/build/reports/qa-2026-11-10/sale-adjustment/evidence/11-above-ws-limit-actions.json), [confirmación actual](../../app/build/reports/qa-2026-11-10/sale-adjustment/evidence/13-new-sale-confirmation.png).

Se instaló `paxDebug` mediante actualización conservando los datos y el servicio 99, y se retiró el APK auxiliar de pruebas. No se realizaron ventas, recargas ni impresiones reales en esta ronda. El SHA-256 local y el del APK instalado coinciden:

`6DB2E89131AAD86564CC2ECDD1C80979ECBF33EA0376D39DCCAD17C9BD38EC5B`

[Hash en el equipo](../../app/build/reports/qa-2026-11-10/sale-adjustment/installed-apk-hash.txt). Es el APK debug actual; los hashes de informes anteriores corresponden a sus respectivas rondas.
