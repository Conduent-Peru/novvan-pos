# Logo compartido en login bloqueo y splash

La pantalla bloqueada incorpora el mismo logo Novvan que el login. Las tres vistas comparten `AccessScreenLayout`, con el mismo tamaño, posición y trayectoria de entrada, independiente de la altura del formulario. La restauración inicial mantiene el splash hasta resolver la sesión; si corresponde mostrar el bloqueo, continúa con el mismo progreso de animación. El bloqueo habitual por inactividad muestra directamente el logo y su formulario.

Se conservaron la contraseña de cuatro dígitos, el acceso de mantenimiento en el mismo campo y el desplazamiento del formulario con el teclado o letra grande. No se abrieron servicios para comprobar este cambio.

Validación en el PAX: 20 pruebas de geometría, teclado, avisos y mantenimiento, sin fallos. La prueba de geometría compara el rectángulo del logo en login, splash y bloqueo con progreso 0, 0,5 y 1, y tamaños de fuente 1 y 1,6. Se revisaron las capturas del login y bloqueo con datos simulados.

Evidencias en `app/build/reports/qa-2026-11-13/`: `lock-logo-build.log`, `lock-logo-pax-ui.log`, `lock-logo-login.png` y `lock-logo-locked.png`.

APK instalado y respaldado como `novvan-demo-lock-logo-pax-debug.apk`. SHA-256: `0BBE82EE749758C836F4E170AE61D37D3F70D408C46E0BF898B23928CF280BF4`.
