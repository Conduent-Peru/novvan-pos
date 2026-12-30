# Mantenimiento sin conexión — 13 de noviembre de 2026

Se implementó e instaló el acceso local solicitado. Cuando el GET anónimo del servicio no responde, aparece «Mantenimiento sin conexión». La clave maestra de ocho dígitos configurada por el usuario permite abrir los ajustes de conexión y Android sin sustituir al operador por un perfil de mantenimiento del WS.

La configuración local conserva únicamente un verificador PBKDF2-HMAC-SHA256 con sal, excluido de Git. El acceso se revoca al recuperar conexión, apagar la pantalla, finalizarlo manualmente o cumplir diez minutos. Cinco claves incorrectas impiden nuevos intentos durante treinta segundos. El diálogo se aplaza durante preparación/confirmación financiera, cierre de servicio e impresión. La desconexión USB no dispara este acceso.

## Verificación

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Unitarias PAX | 404 aprobadas, cero fallos, errores u omisiones; incluyen seis pruebas nuevas de autenticación, carreras, caducidad, conexión y bloqueo de intentos | [Pruebas](../../app/build/reports/qa-2026-11-13/emergency/build.log) |
| Nueva interfaz en PAX | Dos pruebas aprobadas: ocho dígitos requeridos, solo acciones de equipo, espera durante trabajo financiero y retirada al recuperar conexión | [Instrumentación](../../app/build/reports/qa-2026-11-13/emergency/pax-ui.log) |
| Compilación y lint finales | Correctos; cero errores y 23 advertencias de lint | [Compilación final](../../app/build/reports/qa-2026-11-13/emergency/release-check.log) |
| Corte real de datos móviles | Aparece automáticamente la solicitud de clave | [Diálogo](../../app/build/reports/qa-2026-11-13/emergency/offline-prompt.png) |
| Claves en el equipo físico | Una clave incorrecta fue rechazada; la clave solicitada abrió mantenimiento | [Acceso concedido en el APK final](../../app/build/reports/qa-2026-11-13/emergency/final-grant.png) |
| Ajustes Android | Se abrió `com.android.settings/.Settings$NetworkDashboardActivity` | [Actividad](../../app/build/reports/qa-2026-11-13/emergency/settings-activity.txt), [captura](../../app/build/reports/qa-2026-11-13/emergency/settings.png) |
| Recuperación de conexión | El acceso terminó automáticamente y regresó a MainActivity y al bloqueo del operador | [Actividad](../../app/build/reports/qa-2026-11-13/emergency/restored-activity.txt), [captura](../../app/build/reports/qa-2026-11-13/emergency/restored.png) |
| Apagar y encender pantalla, APK final | Revocó el mantenimiento mientras seguía sin datos; conservó la opción de solicitarlo otra vez | [Captura tras activar pantalla](../../app/build/reports/qa-2026-11-13/emergency/after-wake.png) |

Los datos móviles se restauraron a habilitados y Wi-Fi quedó deshabilitado, igual que antes de probar. El diagnóstico final conservó Operador **5000**, servicio **144**, fase **ACTIVE** y bloqueo normal. El journal quedó **READY**, sin operación financiera ni identificador de cobro. Los hashes de los archivos cifrados de transacciones y tickets coinciden exactamente [antes](../../app/build/reports/qa-2026-11-13/emergency/stores-before.txt) y [después](../../app/build/reports/qa-2026-11-13/emergency/stores-final.txt). No se confirmó ninguna Venta, Recarga ni cierre de servicio. [Diagnóstico final](../../app/build/reports/qa-2026-11-13/emergency/after-device.log).

El [APK de respaldo](../../app/build/reports/qa-2026-11-13/emergency/novvan-demo-emergency-pax-debug.apk) verifica su firma v2 y coincide con el [APK instalado](../../app/build/reports/qa-2026-11-13/emergency/installed-hash.txt): SHA-256 `6B5D0CD01FE161210AA0C31E3DC183E87DE1794EB1230C58E55811C27E230BD9`. Esta versión reemplaza la instalada durante la revisión inicial de la demo.
