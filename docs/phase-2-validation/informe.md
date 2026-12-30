# Validación del avance Android de fase 2

Se implementó el alcance que puede avanzar con el contrato WS actual. La fase 2 permanece abierta; las dependencias están en [avances y contratos pendientes](../phase-2-android.md).

## Resultado inicial

- 335 pruebas unitarias aprobadas, sin errores ni fallos.
- 28 pruebas instrumentadas aprobadas en el emulador `pixel_7_-_api_36_0`, Android API 36. Colaboradores de sesión, tarjeta e impresión simulados; la prueba de batería sólo observa el estado real del emulador.
- `lintStandardDebug` y `lintPaxDebug` terminados sin errores; conservan 25 y 26 advertencias respectivamente.
- Compilaron los APK de la aplicación y de pruebas para `standardDebug` y `paxDebug`.
- No se instaló esta versión en el PAX físico ni se ejecutaron ventas, recargas, impresiones o cierres de servicio reales.

Las pruebas cubren la exclusión de Mantenimiento de operaciones, Herramientas e historial; su cierre propio confirmado y ticket sin importes; conservación del formato al reimprimir; precedencia de `TIMEOUT_LOGIN` sobre el respaldo local; límites de batería, retorno a un nivel permitido y observación de batería con inicio/parada; y ausencia de otro POST financiero cuando la batería cae después del primero. También se verificaron navegación, retirada de tarjeta, operaciones truncas, cierre y escalado de fuente.

## Comandos

```powershell
.\gradlew.bat testStandardDebugUnitTest lintStandardDebug assemblePaxDebug assembleStandardDebug assembleStandardDebugAndroidTest --console=plain
.\gradlew.bat assembleStandardDebugAndroidTest assemblePaxDebugAndroidTest lintPaxDebug --console=plain
```

Las pruebas instrumentadas se ejecutaron con `adb -s emulator-5554 shell am instrument`, seleccionando `AndroidBatteryMonitorTest`, `ToolsPermissionsTest`, `MaintenanceServiceScreensTest`, `CardAmountScreenTest`, `ServiceHomeFontScaleTest`, `CardRemovalNavigationTest`, `TruncatedOperationNavigationTest` y `ClosedSessionNavigationTest`. Se retiró el APK de pruebas y se cerró el emulador al terminar.

## APK y evidencia

APK de avance: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`.

SHA-256: `1F0D1A82BF361C337E98E54928F6B114C5781D20DB9F5B40B83C88B61145BB12`.

- [Compilación y pruebas unitarias](phase2-build-final.log).
- [Compilación de pruebas y lint PAX](phase2-ui-build.log).
- [Resultado instrumentado: 28 pruebas](phase2-ui-tests.log).

El primer intento de compilación de pruebas detectó un import ausente de JUnit; se corrigió antes de la validación final. El primer AVD configurado no tenía su imagen de sistema instalada; se utilizó el AVD existente con imagen disponible. Los registros iniciales se conservan para trazabilidad.

## Aceptación pendiente

Probar en el PAX físico la nueva consulta de impresora, el ticket de mantenimiento y las transiciones de batería. El SDK permite detectar falta de papel, pero no publica un nivel de papel restante. El inicio automático y las restricciones del sistema continúan dependiendo del aprovisionamiento del terminal.

Las listas de equipos, los umbrales de batería por WS, los cupos por tarjeta/usuario/equipo y la identificación remota de servicios de mantenimiento siguen pendientes de contrato. Android respeta un `TIMEOUT_LOGIN` válido: si el WS sigue enviando 30, ese valor prevalece sobre el respaldo de 60 minutos para Mantenimiento.

## Corrección del parpadeo al abrir el preview

El usuario confirmó que el parpadeo ocurría sólo al entrar. Durante la consulta se insertaba y retiraba la barra de progreso dentro del layout y aparecía temporalmente el botón de actualización, desplazando el contenido. La barra ahora se superpone sin ocupar altura; el botón de reintento sólo se muestra ante un error real. Al refrescar se conserva un preview de la misma identidad de servicio mientras se consulta, con confirmación deshabilitada; si la consulta falla se descarta para no permitir el cierre con información desactualizada.

Validación posterior: 336 pruebas unitarias aprobadas; compilación y lint PAX sin errores. En el PAX A920 Pro pasaron 10 pruebas instrumentadas con colaboradores simulados: las dos nuevas comprueban posición estable con respuesta demorada, una sola consulta tras recomposición y reintento después de fallo; las restantes cubren mantenimiento y navegación de cierre. Ninguna prueba hizo un cierre real.

Se instaló el APK mediante `adb install -r`, conservando datos. Se retiró el paquete de pruebas, se abrió la aplicación real y se dejó el preview del servicio 92 de Mantenimiento 8000, sin confirmar el cierre. Evidencia: [preview en el PAX](preview-fixed.png).

APK actualizado: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`.

SHA-256 actualizado: `79371F9703E51EF9CE5788E52AD5DA4D58F65E3797BFFDFB59EFD8A037C411F9`.

Registros: [compilación final](preview-fix-final-build.log), [pruebas en PAX](preview-fix-pax-tests.log).
