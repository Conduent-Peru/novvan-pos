# Integración REST

El cliente `PosRestClient` usa Retrofit, OkHttp y Kotlin Serialization. `pos.base.url` configura la raíz del servicio; las credenciales y direcciones del ambiente se mantienen fuera del repositorio.

## Rutas

Son 19 rutas: siete de sesión, cinco de equipo y siete de tarjeta.

| Grupo | Método | Ruta relativa |
| --- | --- | --- |
| Sesión | POST | `api/WSLogin/POSLogin` |
| Sesión | POST | `api/WSLogin/POSResolvePendingOpening` |
| Sesión | POST | `api/WSLogin/POSLogoff` |
| Sesión | POST | `api/WSLogin/POSGetListTicketService` |
| Sesión | POST | `api/WSLogin/POSTicketService` |
| Sesión | POST | `api/WSLogin/POSTokenRecovery` |
| Sesión | POST | `api/WSLogin/POSGetTicketFormat` |
| Equipo | POST | `api/POSEquipo/POSKeepAlive` |
| Equipo | POST | `api/POSEquipo/POSSuspend` |
| Equipo | POST | `api/POSEquipo/POSReconnect` |
| Equipo | POST | `api/POSEquipo/POSGetStatsCard` |
| Equipo | POST | `api/POSEquipo/POSStatsNotify` |
| Tarjeta | GET | `api/RetailerMF/GetVersion` |
| Tarjeta | POST | `api/RetailerMF/GetCardKeys` |
| Tarjeta | POST | `api/RetailerMF/GetCardInfo` |
| Tarjeta | POST | `api/RetailerMF/LoadCard` |
| Tarjeta | POST | `api/RetailerMF/ReloadCard` |
| Tarjeta | POST | `api/RetailerMF/GetReloadTerminated` |
| Tarjeta | POST | `api/RetailerMF/VerifyClaimID` |

El cliente acepta la raíz del servicio o la URL completa de `POSLogin`. Rechaza URLs con credenciales, parámetros o fragmentos. No sigue redirecciones ni reintenta automáticamente las solicitudes.

## Sesión

La apertura guarda un marcador antes del POST y conserva el token antes de habilitar el servicio. La recuperación verifica servidor, serial, agente, emplazamiento y servicio guardados. No adopta otro serial ni recupera un token desconocido.

El marcador nuevo incluye `pOpeningAttemptId`, un UUID persistido antes de `POSLogin`. Al ingresar otro usuario, `POSResolvePendingOpening` valida sus credenciales y comprueba la serie y el intento en el mismo ambiente. El WS confirma con `estado_ws=0`, `sin_servicio_abierto=true` y los mismos valores de `pSerialCodePOS` y `pOpeningAttemptId`. Solo entonces se elimina el marcador. El usuario debe pulsar **Apertura de servicio** para iniciar una sesión nueva.

La verificación requiere la tabla `POS_OPENING_ATTEMPT`. El WS conserva la resolución por intento para rechazar solicitudes que lleguen después de confirmarla. Si hay una reserva, un servicio abierto, una transacción local pendiente o falla la verificación, se conserva el marcador. Las aperturas guardadas por versiones anteriores carecen del identificador y requieren conciliación por soporte.

Cada respuesta evalúa su campo de estado: `estado_login`, `estado_logoff`, `estado_ws` o `status_ws`. Los errores de login/logoff pueden utilizar `estado_ws`; los serializadores rechazan estados ausentes o contradictorios. Un HTTP 200 por sí solo no confirma una operación.

El contrato actualizado incorpora rol, parámetros y descripción de errores. Consulta [los campos y diferencias del WS](ws-updated-contract.md) y [el aprovisionamiento del terminal](terminal-provisioning.md). Recovery con `-704`, `-705`, `-710` o sin token en el registro local devuelve al login tras conservar la evidencia pendiente. Un rechazo de login o una recuperación inválida se informa en pantalla. Una falla de red mantiene la sesión recuperable o la apertura incierta.

### Parámetros de fase 2

`POSLogin` devuelve `POS_UserRole` y la matriz `POS_Params`, con `no_parametro`, `nombre_parametro`, `valor_parametro` e `info_parametro`. Los roles publicados son `100` agente, `200` coordinador y `300` mantenimiento. El acceso al sistema y a los botones físicos procede de los flags publicados; los permisos financieros conservan las capacidades de cada rol.

La integración identifica los parámetros por `nombre_parametro`. En el ejemplo del manual `no_parametro` es un identificador; en el controlador entregado se asigna `k + 1`, por lo que ese número no es una clave estable.

