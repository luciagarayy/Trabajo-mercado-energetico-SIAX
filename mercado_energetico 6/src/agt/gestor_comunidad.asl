// ============================================================================
// AGENTE: gestor_comunidad (Version 6)
// Rol Moise: gestor
// Coordina arranque, fases G1-G4, averias programadas, liquidacion y cierre,
// con barreras de arranque, fase y casacion escaladas con N.
// ============================================================================

{ include("inc/comun.asl") }

!iniciar_gestor.

+!iniciar_gestor
    <-  !obtener_wsp_entorno(WspId);

        lookupArtifact("reloj", ArtReloj)[wid(WspId)];
        focus(ArtReloj)[wid(WspId)];
        +art_reloj(ArtReloj);

        lookupArtifact("perfiles_energeticos", ArtPerfiles)[wid(WspId)];
        +art_perfiles(ArtPerfiles);

        lookupArtifact("instalacion_solar", ArtSolar)[wid(WspId)];
        +art_solar(ArtSolar);

        lookupArtifact("baterias", ArtBat)[wid(WspId)];
        +art_bat(ArtBat);

        lookupArtifact("mercado", ArtMercado)[wid(WspId)];
        +art_mercado(ArtMercado);

        lookupArtifact("permutador", ArtPerm)[wid(WspId)];
        +art_perm(ArtPerm);

        lookupArtifact("red_y_precios", ArtRed)[wid(WspId)];
        +art_red(ArtRed);

        lookupArtifact("metricas", ArtMetricas)[wid(WspId)];
        +art_metricas(ArtMetricas);

        obtenerConfigGeneral(TotalT, Mec, N, _MinKwh, _ResBat, _VPP)[artifact_id(ArtReloj)];
        obtenerConfigAverias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm)[artifact_id(ArtReloj)];

        +total_intervalos(TotalT);
        +mecanismo_activo(Mec);
        +num_viviendas(N);
        +config_averias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm);
        +solar_averiada(false);
        +perm_averiado(false);

        .print("[GESTOR] Esperando a que se inicialicen las ", N, " viviendas...");
        !esperar_arranque(N, 0);
        .print("[GESTOR] Todas listas. Iniciando simulacion (", Mec, ", ", TotalT, " periodos).");
        !ejecutar_simulacion(0).

// Barrera de arranque escalada con N
+!esperar_arranque(N, Int)
    :   art_reloj(ArtReloj)
    <-  obtenerListos(L)[artifact_id(ArtReloj)];
        MaxInt = 400 + (4 * N);
        if (L < N) {
            if (Int >= MaxInt) {
                .print("[GESTOR][AVISO] Arranque con viviendas incompletas (", L, "/", N, ").");
            } else {
                .wait(25);
                !esperar_arranque(N, Int + 1);
            };
        }.

// ----------------------------------------------------------------------------
// BUCLE DE PERIODOS (t = 0 .. TotalT - 1)
// ----------------------------------------------------------------------------
+!ejecutar_simulacion(T)
    :   total_intervalos(TotalT) & T >= TotalT &
        art_reloj(ArtReloj) & art_red(ArtRed) & art_metricas(ArtMetricas)
    <-  establecerFase("FIN_SIMULACION")[artifact_id(ArtReloj)];
        obtenerTotalesRed(CompRedKwh, VertRedKwh)[artifact_id(ArtRed)];
        finalizarYExportar(CompRedKwh, VertRedKwh)[artifact_id(ArtMetricas)];
        .print("[GESTOR] Simulacion terminada.");
        esperarCierreWeb[artifact_id(ArtMetricas)];
        .stopMAS.

