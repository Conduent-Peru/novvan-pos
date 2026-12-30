# Herramientas: transacciones del servicio

Se revisó la sección POSGetStatsCard de `C:/Users/Manuel.lu/Downloads/Recargas_POS_RET_Documento (1).docx`. El campo añadido a la respuesta es `numero_transacciones`, entero con la cantidad de transacciones válidas del servicio identificado por el token. La petición mantiene únicamente `pTokenPOS`; no se modificó el WS ni la BD.

Android incorpora el campo al DTO y al resumen de sesión, y lo presenta como «Transacciones» inmediatamente debajo de «Servicios de hoy», antes de «Tarjetas leídas». Se consulta al entrar en Herramientas o actualizar el resumen. Cero se muestra como `0`, ausencia del campo como `—` y una respuesta con contador negativo se rechaza sin alterar la sesión. El valor corresponde al servicio actual, no a una suma de todos los servicios del día.

Las pruebas de contrato comprueban el nuevo campo y que la petición siga enviando el token. Las pruebas del repositorio cubren valor positivo, cero, ausencia, negativo y preservación de sesión. La prueba de navegación existente se amplió para comprobar el valor visible y el orden vertical de las filas con un WS simulado.

Validación final: 296 pruebas unitarias y una prueba instrumentada de navegación aprobadas; compilaron `paxDebug` y su APK de pruebas. Se instaló conservando datos y se recuperó el servicio real 76 de Operador 5000. Herramientas recibió `Transacciones: 0` del WS y se comprobó de nuevo con «Actualizar resumen», sin mensajes de error. La fila queda debajo de «Servicios de hoy» y encima de «Tarjetas leídas». Evidencia: `evidence/transactions-final.png`. No se hicieron lecturas de tarjeta, ventas, recargas, impresiones, aperturas o cierres de servicio. Se retiró el paquete de pruebas y se dejó Herramientas abierta.

APK instalado: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`. SHA-256: `703DADE6CA79B4A27425670E45D8412A97D12A862A018B88468C2AFEB06F6F46`.

## Descripciones de errores del WS

Se identificó la causa del mensaje genérico con código en las operaciones de tarjeta: RetailerMF devuelve `desc_status`, mientras Android sólo leía `desc_estado`. La consulta no financiera `GetCardKeys` con tarjeta y token sintéticos confirmó en el servidor publicado la respuesta `status_ws: -710`, `desc_status: "Token no existe"`. No se utilizaron credenciales ni un token de sesión real para esa comprobación.

Los seis DTO de tarjeta aceptan ahora ambos nombres. Se conserva la descripción recibida y su prioridad sobre el mensaje local. Se quitaron los códigos numéricos del respaldo de tarjeta y sesión; el error interno cuenta con una explicación de respaldo cuando no hay descripción. Los códigos se conservan internamente en el registro y en las decisiones de recuperación, sin cambiar el flujo financiero. El alcance de los avisos por pantalla permanece igual.

Validación: 300 pruebas unitarias aprobadas. Las pruebas cubren ambos nombres en las seis respuestas de tarjeta, descripción publicada en Venta/Recarga con una sola petición y evidencia pendiente preservada, llegada de `desc_status` al estado de pantalla junto a las instrucciones de operación pendiente, y respaldos sin códigos con descripción vacía/ausente. Se actualizó una expectativa antigua que exigía mostrar `-400`: ahora exige la explicación y comprueba que el registro interno siga conservando `-400`.

Se compiló e instaló `paxDebug` conservando datos. No se indujeron errores financieros reales ni se realizaron ventas, recargas o cierres para comprobar los mensajes. APK instalado tras esta corrección, SHA-256: `B781642D283B0D545A1AAF91333E8EA1ADC3DFD015905CD1DA2C4FE3D30D0213`.

## Retirada del botón de actualización de Herramientas

A petición del usuario se quitó «Actualizar resumen» y el callback de actualización manual de `ToolsScreen`. Se mantiene la consulta automática existente al entrar en Herramientas. Se compiló e instaló `paxDebug` conservando el servicio 76 de Operador 5000; en el PAX se comprobó que la pantalla no presenta el botón y carga automáticamente servicios de hoy 0, transacciones 0, tarjetas leídas 2 e ilegibles 1. Evidencia: `evidence/tools-without-refresh-final.png`. El cambio es de presentación; no se ejecutaron operaciones financieras, impresiones o cierres, ni se añadieron pruebas redundantes para retirar el botón. APK instalado, SHA-256: `E14D8AA6C91DCE6FCF3A83014C69EE5B11FEEF78F67561FD0F41428EC1F321AF`.

## Lectura de tarjeta sin botón adicional y contexto del error

Se quitó «Volver a leer tarjeta» y su callback de `CardFlowScreen`. El PAX conserva la detección de retirada/presentación que inicia una consulta nueva automáticamente. Los errores de operación con descripción del WS mantienen el contexto «El servidor no confirmó la operación (descripción del WS).», poniendo el texto en los paréntesis en lugar del código. Se mantienen ambos nombres de descripción y las instrucciones de operación pendiente; no se modificaron las decisiones de recuperación ni los códigos internos.

Validación: 301 pruebas unitarias aprobadas, incluida una nueva comprobación de que tras un error del WS la tarjeta mantenida en el lector no dispara peticiones repetidas, y retirarla/reinsertarla permite una consulta nueva en Venta y Recarga, sin peticiones financieras ni escrituras. Las comprobaciones de mensajes validan el contexto y los paréntesis. En el PAX pasaron dos pruebas de navegación aisladas con tarjetas y servicios simulados: retirada en Venta y retirada en Recarga regresan al lector y descartan el importe anterior. No se realizaron operaciones financieras reales. Se retiró el paquete de pruebas y se volvió a la aplicación real.

APK instalado conservando datos: `app/build/outputs/apk/pax/debug/app-pax-debug.apk`. SHA-256: `C620B06763B8708A16350CE95081604155DABB5508501181E7545228AF56F7EF`.