| Nombre del WS | Significado | Valor predeterminado |
| --- | --- | --- |
| `TIMEOUT_LOGIN` | Minutos sin interacción antes de pedir de nuevo la contraseña; diferenciado por perfil | 60 para Mantenimiento y 30 para otros perfiles si no se recibe un valor válido |
| `BATTERY_ALARM` | Porcentaje que genera aviso de batería baja | 20 |
| `BATERRY_BLOCK` | Porcentaje que impide iniciar ventas y recargas; se conserva la grafía del manual | 10 |
| `USER_RELOAD` | Permiso para Recarga, `1` habilita y `0` deshabilita | Según las capacidades del perfil cuando el parámetro está ausente |
| `USER_LOAD` | Permiso para Venta, `1` habilita y `0` deshabilita | Según las capacidades del perfil cuando el parámetro está ausente |
| `USER_CONSULTA` | Permiso para consulta de saldo, `1` habilita y `0` deshabilita | Según las capacidades del perfil cuando el parámetro está ausente |
| `USER_USE_ANDROID` | Acceso al sistema operativo, `1` habilita y `0` deshabilita | Denegado si falta o es inválido |
| `USER_USE_BUTTONS` | Acceso completo a botones físicos; sin él se permite volumen sin panel y encendido corto de pantalla | Sin acceso completo si falta o es inválido |
| `ERR_EQUIPO_NOAUTH` | Texto configurado para equipo no autorizado | No se inventa un contacto de soporte |
| `ERR_EQUIPO_BLOQ` | Texto configurado para equipo bloqueado | Mensaje de bloqueo del servicio |

Android y botones son permisos independientes, requieren un perfil conocido y una sesión activa/suspendida sin bloqueo. Un nombre de rol no omite un `0` del servidor. Los permisos de tarjetas restringen las capacidades del rol; no convierten un rol desconocido ni Mantenimiento en operador. Los parámetros se guardan con la sesión, porque `POSTokenRecovery` no devuelve `POS_UserRole` ni `POS_Params`. No se abre otro servicio para refrescarlos. Los topes de recarga por tarjeta continúan procediendo de `GetCardInfo`, en céntimos; el contrato de fase 2 no publica cupo ni saldo operativo por consorcio, usuario o equipo.

### Autorización del terminal

`POSLogin` recibe `pSerialCodePOS` y distingue estos rechazos de negocio, con HTTP 200:

```json
{
  "estado_ws": -704,
  "desc_estado": "<DESCRIPCION_DEL_WS>"
}
```

`-704` indica que la serie no está autorizada en lista blanca; `-705` indica equipo bloqueado. El controlador devuelve `desc_estado` desde `PKG_TXP_POS.TXP_GETERRCODE`. No incluye `POS_Params` en el rechazo, por lo que los textos `ERR_EQUIPO_*` del login exitoso no resuelven la primera autorización de un equipo sin registrar. Las instrucciones y el contacto de soporte deben recibirse en la descripción del error o en un nuevo contrato publicado por backend.

No hay un endpoint de autorización por serie previo al login en las fuentes entregadas. El cliente usa el serial real en la apertura y en la recuperación de la sesión, sin realizar aperturas ficticias para consultar la lista. El WS es responsable de mantener una sola asignación vigente del equipo y de aplicar lista negra también a sesiones y operaciones ya existentes.

El cierre persiste su intención antes del envío y solo pasa a `CLOSED` con `estado_logoff: 0`. Fallar la consulta posterior de declaración conserva el cierre confirmado y permite consultar nuevamente el tiquet. Ante un cierre incierto se mantiene el token y no se abre otro servicio automáticamente.

## Estadísticas y declaraciones

`POSStatsNotify` recibe `pTokenPOS` y `pReadStat`: **1** para lectura correcta y **0** para fallida. Se notifica una vez por consulta inicial de tarjeta en Recarga/Venta. Las comprobaciones de presencia y las relecturas de ejecución no duplican el contador. Los fallos de red al pedir claves no se atribuyen a una tarjeta ilegible. Un fallo de notificación no repite el cobro ni descarta una consulta válida.

`POSGetStatsCard` recibe solo `pTokenPOS` y devuelve `status_ws`, `tarjetas_leidas`, `tarjetas_ilegibles` y `numero_transacciones`. El último campo cuenta las transacciones válidas del servicio actual y se muestra como «Transacciones» debajo de «Servicios de hoy». Herramientas lo consulta automáticamente al entrar, sin botón de actualización manual. El nuevo campo es opcional para tolerar respuestas anteriores; si está ausente se muestra `—`, y si vale cero se muestra `0`. Los contadores negativos o respuestas rechazadas no se convierten en cero.

