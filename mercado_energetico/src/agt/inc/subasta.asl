// Precio limite de una orden que conserva sus condiciones entre rondas.
+!precio_orden(Mec, Bal, Of, P)
    :   (Mec == "SUBASTA_UNIFORME" | Mec == "SUBASTA_DISCRIMINATORIA") & art_red(Red)
    <-  obtenerPrecios(PVenta, PCompra)[artifact_id(Red)];
        if (Bal < 0) { !calcular_oferta_compra(PVenta, PCompra, P); }
        elif (Of > 0) { !calcular_oferta_venta(PVenta, PCompra, P); }
        else { P = 0.0; }.
+!precio_orden(_Mec, _Bal, _Of, 0.0).

+resultado_subasta(T, Tipo, Otro, Q, P, Estado)
    :   id_vivienda(Id) & art_metricas(ArtMetricas)
    <-  .concat("[SUBASTA RES] t=", T + 1, " vivienda_", Id, " (", Tipo, " con viv_", Otro,
                "): q=", Q, " kWh, p=", P, " EUR/kWh, estado=", Estado, MsgLog);
        registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)].