# Validación técnica de Android — 10 de noviembre de 2026

Última ronda: [servicio 107 abierto desde ayer y alineación local de prueba](servicio107-fecha-modificada.md): contador e historial reales coinciden en 8 cierres, incluyen 99 y excluyen 107. La [comprobación anterior del contador](contador-cierres.md) documenta los 390 tests unitarios y la omisión inicial del WS, antes de los cambios posteriores. La [revisión de configuración por usuario](configuracion-usuarios.md) conserva la ronda anterior de roles y sus artefactos.

Rondas anteriores: [roles, avisos y recuperación con operaciones reales](roles-avisos-recuperacion.md), con 381 unitarias y servicio final 102, y [confirmaciones de Venta y Recarga y máximo WS](confirmacion-venta-recarga.md), con 376 unitarias. Sus hashes y estados finales corresponden a versiones anteriores.

También se corrigió el [arranque después de un servicio cerrado](cierre-al-iniciar.md). Los hashes de aquella corrección y de la ronda descrita abajo corresponden a versiones anteriores.

La regresión de esta revisión está aprobada para el APK PAX de pruebas identificado abajo: **372 pruebas unitarias, 50 instrumentadas en el PAX y 41 instrumentadas en Android 16 aprobadas**, sin fallos. La instalación conservó los datos y recuperó el servicio 99. La liberación comercial continúa pendiente de firma autorizada, transporte HTTPS y aceptación del proveedor/ambiente; este informe no constituye una certificación externa.

## Cambios incluidos

- Menú principal en orden **Consulta → Recarga → Venta**. Cada acción conserva su permiso y callback independiente.
- Confirmación de Recarga sin la fila redundante `Recarga: …`. El botón junto a «Volver» muestra sólo el importe con mayor tamaño de letra. Venta conserva su desglose de soporte y recarga.
- `AppNavigation` concentra las reglas de destinos y el mapeo a operaciones, separado de Compose. Los destinos restaurados se normalizan cuando cambian sesión, bloqueo o permisos. La pantalla de importe utiliza la operación del destino resuelto.
- Corrección de recuperación: un máximo heredado inválido ya no bloquea recuperar una Venta/Recarga aceptada. Se conserva el vínculo con servidor, serie, servicio y token; iniciar una operación nueva continúa validando ese máximo.
- Comentarios en español sobre mutex, persistencia previa, estados inciertos, escrituras y recuperación sin repetir cobros. La [guía de arquitectura](../arquitectura.md) explica responsabilidades y cómo seguir una recarga en el código.

El formato de impresión conserva el avance final aprobado de **210 puntos**, la protección blanca inferior y la alineación del último raster a ocho filas. No se recalibraron márgenes en esta ronda.

## Resultados reproducibles

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Unitarias `testStandardDebugUnitTest` | 372 aprobadas, 24 suites; 0 fallos, errores u omisiones | [Compilación y pruebas](../../app/build/reports/qa-2026-11-10/build-unit.log) |
| PAX A920 Pro, Android 10/API 29 | 41 pruebas de interfaz + 9 del renderer aprobadas; 0 fallos | [Instrumentación PAX](../../app/build/reports/qa-2026-11-10/pax-instrumentation.log) |
| Emulador Pixel 7, Android 16/API 36 | 41 aprobadas; 0 fallos u omisiones | [Instrumentación emulador](../../app/build/reports/qa-2026-11-10/emulator-instrumentation.log) |
| Diagnóstico explícito del PAX real | 1 aprobado; impresora READY, batería 80 %, servicio 99 ACTIVE | [Diagnóstico](../../app/build/reports/qa-2026-11-10/pax-live-inspection.log) |
| Lint `standardDebug` | 0 errores, 25 advertencias | [Informe](../../app/build/reports/lint-results-standardDebug.html) |
| Lint `paxDebug` | 0 errores, 26 advertencias | [Informe](../../app/build/reports/lint-results-paxDebug.html) |
| Lint `paxRelease` | 0 errores, 26 advertencias | [Informe](../../app/build/reports/lint-results-paxRelease.html) |
| Compilación | `standardDebug`, `paxDebug`, ambos APK de tests y `paxRelease` correctos | [Registro](../../app/build/reports/qa-2026-11-10/build-unit.log) |

El runner del PAX informa `OK (51 tests)`: son **50 aprobadas y una omitida por precondición**, `PhaseTwoLiveInspectionTest`, que exige activación explícita. Luego se ejecutó esa prueba por separado con `phase2LiveInspection=true`. Las 41 pruebas del emulador repiten escenarios de interfaz del PAX; no representan 41 funciones distintas adicionales. [Resumen en JSON](../../app/build/reports/qa-2026-11-10/summary.json).

Las advertencias de lint corresponden a versiones de herramientas/dependencias, compatibilidad de ABI ChromeOS, recursos/etiqueta y recomendaciones de vectores/KTX. No se actualizaron dependencias durante esta revisión.

### Regresiones de mayor riesgo

