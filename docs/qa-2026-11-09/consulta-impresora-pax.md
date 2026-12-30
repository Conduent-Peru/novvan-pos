# Margen superior del PAX A920 Pro

Se requiere confirmar con PAX el soporte de retroceso mecánico del papel para reducir el blanco superior sin cortar el pie del comprobante.

## Ambiente y evidencia

- PAX A920 Pro, NeptuneLite API 4.27.00, SDK distribuido el 19/05/2026.
- PayDroid `10.0.0_Sagittarius_V11.1.36_20250509`, Android 10 / API 29.
- Raster de 384 puntos de ancho, con tinta al inicio y sin filas vacías añadidas antes de la cabecera.
- Regla de 384 puntos: marcas 00 a 23 cada 16 puntos, sin avance final. El usuario vio completo hasta el 17 junto al borde dentado.
- Avance final calibrado de 120 puntos: aproximadamente 96 para despejar el borde y 24 para una línea blanca. El usuario confirmó el pie completo y el margen inferior correcto.
- Posteriormente el usuario prefirió igualar ambos márgenes; la configuración final de avance es 162 puntos tras retirar una línea de la muestra a 186. El caso de retroceso descrito abajo se investigó antes de ese cambio de preferencia.

## Comando documentado y respuesta real

La documentación incluida con el SDK, `doc/en/src-html/com/pax/dal/IPrinter.html`, líneas 126–146, describe `step(int)` negativo como retroceso del papel.

Se ejecutó una prueba aislada, sin ventas, recargas ni bitmap dentro de la orden de retroceso:

```text
getStatus() = 0
init()
getDotLine() = 0
step(-64)
getDotLine() = -64
start() = -2
getDotLine() = 0
```

El código `-2` está documentado como `Data package is too long`. El usuario confirmó que «MARCA A» permaneció en el mismo lugar: no hubo retroceso físico. Este comando no se incorporó a la impresión normal de la app.

## Consulta técnica

¿El firmware de A920 Pro soporta retroceso mecánico mediante NeptuneLite `IPrinter.step(-n)`? Si esa función sólo modifica la posición del buffer en este modelo, ¿qué API o versión oficial permite retraer el papel antes de imprimir sin afectar el contenido ni el avance necesario para el corte manual?

Registro del ensayo: `app/build/reports/qa-phase2-2026-11-09/evidence/162-standalone-backfeed.txt`.
