# Inicio automático y configuración del terminal

La aplicación incluye un modo de terminal dedicado. Sin una sesión activa/suspendida y desbloqueada con `USER_USE_ANDROID=1`, intenta mantener la pantalla dentro de TXP-POS. Un usuario con ese permiso puede pulsar Inicio/Home para abrir el escritorio de Android y acceder desde allí a otras aplicaciones. Se retiró la sección añadida de configuración de Herramientas para conservar su diseño; bloquear la sesión o volver con otro perfil restablece la restricción.

El POS se conserva como HOME predeterminado para el inicio automático. Un intent HOME nuevo, con una sesión ya validada y desbloqueada con `USER_USE_ANDROID=1`, abre explícitamente otro launcher disponible del equipo. Se excluyen el propio POS y el launcher de respaldo de Ajustes para evitar volver al mismo menú. Abrir el icono del POS o arrancar el equipo sigue mostrando la aplicación; no se cambia el launcher predeterminado al salir para Mantenimiento.

El login y las pantallas operativas ocultan las barras de estado y navegación con controles de ventana y, en PAX, del firmware, incluso sin aprovisionamiento. La variante genérica conserva el modo inmersivo. La aplicación vuelve a ocultarlas al recuperar el foco o regresar de segundo plano; sólo una sesión autorizada por `USER_USE_ANDROID` las muestra. El teclado sigue disponible para ingresar credenciales e importes. Ocultar las barras no sustituye las políticas administradas que restringen el acceso al sistema. En PAX Android 10 se omite el modo inmersivo de Android y se usa el bloqueo del firmware, para evitar el gesto de rescate que revela barras tras apagar/encender rápidamente ([código de Android](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android10-c2f2-s2-release/services/core/java/com/android/server/wm/DisplayPolicy.java)). Se conserva la pantalla completa a nivel de ventana. Al despertar, la actividad observa cambios de visibilidad e insets además de reanudación y foco; devuelve los insets sin consumirlos para conservar el teclado. El firmware de barras se aplica después de configurar las teclas de encendido/volumen, porque esos controles pueden restaurar la interfaz del sistema.

En la variante PAX, la aplicación también usa los controles del firmware NeptuneLite: `enableStatusBar/showStatusBar`, `enableNavigationBar/showNavigationBar` y las teclas HOME/RECENT. Se deshabilitan cuando `USER_USE_ANDROID` no autoriza el acceso, en el login y en pantalla bloqueada; únicamente una sesión desbloqueada con `USER_USE_ANDROID=1` permite habilitarlos. El adaptador comprueba los seis valores del firmware antes de confirmar que se aplicaron y mantiene disponible Atrás para la navegación dentro del POS. La variante PAX declara `com.pax.permission.LCD`, como el ejemplo del SDK. Si el firmware no autoriza los controles y tampoco existe lock task administrado, se informa el fallo.

Esta ruta PAX se verificó en el A920 Pro conectado: el firmware aceptó deshabilitar/habilitar los controles, y los gestos superior e inferior permanecieron dentro del POS al estar restringido. No se convirtió el equipo a Device Owner para esta comprobación. Los comandos privilegiados de ADB no representan los botones visibles del operador y pueden abrir tareas externas; se conservan como acceso de diagnóstico. Según el SDK PAX, los controles de barras se restablecen al reiniciar el dispositivo: la garantía de arranque y restricción desde el inicio sigue requiriendo el aprovisionamiento descrito a continuación.

## Botones físicos y permisos del login

`USER_USE_BUTTONS` autoriza las funciones completas de los botones físicos; `USER_USE_ANDROID` autoriza el sistema operativo. Ambos se leen por nombre en `POS_Params`, se guardan con la sesión y son independientes. Sólo `1` concede acceso a un perfil conocido con sesión activa/suspendida y desbloqueada; `0`, valores inválidos o campos ausentes lo deniegan. No se concede acceso por el nombre del rol: si Supervisor recibe `USER_USE_BUTTONS=0`, también queda restringido. Una sesión antigua sin estos campos necesita recibirlos en un nuevo login; Recovery no los actualiza.

Sin permiso completo, subir/bajar ajusta el volumen multimedia del POS con `AudioManager` y flags `0`; Novvan muestra un control básico temporal, sin enlace a Ajustes. Se consumen la pulsación y la liberación también dentro de los diálogos, evitando el panel avanzado de Android. Encendido corto conserva apagar/encender la pantalla; la pulsación larga permite Apagar y Reiniciar. NeptuneLite oculta las opciones adicionales de sonido, emergencia, modo avión y captura en perfiles restringidos. Con permiso completo se recuperan los controles nativos. Esto no cambia ningún volumen predeterminado.

NeptuneLite mantiene habilitadas las teclas de volumen y ambas pulsaciones de encendido, y restringe las opciones adicionales del menú según el permiso. El adaptador consulta esos estados antes de informarlos como aplicados y reconfigura la política al arrancar, bloquear o cambiar la sesión.

El botón de escaneo del A920 Pro conectado emite F8. La actividad consume F8 y FUNCTION cuando el perfil no está autorizado; las teclas de importe, Enter, borrar y Atrás siguen funcionando. El SDK también ofrece `setScanKeyMapping`, pero este equipo responde `Not Support for this device`: por eso no se informa que el bloqueo del escáner quedó aplicado por firmware. La prueba física confirmó que el firmware abre su lector antes de entregar la tecla a Novvan: el filtro de la actividad no basta para bloquear ese acceso global. Se necesita un control compatible del lector o administración del terminal. La aplicación parcial queda en el registro técnico de depuración, sin mostrar un aviso al operador.

