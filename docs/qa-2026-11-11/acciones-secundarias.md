# Jerarquía del pie del menú — 11/11/2026

**Esta variante compacta fue descartada después de que el usuario compartiera el diseño original aprobado.** Se restauraron las dos acciones contiguas de Operador/Supervisor con alineación izquierda y medidas originales en `ServiceAction(grouped=true)`. El cierre único de Mantenimiento conserva su ajuste independiente. Validación posterior: [build](../../app/build/reports/qa-2026-11-11/original-actions/build.log), [pruebas](../../app/build/reports/qa-2026-11-11/original-actions/ui-tests.log), [captura restaurada](../../app/build/reports/qa-2026-11-11/original-actions/evidence/operator-restored.png). Lo siguiente documenta la iteración anterior y su APK, no el estado vigente.

El usuario indicó que el cambio del botón de Mantenimiento había dado demasiado peso visual a las dos acciones inferiores de Operador. Se ajustó sólo la variante agrupada de `ServiceAction`, compartida con Supervisor.

Herramientas y Cerrar servicio tienen menor padding vertical, esquinas de 10 dp, separación de 8 dp y etiqueta de 12 sp con peso medio. Esto recupera una jerarquía cercana al pie anterior: Recarga y Venta son las operaciones principales. El componente Material mantiene el área táctil mínima aunque el contorno visible sea más compacto; la letra crece con la configuración de Android.

La variante de acción única de Mantenimiento conserva el cierre centrado, a ancho completo y con mínimo visible de 48 dp. Ambas variantes siguen usando el mismo componente y callback, según las capacidades del perfil.

Validación final: **6 pruebas de interfaz aprobadas** en el PAX, cubriendo el menú con letra normal y al doble, acciones independientes y Mantenimiento con ambos estados del flag Consulta. Build/Lint correctos. Instalación con `-r`, conservando Operador 5000 y servicio 109 abierto; no se realizaron movimientos financieros ni cierre.

[Build final](../../app/build/reports/qa-2026-11-11/compact-actions/build-final.log) · [Pruebas finales](../../app/build/reports/qa-2026-11-11/compact-actions/ui-tests-final.log).

[Antes](../../app/build/reports/qa-2026-11-11/compact-actions/evidence/operator-before.png) · [Captura final](../../app/build/reports/qa-2026-11-11/compact-actions/evidence/operator-final.png).

APK PAX debug instalado, SHA-256: `11AF1619C2AB8357C4562B8E45959F5C035859D1B4178CCEC421D7858D2B5167`.
