// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - gestor_comunidad.asl
// [GES-1]  Inicio del gestor: conexion a los 8 artefactos y misiones Moise
// [GES-2]  Apertura de periodo de 15 min: clima, solar, reserva y plazos
// [GES-3]  Ventana y disparo de corte de ronda de subasta doble al subastador
// [GES-4]  Cierre de ronda tras casacion_terminada del subastador
// [GES-5]  Verificacion de cierre limpio del periodo antes de liquidar (Tabla 8)
// [GES-6]  Consolidacion: B_com (ec. 7), acreditacion Moise G1..G4 y cierre
// [GES-7]  Liquidacion residual unica por vivienda admitida con RedYPrecios
// [GES-8]  Invalidacion de simulacion incompleta (Tabla 8)
// [GES-9]  Exportacion final de resultados/baterias y parada limpia del MAS
// [GES-10] Gestion de averias programadas (solar/permutador) y reparacion control
// ============================================================================

// Coordinacion por eventos. Las viviendas publican en cuanto completan su gestion.
{ include("inc/comun.asl") }

!iniciar_gestor.

+!iniciar_gestor // [GES-1]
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
        obtenerPlazos(Adm, Trab, Ventana)[artifact_id(ArtReloj)];
        obtenerConfigAverias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm)[artifact_id(ArtReloj)];

        +total_intervalos(TotalT);
        +mecanismo_activo(Mec);
        +num_viviendas(N);
        +config_averias(AvSol, TIniSol, TFinSol, AvPerm, TIniPerm, TFinPerm);
        +solar_averiada(false);
        +perm_averiado(false);

        +plazos(Adm, Trab, Ventana);
        !vincular_esquema;
        !asumir(m_coordinacion);
        !asumir(m_liquidacion);
        !!ejecutar_simulacion(0).

-!iniciar_gestor
    <-  .print("[INCOMPLETA] Fallo de arranque. Revisar artefactos y roles.");
        .stopMAS.

+!ejecutar_simulacion(T) : total_intervalos(Total) & T >= Total
    <-  !exportar.

+!ejecutar_simulacion(T) // [GES-2]
    :   total_intervalos(Total) & T < Total & plazos(Adm, Trab, _) &
        art_reloj(R) & art_mercado(M) & art_perm(P) & art_perfiles(F) &
        art_metricas(A) & art_solar(S) & art_bat(Bat) & mi_esquema(E)
    <-  if (T > 0) { resetGoal(completar_intervalo_15m)[artifact_id(E)]; };
        reiniciarIntervalo(T)[artifact_id(M)];
        fijarReservaPeriodo(T, PctVenta)[artifact_id(Bat)];
        reiniciarIntervalo[artifact_id(P)];
        !gestionar_averias_y_reparaciones(T);
        obtenerClima(T, Clima, Factor)[artifact_id(F)];
        ?solar_averiada(SolAv);
        ?perm_averiado(PermAv);
        iniciarNuevoIntervaloVista(T, Clima, SolAv, PermAv)[artifact_id(A)];
        generarEnIntervalo(Clima, Factor)[artifact_id(S)];
        actualizarFase(T, "MERCADO_ABIERTO")[artifact_id(A)];
        +periodo_activo(T);
        .concat("[APERTURA] t=", T + 1, " admision_ms=", Adm, " trabajo_ms=", Trab, " reserva_venta_pct=", PctVenta, Inicio);
        registrarDetalleLog(Inicio)[artifact_id(A)];
        abrirPeriodo(T)[artifact_id(R)];
        .concat("now +", Adm, Entrada);
        .concat("now +", Trab, Trabajo);
        .at(Entrada, {+!plazo(T, false)});
        .at(Trabajo, {+!plazo(T, true)}).

+!plazo(T, Tipo) : periodo_activo(T) & art_reloj(R) <- vencerPlazo(T, Tipo)[artifact_id(R)].
+!plazo(_T, _Tipo).

// Una ventana breve reune las ordenes que ya estan en camino. Ningun sondeo.
+paso_gestor(T, "RONDA", Ronda)
    :   periodo_activo(T) & plazos(_, _, Ms)
    <-  if (Ms > 0) { .wait(Ms); };
        !corte(T, Ronda).

+!corte(T, Ronda) // [GES-3]
    :   periodo_activo(T) & art_mercado(M) & art_reloj(R) & art_metricas(A) & mecanismo_activo(Mec)
    <-  prepararCorte(T, Ronda, Hay, Pendientes, K)[artifact_id(M)];
        .concat("[CORTE] t=", T + 1, " ronda=", Ronda, " plazas=", K,
                " ambos_lados=", Hay, " cola=", Pendientes, MsgCorte);
        registrarDetalleLog(MsgCorte)[artifact_id(A)];
        if (Hay) {
            .concat("RONDA_", Ronda, Fase);
            actualizarFase(T, Fase)[artifact_id(A)];
            +casando(T, Ronda);
            !enviar_acl(subastador, achieve, ejecutar_casacion(T, Ronda, Mec));
        } else {
            finRonda(T, Ronda, Pendientes)[artifact_id(R)];
        }.
