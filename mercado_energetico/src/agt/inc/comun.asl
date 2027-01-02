// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - comun.asl
// [COM-1]  Localizacion del workspace fisico entorno_comunidad
// [COM-2]  Vinculacion al esquema Moise (esquema_15m) y compromiso de misiones
// [COM-3]  Envio ACL midiendo numero de mensajes y caracteres reales
// [COM-4]  Registro de eventos de Plan B (comprador y vendedor)
// [COM-5]  Flujo de entrega fisica controlado por el agente (Fig. 3 y Tabla 7)
// [COM-6]  Validacion de banda tarifaria de red (restriccion 3)
// [COM-7]  Reserva atomica e idempotente en Mercado (evita doble venta/duplicados)
// [COM-8]  Prueba de control de averia en bateria antes de entrega (Sec. 4.5)
// [COM-9]  Paso por permutador: limite E_max con entrega parcial y fusible gG
// [COM-10] Descuento en bateria emisora o reversion segura sin cobro ante fallo
// ============================================================================

// ============================================================================
// MODULO: comun.asl (Version 6)
// 1) Localiza entorno_comunidad para evitar buscar artefactos en comunidad_org.
// 2) Envio ACL midiendo caracteres del contenido serializado (.term2string).
// 3) Flujo explicito de entrega fisica controlado por el agente (kWh y EUR).
// ============================================================================

+!obtener_wsp_entorno(WspId) // [COM-1]
    :   joined(Nombre, WspId) &
        .term2string(Nombre, S) &
        .substring("entorno_comunidad", S)
    <-  true.

+!obtener_wsp_entorno(WspId)
    <-  joinWorkspace("/main/entorno_comunidad", WspId).

// El alta en el grupo y la autorizacion del esquema son eventos distintos.
// Cada agente espera solo sus propios perceptos. El limite evita quedar colgado.
rol_propio(Yo) :- play(Yo, _, comunidad_grp).
rol_propio(Yo) :- comunidad_org::play(Yo, _, comunidad_grp).

habilitada(Yo,M) :- permission(Yo, responsible(comunidad_grp,esquema_15m), committed(Yo,M,esquema_15m), _).
habilitada(Yo,M) :- obligation(Yo, responsible(comunidad_grp,esquema_15m), committed(Yo,M,esquema_15m), _).

+!vincular_esquema // [COM-2]
    <-  .my_name(Yo);
        .wait(rol_propio(Yo), 60000);
        ?rol_propio(Yo);
        ?joined_organizacion(W);
        lookupArtifact("esquema_15m", E)[wid(W)];
        +mi_esquema(E).

joined_organizacion(W) :- joined(N, W) & .term2string(N, S) & .substring("comunidad_org", S).

+!asumir(M) : mi_esquema(E) & art_metricas(A)
    <-  .my_name(Yo);
        .wait(habilitada(Yo,M), 60000);
        ?habilitada(Yo,M);
        commitMission(M)[artifact_id(E)];
        .concat("[MOISE] ", Yo, " compromiso ", M, Msg);
        registrarDetalleLog(Msg)[artifact_id(A)].

+!enviar_acl(Destino, Perf, Contenido) // [COM-3]
    :   art_metricas(ArtMetricas)
    <-  .term2string(Contenido, Texto);
        .length(Texto, Chars);
        registrarMensajeACL(Chars)[artifact_id(ArtMetricas)];
        .my_name(Yo);
        .concat("[ACL] ", Yo, " -> ", Destino, " (", Perf, "): ", Texto, Linea);
        registrarDetalleLog(Linea)[artifact_id(ArtMetricas)];
        .send(Destino, Perf, Contenido).

// Deja constancia (tambien con log_detallado=false) de cada compra por encima del limite propio
// pero por debajo del precio de la red. Solo "[PLAN B]" cuenta como uso; el intento fallido no.
+!anotar_plan_b(Protocolo, T, IdC, IdV, PMax, P, Q, true, _Mot) // [COM-4]
    :   art_metricas(ArtMetricas)
    <-  .concat("[PLAN B] ", Protocolo, " t=", T + 1, " vivienda_", IdC, " compra ", Q, " kWh a vivienda_", IdV,
                " a ", P, " EUR/kWh (su maximo era ", PMax, ")", Msg);
        registrarEventoLog(Msg)[artifact_id(ArtMetricas)].
