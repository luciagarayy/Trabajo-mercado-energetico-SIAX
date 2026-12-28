// ============================================================================
// AGENTE: gestor_comunidad (Version 6)
// Rol Moise: gestor
// Coordina arranque, fases G1-G4, averias programadas, liquidacion y cierre,
// con barreras de arranque, fase y casacion escaladas con N.
// Las barreras son reactivas: el gestor no pregunta en bucle, sino que pasa de fase al
// recibir el evento de la propiedad observable del Reloj o al saltar el tiempo limite.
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
        obtenerConfigSubasta(MaxRondas, _Limite)[artifact_id(ArtReloj)];
        obtenerConfigAverias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm)[artifact_id(ArtReloj)];

        +total_intervalos(TotalT);
        +mecanismo_activo(Mec);
        +num_viviendas(N);
        +config_averias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm);
        +solar_averiada(false);
        +perm_averiado(false);

        +subasta_max_rondas(MaxRondas);
        +num_barrera(0);
        +acuerdos_ronda(0);

        // El JCM asigna el rol. Esperar la confirmacion de Moise para el propio gestor.
        .wait(play(gestor_comunidad, gestor, comunidad_grp), 15000);
        .print("[GESTOR] Esperando a que se inicialicen las ", N, " viviendas...");
        !abrir_barrera(0, "ARRANQUE", N, 10000 + (100 * N), arrancar).

-!iniciar_gestor
    <-  .print("[INCOMPLETA] No se pudo iniciar el gestor. Revisar los artefactos y el rol en Moise.");
        .stopMAS.

+!continuar(arrancar, _T)
    :   mecanismo_activo(Mec) & total_intervalos(TotalT)
    <-  .print("[GESTOR] Iniciando simulacion (", Mec, ", ", TotalT, " periodos).");
        !!ejecutar_simulacion(0).

// ----------------------------------------------------------------------------
// BARRERAS REACTIVAS
//   barrera(K, T, Fase, Objetivo, Siguiente): barrera K abierta en el periodo T.
//   Se supera cuando han confirmado todas las viviendas esperadas o cuando vence su limite;
//   entonces se lanza !continuar(Siguiente, T). Solo puede superarse una vez.
// ----------------------------------------------------------------------------
+!abrir_barrera(T, Fase, Objetivo, LimiteMs, Siguiente)
    <-  ?num_barrera(K0);
        K = K0 + 1;
        -+num_barrera(K);
        +barrera(K, T, Fase, Objetivo, Siguiente);
        .concat("now +", LimiteMs, Cuando);
        .at(Cuando, {+!vence_barrera(K)});
        !revisar_barrera(K).

// Barrera de fase (o de ronda de subasta) con limite escalado con N
+!abrir_barrera_fase(T, Fase, Objetivo, Siguiente)
    :   num_viviendas(N)
    <-  !abrir_barrera(T, Fase, Objetivo, 3000 + (30 * N), Siguiente).

// Eventos del Reloj: ha llegado una confirmacion mas
+confirmaciones_fase(C)
    :   barrera(K, _, Fase, Objetivo, _) & Fase \== "ARRANQUE" & Fase \== "CASACION" & C >= Objetivo
    <-  !revisar_barrera(K).

+listos_count(L)
    :   barrera(K, _, "ARRANQUE", Objetivo, _) & L >= Objetivo
    <-  !revisar_barrera(K).

// Se comprueba en el Reloj quien falta: descarta eventos que fueran de la fase anterior
+!revisar_barrera(K)
    :   barrera(K, _, Fase, _, _) & Fase \== "CASACION"
    <-  !obtener_pendientes(Fase, Pendientes);
        if (.empty(Pendientes)) {
            !superar_barrera(K);
        }.
+!revisar_barrera(_K) <- true.

+!obtener_pendientes("ARRANQUE", Ids) : art_reloj(ArtReloj) <- obtenerNoListos(Ids)[artifact_id(ArtReloj)].
+!obtener_pendientes(_Fase, Ids)      : art_reloj(ArtReloj) <- obtenerPendientes(Ids)[artifact_id(ArtReloj)].

@superar_barrera[atomic]
+!superar_barrera(K)
    :   barrera(K, T, Fase, Objetivo, Siguiente)
    <-  -barrera(K, T, Fase, Objetivo, Siguiente);
        !!continuar(Siguiente, T).
+!superar_barrera(_K) <- true.