+!corte(_T, _Ronda).

+casacion_terminada(T, Ronda, Ok)[source(subastador)] // [GES-4]
    :   periodo_activo(T) & casando(T, Ronda) & art_mercado(M) & art_reloj(R) & art_metricas(A)
    <-  -casacion_terminada(T, Ronda, Ok)[source(subastador)];
        -casando(T, Ronda);
        terminarCorte(T, Ronda, Cola)[artifact_id(M)];
        .concat("[RONDA] t=", T + 1, " r=", Ronda, " entregas=", Ok, " cola=", Cola, Msg);
        registrarDetalleLog(Msg)[artifact_id(A)];
        finRonda(T, Ronda, Cola)[artifact_id(R)].

+paso_gestor(T, Estado, Rondas) // [GES-5]
    :   periodo_activo(T) & Estado \== "RONDA" & art_reloj(R) & art_mercado(M)
    <-  -periodo_activo(T);
        obtenerAdmitidas(T, Ids)[artifact_id(R)];
        if (Estado == "LIQUIDAR") {
            cerrarIntercambio(T, Ids, Limpio)[artifact_id(M)];
            if (Limpio) {
                !consolidar(T, Ids, Rondas);
            } else {
                !invalidar(T, "RESERVAS_O_SALDOS_PENDIENTES");
            };
        } else {
            !invalidar(T, Estado);
        }.

+!consolidar(T, Ids, Rondas) // [GES-6]
    :   art_mercado(M) & art_reloj(R) & art_metricas(A) & num_viviendas(N) & mi_esquema(E)
    <-  .length(Ids, K);
        .concat("[CIERRE] t=", T + 1, " admitidas=", K, "/", N, " ids=", Ids, " cortes=", Rondas, Msg);
        registrarDetalleLog(Msg)[artifact_id(A)];
        registrarCobertura(T, K, Rondas)[artifact_id(A)];
        calcularBalanceComunitario(Bal)[artifact_id(M)];
        calcularMaximoCasable(Max)[artifact_id(M)];
        registrarCasableMaximo(Max, Bal)[artifact_id(A)];
        // El menor ID admitido acredita G1 y G3. Reloj y Mercado ya comprobaron el conjunto.
        .nth(0, Ids, Id);
        .concat("vivienda_", Id, Nombre);
        .term2string(Testigo, Nombre);
        !enviar_acl(Testigo, achieve, acreditar_cierre(T));
        .wait(acreditado(T)[source(Testigo)], 5000);
        ?acreditado(T)[source(Testigo)];
        -acreditado(T)[source(Testigo)];
        goalAchieved(fase2_calculo_balances)[artifact_id(E)];
        actualizarFase(T, "FASE_4_LIQUIDACION")[artifact_id(A)];
        !liquidar(T, Ids);
        goalAchieved(fase4_liquidacion_red)[artifact_id(E)];
        obtenerDuracionMs(Ms)[artifact_id(R)];
        cerrarIntervalo(T, Ms)[artifact_id(A)];
        if ((T + 1) mod 12 == 0 | T == 0) {
            .print("[GESTOR] t=", T + 1, " viviendas=", K, "/", N, " B_com=", Bal, " kWh");
        };
        esperarPausaWeb[artifact_id(A)];
        !!ejecutar_simulacion(T + 1).

+!liquidar(_T, []).
+!liquidar(T, [Id | Resto]) // [GES-7]
    :   art_mercado(M) & art_red(Red) & art_metricas(A)
    <-  obtenerSaldoResidual(T, Id, Saldo)[artifact_id(M)];
        liquidarResidual(T, Id, Saldo, Importe, Ok)[artifact_id(Red)];
        if (Ok) {
            registrarLiquidacionRed(Id, Saldo, Importe)[artifact_id(A)];
            !liquidar(T, Resto);
        } else { .fail; }.

-!consolidar(T, _, _) <- !invalidar(T, "ERROR_DE_CIERRE").
-!ejecutar_simulacion(T) <- !invalidar(T, "ERROR_DE_APERTURA").

+!invalidar(T, Motivo) : art_metricas(A) // [GES-8]
    <-  .concat("[INCOMPLETA] t=", T + 1, " ", Motivo, Msg);
        registrarAvisoBarrera(Msg)[artifact_id(A)];
        .print(Msg);
        !exportar.

+!exportar : art_red(Red) & art_bat(B) & art_metricas(A) // [GES-9]
    <-  obtenerTotalesRed(Compra, Vertido)[artifact_id(Red)];
        obtenerTotalesBaterias(Ini, Fin, Perdidas)[artifact_id(B)];
        finalizarYExportar(Compra, Vertido, Ini, Fin, Perdidas)[artifact_id(A)];
        esperarCierreWeb[artifact_id(A)];
        .stopMAS.

// Averias programadas y reparacion de la bateria de la prueba de control
+!gestionar_averias_y_reparaciones(T) // [GES-10]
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