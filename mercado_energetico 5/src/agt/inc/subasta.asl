// ============================================================================
// MODULO: subasta.asl
// Envio de ordenes de compra y venta al artefacto pasivo Mercado.
// ============================================================================

+!participar_subasta_doble(T)
    :   id_vivienda(Id) & balance_actual(Bal) & bateria_ofertable(BatOf) &
        art_red(ArtRed) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
        if (Bal < 0) {
            Dem = -Bal;
            !calcular_oferta_compra(PVenta, PCompra, PMax);
            registrarOrdenCompra(Id, Dem, PMax)[artifact_id(ArtMercado)];
            .term2string(orden_compra(Id, Dem, PMax), Txt);
            .length(Txt, Bytes);
            registrarMensajeACL(Bytes)[artifact_id(ArtMetricas)];
            .concat("[SUBASTA] t=", T, " vivienda_", Id, " registra COMPRA ", Dem,
                    " Wh a max ", PMax, " cent/kWh", MsgLog);
            registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];
        } elif (Bal > 0 | BatOf > 0) {
            if (Bal > 0) { Exc = Bal; } else { Exc = 0; };
            TotalOf = Exc + BatOf;
            !calcular_oferta_venta(PVenta, PCompra, PMin);
            registrarOrdenVenta(Id, TotalOf, PMin)[artifact_id(ArtMercado)];
            .term2string(orden_venta(Id, TotalOf, PMin), Txt);
            .length(Txt, Bytes);
            registrarMensajeACL(Bytes)[artifact_id(ArtMetricas)];
            .concat("[SUBASTA] t=", T, " vivienda_", Id, " registra VENTA ", TotalOf,
                    " Wh (dir=", Exc, ", bat=", BatOf, ") a min ", PMin, " cent/kWh", MsgLog);
            registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];
        }.

+resultado_subasta(T, Tipo, Otro, Q, P, Estado)
    :   id_vivienda(Id) & art_metricas(ArtMetricas)
    <-  .concat("[SUBASTA RES] t=", T, " vivienda_", Id, " (", Tipo, " con viv_", Otro,
                "): q=", Q, " Wh, p=", P, " cent, estado=", Estado, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)].