// Tiempo limite agotado (si la barrera ya se supero, no hace nada)
+!vence_barrera(K)
    :   barrera(K, T, "CASACION", _, _) & art_metricas(ArtMetricas)
    <-  .concat("t=", T + 1, " el subastador no termina la casacion a tiempo", Msg);
        registrarAvisoBarrera(Msg)[artifact_id(ArtMetricas)];
        !abortar_periodo(T, "casacion sin confirmar").
+!vence_barrera(K)
    :   barrera(K, T, Fase, _, _)
    <-  !obtener_pendientes(Fase, Pendientes);
        !avisar_retrasadas(T, Fase, Pendientes);
        !superar_barrera(K).
+!vence_barrera(_K) <- true.

+!avisar_retrasadas(_T, _Fase, []).
+!avisar_retrasadas(T, "ARRANQUE", [Id | Resto])
    :   art_metricas(ArtMetricas)
    <-  .concat("arranque: vivienda_", Id, " no se ha inicializado a tiempo", Msg);
        registrarAvisoBarrera(Msg)[artifact_id(ArtMetricas)];
        !avisar_retrasadas(T, "ARRANQUE", Resto).
+!avisar_retrasadas(T, Fase, [Id | Resto])
    :   art_reloj(ArtReloj) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  excluirVivienda(Id)[artifact_id(ArtReloj)];
        excluirVivienda(Id)[artifact_id(ArtMercado)];
        .concat("t=", T + 1, " ", Fase, ": vivienda_", Id,
                " no confirma a tiempo; queda fuera del periodo y se liquida con la red", Msg);
        registrarAvisoBarrera(Msg)[artifact_id(ArtMetricas)];
        !avisar_retrasadas(T, Fase, Resto).

// ----------------------------------------------------------------------------
// PERIODOS (t = 0 .. TotalT - 1)
// ----------------------------------------------------------------------------
+!ejecutar_simulacion(T)
    :   total_intervalos(TotalT) & T >= TotalT &
        art_reloj(ArtReloj) & art_red(ArtRed) & art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  establecerFase("FIN_SIMULACION", _)[artifact_id(ArtReloj)];
        !liquidar_atrasados;
        obtenerTotalesRed(CompRedKwh, VertRedKwh)[artifact_id(ArtRed)];
        obtenerTotalesBaterias(CargaIni, CargaFin, Perdidas)[artifact_id(ArtBat)];
        finalizarYExportar(CompRedKwh, VertRedKwh, CargaIni, CargaFin, Perdidas)[artifact_id(ArtMetricas)];
        .print("[GESTOR] Simulacion terminada.");
        esperarCierreWeb[artifact_id(ArtMetricas)];
        .stopMAS.

+!ejecutar_simulacion(T)
    :   total_intervalos(TotalT) & T < TotalT &
        art_reloj(ArtReloj) & art_perfiles(ArtPerfiles) &
        art_solar(ArtSolar) & art_mercado(ArtMercado) &
        art_perm(ArtPerm) & art_metricas(ArtMetricas)
    <-  reiniciarIntervalo(T)[artifact_id(ArtMercado)];
        reiniciarIntervalo[artifact_id(ArtPerm)];
        iniciarIntervalo(T)[artifact_id(ArtReloj)];

        // Aplicar averias programadas y reparar la bateria de control si toca
        !gestionar_averias_y_reparaciones(T);

        // Obtener clima e inicializar cabecera de vista/log
        obtenerClima(T, Clima, FactorSolar)[artifact_id(ArtPerfiles)];
        -+clima_actual(Clima);
        ?solar_averiada(SolAv);
        ?perm_averiado(PermAv);
        iniciarNuevoIntervaloVista(T, Clima, SolAv, PermAv)[artifact_id(ArtMetricas)];

        // FASE 1 (G1): Generacion solar y gestion previa de baterias
        generarEnIntervalo(Clima, FactorSolar)[artifact_id(ArtSolar)];
        actualizarFase(T, "FASE_1_BATERIAS")[artifact_id(ArtMetricas)];
        establecerFase("FASE_1_BATERIAS", Esperadas)[artifact_id(ArtReloj)];
        !abrir_barrera_fase(T, "FASE_1_BATERIAS", Esperadas, fase2).

