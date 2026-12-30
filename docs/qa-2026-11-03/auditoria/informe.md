# Auditoría general de QA — 3 de noviembre de 2026

Revisión del árbol de trabajo actual de Novvan POS, incluidas sus modificaciones previas. Se revisaron código, contratos documentados, pruebas unitarias, navegación Compose, render de tiquets y compilaciones Android. No se hizo commit ni se modificaron credenciales, configuración del ambiente o reglas de la demo debug.

## Resultado

Se corrigieron seis problemas. Los fallos de lógica cuentan con regresiones reproducidas antes de modificar producción; se añadió también cobertura de accesibilidad al 100 % y 200 % de fuente. La validación final y la ejecución de interfaz se registran en los archivos de esta carpeta.

El resultado no supone aceptación física completa del lector y de la impresora. Queda una brecha de recuperación de comprobantes tras la terminación abrupta del proceso, descrita abajo, y un riesgo de capacidad del archivo de impresión.

## Problemas corregidos

| Problema | Impacto y corrección | Evidencia |
| --- | --- | --- |
| Cancelación después de confirmar una operación | Si el cierre del lector entregaba cancelación después de guardar `CONFIRMED`, se descartaba el recibo. Tanto ejecución como recuperación entregan ahora el recibo durable a la publicación e impresión no cancelables. La cancelación anterior a confirmar conserva la operación pendiente. | Dos regresiones fallaron antes; control de cancelación previa aprobado. `regresiones-antes.log`. |
| Sondeo de presencia detenido tras un error | Una excepción puntual terminaba el monitor; retirar y presentar tarjeta ya no recuperaba la pantalla. Se invalidan consulta y confirmación y se continúa sondeando. La misma tarjeta mantenida no inicia consultas repetidas; retirar y reinsertar exige lectura e importe nuevos. | Regresión en Venta y Recarga, sin POST financiero ni escrituras. `regresiones-antes.log`. |
| Identidad incompleta en declaraciones | Un cierre podía aceptar declaración de otro agente o apertura; perfiles amplios podían aceptar una apertura distinta a la seleccionada en historial. Se comprueban agente y apertura del servicio propio y apertura de la fila histórica para todos los perfiles. | Tres regresiones fallaron antes. `regresiones-antes.log`. |
| Reinicio que eludía la espera del PIN | El contador y la espera vivían sólo en memoria. Ambos se guardan ahora en la sesión cifrada, con valores por defecto para registros anteriores. Un fallo de persistencia impide evaluar otro PIN hasta guardar el estado pendiente; el éxito limpia los campos. | Tres regresiones fallaron antes. Reconstrucción del repositorio tras cuatro y cinco fallos, expiración, éxito, almacenamiento fallido y compatibilidad cifrada. `pin-antes.log` y `pin-despues.log`. |
| Recuperación que excedía los 64 KiB del journal | Listas válidas de 128 acciones y correcciones sucesivas podían producir un registro imposible de guardar que bloqueaba incluso el archivado. Se valida capacidad antes de sustituir el estado recuperable y se reservan 512 bytes antes de una escritura. No se eliminan auditorías; se conserva el último estado durable archivable. | Regresión con el cifrador real y cientos de acciones; fallo previo al archivar registrado en `capacidad-antes.log`. |
| Textos solapados con fuente ampliada | El panel del menú usaba posiciones y altura fijas. Su altura se calcula ahora según el contenido, conservando colores y espaciados normales. | `ServiceHomeFontScaleTest`: separación geométrica al 100 % y 200 %, y acceso a Recarga y Cierre mediante desplazamiento. |

## Cobertura

| Área | Comprobaciones |
| --- | --- |
| Acceso, roles y bloqueo | Login, respuestas inciertas, restauración, verificador local de contraseña, inactividad, restricciones por perfil y persistencia de intentos. |
| Sesión y transporte | Apertura/cierre sin reenvío automático, vinculación de token al servidor/serial/servicio, recuperación, suspensión y reconexión, base URL, serialización y descripciones del WS. |
| Lectura y operaciones | UID admitido, claves, dump, bloques protegidos, escrituras verificadas, límites de importe, soporte separado, preflight y confirmación, retiro/cambio de tarjeta, recuperación y conservación de truncas. |
| Herramientas | Permisos, servicio actual, contadores y transacciones, consulta automática y presentación de valores ausentes o rechazados. |
| Historial y declaración | Orden, filtro del día de Lima, selección vinculada al token, preview del servicio vigente, identidad de declaraciones y permiso de reimpresión. |
| Cierre | Resumen previo, cancelación sin cerrar, confirmación explícita, resultado confirmado y error de consulta posterior sin volver prematuramente al acceso. |
| Impresión | Guardado previo, exclusión de copias automáticas repetidas, reimpresión, resultado incierto, plantillas, fechas, columnas, énfasis y rasterizado PAX. Las pruebas no accionan la impresora. |
| Interfaz y terminal | Navegación real con colaboradores simulados, limpieza del importe al retirar tarjeta, importes frecuentes, mensajes de acceso, permisos HOME y fuentes ampliadas. |
| Entrega | Variantes debug estándar/PAX, APKs de instrumentación y compilación/lint de PAX release. Release conserva serial debug vacío y demo de Venta con saldo previo desactivada. |

