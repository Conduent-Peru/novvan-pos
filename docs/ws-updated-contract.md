# Contrato Android y WS actualizado

Revisión del código entregado de `wstxpposretailer` y de `Recargas_POS_RET_Documento_Fase2.docx`, versión 2.0 del 05/11/2026. La aplicación usa los nombres de campo implementados por el controlador REST cuando difieren del documento y aplica las precisiones de alcance acordadas por correo.

## Inicio y recuperación de sesión

`api/WSLogin/POSLogin` mantiene los argumentos `pSerialCodePOS`, `pCodigoAgente`, `pClaveAgente` y `pEmplazamientoPOS`. La respuesta incorpora `POS_UserRole` y `POS_Params`.

| Rol recibido | Controles vigentes en Android |
| --- | --- |
| 100 | Agente: venta, recarga y declaración del servicio actual. |
| 200 | Coordinador: venta, recarga y consulta de servicios del emplazamiento correspondiente. |
| 300 | Mantenimiento: acceso al sistema del equipo, cierre propio y Consulta si `USER_CONSULTA=1`; sin venta, recarga, Herramientas ni historial. |

Los permisos se obtienen de `POS_UserRole`; los códigos de agente usados en pruebas no determinan el rol. El documento permite al agente ver su declaración actual, aunque el correo de pruebas describe al operador como «Sólo recarga».

Se confirmó aplicar venta y recarga al Operador. Por la precisión del 10/11/2026, «Servicios de hoy» cuenta y lista los servicios **cerrados hoy por fecha de cierre en Lima**, excluyendo el abierto. Incluye un servicio iniciado ayer si terminó hoy. El servicio abierto se consulta por separado, aunque empezara el día anterior; no se cierra automáticamente a medianoche. La consulta diaria fuerza un día en el WS; al seleccionar e imprimir vuelve a validar fecha e identidad. Supervisor conserva su historial más amplio. Mantenimiento no tiene historial ni funciones financieras. Los códigos de agente, como 5000, no sustituyen al rol del WS. Backend debe aplicar las mismas restricciones de autorización.

`api/WSLogin/POSTokenRecovery` recibe `pTokenPOS` y `pSerialCodePOS`. La revisión del documento `Recargas_POS_RET_Documento_Fase2` del 13/11/2026 incorpora `-704` (equipo no autorizado, token no recuperable) y `-705` (equipo bloqueado, token no recuperable), además de `-710` (token no válido) y `-999` (error interno). La respuesta de recuperación contiene el emplazamiento, agente, servicio y fecha de inicio; no devuelve rol ni parámetros. Es necesario conservar esa configuración junto con la sesión autenticada para recuperarla.

Al restaurar una sesión activa y al regresar del segundo plano, Android consulta primero `POSTokenRecovery` y después reconecta el equipo. Si falta el token local o Recovery devuelve `-704`, `-705` o `-710`, conserva primero la evidencia de operaciones de tarjeta interrumpidas, imprime un tiquet local «SERVICIO INVÁLIDO» y vuelve al login sin reconectar el token rechazado. Si falla la red o Recovery devuelve `-999`, mantiene la sesión para reintentar su recuperación. Nunca abre otro servicio automáticamente.

Por indicación del usuario del 13/11/2026, Login también imprime «SERVICIO INVÁLIDO» y vuelve al acceso cuando recibe una respuesta de rechazo sin token, o una respuesta exitosa sin `POSToken` utilizable. Esto incluye los rechazos de credenciales y de autorización del equipo. Un error de transporte o una respuesta que no puede interpretarse conserva la apertura incierta: no demuestra revocación ni genera el tiquet automáticamente.

El tiquet de incidencia contiene el encabezado «SERVICIO INVÁLIDO», fecha, serie, agente, emplazamiento, servicio e inicio cuando se conocen. Por el ajuste solicitado el 13/11/2026, se omiten del papel el origen, código WS, motivo, instrucciones de volver al login y la nota de cierre. No contiene token, contraseña, importes ni una declaración de cierre. Su identificador se persiste antes de imprimir; el registro cifrado de impresión evita duplicados automáticos tras reiniciar. Un fallo de impresora permite volver al login con un aviso. Si no se puede conservar la evidencia de una operación interrumpida o guardar la incidencia, el acceso permanece bloqueado para reintentar la recuperación.

Un cierre pendiente también consulta `POSTokenRecovery`, sin volver a enviar `POSLogoff` ni reconectar el token. Si Recovery confirma que el token no es recuperable (`-704`, `-705`, `-710`), o falta el token local, se imprime la incidencia y vuelve al login. Si el token continúa válido, una declaración cerrada por sí sola no confirma la revocación: se conserva `CLOSING` para verificar el cierre completo. La incidencia de un token inválido no se presenta como declaración de cierre.

