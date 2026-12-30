-- Sustituir esta función DENTRO del body de PKG_TXP_POS entregado.
-- No es una función standalone ni reemplaza las demás rutinas del paquete.
-- El día operativo conserva SYSDATE, como en el paquete original (BD en hora de Lima).
FUNCTION TXP_GETSERVICIOS_EMPLAZAMIENTO(
    pEmplazamiento IN NUMBER, pDiasBusqueda IN NUMBER, pToken IN VARCHAR2)
RETURN SYS_REFCURSOR
AS
    vRetCursor SYS_REFCURSOR;
    vUser NUMBER;
    vRol NUMBER;
    vHoy DATE := TRUNC(SYSDATE);
BEGIN
    -- Se conserva la validación del token y del perfil del paquete entregado.
    SELECT pre.num_agente INTO vUser
    FROM pos_curr_equipos pce
    INNER JOIN pos_ret_service pre ON pre.id_posservice = pce.id_dtl_servicio
    WHERE pce.valor_token = pToken;

    SELECT rol_usuario INTO vRol
    FROM POS_USUARIOS WHERE codigo_agente = vUser;

    IF pDiasBusqueda IS NULL OR pDiasBusqueda < 1 THEN
        RETURN NULL;
    END IF;

    IF vRol = 100 THEN
        -- Operador: su servicio abierto actual y los cierres de hoy del emplazamiento.
        -- No depende de la apertura: incluye ayer y cualquier día anterior.
        -- NVL sólo adapta la respuesta al DateTime no nullable del WS existente.
        -- No cambia la fecha NULL de la BD ni debe utilizarse para decidir un cierre.
        -- Android excluye del contador el token actual autenticado.
        OPEN vRetCursor FOR
        SELECT num_emplacement, dthr_inicio_servicio,
               NVL(dthr_fin_servicio, SYSDATE) dthr_fin_servicio,
               num_servicio, pos_servicio_token
        FROM pos_ret_service
        WHERE num_emplacement = pEmplazamiento
          AND (
              (pos_servicio_token = pToken AND dthr_fin_servicio IS NULL)
              OR
              (dthr_fin_servicio >= vHoy AND dthr_fin_servicio < vHoy + 1)
          )
        ORDER BY dthr_inicio_servicio;
        RETURN vRetCursor;
    END IF;

    -- Historial amplio: la ventana también se determina por el cierre.
    -- Con un día devuelve todos los cierres de hoy, sin límite de antigüedad de apertura.
    OPEN vRetCursor FOR
    SELECT num_emplacement, dthr_inicio_servicio, dthr_fin_servicio,
           num_servicio, pos_servicio_token
    FROM pos_ret_service
    WHERE num_emplacement = pEmplazamiento
      AND dthr_fin_servicio IS NOT NULL
      AND dthr_fin_servicio >= vHoy - (pDiasBusqueda - 1)
      AND dthr_fin_servicio < vHoy + 1
    ORDER BY dthr_inicio_servicio DESC;
    RETURN vRetCursor;
EXCEPTION WHEN OTHERS THEN
    RETURN NULL;
END TXP_GETSERVICIOS_EMPLAZAMIENTO;