La recuperación con máximo inválido se reprodujo antes de corregirla: fallaron exactamente dos de las 72 pruebas del coordinador. Tras separar identidad y política de cobro nuevo, las 72 pasaron. Las nuevas regresiones cubren Venta y Recarga aceptadas, reinicio del coordinador, máximos negativos o mayores que `Int.MAX_VALUE`, rechazo de otro servidor/serie/servicio/token y ausencia de un segundo POST financiero. También verifican que preparar o ejecutar cobros nuevos siga rechazando máximos inválidos. [Antes](../../app/build/reports/qa-2026-11-10/recovery-before.log), [después](../../app/build/reports/qa-2026-11-10/recovery-after.log).

La navegación aislada cubre permisos revocados, perfil desconocido, Mantenimiento, bloqueo, suspensión, estados inciertos y destinos antiguos restaurados. La interfaz verifica retiro de tarjeta con limpieza del importe, conservación de evidencia trunca, estabilidad del cierre, restricciones de batería, permisos independientes, cierre de Mantenimiento sin montos y legibilidad con fuente ampliada.

Las nuevas pruebas del diálogo verifican la ausencia de la fila duplicada, el tamaño renderizado del monto respecto a «Volver», cancelación conservando el importe y una sola llamada al confirmar. Las del menú comprueban orden espacial y acciones correctas, incluso con Recarga deshabilitada.

## Instalación y conservación de datos

Se actualizó exclusivamente la variante `paxDebug` mediante `adb install -r`. El SHA-256 del `base.apk` instalado coincide con el del APK local. Antes del desbloqueo, los tres registros cifrados de sesión, transacción e impresión conservaron exactamente los mismos hashes que antes de actualizar y ejecutar los tests: [antes](../../app/build/reports/qa-2026-11-10/before-update-store-hashes.txt), [después](../../app/build/reports/qa-2026-11-10/after-update-store-hashes.txt).

El diagnóstico conservó Operador 5000, servicio 99, parámetros WS 5 minutos/20 %/10 % y el journal preparado de Venta que ya existía. Se desbloqueó la aplicación y se verificó visualmente el menú de ese mismo servicio. [Captura final](../../app/build/reports/qa-2026-11-10/evidence/06-home-restored.png). No se ejecutaron cobros reales ni impresiones en esta ronda. Los tests de interfaz usan colaboradores y datos aislados.

El paquete auxiliar `com.novvan.pos.test` se retiró del PAX al terminar. El emulador dedicado se cerró sin guardar su imagen. Firmware observado: `PayDroid_10.0.0_Sagittarius_V11.1.36_20250509`.

## Artefactos

| Artefacto | SHA-256 |
| --- | --- |
| [PAX debug instalado](../../app/build/outputs/apk/pax/debug/app-pax-debug.apk) | `F891A2E4D3A090FC04E5C65B5E191DFB6D966E6BCF02C514BACAE308CC0F94C5` |
| [PAX release sin firma](../../app/build/outputs/apk/pax/release/app-pax-release-unsigned.apk) | `5A22456BD04ACF1504A57812B6FCF00C245C78CEF9029CB3F58E1A026CD337EB` |

Se comprobó `debuggable=false` en el manifiesto release y la configuración generada con demo desactivada y serial de prueba vacío. La inspección DEX no encontró clases de pruebas/QA de la aplicación. Incluye ABI `armeabi-v7a` y `arm64-v8a`, mínimo API 29 y target API 37. [Metadatos](../../app/build/reports/qa-2026-11-10/release-badging.txt), [debuggable](../../app/build/reports/qa-2026-11-10/release-debuggable.txt), [DEX](../../app/build/reports/qa-2026-11-10/release-dex-packages.txt).

`apksigner` verificó la firma del APK debug; confirmó que release carece de firma. El APK release se compiló y analizó, **no se instaló ni se validó funcionalmente como release**. El debug instalado conserva la opción de demostración de Venta con saldo solicitada anteriormente; release la fuerza a `false`.

## Condiciones pendientes para liberación

| Condición | Estado y siguiente validación |
| --- | --- |
| Firma y autorización comercial | Falta certificado de distribución autorizado y prueba del APK release firmado/optimizado en el PAX, incluida actualización conservando registros. La captura física muestra la marca «DEBUG only / Not for COMMERCIAL»; corresponde validar la autorización del entorno con el proveedor. |
| Transporte del WS | El ambiente configurado usa HTTP y release actualmente admite esa excepción. Se requiere habilitar/configurar HTTPS y validar certificados antes de transportar credenciales y tokens en producción. |
| Reglas externas de fase 2 | Continúan los pendientes del [QA físico previo](../qa-2026-11-09/informe.md): fixture real para equipo bloqueado/no autorizado, contraste de límites recibidos con S/ 100 general/S/ 50 preferencial y acceso completo a Ajustes PAX. No se modificó la lista del terminal operativo. |
| Persistencia ante interrupciones físicas | Se probaron codecs, fallos de persistencia simulados y conservación durante esta actualización debug. Falta una campaña aislada de AtomicFile/Keystore con `.bak`, `.new`, pérdida de clave y corte de energía durante escritura; nunca sobre el servicio operativo. |

Las operaciones reales, batería simulada del sistema, falta de papel, reimpresiones y arranque automático aceptados el 9 de noviembre permanecen documentados en el informe previo. Esta ronda no vuelve a presentar esas evidencias históricas como pruebas nuevas. GPS, portal de gestión y estrés masivo corresponden a etapas posteriores según el alcance recibido.