El bloqueo conserva agente, servicio y token. Sólo solicita la contraseña y valida un verificador PBKDF2 con sal aleatoria, almacenado dentro del mismo sobre cifrado por Android Keystore. Antes de desbloquear verifica nuevamente el token con el WS. La aplicación no guarda la contraseña ni usa `POSLogin` para desbloquear. Cinco claves incorrectas imponen una espera de 30 segundos. El contador de intentos y el fin de la espera se conservan cifrados al reiniciar; si falla su guardado no se evalúa otro intento hasta persistirlo. Un desbloqueo correcto los reinicia. La fecha de la última interacción se guarda al pasar a segundo plano; el tiempo transcurrido se considera al recuperar la sesión.

Una sesión guardada por una versión anterior no tiene rol ni verificador. Se recupera con perfil desconocido, sin permisos financieros, de Herramientas, historial o configuración. Para obtener el perfil y habilitar el bloqueo por contraseña debe cerrarse ese servicio e iniciarse uno nuevo con la versión actual; Recovery no suministra estos datos y `POSLogin` abre un servicio nuevo.

La autorización por número de serie se realiza dentro de `POSLogin`: `-704` indica equipo no autorizado/lista blanca y `-705` equipo bloqueado/lista negra. Un rechazo explícito sin token sigue el flujo de incidencia y devuelve al login, incluso si el intento anterior había quedado incierto. Las respuestas de red perdidas conservan su marcador para poder resolver la apertura.

El mensaje de rechazo toma primero `desc_estado` del WS; si no contiene texto utiliza `ERR_EQUIPO_NOAUTH` o `ERR_EQUIPO_BLOQ` recibidos en la respuesta o conservados en la sesión anterior. Añade la serie real y las instrucciones locales para solicitar el registro o revisar el bloqueo. No inventa un teléfono de soporte. En el controlador entregado los errores sólo incluyen `estado_ws` y `desc_estado`, sin `POS_Params`, de modo que el texto configurado puede no estar disponible en la primera apertura.

No se ha publicado un endpoint de validación por serie antes del login ni una API de gestión de listas. Android no abre servicios ficticios para validar el terminal. La exclusividad de un emplazamiento vigente por equipo y la aplicación de bloqueos a tokens ya activos corresponden al WS; los paquetes Oracle que contienen esas reglas no forman parte de la entrega revisada.

## Parámetros y límites

Cada elemento de `POS_Params` contiene `no_parametro`, `nombre_parametro`, `valor_parametro` e `info_parametro`. Android identifica los parámetros por nombre, sin depender del orden ni del número: el ejemplo del manual muestra `no_parametro: 100`, pero el controlador asigna `k + 1` a cada fila.

| Parámetro publicado | Aplicación Android |
| --- | --- |
| `TIMEOUT_LOGIN` | Minutos de inactividad por perfil, entre 5 y 60. Un valor válido del WS tiene prioridad. |
| `BATTERY_ALARM` | Porcentaje de aviso de batería baja; predeterminado 20. |
| `BATERRY_BLOCK` | Porcentaje que bloquea nuevas ventas y recargas; predeterminado 10. Se conserva la grafía del contrato. |
| `USER_RELOAD` | `1` permite Recarga y `0` la deniega dentro de las capacidades del perfil. |
| `USER_LOAD` | `1` permite Venta y `0` la deniega dentro de las capacidades del perfil. |
| `USER_CONSULTA` | `1` permite la consulta autónoma de saldo y `0` la deniega. No prohíbe la lectura interna que necesita una Venta o Recarga autorizada. |
| `USER_USE_ANDROID` | `1` habilita acceso a Android y `0` lo bloquea, con sesión activa/suspendida desbloqueada y perfil conocido. |
| `USER_USE_BUTTONS` | `1` habilita las funciones completas de botones físicos; `0` conserva subir/bajar sin panel y encendido corto de pantalla. Independiente de Android y de los permisos financieros. |
| `ERR_EQUIPO_NOAUTH` | Mensaje para equipo no autorizado o ausente de lista blanca. |
| `ERR_EQUIPO_BLOQ` | Mensaje para equipo bloqueado en lista negra. |

Si `TIMEOUT_LOGIN` llega vacío, inválido o fuera de 5 a 60 minutos, Android usa 60 para Mantenimiento y 30 para los demás perfiles. Si el WS envía `30` a Mantenimiento se aplicarán 30; para establecer una hora debe devolver `60` según el perfil autenticado. No se añadió un identificador de parámetro WS por perfil.

