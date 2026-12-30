# Botón Cerrar servicio de Mantenimiento — 11/11/2026

Actualización posterior: [acciones auxiliares compactas para Operador/Supervisor](acciones-secundarias.md). Mantiene el ajuste de Mantenimiento y reduce el peso del pie agrupado; identifica la validación posterior a esta primera revisión.

La captura del usuario mostraba una acción de cierre demasiado baja y con el texto alineado a la izquierda. `ServiceAction` usaba un `Surface` personalizado con padding y tipografía escalados por ancho; al quedar como única acción de Mantenimiento, se estiraba a ancho completo conservando esa presentación de fila.

## Cambio

Se conserva un único componente compartido por los perfiles y se usa `OutlinedButton` de Material 3. La composición resuelve las dos presentaciones: una acción a ancho completo para Mantenimiento y dos acciones de igual altura, separadas por 12 dp, para los perfiles con Herramientas. El botón tiene texto centrado, altura mínima de 48 dp, padding estándar y tipografía `labelMedium` del tema. Crece si Android aumenta el texto; su tamaño táctil no se reduce con el ancho de pantalla. Material aporta semántica de botón y estados habilitado/deshabilitado.

El cierre es una acción secundaria que abre la revisión/confirmación existente. No ejecuta el cierre desde el menú. Las acciones del menú también quedan deshabilitadas si la sesión está bloqueada.

Referencia: [accesibilidad de Compose y tamaño mínimo de interacción](https://developer.android.com/develop/ui/compose/accessibility/api-defaults).

## Validación

- **19 pruebas instrumentadas aprobadas en el PAX**, sin fallos: pantallas de Mantenimiento, menú con fuente normal y al doble, permisos por rol y configuración del WS.
- El nuevo caso comprueba altura real mínima, centrado del texto, Consulta activada/desactivada, fuente al doble y cierre deshabilitado durante procesamiento o bloqueo.
- Build PAX debug y APK de instrumentación correctos. Lint: **0 errores y 26 advertencias**.
- Instalación con `-r`, conservando los datos del usuario **8000 / servicio 108**.
- Revisión visual de la captura real. Se pulsó el botón y abrió la revisión del cierre del 108 sin importes; se volvió al menú sin confirmar ni cerrar el servicio. No hubo operaciones financieras.
- Se retiró únicamente el APK de instrumentación al terminar. El servicio 108 permanece abierto.

[Build/Lint](../../app/build/reports/qa-2026-11-11/maintenance-button/build.log) · [19 pruebas](../../app/build/reports/qa-2026-11-11/maintenance-button/ui-tests.log) · [Comprobación real](../../app/build/reports/qa-2026-11-11/maintenance-button/live-ui.log).

Capturas: [antes](../../app/build/reports/qa-2026-11-11/maintenance-button/evidence/maintenance-before.png) · [después](../../app/build/reports/qa-2026-11-11/maintenance-button/evidence/maintenance-after.png).

APK PAX debug instalado, SHA-256: `F990F15E5ACE137355F104ACEFD4D161EAC880ECA71BD06023AAC96F4B69EFE1`.