+!ejecutar_simulacion(T)
    :   total_intervalos(TotalT) & T < TotalT &
        art_reloj(ArtReloj) & art_perfiles(ArtPerfiles) &
        art_solar(ArtSolar) & art_mercado(ArtMercado) &
        art_perm(ArtPerm) & art_metricas(ArtMetricas) &
        mecanismo_activo(Mec) & num_viviendas(N)
    <-  reiniciarIntervalo[artifact_id(ArtMercado)];
        reiniciarIntervalo[artifact_id(ArtPerm)];
        iniciarIntervalo(T)[artifact_id(ArtReloj)];

        // Aplicar averias programadas y reparar la bateria de control si toca
        !gestionar_averias_y_reparaciones(T);

        // Obtener clima e inicializar cabecera de vista/log
        obtenerClima(T, Clima, FactorSolar)[artifact_id(ArtPerfiles)];
        ?solar_averiada(SolAv);
        ?perm_averiado(PermAv);
        iniciarNuevoIntervaloVista(T, Clima, SolAv, PermAv)[artifact_id(ArtMetricas)];

        // FASE 1 (G1): Generacion solar y gestion previa de baterias
        generarEnIntervalo(Clima, FactorSolar)[artifact_id(ArtSolar)];
        actualizarFase(T, "FASE_1_BATERIAS")[artifact_id(ArtMetricas)];
        establecerFase("FASE_1_BATERIAS")[artifact_id(ArtReloj)];
        !esperar_confirmaciones(N, 0);

        // FASE 2 (G2): Balances individuales y balance comunitario B_com(t)
        actualizarFase(T, "FASE_2_BALANCES")[artifact_id(ArtMetricas)];
        establecerFase("FASE_2_BALANCES")[artifact_id(ArtReloj)];
        !esperar_confirmaciones(N, 0);
        calcularBalanceComunitario(BCom)[artifact_id(ArtMercado)];
        calcularMaximoCasable(MaxCas)[artifact_id(ArtMercado)];
        registrarCasableMaximo(MaxCas, BCom)[artifact_id(ArtMetricas)];

        // FASE 3 (G3): Intercambio interno segun mecanismo activo
        actualizarFase(T, "FASE_3_INTERCAMBIO")[artifact_id(ArtMetricas)];
        !ejecutar_fase3(T, Mec, N);

        // FASE 4 (G4): Liquidacion residual con la red externa
        actualizarFase(T, "FASE_4_LIQUIDACION")[artifact_id(ArtMetricas)];
        establecerFase("FASE_4_LIQUIDACION")[artifact_id(ArtReloj)];
        !liquidar_todas(1, N);

        obtenerDuracionMs(DurMs)[artifact_id(ArtReloj)];
        cerrarIntervalo(T, DurMs)[artifact_id(ArtMetricas)];

        if ((T + 1) mod 12 == 0 | T == 0) {
            .print("[GESTOR] t=", T + 1, "/", TotalT, " | Clima=", Clima,
                   " | B_com=", BCom, " kWh | tiempo=", DurMs, " ms");
        };

        esperarPausaWeb[artifact_id(ArtMetricas)];
        !ejecutar_simulacion(T + 1).

// ----------------------------------------------------------------------------
// COORDINACION DE FASE 3
// ----------------------------------------------------------------------------
+!ejecutar_fase3(_T, "SIN_MERCADO", _N)
    :   art_reloj(ArtReloj)
    <-  establecerFase("FASE_3_INTERCAMBIO")[artifact_id(ArtReloj)].

+!ejecutar_fase3(T, Mec, N)
    :   (Mec == "SUBASTA_UNIFORME" | Mec == "SUBASTA_DISCRIMINATORIA") &
        art_reloj(ArtReloj)
    <-  establecerFase("FASE_3_INTERCAMBIO")[artifact_id(ArtReloj)];
        !esperar_confirmaciones(N, 0);
        -casacion_terminada(T);
        !enviar_acl(subastador, achieve, ejecutar_casacion(T, Mec));
        !esperar_casacion(T, 0).

+!ejecutar_fase3(_T, Mec, _N)
    :   (Mec == "CNP" | Mec == "BILATERAL") &
        art_reloj(ArtReloj) & art_mercado(ArtMercado)
    <-  obtenerNumCompradoresActivos(NumComp)[artifact_id(ArtMercado)];
        if (NumComp > 0) {
            establecerFase("FASE_3_INTERCAMBIO")[artifact_id(ArtReloj)];
            !esperar_confirmaciones(NumComp, 0);
        }.