Los porcentajes se validan entre 0 y 100 y el bloqueo no puede superar el aviso. Una configuración incoherente conserva los valores predeterminados de 20/10. El aviso y el bloqueo se aplican al alcanzar el umbral o bajar de él. Mantenimiento recibe sólo el aviso; su prohibición financiera procede del rol. Conectar el cargador no omite el umbral mientras el nivel siga bajo. Las restricciones se verifican también antes del POST financiero; una caída de batería posterior no interrumpe la confirmación o recuperación de una operación ya enviada.

Los permisos de tarjeta son independientes. Por la autorización adicional del 10/11/2026, Mantenimiento puede consultar saldo con `USER_CONSULTA=1`, sin adquirir permisos financieros. Un `1` no habilita operaciones financieras para Mantenimiento ni acciones de tarjeta para un rol desconocido. En una nueva apertura, la ausencia de `USER_CONSULTA` conserva la compatibilidad de Operador/Supervisor y deniega Consulta a Mantenimiento; un valor explícito distinto de `0` o `1` no concede el permiso. Los parámetros quedan guardados con la sesión porque Recovery no devuelve una actualización. El cambio de flags en backend se aplica al recibirlos en una nueva apertura, no al recuperar silenciosamente el servicio vigente.

Los permisos de sistema se toman de `USER_USE_ANDROID` y `USER_USE_BUTTONS`, no de una lista fija de roles. Sólo el valor `1` concede el permiso; valores ausentes, vacíos o inválidos lo deniegan incluso a Mantenimiento. Las sesiones antiguas que no guardaron esos campos quedan restringidas hasta recibirlos en un nuevo login. Recovery no devuelve parámetros y no se abre ni cierra un servicio para actualizarlos.

`GetCardInfo` mantiene `MinReloadAmount` y `MaxReloadAmount` en céntimos como límites de tarjeta. `MaxReloadAmount = 0` es válido y significa que no queda importe disponible para recargar según el límite configurado; puede ser menor que un `MinReloadAmount` positivo. La lectura conserva saldo y datos verificados, muestra «Recarga no disponible» e impide ingresar o confirmar importes. Cero no se sustituye por un máximo predeterminado ni por un cupo ilimitado. Los máximos negativos, ausentes o fuera de rango siguen siendo inválidos. El alcance acordado excluye un cupo mínimo/máximo adicional por usuario, equipo o consorcio en esta etapa; la referencia de negocio de S/ 100 general y S/ 50 preferencial debe reflejarse en los datos de SRET, sin deducir perfiles por su texto en Android. No existe un endpoint de saldo operativo o cupo disponible.

Para conservar compatibilidad con configuraciones anteriores, Android admite como convención legacy `MAX_RELOAD_AMOUNT_100`, `MAX_RELOAD_AMOUNT_200`, `MAX_RELOAD_AMOUNT_300` y `MAX_RELOAD_AMOUNT`, expresados en soles; si existen aplica el menor de ese máximo y el de tarjeta. Estos nombres no son parámetros oficiales de fase 2 ni implementan un cupo nuevo. También se conserva `TICKET_FONT_SIZE` entre 12 y 36 píxeles, con 18 inicial, como convención local no publicada por el WS. El formato financiero procede de `POSGetTicketFormat`; las reimpresiones conservan texto y tamaño originales. No se envían campos financieros nuevos.

## Formatos de ticket y mensajes

La actualización del 30/10/2026 del documento y de `POSTokenServiceQuery` exige `pTokenPOS` en `POSGetListTicketService`, además de `pNumEmplazamiento` y `pNoDiasBusqueda`. Android envía el token del servicio autenticado tanto al consultar historial como al contar servicios de hoy. El WS utiliza ese token para aplicar su alcance por perfil; la app conserva sus controles de permisos y fecha. Los errores de Herramientas/historial se muestran en su pantalla y no se trasladan al inicio, bloqueo o login.

**Hallazgo real del 10/11/2026 pendiente en WS/Oracle:** con Supervisor 5100, `pNoDiasBusqueda=1` devolvió 100–103 y omitió el servicio 99, iniciado `20261109190047` y cerrado `20261110095940`; con 20 días sí lo devolvió. La búsqueda diaria debe incluir los cerrados hoy por `FechaFinServicio`, aunque su apertura sea anterior. El filtro Android no puede recuperar filas ausentes. El procedimiento `PKG_TXP_POS.TXP_GETSERVICIOS_EMPLAZAMIENTO` no está incluido en los archivos entregados; no se modificó Oracle ni se amplió arbitrariamente el alcance del Operador. El contador diario requiere esta corrección antes de su aceptación integral.

Actualización: el usuario proporcionó el body del paquete en el chat. Confirma que la rama de Operador ignora los días y filtra por apertura de hoy. Las pruebas reales con 1/20/365 días devolvieron el mismo conjunto incompleto. Se preparó [la función de reemplazo](phase-2-validation/TXP_GETSERVICIOS_EMPLAZAMIENTO.sql) y [el informe de reproducción](qa-2026-11-10/contador-cierres.md). Android mantiene la consulta diaria y el filtro común por cierre; la corrección de Oracle está preparada pero aún no aplicada al WS real.