// FASE 2 (G2): Oferta de bateria y balance comunitario B_com(t)
+!continuar(fase2, T)
    :   art_reloj(ArtReloj) & art_metricas(ArtMetricas)
    <-  actualizarFase(T, "FASE_2_BALANCES")[artifact_id(ArtMetricas)];
        establecerFase("FASE_2_BALANCES", Esperadas)[artifact_id(ArtReloj)];
        !abrir_barrera_fase(T, "FASE_2_BALANCES", Esperadas, fase3).

// FASE 3 (G3): Intercambio interno segun mecanismo activo
+!continuar(fase3, T)
    :   art_mercado(ArtMercado) & art_metricas(ArtMetricas) & mecanismo_activo(Mec)
    <-  calcularBalanceComunitario(BCom)[artifact_id(ArtMercado)];
        -+balance_comunitario(BCom);
        calcularMaximoCasable(MaxCas)[artifact_id(ArtMercado)];
        registrarCasableMaximo(MaxCas, BCom)[artifact_id(ArtMetricas)];

        // Sin ofertas de bateria o sin demanda no se abre una ronda vacia.
        consultarInteresados(_EnCola, HayDosLados)[artifact_id(ArtMercado)];
        if (Mec == "SIN_MERCADO" | not HayDosLados) {
            !continuar(fase4, T);
        } else {
            actualizarFase(T, "FASE_3_INTERCAMBIO")[artifact_id(ArtMetricas)];
            abrirIntercambio[artifact_id(ArtMercado)];
            !ejecutar_fase3(T, Mec);
        }.

// FASE 4 (G4): Liquidacion residual con la red externa
+!continuar(fase4, T)
    :   art_reloj(ArtReloj) & art_mercado(ArtMercado) & art_metricas(ArtMetricas) &
        num_viviendas(N) & total_intervalos(TotalT)
    <-  cerrarIntercambio(Limpio)[artifact_id(ArtMercado)];
        if (not Limpio) {
            .concat("t=", T + 1, " queda alguna entrega entre vecinos sin terminar al liquidar", MsgC);
            registrarAvisoBarrera(MsgC)[artifact_id(ArtMetricas)];
            !abortar_periodo(T, "quedan entregas pendientes");
        };
        actualizarFase(T, "FASE_4_LIQUIDACION")[artifact_id(ArtMetricas)];
        establecerFase("FASE_4_LIQUIDACION", _)[artifact_id(ArtReloj)];
        !liquidar_atrasados;
        !liquidar_todas(T, 1, N);

        obtenerDuracionMs(DurMs)[artifact_id(ArtReloj)];
        cerrarIntervalo(T, DurMs)[artifact_id(ArtMetricas)];

        if ((T + 1) mod 12 == 0 | T == 0) {
            ?clima_actual(Clima);
            ?balance_comunitario(BCom);
            .print("[GESTOR] t=", T + 1, "/", TotalT, " | Clima=", Clima,
                   " | B_com=", BCom, " kWh | tiempo=", DurMs, " ms");
        };

        esperarPausaWeb[artifact_id(ArtMetricas)];
        !!ejecutar_simulacion(T + 1).

// ----------------------------------------------------------------------------
// COORDINACION DE FASE 3
// ----------------------------------------------------------------------------
// Si hay una reserva sin resolver, no exportar un dia como si fuera valido.
+!abortar_periodo(T, Motivo) : art_metricas(A)
    <-  .concat("[INCOMPLETA] t=", T + 1, " ", Motivo, ". Se detiene sin publicar un resumen.", Msg);
        registrarEventoLog(Msg)[artifact_id(A)];
        .print(Msg);
        .stopMAS;
        .fail.

+!ejecutar_fase3(T, Mec)
    :   (Mec == "CNP" | Mec == "BILATERAL") &
        art_reloj(ArtReloj) & art_mercado(ArtMercado)
    <-  obtenerCompradoresActivos(Compradores)[artifact_id(ArtMercado)];
        if (.empty(Compradores)) {
            !continuar(fase4, T);
        } else {
            establecerFaseEsperandoA("FASE_3_INTERCAMBIO", Compradores, Esperadas)[artifact_id(ArtReloj)];
            !abrir_barrera_fase(T, "FASE_3_INTERCAMBIO", Esperadas, fase4);
        }.

// Subasta uniforme y discriminatoria: varias rondas de ordenes + casacion por periodo
+!ejecutar_fase3(T, _Mec)
    :   art_reloj(ArtReloj)
    <-  establecerFase("FASE_3_INTERCAMBIO", _)[artifact_id(ArtReloj)];
        !abrir_ronda(T, 1).