`POSTicketService` siempre envía el indicador explícito:

```json
{
  "pTokenPOS": "<TOKEN_DEL_SERVICIO>",
  "pPreviewTicket": 1
}
```

- `1`: resumen del servicio abierto, antes de confirmar el cierre.
- `0`: declaración final o servicio cerrado seleccionado en el historial.

La previsualización verifica emplazamiento, servicio, agente y apertura sin revocar el token. El historial usa el token de la fila seleccionada, que no se expone a la interfaz. Si coincide con el token del servicio activo autenticado, y coinciden número y apertura, solicita `pPreviewTicket: 1`; las declaraciones cerradas usan `0`. Una fecha de fin en la fila no convierte en cerrado al servicio activo. El preview se muestra «En curso», sin fecha de cierre ni impresión final. Los importes de declaración se conservan como `BigDecimal` en céntimos y se convierten a soles sin redondeo.

## Tarjetas y confirmación

La consulta exige claves y metadatos completos del servidor, incluida la identidad de tarjeta y su `CardSALEID`. Un `GetCardInfo: -201` sin datos no crea una consulta válida ni un SALEID artificial.

`NB_RETRY_CARD` llega en `POS_Params` del login y fija cuántas consultas adicionales `GetCardInfo` se hacen sólo ante `status_ws: -999` (0 si falta o es inválido; máximo 10). Se espera 1,2 segundos entre consultas para que el WS genere un `SALEID` distinto. Se reutilizan los datos ya leídos de la misma tarjeta. No se reenvía `LoadCard` ni `ReloadCard`.

La confirmación explícita inicia un único POST financiero: `ReloadCard` para Recarga o `LoadCard` para Venta. Venta separa el saldo cargado del precio del soporte; el WS valida la activación. Los importes enviados están en céntimos y se mantienen dentro de los límites recibidos.

Antes del POST se relee la misma tarjeta y se compara con la consulta. Antes de escribir se exige un `ID_TRX` entero positivo. Se valida el plan de acciones, se registra cada mutación y se verifica por lectura. Una respuesta perdida no provoca repetir el POST ni una escritura incierta.

El éxito exige la confirmación coherente del servidor y su persistencia local. La recuperación usa la misma tarjeta, identidad y servicio originales; no vuelve a enviar `LoadCard` o `ReloadCard`. Si aún no tiene reclamo, consulta `GetReloadTerminated` y continúa con el `ClaimID` recibido. `VerifyClaimID: -301` autoriza las acciones correctivas calculadas por SRET a partir del dump enviado: la app valida toda la lista, registra cada escritura y verifica su resultado por lectura. Después vuelve a consultar `VerifyClaimID` con el dump actualizado, con hasta cuatro intentos por comando y 350 ms entre consultas, como el legacy. Si se interrumpe, conserva el registro y el siguiente intento consulta al WS con una lectura nueva; no reproduce una lista de acciones guardada. El estado 0 de `VerifyClaimID` es la confirmación final del reclamo: se guarda antes de consultar `GetCardInfo` para verificar el saldo e imprimir. No se repite `GetReloadTerminated` después de ese éxito, porque SRET rechaza esa secuencia con -400. Si falla la consulta final de saldo, un reintento conserva la confirmación y solo vuelve a leer la tarjeta y consultar su saldo. Al agotar intentos o ante un error, se conserva la evidencia. Si se inicia una nueva lectura, esa operación se archiva automáticamente como trunca y la nueva consulta empieza sin importe ni confirmación heredados.

## Operaciones truncas

Iniciar una nueva lectura de Recarga o Venta guarda automáticamente la evidencia original cifrada y después marca el registro activo como `TRUNCATED`, sin una pregunta ni menú de recuperación. No equivale a éxito, reversión ni cancelación remota, y no emite un recibo exitoso. La siguiente operación requiere otra lectura, importe y confirmación.

Un comando válido de cierre, nueva apertura o preparación de otro servicio también archiva una operación pendiente antes de cambiar la sesión. Si falla el guardado o su verificación, el cambio se detiene para conservar la evidencia.

El archivo mantiene el vínculo original con servidor, serial, servicio y huella del token. Cerrar revoca el token: no se usa un nuevo token para recuperar una trunca anterior. Los totales del cierre se toman del WS; una declaración no demuestra por sí sola que todas las operaciones de tarjeta se confirmaron.

## Impresión y transporte

