// ============================================================================
// MODULO: subasta.asl (Version 6)
// Envio de ordenes de compra y venta (kWh, EUR/kWh) al artefacto pasivo Mercado
// en cada ronda. Solo se vende energia de bateria por encima de la reserva.
// ============================================================================

// Se calcula en cada ronda lo que falta por comprar o queda por vender: quien no ha casado
// (o solo en parte) vuelve a entrar en la siguiente ronda.
+!participar_subasta_doble(T, R)
    :   id_vivienda(Id) & tiene_bateria(TieneBat) & min_kwh(MinKwh) &
        art_red(ArtRed) & art_mercado(ArtMercado) & art_bat(ArtBat)
    <-  obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
        obtenerDeficitPendiente(Id, Dem)[artifact_id(ArtMercado)];
        if (Dem > 0.0000001) {
            // En la ronda 1 se envia aunque no llegue al minimo: el Mercado responde el motivo
            if (R == 1 | Dem >= MinKwh - 0.0000001) {
                !calcular_oferta_compra(PVenta, PCompra, PMax);
                registrarOrdenCompra(T, R, Id, Dem, PMax, Aceptada, Motivo)[artifact_id(ArtMercado)];
                !anotar_orden(T, R, "COMPRA", orden_compra(Id, Dem, PMax), Dem, PMax, Aceptada, Motivo);
            };
        } elif (TieneBat) {
            // La oferta publicada baja con cada venta; una bateria averiada ya no ofrece nada
            consultarOfertaBateria(Id, OfMercado)[artifact_id(ArtMercado)];
            consultarExcedenteOfertable(Id, OfBateria)[artifact_id(ArtBat)];
            .min([OfMercado, OfBateria], Of);
            if (Of > 0.0000001 & (R == 1 | Of >= MinKwh - 0.0000001)) {
                !calcular_oferta_venta(PVenta, PCompra, PMin);
                registrarOrdenVenta(T, R, Id, Of, PMin, Aceptada, Motivo)[artifact_id(ArtMercado)];
                !anotar_orden(T, R, "VENTA", orden_venta(Id, Of, PMin), Of, PMin, Aceptada, Motivo);
            };
        }.

// Contabiliza el mensaje y deja en el log si la orden se ha aceptado o por que no
+!anotar_orden(T, R, Tipo, Orden, Q, P, Aceptada, Motivo)
    :   id_vivienda(Id) & art_metricas(ArtMetricas)
    <-  .term2string(Orden, Txt);
        .length(Txt, Chars);
        registrarMensajeACL(Chars)[artifact_id(ArtMetricas)];
        if (Aceptada) { Estado = "ACEPTADA"; } else { .concat("RECHAZADA (", Motivo, ")", Estado); };
        .concat("[SUBASTA] t=", T + 1, " ronda=", R, " vivienda_", Id, " orden de ", Tipo, " ", Q,
                " kWh a ", P, " EUR/kWh: ", Estado, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)].

+resultado_subasta(T, Tipo, Otro, Q, P, Estado)
    :   id_vivienda(Id) & art_metricas(ArtMetricas)
    <-  .concat("[SUBASTA RES] t=", T + 1, " vivienda_", Id, " (", Tipo, " con viv_", Otro,
                "): q=", Q, " kWh, p=", P, " EUR/kWh, estado=", Estado, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)].