## Aprovisionamiento

El bloqueo del sistema y el inicio automático requieren que el equipo esté administrado. Instalar el APK o conceder el permiso de administrador de dispositivos por sí solos no convierten la aplicación en Device Owner. El firmware PAX puede exigir aprovisionamiento por el proveedor o su plataforma de administración.

Para un terminal dedicado de pruebas que admita Android Enterprise, instalar el APK autorizado y, siguiendo el procedimiento del administrador del equipo, establecer TXP-POS como Device Owner:

```powershell
adb shell dpm set-device-owner com.novvan.pos/.core.device.PosDeviceAdminReceiver
```

Este comando es de aprovisionamiento manual y no se ejecuta desde la aplicación. Android puede rechazarlo si el equipo ya tiene cuentas, otro propietario o restricciones del proveedor. Coordinar el aprovisionamiento del equipo con su administrador; no borrar un terminal operativo para completar esta configuración.

Abrir la aplicación una vez después del aprovisionamiento. Configura su actividad como HOME persistente, permite únicamente su paquete en lock task y deshabilita la barra de estado y el arranque seguro mientras no haya Mantenimiento autorizado. Tras reiniciar, HOME y BOOT_COMPLETED abren la misma actividad; al actualizar el APK, MY_PACKAGE_REPLACED también solicita su apertura.

La restricción PAX comienza en `Application.onCreate`, antes de leer el serial o recuperar el servicio. El receptor admite `LOCKED_BOOT_COMPLETED` mediante Direct Boot: sólo inicializa el hardware y su caché en almacenamiento protegido del dispositivo. El contenedor de sesión y sus credenciales siguen en su almacenamiento cifrado original, disponible después del desbloqueo de Android. La misma instancia de hardware serializa la restricción inicial y las lecturas posteriores. El receptor espera hasta ocho segundos por la comprobación; si el SDK tarda más, termina el receptor y la tarea de restricción sigue en el proceso. Se vuelve a aplicar el control habitual de acceso por perfil en la actividad.

En el reinicio de comprobación del 30/10/2026, el PAX confirmó la restricción tanto en LOCKED_BOOT_COMPLETED como en BOOT_COMPLETED. Tras el arranque, un gesto superior no abrió la cortina. Esto reduce la ventana al arrancar y evita depender de la recuperación WS. El tramo anterior a que Android ejecute la aplicación y permita usar NeptuneLite sigue bajo control del firmware/administración del equipo; Direct Boot no garantiza ocultar la interfaz inicial del sistema. No se cambió Device Owner, el launcher, ni se restableció el terminal.

Si un EMM externo es Device Owner, debe configurar el launcher y el autoarranque, permitir `com.novvan.pos` en lock task y habilitar el procedimiento de salida para Mantenimiento. La aplicación puede entrar en lock task si el EMM lo permite, pero no puede sustituir las políticas de otro propietario.

Un equipo sin aprovisionar permite revisar la interfaz `standard` o `pax`; no activa fijación de pantalla como sustituto del bloqueo administrado. Android 10 y posteriores limitan el inicio de actividades en segundo plano y no garantizan el autoarranque de una aplicación normal. El código no solicita permisos de superposición ni accesibilidad para eludir esas restricciones.

## Validación en el PAX

1. Confirmar el estado de Device Owner y abrir la aplicación; verificar HOME, recientes y acceso a la cortina de notificaciones con el login visible.
2. Entrar con perfiles que reciban `USER_USE_ANDROID=0` y comprobar que no pueden salir al sistema con Inicio/recientes. Herramientas no debe incluir una sección de configuración.
3. Entrar con `USER_USE_ANDROID=1`. Pulsar Inicio/Home, verificar el escritorio de Android, abrir una aplicación de prueba y volver a TXP-POS desde su icono.
4. Bloquear la sesión y comprobar que se restablece lock task. Desbloquear con la contraseña de Mantenimiento y volver a abrir Android.
   Dejar Configuración abierta hasta superar el tiempo de inactividad: el dispositivo administrado debe volver a la pantalla bloqueada de TXP-POS.
5. Reiniciar el equipo y confirmar el autoarranque, la recuperación de sesión por el WS y la restricción mientras se valida el acceso.
6. Instalar una actualización conservando datos y repetir la comprobación. Confirmar con el proveedor que el firmware mantiene las políticas ante reinicio y no añade accesos propios fuera de lock task.

El acceso HOME se valida al recibir el intent y también en el controlador que abre Android. La autorización efectiva del sistema se comprueba a partir del flag guardado y del estado de sesión y no se obtiene de extras de intents. El observador de sesión sigue activo mientras otra aplicación está visible; al vencer la inactividad, Device Owner devuelve TXP-POS al primer plano. Al regresar, la actividad vuelve a comprobar el rol y el bloqueo antes de permitir ese acceso. Con un EMM externo, la revocación de actividades ajenas debe formar parte de su política de administración.

Referencias de Android: [lock task](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode), [HOME persistente y dispositivos dedicados](https://developer.android.com/work/dpc/dedicated-devices/cookbook) y [DevicePolicyManager](https://developer.android.com/reference/android/app/admin/DevicePolicyManager).