Los tiquets usan los datos de una venta o recarga confirmada, o la declaración final del WS. El registro de impresión se cifra por separado y se guarda antes de invocar la impresora. Una impresión incierta de un tiquet confirmado permite reimpresión explícita sin repetir la operación ni el cierre.

Las consultas y operaciones se serializan con el ciclo de sesión. El lector y la impresora comparten exclusión de hardware; no se suspenden ni sustituyen las credenciales durante una operación activa. Las pruebas de contrato y estado usan servidores locales y almacenamiento en memoria, sin acceder al ambiente real.

## Reconexión automática

Mientras Android permita ejecutar el proceso, la aplicación observa la red predeterminada incluso con la pantalla apagada. Sin red espera al sistema. Al recuperar o cambiar de red, o si Android deja de validar Internet, comprueba el WS con `GET api/RetailerMF/GetVersion`. Una red privada puede funcionar aunque Android no valide Internet. Un error de transporte con la red disponible inicia la comprobación tras 2 segundos.

Cada consulta de versión tiene un límite de 5 segundos y requiere una lista con al menos un valor de texto no vacío. Si falla, espera 2, 4, 8 y luego 15 segundos entre intentos. Al volver al primer plano, la aplicación interrumpe la espera sin duplicar una consulta en curso. Un cambio de red o de ambiente cancela el intento anterior. Con el servicio disponible, se detienen los sondeos.

Al volver al primer plano se verifica la sesión suspendida. Solo se actualizan las consultas fallidas. La reconexión no reenvía aperturas, cierres, ventas ni recargas. Si quedó un cobro por verificar, el operador conserva la opción de verificarlo con la misma tarjeta.

## Diferencias verificadas en la entrega de Bruno

La revisión se realizó sobre los controladores y modelos locales entregados junto con el manual versión 2.0 del 05/11/2026. Estas observaciones deben contrastarse con la versión desplegada; no se ha modificado el backend desde este repositorio Android.

- Los cuerpos de equipo del manual muestran `pPOSSN`; `PosEquipoModel.PosEquipoRequest` exige `pSerialCodePOS`. Android conserva el nombre del modelo C#.
- `POSGetTicketFormat` se documenta con `pTipoTicket` y un ejemplo `1/2`, pero `POSGetTicketFormatRequest` y el controlador reciben `pTicketFormato` con valores `0` (transacción) y `1` (servicio). Android envía `pTicketFormato`.
- `POSTokenRecovery` delega la comprobación de token y serie en `PKG_TXP_LOGON.TXP_POS_TOKENRECOVERY`. No hay una comprobación explícita de listas en C# y no se incluye el código de los paquetes Oracle. Además, su fecha usa `yyyyMMddHHmiss`, que difiere del formato correcto `yyyyMMddHHmmss` de los otros métodos; una fecha inválida no debe asumirse válida en el cliente.
- `POSKeepAlive` declara el parámetro Oracle de serie como `Decimal`, mientras los otros métodos lo declaran `Varchar2`. Esto requiere validación con series alfanuméricas. KeepAlive, Suspend y Reconnect responden `status_ws: 0` tras ejecutar su procedimiento; sus controladores no leen un código de rechazo de lista negra.
- En `POSStatsNotify` se asignan el tamaño de `pToken` y el valor de `pReadStat`, pero no `pToken.Value`. El procedimiento puede fallar o no atribuir la notificación al servicio. El cliente envía el token correcto; la corrección corresponde al WS.
- `GetCardInfo` ya registra una lectura correcta o fallida mediante `RegistrarLecturaTarjeta`; la notificación separada `POSStatsNotify` también pretende contar lecturas. Debe verificarse en backend que una consulta no se cuente dos veces. Android no interpreta los contadores como confirmación de cobro.
- RetailerMF obtiene el lector y servicio por token, pero no comprueba explícitamente `USER_RELOAD`, `USER_LOAD` ni `USER_CONSULTA` en C#. Su cumplimiento remoto depende de Oracle/SRET y requiere pruebas con cada perfil y permiso.
- `LoadCard` conserva una validación explícita de carga mínima de 50 céntimos. `GetCardInfo` devuelve `MinReloadAmount` y `MaxReloadAmount` desde SRET. La exclusión de cupos adicionales de la fase 2 no elimina esas validaciones de tarjeta del WS.
- `POSTicketService` no publica el rol o tipo del servicio histórico; un total cero no basta para identificar Mantenimiento. Sólo un original local conocido permite conservar su formato de mantenimiento al reimprimir desde otro perfil.