`api/WSLogin/POSGetTicketFormat` recibe **`pTicketFormato`** en el código WS. El documento muestra `pTipoTicket`; no coincide con el modelo del controlador. Los valores implementados son `0` para venta o recarga y `1` para declaración de servicio. La respuesta contiene `estado_ws`, `no_lineas_ticket` y `formatoTicket`, una lista ordenada de líneas. Android conserva el contenido de las líneas para que la impresión interprete sus marcadores y estilos.

El cierre de Mantenimiento sigue exigiendo `POSLogoff` aceptado y una declaración final confirmada del propio servicio; un preview no se imprime como cierre. Android genera un formato local específico con equipo, emplazamiento, usuario, servicio, apertura y cierre, sin operaciones, montos ni totales. No consulta la plantilla financiera ni envía un nuevo código de formato al WS. El texto y tamaño se guardan antes de imprimir, con identidad propia; se conservan al reiniciar y al reimprimir, incluso desde Supervisor si ese registro local sigue disponible.

`POSTicketService` no informa rol ni tipo del servicio. Para identificar un cierre de mantenimiento histórico desde otro equipo o sin su registro local, backend debe añadir ese dato al contrato. Si la plantilla se administrará remotamente también debe definir su código y formato; Android no puede inferir el rol del servicio a partir de un total cero.

Las respuestas de Login y Equipo pueden incorporar `desc_estado`; RetailerMF utiliza `desc_status`. Android admite ambos nombres en las respuestas de tarjeta. Los errores de operación de tarjeta conservan el contexto «El servidor no confirmó la operación (descripción del WS).», sin añadir el código numérico. Si la descripción está vacía o no llega, utiliza una explicación local sin códigos, incluida la respuesta de error interno. Un error financiero conserva la intención de la operación y nunca provoca que el POST de venta o recarga se reenvíe automáticamente.

## Observaciones del código WS entregado como referencia

Estas diferencias corresponden a los archivos locales entregados y no certifican el estado del servidor publicado. Las comprobaciones anteriores se conservan en [el informe de QA](qa-2026-10-31/informe.md); no certifican la nueva integración. Android es el único proyecto modificado.

- El bucle actual de `LoginPOSController.POSLogin` lee correctamente `dtParametrosPOS.Rows[k]` para nombre, valor e información; el defecto anterior de repetir `Rows[0]` ya no aparece en esta entrega. `no_parametro` continúa siendo el índice `k + 1`, por lo que Android usa los nombres publicados.
- En `LoginPOSController.POSTokenRecovery`, la fecha utiliza `yyyyMMddHHmiss`. Debe utilizar `yyyyMMddHHmmss` para devolver minutos y segundos de forma consistente con el resto del contrato.
- `POSReconnect` recibe únicamente token y serial. No existe un método que valide la contraseña sin abrir un servicio nuevo. El desbloqueo con contraseña requiere conservar un verificador local seguro del acceso anterior o incorporar posteriormente un endpoint de validación.
- `RetailerMFController` devuelve las descripciones de tarjeta en `desc_status`. La consulta de sólo lectura al servidor publicado del 03/11/2026 confirmó ese nombre: `GetCardKeys` con un token sintético inválido respondió `status_ws: -710` y `desc_status: "Token no existe"`. Se conserva compatibilidad con `desc_estado` y con respuestas sin descripción.
- Los ejemplos del documento para los endpoints de equipo muestran `pPOSSN`; el modelo WS implementado exige `pSerialCodePOS`, que es el campo enviado por Android.
- `POSKeepAlive` declara la serie Oracle como `Decimal`, a diferencia de `Varchar2` en los otros métodos; debe verificarse con series alfanuméricas. KeepAlive, Suspend y Reconnect no leen un código de rechazo del procedimiento y responden `status_ws: 0` si éste termina sin excepción.
- `POSStatsNotify` asigna el tamaño de `pToken` pero no su valor. Además, `GetCardInfo` ya llama a `TokenPOSNotifyRead` para contabilizar lecturas correctas o erróneas. Backend debe corregir la atribución del token y verificar que la notificación separada no duplique lecturas.
- RetailerMF no comprueba explícitamente las banderas `USER_RELOAD`, `USER_LOAD` ni `USER_CONSULTA` en C#. Debe verificarse su aplicación en Oracle/SRET con cada permiso, además de los controles Android.
- `LoadCard` conserva un mínimo explícito de 50 céntimos. La exclusión de cupos adicionales de esta etapa no elimina las validaciones de tarjeta existentes.

Estas observaciones se documentan para conciliar el contrato; no se modificó el proyecto del WS ni la base de datos.