## Validación

Las pruebas unitarias finales cubren **313 casos por variante**, sin fallos ni errores: 626 ejecuciones de la misma suite compartida en `standardDebug` y `paxDebug`. No representan 626 escenarios diferentes.

En el emulador dedicado Android 16/API 36 pasaron **27 pruebas instrumentadas**. El primer intento, durante el arranque inicial del emulador, terminó con ANR de inicio; el segundo ejecutó todos los casos sin fallos. Se conservan tanto el diagnóstico inicial como el log final.

Compilaron `standardDebug`, `paxDebug`, ambos APKs de instrumentación y `paxRelease`. Lint final: **0 errores**, con 25 avisos en estándar debug y 26 en PAX debug/release. Incluyen versiones de dependencias, vectores, ABI ChromeOS y dos recursos gráficos ahora sustituidos por superficies que se adaptan al contenido. No se actualizaron dependencias. `validacion-build.json` conserva recuentos y SHA-256 de los APKs.

Se inspeccionaron visualmente los renderizados sintéticos de Venta, Recarga y declaración a 384 píxeles; se conservan en `evidence/ticket-*.png`. No se imprimió papel. El APK PAX release contiene las bibliotecas nativas ARM32 y ARM64 esperadas.

Comando de compilación y análisis final:

```powershell
.\gradlew.bat testStandardDebugUnitTest testPaxDebugUnitTest lintStandardDebug lintPaxDebug assembleStandardDebug assemblePaxDebug assembleStandardDebugAndroidTest assemblePaxDebugAndroidTest assemblePaxRelease lintPaxRelease --console=plain
```

Evidencias: `build-inicial.log`, `build-final.log`, `validacion-build.json`, `ui-emulador.log` y `ui-pax-aislada/`. Los logs `*-antes.log` conservan fallos esperados de las regresiones antes de las correcciones; no deben interpretarse como fallos del resultado final.

La ejecución agrupada en PAX reprodujo la limitación ya documentada el 31 de octubre: `ActivityScenario.close()` espera `DESTROYED`, pero la actividad queda en `PAUSED`. Se conservó el log y se repitió cada método en un proceso separado, sin cambiar producción ni ampliar los timeouts para eludirla. La lista de casos está en `casos-ui.json` y los resultados individuales en `ui-pax-aislada/resultados.json`.

## Pendientes delimitados

### P2 — Recuperación del comprobante tras muerte del proceso

Hallazgo por inspección; no se indujo una terminación física en la ventana crítica durante esta auditoría. `CardTransactionCoordinator.finish()` guarda `CONFIRMED` antes de devolver el recibo y `TicketPrintRepository` guarda `QUEUED` después, al recibirlo desde el ViewModel. Si Android termina el proceso entre ambos pasos, la confirmación queda inicialmente en el journal, pero el nuevo ViewModel no reconstruye ese recibo y la UI exige un recibo en estado `SUCCESS` para reimprimir. Una consulta posterior puede sustituir el registro confirmado porque ya no está pendiente.

Esto afecta a la disponibilidad del comprobante individual; no demuestra pérdida o duplicación del cobro, del saldo ni de la declaración del servicio. Requiere reconciliar el journal confirmado con el archivo de impresión durante la restauración y ofrecer recuperación sin repetir el POST financiero o escrituras. La corrección de cancelación incluida aquí reduce otra ventana, pero no resuelve la muerte completa del proceso.

Fuentes: `CardTransactionCoordinator.kt` (`finish`, `inspectCard`, `archivePendingAsTruncated`), `CardFlowViewModel.kt` (`publishConfirmed`, `reprint`), `TicketPrintRepository.kt` (`submitPrepared`) y `AppContainer.kt`.

### P3 — Capacidad del archivo de impresión

Riesgo por inspección, sin saturación reproducida en el equipo ni con el formato vigente. El repositorio conserva todos los trabajos no confirmados y hasta 31 impresos más el actual; el almacén cifrado limita el archivo a 512 KiB. Una acumulación prolongada de resultados inciertos o plantillas largas permitidas puede impedir guardar recibos nuevos. Los ya guardados pueden seguir admitiendo reimpresión y el archivo previo se conserva; no equivale a bloquear toda impresión ni a perder el cobro.

Conviene definir una política por bytes y un archivo durable para pendientes antes de aumentar el volumen. Fuentes: `TicketPrintRepository.kt` y `AndroidEncryptedTicketPrintStore.kt`.

## Límites de esta pasada

Las operaciones y sesiones de las pruebas automáticas usan datos sintéticos. No se realizaron ventas, recargas, aperturas/cierres de servicio, escritura de tarjetas o impresión de papel reales. Tampoco se ensayaron corte de alimentación, reinicio físico, falta de papel ni autorización del certificado de distribución. La aceptación física sigue descrita en `docs/pax-validation.md`.

El APK `paxRelease` permanece sin firma de distribución, conforme a la configuración existente. El análisis de dependencias puede generar avisos de actualización; esta auditoría no cambia versiones.