// Espera al subastador escalada con N
+!esperar_casacion(T, _Int) : casacion_terminada(T) <- true.
+!esperar_casacion(T, Int)
    :   num_viviendas(N)
    <-  MaxInt = 300 + (2 * N);
        if (Int >= MaxInt) {
            .print("[GESTOR][AVISO] Timeout esperando al subastador en t=", T + 1);
        } else {
            .wait(20);
            !esperar_casacion(T, Int + 1);
        }.

// Barrera de confirmaciones escalada con N
+!esperar_confirmaciones(Objetivo, _Int) : Objetivo <= 0 <- true.

+!esperar_confirmaciones(Objetivo, Int)
    :   art_reloj(ArtReloj) & num_viviendas(N)
    <-  obtenerConfirmaciones(C)[artifact_id(ArtReloj)];
        MaxInt = 200 + (2 * N);
        if (C < Objetivo) {
            if (Int >= MaxInt) {
                .print("[GESTOR][AVISO] Timeout en barrera (", C, "/", Objetivo, ").");
            } else {
                .wait(15);
                !esperar_confirmaciones(Objetivo, Int + 1);
            };
        }.

// Liquidacion residual con la red externa
+!liquidar_todas(Id, N) : Id > N <- true.

+!liquidar_todas(Id, N)
    :   art_mercado(ArtMercado) & art_red(ArtRed) & art_metricas(ArtMetricas)
    <-  obtenerSaldoResidual(Id, SaldoKwh)[artifact_id(ArtMercado)];
        liquidarResidual(Id, SaldoKwh, ImporteEur)[artifact_id(ArtRed)];
        registrarLiquidacionRed(Id, SaldoKwh, ImporteEur)[artifact_id(ArtMetricas)];
        !liquidar_todas(Id + 1, N).

// Averias programadas y reparacion de la bateria de la prueba de control
+!gestionar_averias_y_reparaciones(T)
    :   config_averias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm) &
        art_reloj(ArtReloj) & art_solar(ArtSolar) & art_perm(ArtPerm) &
        art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  consultarReparacionControl(T, IdRep)[artifact_id(ArtReloj)];
        if (IdRep > 0) {
            reparar(IdRep, SocRep)[artifact_id(ArtBat)];
            actualizarBateria(IdRep, SocRep, false)[artifact_id(ArtMetricas)];
            .concat("[REPARACION] t=", T + 1, " Bateria de vivienda_", IdRep, " restaurada (SoC=", SocRep, " kWh)", MsgRep);
            registrarEventoLog(MsgRep)[artifact_id(ArtMetricas)];
        };
        if (AvSol & T == TIniSol) {
            inyectarAveria[artifact_id(ArtSolar)];
            -+solar_averiada(true);
            .concat("[AVERIA] t=", T + 1, " Instalacion solar AVERIADA (generacion = 0.0000 kWh)", MsgS1);
            registrarEventoLog(MsgS1)[artifact_id(ArtMetricas)];
        };
        if (AvSol & T == TFinSol) {
            reparar[artifact_id(ArtSolar)];
            -+solar_averiada(false);
            .concat("[REPARACION] t=", T + 1, " Instalacion solar restaurada a ACTIVO", MsgS2);
            registrarEventoLog(MsgS2)[artifact_id(ArtMetricas)];
        };
        if (AvPerm & T == TIniPerm) {
            inyectarAveria[artifact_id(ArtPerm)];
            -+perm_averiado(true);
            .concat("[AVERIA] t=", T + 1, " Permutador central AVERIADO (sin intercambios P2P)", MsgP1);
            registrarEventoLog(MsgP1)[artifact_id(ArtMetricas)];
        };
        if (AvPerm & T == TFinPerm) {
            reparar[artifact_id(ArtPerm)];
            -+perm_averiado(false);
            .concat("[REPARACION] t=", T + 1, " Permutador central restaurado a ACTIVO", MsgP2);
            registrarEventoLog(MsgP2)[artifact_id(ArtMetricas)];
        }.

{ include("$jacamoJar/templates/common-cartago.asl") }
{ include("$jacamoJar/templates/common-moise.asl") }