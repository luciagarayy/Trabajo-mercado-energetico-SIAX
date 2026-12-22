// ============================================================================
// MODULO: comun.asl (Version 6)
// 1) Localiza entorno_comunidad para evitar buscar artefactos en comunidad_org.
// 2) Envio ACL midiendo caracteres del contenido serializado (.term2string).
// 3) Flujo explicito de entrega fisica controlado por el agente (kWh y EUR).
// ============================================================================

+!obtener_wsp_entorno(WspId)
    :   joined(Nombre, WspId) &
        .term2string(Nombre, S) &
        .substring("entorno_comunidad", S)
    <-  true.

+!obtener_wsp_entorno(WspId)
    <-  joinWorkspace("/main/entorno_comunidad", WspId).

+!enviar_acl(Destino, Perf, Contenido)
    :   art_metricas(ArtMetricas)
    <-  .term2string(Contenido, Texto);
        .length(Texto, Chars);
        registrarMensajeACL(Chars)[artifact_id(ArtMetricas)];
        .my_name(Yo);
        .concat("[ACL] ", Yo, " -> ", Destino, " (", Perf, "): ", Texto, Linea);
        registrarDetalleLog(Linea)[artifact_id(ArtMetricas)];
        .send(Destino, Perf, Contenido).

// Flujo atomico de entrega fisica:
// validar precio -> reservar -> prueba control averia -> permutador -> bateria -> confirmar/revertir
+!ejecutar_entrega_fisica(T, IdAcuerdo, IdV, IdC, QSol, PrecioEur, QFinal, Exito, MotivoFinal)
    :   art_reloj(ArtReloj) & art_mercado(ArtMercado) & art_red(ArtRed) &
        art_perm(ArtPerm) & art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  // 1. Comprobar norma de banda de precios [p_red_venta, p_red_compra] EUR/kWh
        validarPrecioNorma(PrecioEur, PrecioOk)[artifact_id(ArtRed)];
        if (not PrecioOk) {
            registrarRechazo(IdV, IdC, QSol, "PRECIO_FUERA_BANDA")[artifact_id(ArtMetricas)];
            QFinal = 0.0;
            Exito = false;
            MotivoFinal = "PRECIO_FUERA_BANDA";
        } else {
            // 2. Reserva atomica en Mercado (evita doble venta y acuerdos duplicados)
            reservarAcuerdo(IdAcuerdo, IdV, IdC, QSol, PrecioEur, QRes, DeDir, DeBat, OkRes, MotRes)[artifact_id(ArtMercado)];
            if (not OkRes) {
                if (MotRes \== "SIN_SALDO_DISPONIBLE" & MotRes \== "BAJO_MINIMO_INTERCAMBIO") {
                    registrarRechazo(IdV, IdC, QSol, MotRes)[artifact_id(ArtMetricas)];
                } else {
                    .concat("[INFO] t=", T, " ", IdAcuerdo, " omitido: ", MotRes, MsgOm);
                    registrarDetalleLog(MsgOm)[artifact_id(ArtMetricas)];
                };
                QFinal = 0.0;
                Exito = false;
                MotivoFinal = MotRes;
            } else {
                // 3. Prueba de control (Seccion 4.5): averia en bateria emisora justo antes de entregar
                comprobarAveriaControl(T, IdV, DeBat, DispararAv)[artifact_id(ArtReloj)];
                if (DispararAv) {
                    inyectarAveria(IdV, SocAv)[artifact_id(ArtBat)];
                    actualizarBateria(IdV, SocAv, true)[artifact_id(ArtMetricas)];
                    .concat("[PRUEBA CONTROL] t=", T + 1, " Averia inyectada en bateria de vivienda_", IdV,
                            " antes de entrega (carga conservada: ", SocAv, " kWh)", MsgAv);
                    registrarEventoLog(MsgAv)[artifact_id(ArtMetricas)];
                };

                // 4. Transferencia fisica en permutador (E_max con entrega parcial + fusible gG)
                ejecutarTransferencia(IdAcuerdo, IdV, IdC, QRes, QEnt, OkTrans, MotTrans, FlujoTotal)[artifact_id(ArtPerm)];
                actualizarFlujoPermutador(FlujoTotal)[artifact_id(ArtMetricas)];

                if (not OkTrans) {
                    cancelarReserva(IdAcuerdo)[artifact_id(ArtMercado)];
                    registrarRechazo(IdV, IdC, QRes, MotTrans)[artifact_id(ArtMetricas)];
                    QFinal = 0.0;
                    Exito = false;
                    MotivoFinal = MotTrans;
                } else {
                    // 5. Descuento en bateria emisora si parte de la entrega sale de bateria
                    if (QEnt > DeDir + 0.0000001) {
                        BatUsada = math.round((QEnt - DeDir) * 10000) / 10000;
                    } else {
                        BatUsada = 0.0;
                    };

                    descontarVenta(IdV, BatUsada, OkBat, MotBat, NuevoSoc)[artifact_id(ArtBat)];
                    if (OkBat) {
                        if (BatUsada > 0.0000001) {
                            actualizarBateria(IdV, NuevoSoc, false)[artifact_id(ArtMetricas)];
                        };
                        confirmarEntrega(IdAcuerdo, QEnt)[artifact_id(ArtMercado)];
                        registrarTransaccion(IdV, IdC, QEnt, PrecioEur)[artifact_id(ArtMetricas)];
                        QFinal = QEnt;
                        Exito = true;
                        MotivoFinal = MotTrans;
                    } else {
                        // Fallo en bateria (averia): revertir permutador y cancelar reserva sin cobro
                        revertirTransferencia(IdAcuerdo, IdV, IdC, QEnt, FlujoRev)[artifact_id(ArtPerm)];
                        actualizarFlujoPermutador(FlujoRev)[artifact_id(ArtMetricas)];
                        cancelarReserva(IdAcuerdo)[artifact_id(ArtMercado)];
                        registrarRechazo(IdV, IdC, QRes, MotBat)[artifact_id(ArtMetricas)];
                        QFinal = 0.0;
                        Exito = false;
                        MotivoFinal = MotBat;
                    };
                };
            };
        }.