// ============================================================================
// AGENTE: subastador (Version 6)
// Rol Moise: subastador (solo existe en SUBASTA_UNIFORME / SUBASTA_DISCRIMINATORIA)
// ============================================================================

{ include("inc/comun.asl") }

!iniciar_subastador.

+!iniciar_subastador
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

        .print("[SUBASTADOR] Listo para casacion periodica (min_kwh=", MinKwh, ").").

+!ejecutar_casacion(T, Modalidad)
    :   min_kwh(MinKwh) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  // 1. Consultar ordenes en el artefacto pasivo Mercado
        obtenerOrdenesCompra(CIds, CCants, CPrecios)[artifact_id(ArtMercado)];
        obtenerOrdenesVenta(VIds, VCants, VPrecios)[artifact_id(ArtMercado)];

        // 2. Casar ordenes DENTRO del propio agente (accion interna Java)
        subasta.casar(Modalidad, MinKwh, CIds, CCants, CPrecios, VIds, VCants, VPrecios, Acuerdos);

        .length(Acuerdos, NumAc);
        .concat("[SUBASTADOR] t=", T + 1, " modalidad=", Modalidad, " | acuerdos casados=", NumAc, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

        // 3. Ejecutar cada entrega fisica y notificar a las viviendas
        !procesar_lista_acuerdos(T, 1, Acuerdos);
        !enviar_acl(gestor_comunidad, tell, casacion_terminada(T)).

+!procesar_lista_acuerdos(_T, _Seq, []).

+!procesar_lista_acuerdos(T, Seq, [acuerdo(IdV, IdC, Q, P) | Resto])
    <-  .concat("sub_", T, "_", Seq, "_", IdV, "_", IdC, IdAc);
        !ejecutar_entrega_fisica(T, IdAc, IdV, IdC, Q, P, QEf, Exito, Motivo);

        .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        .concat("vivienda_", IdC, StrC);
        .term2string(AgC, StrC);

        if (Exito) {
            !enviar_acl(AgV, tell, resultado_subasta(T, venta, IdC, QEf, P, ok));
            !enviar_acl(AgC, tell, resultado_subasta(T, compra, IdV, QEf, P, ok));
        } else {
            !enviar_acl(AgV, tell, resultado_subasta(T, venta, IdC, 0.0, 0.0, rechazado(Motivo)));
            !enviar_acl(AgC, tell, resultado_subasta(T, compra, IdV, 0.0, 0.0, rechazado(Motivo)));
        };

        !procesar_lista_acuerdos(T, Seq + 1, Resto).

{ include("$jacamoJar/templates/common-cartago.asl") }
{ include("$jacamoJar/templates/common-moise.asl") }