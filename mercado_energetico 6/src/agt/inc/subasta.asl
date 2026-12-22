// ============================================================================
// MODULO: subasta.asl (Version 6)
// Envio de ordenes de compra y venta (kWh, EUR/kWh) al artefacto pasivo Mercado,
// respetando el umbral comun minimo_intercambio_kwh.
// ============================================================================

+!participar_subasta_doble(T)
    :   id_vivienda(Id) & balance_actual(Bal) & bateria_ofertable(BatOf) &
        min_kwh(MinKwh) & art_red(ArtRed) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
        if (Bal < -0.0000001) {
            Dem = math.round((-Bal) * 10000) / 10000;
            if (Dem >= MinKwh - 0.0000001) {
                !calcular_oferta_compra(PVenta, PCompra, PMax);
                registrarOrdenCompra(Id, Dem, PMax)[artifact_id(ArtMercado)];
                .term2string(orden_compra(Id, Dem, PMax), Txt);
                .length(Txt, Chars);
                registrarMensajeACL(Chars)[artifact_id(ArtMetricas)];
                .concat("[SUBASTA] t=", T + 1, " vivienda_", Id, " registra COMPRA ", Dem,
                        " kWh a max ", PMax, " EUR/kWh", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];
            };
        } elif (Bal > 0.0000001 | BatOf > 0.0000001) {
            if (Bal > 0.0) { Exc = Bal; } else { Exc = 0.0; };
            TotalOf = math.round((Exc + BatOf) * 10000) / 10000;
            if (TotalOf >= MinKwh - 0.0000001) {
                !calcular_oferta_venta(PVenta, PCompra, PMin);
                registrarOrdenVenta(Id, TotalOf, PMin)[artifact_id(ArtMercado)];
                .term2string(orden_venta(Id, TotalOf, PMin), Txt);
                .length(Txt, Chars);
                registrarMensajeACL(Chars)[artifact_id(ArtMetricas)];
                .concat("[SUBASTA] t=", T + 1, " vivienda_", Id, " registra VENTA ", TotalOf,
                        " kWh (dir=", Exc, ", bat=", BatOf, ") a min ", PMin, " EUR/kWh", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];
            };
        }.

+resultado_subasta(T, Tipo, Otro, Q, P, Estado)
    :   id_vivienda(Id) & art_metricas(ArtMetricas)
    <-  .concat("[SUBASTA RES] t=", T + 1, " vivienda_", Id, " (", Tipo, " con viv_", Otro,
                "): q=", Q, " kWh, p=", P, " EUR/kWh, estado=", Estado, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)].