# Corrección: iniciar después de un servicio cerrado

Al iniciar la aplicación, `SessionViewModel.recover` restauraba el estado `CLOSED` y consultaba su declaración. Esto mostraba otra vez el resultado y la opción de reimpresión; con el marcador de impresión pendiente también podía intentar imprimirlo.

Ahora un cierre confirmado restaura directamente el **login**, sin consultar su ticket ni imprimir. El registro cifrado se conserva. Una nueva entrada desde el launcher, con el proceso todavía abierto, también deja atrás el resultado anterior. Durante la restauración se mantiene la pantalla de carga para evitar que aparezca brevemente el cierre antiguo.

El cierre que se acaba de realizar sigue mostrando su resultado y las acciones de reimpresión y vuelta al acceso. Los servicios activos mantienen su recuperación/bloqueo; las aperturas o cierres inciertos conservan sus restricciones. Se sigue exigiendo un cierre confirmado y guardado antes de permitir una nueva apertura.

## Verificación

- **375 unitarias aprobadas**, sin fallos ni errores. Se cubren todos los perfiles, impresión pendiente, WS no disponible, nuevo login posterior, reapertura desde el launcher y conservación de servicios activos/inciertos. [Registro](../../app/build/reports/qa-2026-11-10/closed-startup/build-unit.log).
- **50 pruebas instrumentadas aprobadas en el PAX**, sin fallos. El runner presenta 51 casos incluyendo un diagnóstico omitido por activación explícita. Se comprobó la transición carga → login con el journal demorado, sin mostrar el cierre antiguo, y el resultado inmediato del cierre antes de una nueva entrada. [Registro](../../app/build/reports/qa-2026-11-10/closed-startup/pax-instrumentation.log).
- `lintPaxDebug`: **0 errores y 26 advertencias**. [Registro](../../app/build/reports/qa-2026-11-10/closed-startup/lint.log).
- Diagnóstico real explícito: servicio **99 ACTIVE**, impresora READY. Se instaló con `adb install -r`, se probó un arranque frío y una nueva entrada al launcher conservando ese servicio. Se retiró el APK auxiliar de pruebas. No se cerró el servicio operativo, ni se hicieron cobros o impresiones; los escenarios de servicio cerrado usaron datos aislados. [Diagnóstico](../../app/build/reports/qa-2026-11-10/closed-startup/pax-live-inspection.log), [arranque real](../../app/build/reports/qa-2026-11-10/closed-startup/evidence/01-cold-start.png).

SHA-256 del APK PAX debug instalado, comprobado también en el equipo:

`BD4A5F3ECC2294FE74B3866087CBCE86A57530CCF96F90F8DC092FF66902FD22`

[Resumen verificable](../../app/build/reports/qa-2026-11-10/closed-startup/summary.json). Este APK sustituye al debug identificado en el informe anterior. La compilación release de aquella ronda corresponde a la revisión previa y no incluye esta corrección.