+!abrir_ronda(T, R)
    :   art_reloj(ArtReloj) & art_mercado(ArtMercado)
    <-  abrirRondaSubasta(R)[artifact_id(ArtMercado)];
        iniciarRondaSubasta(R, Esperadas)[artifact_id(ArtReloj)];
        .concat("RONDA_", R, Clave);
        !abrir_barrera_fase(T, Clave, Esperadas, casar(R)).

// Todas las viviendas han enviado su orden (o han pasado): casa el subastador
+!continuar(casar(R), T)
    :   art_mercado(ArtMercado) & mecanismo_activo(Mec) & num_viviendas(N)
    <-  cerrarRondaSubasta[artifact_id(ArtMercado)];
        !abrir_barrera(T, "CASACION", 1, 6000 + (40 * N), tras_ronda(R));
        !enviar_acl(subastador, achieve, ejecutar_casacion(T, R, Mec)).

+casacion_terminada(T, R, NumOk)[source(subastador)]
    :   barrera(K, T, "CASACION", _, tras_ronda(R))
    <-  -casacion_terminada(T, R, NumOk)[source(subastador)];
        -+acuerdos_ronda(NumOk);
        !superar_barrera(K).
+casacion_terminada(T, R, NumOk)[source(S)]
    <-  -casacion_terminada(T, R, NumOk)[source(S)].

// Otra ronda si quedan compradores y vendedores y, ademas, en esta se ha casado algo
// o hay viviendas que se quedaron sin plaza y aun no han podido participar
+!continuar(tras_ronda(R), T)
    :   art_mercado(ArtMercado) & subasta_max_rondas(MaxR) & acuerdos_ronda(NumOk)
    <-  consultarInteresados(EnEspera, Hay)[artifact_id(ArtMercado)];
        if (R < MaxR & Hay & (NumOk > 0 | (NumOk == 0 & EnEspera > 0))) {
            !abrir_ronda(T, R + 1);
        } else {
            !continuar(fase4, T);
        }.

// ----------------------------------------------------------------------------
// LIQUIDACION RESIDUAL CON LA RED EXTERNA
// ----------------------------------------------------------------------------
+!liquidar_todas(_T, Id, N) : Id > N <- true.

+!liquidar_todas(T, Id, N)
    :   art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  obtenerSaldoResidual(Id, SaldoKwh, Publicado)[artifact_id(ArtMercado)];
        if (Publicado) {
            !liquidar_vivienda(T, Id, SaldoKwh);
        } else {
            .concat("[FASE 4] t=", T + 1, " vivienda_", Id,
                    " aun no ha publicado su balance; se liquidara con la red cuando llegue", Msg);
            registrarEventoLog(Msg)[artifact_id(ArtMetricas)];
        };
        !liquidar_todas(T, Id + 1, N).

+!liquidar_vivienda(T, Id, SaldoKwh)
    :   art_red(ArtRed) & art_metricas(ArtMetricas)
    <-  liquidarResidual(T, Id, SaldoKwh, ImporteEur, Ok)[artifact_id(ArtRed)];
        if (Ok) {
            registrarLiquidacionRed(Id, SaldoKwh, ImporteEur)[artifact_id(ArtMetricas)];
        } else {
            .concat("liquidacion rechazada para vivienda_", Id, Motivo);
            !abortar_periodo(T, Motivo);
        }.

// Balances que llegaron con su periodo ya liquidado (viviendas excluidas en la fase 1)
+!liquidar_atrasados
    :   art_mercado(ArtMercado)
    <-  obtenerSaldosAtrasados(Ts, Ids, Saldos)[artifact_id(ArtMercado)];
        !liquidar_lista_atrasados(Ts, Ids, Saldos).

+!liquidar_lista_atrasados([], [], []).
+!liquidar_lista_atrasados([T | Ts], [Id | Ids], [S | Ss])
    :   art_metricas(ArtMetricas)
    <-  .concat("[LIQUIDACION ATRASADA] vivienda_", Id, " periodo t=", T + 1, " saldo=", S, " kWh", Msg);
        registrarEventoLog(Msg)[artifact_id(ArtMetricas)];
        !liquidar_vivienda(T, Id, S);
        !liquidar_lista_atrasados(Ts, Ids, Ss).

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