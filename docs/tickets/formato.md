# Formato final de tiquets

El contenido procede del WS y de la base de datos del ambiente. Las fotografías sirven de referencia visual; no sustituyen las razones sociales, RUC, textos legales ni importes recibidos.

## Presentación aprobada

- Impresión centrada, usando los 384 puntos imprimibles del PAX, sin margen lateral añadido.
- Cabecera y pie con la misma tipografía normal y tamaño base. La cabecera separa cada RUC de su razón social. Los textos extensos se dividen en palabras sin recortar contenido.
- Fecha de operación en `dd/MM/yyyy hh:mm:ss a.m./p.m.`.
- Venta y Recarga: una línea adicional antes de la fecha y después del saldo final. Importes alineados por columnas; separador único `:`. La fila de precio de tarjeta en Venta y la fila de saldo final en ambos casos se destacan en negrita; los otros importes conservan letra normal.
- Los tickets nuevos de Venta omiten la fila de saldo inicial; Recarga la conserva. La selección de filas y los índices de formato se calculan juntos para mantener la separación y el pie. Los registros cifrados de comprobantes anteriores conservan su contenido original.
- Los saltos CR/LF dentro de una fila del WS se convierten en filas físicas antes de validar la plantilla. La cantidad declarada se comprueba contra las filas recibidas de la BD. Esto evita descartar la plantilla actual de Venta/Recarga y volver al respaldo anterior por el salto que acompaña a `[SALDO_INICIAL]`. Ese campo se conserva en Recarga aunque llegue marcado `[OP]`, y se omite en Venta.
- La referencia de respaldo se sincronizó con la respuesta publicada del 02/11/2026: incluye CONSORCIO TRANSPORTE AREQUIPA S.A., RUC 20562707108, NOVVAN PERU S.A. y «El presente ticket emitido no tiene validez tributaria.». La última frase cabe en una línea con la tipografía vigente en los tres tipos. El contenido vigente del WS mantiene prioridad.
- Declaración: una línea adicional antes del título y después de ingresos totales. Se mantienen los datos y totales de la declaración del WS.
- Avance final de 210 puntos, validado físicamente por el usuario: «Arriba y abajo iguales». Se ajustó a partir de la fotografía completa del papel, añadiendo 48 puntos de avance blanco respecto de la muestra a 162. Se conserva la protección de las letras finales: al menos cuatro filas blancas y altura final múltiplo de ocho. El raster elimina las filas vacías exteriores de la plantilla y conserva los espacios internos.

El formato se conserva en el archivo cifrado de impresión. Una reimpresión recupera el contenido original y lo identifica como copia; no repite una operación financiera ni consulta un formato nuevo para alterar el comprobante original.

El 02/11/2026 el usuario confirmó la aceptación física de Recarga y Venta. El 09/11/2026, después de ensayos a 32 y 56 puntos, una fotografía mostró que el pie no quedaba completamente fuera de la salida. Se contrastó con el raster real y se midió el recorrido físico con la regla. Con avance final de 120 puntos el usuario confirmó «Sí, completa y con margen» para la frase final y la línea blanca antes del borde. El blanco superior no está añadido en el raster. La documentación del SDK sí describe `step` negativo como retroceso; una prueba independiente de `step(-64)` produjo `start() = -2` en este PAX y no confirmó una retracción física. No se añadió ese comando a producción. Véase [la consulta técnica](../qa-2026-11-09/consulta-impresora-pax.md).

## Vista digital

«Ver ticket» conserva el texto archivado y comparte con impresión la geometría, las columnas, la tipografía y la paginación. La pantalla dibuja los trazos de las letras con suavizado a su resolución real; no amplía el bitmap monocromo de 384 puntos ni aplica el umbral térmico. El papel mantiene su raster y su tratamiento de impresión originales. Los comprobantes largos siguen desplazándose dentro de la misma ventana, con Cerrar y Reimprimir en el pie.

El preview del cierre de mantenimiento ajusta su altura al contenido del comprobante, sin reservar un bloque blanco debajo; si excede el espacio disponible permite desplazamiento. Conserva el ancho, el tamaño del texto y las acciones; las ventanas de venta, recarga y declaración de servicio mantienen su altura.

## Referencias conservadas

- [Venta](evidence/venta.png).
- [Recarga](evidence/recarga.png).
- [Declaración de servicio](evidence/servicio.png).

Las pruebas y calibraciones anteriores se trasladaron fuera del proyecto a `C:/Users/Manuel.lu/source/novvan-pos-qa-archive-20261031`. La implementación final utiliza `PaxReceiptRenderer`; se retiró el antiguo `TicketTextLayout` sin consumidores de producción.
