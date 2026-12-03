# Guía de arquitectura

La aplicación tiene un módulo Android y separa presentación, reglas de operación y adaptadores. Esta separación permite probar las decisiones de negocio sin conectar el PAX ni hacer recargas reales. No hace falta introducir un framework de inyección para mantener esas fronteras.

## Dónde buscar cada responsabilidad

| Ubicación | Responsabilidad |
| --- | --- |
| `app/AppContainer.kt` | Construye una instancia de cada colaborador y conecta sus dependencias. Es el punto de composición. |
| `app/AppNavigation.kt` | Decide qué destino puede mostrarse según sesión, perfil y permisos, y qué operación corresponde al destino. Son funciones sin efectos externos. |
| `app/NovvanApp.kt` | Muestra pantallas y conecta eventos y ciclo de vida con los ViewModels. Guarda el destino, sin guardar credenciales. |
| `ui/components` y `ui/theme/Type.kt` | Componentes y escala compartidos: confirmación de importe con `AmountConfirmationButton`/`PosTypeScale`, y avisos accesibles con `ContextNotice`. |
| `feature/*/*ViewModel.kt` | Expone estados de pantalla inmutables y traduce acciones del usuario en llamadas al dominio. |
| `core/session/SessionRepository.kt` | Controla apertura, recuperación, bloqueo por inactividad y cierre. Es dueño del token y de la exclusión mutua de la sesión. |
| `core/transaction/CardTransactionCoordinator.kt` | Coordina lectura, preparación, POST financiero, escritura, confirmación y recuperación de la tarjeta. |
| `core/printing/TicketPrintRepository.kt` | Conserva trabajos de impresión y permite reimprimir una operación confirmada sin repetirla. |
| `core/network` | Define contratos REST y su serialización. El cliente no repite automáticamente las peticiones. |
| `core/*/storage`, `AndroidEncrypted*` | Conserva registros cifrados y verifica que las escrituras hayan quedado guardadas. |
| `src/pax` y `src/standard` | Implementan la frontera con el equipo. La variante PAX utiliza NeptuneLite; standard no simula cobros reales. |

## Cómo seguir una recarga en el código

1. `NovvanApp` solicita a `AppNavigation` abrir Recarga. Se comprueban sesión activa, desbloqueo, permiso y batería para entrar al flujo.
2. `CardFlowViewModel` pide un contexto a `SessionRepository`. El repositorio mantiene el mutex durante la operación: el token no puede cambiar mientras se usa.
3. `CardTransactionCoordinator.inspectCard` lee la misma tarjeta y consulta sus datos y límites. `prepare` valida el importe y produce la confirmación que se muestra al usuario.
4. `execute` vuelve a comprobar contexto, permiso e importe antes del POST. Primero persiste la intención en el journal; después envía la petición financiera una sola vez.
5. Antes de cada escritura física se guarda su intención. Después se verifica el resultado. Si se corta la comunicación, queda evidencia suficiente para distinguir una operación pendiente de otra nueva.
6. Sólo la confirmación válida permite exponer un comprobante como operación confirmada. La impresión tiene su propio registro: un fallo de papel no convierte una recarga confirmada en otra recarga pendiente de cobrar.

La consulta autónoma usa `USER_CONSULTA`. La lectura necesaria para Recarga o Venta usa el permiso de esa operación; deshabilitar Consulta no elimina esos flujos autorizados.

## Invariantes que deben conservarse al modificar la aplicación

- **Una pantalla restaurada no concede permisos.** `AppNavigation.resolve` normaliza el destino al cambiar la sesión. El repositorio y el coordinador vuelven a autorizar la operación antes del POST; ocultar un botón no es suficiente.
- **No repetir dinero para resolver un error de red.** Una respuesta perdida puede corresponder a un cobro aceptado. Debe seguirse el estado persistido y el procedimiento de recuperación, sin volver a llamar a `LoadCard` o `ReloadCard` como si fuera una nueva operación.
- **Guardar antes de actuar.** Aperturas, cierres y escrituras de tarjeta tienen marcadores duraderos. Si no se puede conservar la evidencia, se detiene la transición.
- **Recuperar no es iniciar otra venta.** Los permisos y la batería bloquean operaciones nuevas. La recuperación de una operación ya enviada conserva su vínculo con servidor, serie, servicio y tarjeta.
- **Un reintento de verificación conserva el flujo confirmado.** `retryRecovery` sólo usa el journal aceptado de ese flujo. `withActiveRecoveryContext` mantiene el mutex y deniega cualquier operación nueva; un retiro de tarjeta no archiva automáticamente ese cobro mientras se espera la verificación.
- **No borrar una operación incierta para continuar.** Antes de liberar el registro activo se archiva la evidencia trunca. Si falla el archivo, el cambio de operación o sesión se detiene.
- **No reentrar al repositorio desde el callback de contexto.** Su mutex ya está tomado. El coordinador puede usar el contexto recibido, pero no solicitar otro contexto durante el mismo callback.
- **No llevar secretos a la presentación.** Los estados de pantalla no contienen el token, las claves MIFARE ni los volcados completos. Los diagnósticos deben conservar esa frontera.
- **El cierre confirmado depende del WS.** Un resumen previo o un ticket impreso no confirma por sí mismo `POSLogoff`.

## Cambios de esta revisión

Las reglas de acceso a destinos y el mapeo de destino a operación se extrajeron de `NovvanApp` a `AppNavigation`. La pantalla utiliza el destino resuelto también al mostrar el importe; así no calcula la operación desde un destino anterior que haya perdido permisos. Se conservan los nombres del enum que utiliza `rememberSaveable`, incluido el destino antiguo `CURRENT_TICKET`.

Se añadieron comentarios en español en los puntos de coordinación donde importa entender **por qué** se guarda un marcador o se mantiene un bloqueo. Los detalles de widgets y asignaciones evidentes no necesitan comentarios por línea.

## Cómo verificar cambios

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat testStandardDebugUnitTest
.\gradlew.bat assemblePaxDebug assemblePaxDebugAndroidTest assemblePaxRelease
.\gradlew.bat lintStandardDebug lintPaxDebug --max-workers=1
```

Las pruebas unitarias cubren reglas y fallos de red, persistencia y hardware mediante dobles. Las instrumentadas cubren Compose y comportamiento Android; sus escenarios usan datos aislados. `PhaseTwoLiveInspectionTest` requiere activación explícita y queda omitida en una ejecución normal.

La aceptación física del lector, el papel y los márgenes requiere el PAX. El avance final aprobado de impresión es **210 puntos**; el último raster conserva protección blanca para no cortar los caracteres. Un cambio de navegación no requiere recalibrar ese valor.

La variante `standard` comparte application ID con `pax`: no se instala en el terminal de operación. Una actualización PAX se instala con `adb install -r`, sin borrar datos ni desinstalar la aplicación principal.