+!anotar_plan_b(Protocolo, T, IdC, IdV, _PMax, P, _Q, false, Mot)
    :   art_metricas(ArtMetricas)
    <-  .concat("[PLAN B FALLIDO] ", Protocolo, " t=", T + 1, " vivienda_", IdC, " con vivienda_", IdV,
                " a ", P, " EUR/kWh: ", Mot, Msg);
        registrarEventoLog(Msg)[artifact_id(ArtMetricas)].

// Plan B del vendedor: el prefijo "[PLAN B]" hace que usos_plan_b cuente el uso.
+!anotar_plan_b_vendedor(T, IdC, IdV, Precio, Q)
    :   art_metricas(ArtMetricas)
    <-  .concat("[PLAN B VENDEDOR ENTREGADO t=", T + 1, " vivienda_", IdV, " vende ", Q,
            " kWh a vivienda_", IdC, " a ", Precio, " EUR/kWh (mejor que verter a la red)", Msg);
        registrarEventoLog(Msg)[artifact_id(ArtMetricas)].

// Conta el uso en el instante en que el vendedor decide ofrecer la venta (plan B vendedor).
+!anotar_plan_b_vendedor_oferta(T, IdV, IdO, Precio)
    :   art_metricas(ArtMetricas)
    <-  .concat("[PLAN B] VENDEDOR OFERTA t=", T + 1, " vivienda_", IdV, " ofrece vender a vivienda_", IdO,
            " a ", Precio, " EUR/kWh (plan B vendedor)", Msg);
        registrarEventoLog(Msg)[artifact_id(ArtMetricas)].

// Entrega con reserva y compensacion de fallos previstos entre artefactos:
// validar precio -> reservar -> prueba control averia -> permutador -> bateria -> confirmar/revertir
+!ejecutar_entrega_fisica(T, IdAcuerdo, IdV, IdC, QSol, PrecioEur, QFinal, Exito, MotivoFinal) // [COM-5]
    :   art_reloj(ArtReloj) & art_mercado(ArtMercado) & art_red(ArtRed) &
        art_perm(ArtPerm) & art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  // 1. Comprobar norma de banda de precios [p_red_venta, p_red_compra] EUR/kWh
        validarPrecioNorma(PrecioEur, PrecioOk)[artifact_id(ArtRed)]; // [COM-6]
        if (not PrecioOk) {
            registrarRechazo(IdV, IdC, QSol, "PRECIO_FUERA_BANDA")[artifact_id(ArtMetricas)];
            QFinal = 0.0;
            Exito = false;
            MotivoFinal = "PRECIO_FUERA_BANDA";
        } else {
            // 2. Reserva atomica en Mercado (evita doble venta y acuerdos duplicados)
            reservarAcuerdo(T, IdAcuerdo, IdV, IdC, QSol, PrecioEur, QRes, OkRes, MotRes)[artifact_id(ArtMercado)]; // [COM-7]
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
                comprobarAveriaControl(T, IdV, QRes, DispararAv)[artifact_id(ArtReloj)]; // [COM-8]
                if (DispararAv) {
                    inyectarAveria(IdV, SocAv)[artifact_id(ArtBat)];
                    actualizarBateria(IdV, SocAv, true)[artifact_id(ArtMetricas)];
                    .concat("[PRUEBA CONTROL] t=", T + 1, " Averia inyectada en bateria de vivienda_", IdV,
                            " antes de entrega (carga conservada: ", SocAv, " kWh)", MsgAv);
                    registrarEventoLog(MsgAv)[artifact_id(ArtMetricas)];
                };

                // 4. Transferencia fisica en permutador (E_max con entrega parcial + fusible gG)
                ejecutarTransferencia(IdAcuerdo, IdV, IdC, QRes, QEnt, OkTrans, MotTrans, FlujoTotal)[artifact_id(ArtPerm)]; // [COM-9]
                actualizarFlujoPermutador(FlujoTotal)[artifact_id(ArtMetricas)];

                if (not OkTrans) {
                    cancelarReserva(IdAcuerdo)[artifact_id(ArtMercado)];
                    registrarRechazo(IdV, IdC, QRes, MotTrans)[artifact_id(ArtMetricas)];
                    QFinal = 0.0;
                    Exito = false;
                    MotivoFinal = MotTrans;
                } else {
                    // 5. Descuento en la bateria emisora (toda la venta sale de la bateria)
                    descontarVenta(IdAcuerdo, IdV, QEnt, OkBat, MotBat, NuevoSoc)[artifact_id(ArtBat)]; // [COM-10]
                    if (OkBat) {
                        actualizarBateria(IdV, NuevoSoc, false)[artifact_id(ArtMetricas)];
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