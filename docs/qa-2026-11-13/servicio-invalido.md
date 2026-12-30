# Servicio inválido y regreso al acceso

Se revisó `C:/Users/Manuel.lu/source/repos/Recargas_POS_RET_Documento_Fase2.docx`, modificado el 13/11/2026. La tabla de `POSTokenRecovery` incorpora `-704` (equipo no autorizado, token no recuperable) y `-705` (equipo bloqueado, token no recuperable), además de `-710` y `-999`. El usuario confirmó que un rechazo de Login sin token debe imprimir un tiquet de servicio inválido.

| Situación | Resultado |
| --- | --- |
| Login responde rechazo sin token, incluidos errores de credenciales y equipo bloqueado | Imprime «SERVICIO INVÁLIDO» y vuelve al login con el motivo del rechazo |
| Login responde éxito sin token utilizable | Imprime la incidencia y vuelve al login |
| Recovery devuelve `-704`, `-705` o `-710` | Imprime la incidencia y vuelve al login; no reconecta el token rechazado |
| Sesión activa guardada sin token | Imprime la incidencia y vuelve al login sin llamar al WS |
| Cierre pendiente con token ausente o Recovery `-704`, `-705`, `-710` | Imprime la incidencia y vuelve al login sin reenviar el cierre ni reconectar el token |
| Cierre pendiente con token aún válido | Conserva el estado pendiente para verificar el cierre completo |
| Fallo de red, respuesta ilegible o `-999` de Recovery | Conserva la apertura incierta o la sesión recuperable, sin declarar revocación |
| Fallo de impresora | Vuelve al login con aviso de impresión |
| No se puede conservar la evidencia interrumpida o guardar la incidencia | Conserva el bloqueo para reintentar la recuperación |

La incidencia se persiste cifrada antes de invocar la impresora. Se reutiliza el mismo identificador después de un reinicio; el registro de impresión impide repetir automáticamente una salida confirmada o incierta. El formato ajustado contiene el encabezado, los datos de identificación conocidos y la fecha. Por petición posterior del usuario se eliminaron del papel origen, código WS, motivo, instrucciones de iniciar sesión y la nota de cierre. No contiene token, contraseña ni importes.

Validación: 417 pruebas unitarias por variante (PAX y Standard), sin fallos; 12 pruebas de navegación de sesión en el PAX, incluidas cinco nuevas, sin fallos; lint PAX con cero errores y 23 advertencias. Las pruebas automáticas de rechazo utilizan WS, almacenamiento e impresora simulados. No se modificaron listas de autorización ni se hicieron ventas, recargas o cierres reales para provocarlos.

En la comprobación posterior del equipo real se encontró el servicio 149 en `CLOSING`. Recovery devolvió `-710`; la app guardó su incidencia, generó «SERVICIO INVÁLIDO» y regresó al login. El registro durable del tiquet quedó en `PRINTED`, confirmado por la impresora; no queda una sesión guardada. Se exportó la vista del tiquet persistido y se verificó completa, sin texto cortado. La legibilidad sobre papel no se comprobó físicamente.

El ajuste posterior del papel pasó las 28 pruebas de impresión y se instaló en el PAX. Las capturas del servicio 149 corresponden al formato anterior; los tiquets nuevos terminan en los datos del servicio, sin el bloque de diagnóstico ni instrucciones.

Compilación instalada en el PAX. SHA-256 del APK: `76B462FCA6C415287F257110407BC021FE9441CDFF2811B37D6E23DD2F4594AC`.

Evidencias locales en `app/build/reports/qa-2026-11-13/`: `invalid-service-closing-final.log`, `invalid-service-closing-pax-ui.log`, `invalid-service-live-receipt.log`, `invalid-service-receipt.png`, `fase2-current-reference.txt` y `novvan-demo-servicio-invalido-pax-debug.apk`.
