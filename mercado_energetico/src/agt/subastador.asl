// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - subastador.asl
// [SUBA-1] Inicio del subastador, artefactos y mision Moise m_casacion
// [SUBA-2] Lectura de ordenes en Mercado pasivo y ejecucion de ronda
// [SUBA-3] Casacion interna del agente (uniforme / discriminatoria)
// [SUBA-4] Entrega fisica de acuerdos casados y notificacion ACL a viviendas
// ============================================================================

// ============================================================================
// AGENTE: subastador (Version 6)
// Rol Moise: subastador (solo existe en SUBASTA_UNIFORME / SUBASTA_DISCRIMINATORIA)
// ============================================================================

{ include("inc/comun.asl") }

!iniciar_subastador.

+!iniciar_subastador // [SUBA-1]
    <-  !obtener_wsp_entorno(WspId);

        lookupArtifact("reloj", ArtReloj)[wid(WspId)];
        +art_reloj(ArtReloj);

        lookupArtifact("mercado", ArtMercado)[wid(WspId)];
        +art_mercado(ArtMercado);

        lookupArtifact("red_y_precios", ArtRed)[wid(WspId)];
        +art_red(ArtRed);

        lookupArtifact("permutador", ArtPerm)[wid(WspId)];
        +art_perm(ArtPerm);

        lookupArtifact("baterias", ArtBat)[wid(WspId)];
        +art_bat(ArtBat);

        lookupArtifact("metricas", ArtMetricas)[wid(WspId)];
        +art_metricas(ArtMetricas);

        obtenerConfigGeneral(_TotalT, _Mec, _N, MinKwh, _ResBat, _VPP)[artifact_id(ArtReloj)];
        +min_kwh(MinKwh);

        !vincular_esquema;
        !asumir(m_casacion);
        confirmarSubastador[artifact_id(ArtReloj)];
        .print("[SUBASTADOR] Listo para casacion periodica (min_kwh=", MinKwh, ").").

+!ejecutar_casacion(T, R, Modalidad) // [SUBA-2]
    :   min_kwh(MinKwh) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  // 1. Consultar ordenes en el artefacto pasivo Mercado
        obtenerOrdenesCompra(CIds, CCants, CPrecios)[artifact_id(ArtMercado)];
        obtenerOrdenesVenta(VIds, VCants, VPrecios)[artifact_id(ArtMercado)];

        // 2. Casar ordenes DENTRO del propio agente (accion interna Java)
        subasta.casar(Modalidad, MinKwh, CIds, CCants, CPrecios, VIds, VCants, VPrecios, Acuerdos); // [SUBA-3]

        .length(Acuerdos, NumAc);
        .concat("[SUBASTADOR] t=", T + 1, " ronda=", R, " modalidad=", Modalidad, " | acuerdos casados=", NumAc, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

        // 3. Ejecutar cada entrega fisica y notificar a las viviendas
        !procesar_lista_acuerdos(T, R, 1, Acuerdos, 0, NumOk);
        !enviar_acl(gestor_comunidad, tell, casacion_terminada(T, R, NumOk)).

// NumOk = entregas completadas en la ronda (el gestor decide con ello si abre otra)
+!procesar_lista_acuerdos(_T, _R, _Seq, [], NumOk, NumOk).

+!procesar_lista_acuerdos(T, R, Seq, [acuerdo(IdV, IdC, Q, P) | Resto], OkPrev, NumOk) // [SUBA-4]
    <-  .concat("sub_", T, "_r", R, "_", Seq, "_", IdV, "_", IdC, IdAc);
        !ejecutar_entrega_fisica(T, IdAc, IdV, IdC, Q, P, QEf, Exito, Motivo);

        .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        .concat("vivienda_", IdC, StrC);
        .term2string(AgC, StrC);

        if (Exito) {
            OkNuevo = OkPrev + 1;
            !enviar_acl(AgV, tell, resultado_subasta(T, venta, IdC, QEf, P, ok));
            !enviar_acl(AgC, tell, resultado_subasta(T, compra, IdV, QEf, P, ok));
        } else {
            OkNuevo = OkPrev;
            !enviar_acl(AgV, tell, resultado_subasta(T, venta, IdC, 0.0, 0.0, rechazado(Motivo)));
            !enviar_acl(AgC, tell, resultado_subasta(T, compra, IdV, 0.0, 0.0, rechazado(Motivo)));
        };

        !procesar_lista_acuerdos(T, R, Seq + 1, Resto, OkNuevo, NumOk).

{ include("$jacamoJar/templates/common-cartago.asl") }
{ include("$jacamoJar/templates/common-moise.asl") }