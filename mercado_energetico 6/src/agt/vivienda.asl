// ============================================================================
// AGENTE: vivienda_i (Prosumidor - Version 6)
// Roles Moise: perfil_a | perfil_b | perfil_c | perfil_d
// Unidades: energia en kWh (4 dec.) | precios en EUR/kWh (5 dec.)
// ============================================================================

{ include("inc/comun.asl") }
{ include("inc/perfiles.asl") }
{ include("inc/subasta.asl") }
{ include("inc/cnp.asl") }
{ include("inc/bilateral.asl") }

!iniciar_vivienda.

+!iniciar_vivienda
    :   id_vivienda(Id) & planta(Planta) & paneles(NumPaneles) &
        tiene_bateria(TieneBat) & cap_bateria(CapBat)
    <-  !detectar_rol_moise(0);
        ?perfil(Perfil);

        !obtener_wsp_entorno(WspId);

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

        obtenerConfigGeneral(_TotalT, Mec, _N, MinKwh, _ResBat, VivPorPlanta)[artifact_id(ArtReloj)];
        obtenerConfigTiempos(CnpBase, CnpPorVend, BilMaxR, BilMaxP, BilPasoEur, BilTO)[artifact_id(ArtReloj)];
        obtenerConfigTimeoutPrueba(ActTO, VivTO, TTO)[artifact_id(ArtReloj)];

        +mecanismo_activo(Mec);
        +min_kwh(MinKwh);
        +viv_por_planta(VivPorPlanta);
        +cnp_base_ms(CnpBase);
        +cnp_por_vend_ms(CnpPorVend);
        +bil_max_rondas(BilMaxR);
        +bil_max_parejas(BilMaxP);
        +bil_paso_eur(BilPasoEur);
        +bil_timeout_ms(BilTO);
        +config_timeout(ActTO, VivTO, TTO);

        registrarPaneles(Id, NumPaneles)[artifact_id(ArtSolar)];
        registrarBateria(Id, TieneBat, CapBat, SocIni)[artifact_id(ArtBat)];
        registrarVivienda(Id, Perfil, Planta, NumPaneles, TieneBat, CapBat, SocIni)[artifact_id(ArtMetricas)];

        +balance_actual(0.0);
        +bateria_ofertable(0.0);

        confirmarListo(Id)[artifact_id(ArtReloj)].

// Lee el perfil desde el rol Moise adoptado en comunidad_grp
+!detectar_rol_moise(_Int) : .my_name(Me) & (play(Me, perfil_a, _) | comunidad_org::play(Me, perfil_a, _)) <- -+perfil("A").
+!detectar_rol_moise(_Int) : .my_name(Me) & (play(Me, perfil_b, _) | comunidad_org::play(Me, perfil_b, _)) <- -+perfil("B").
+!detectar_rol_moise(_Int) : .my_name(Me) & (play(Me, perfil_c, _) | comunidad_org::play(Me, perfil_c, _)) <- -+perfil("C").
+!detectar_rol_moise(_Int) : .my_name(Me) & (play(Me, perfil_d, _) | comunidad_org::play(Me, perfil_d, _)) <- -+perfil("D").
+!detectar_rol_moise(Int)  : Int < 40
    <-  .wait(30);
        !detectar_rol_moise(Int + 1).
+!detectar_rol_moise(_Int) <- -+perfil("C").

// ----------------------------------------------------------------------------
// FASE 1 (G1): GENERACION SOLAR, DEMANDA Y GESTION PREVIA DE BATERIA
// ----------------------------------------------------------------------------
+fase("FASE_1_BATERIAS")
    :   intervalo(T) & id_vivienda(Id) & tiene_bateria(TieneBat) &
        art_reloj(ArtReloj) & art_perfiles(ArtPerfiles) &
        art_solar(ArtSolar) & art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  .abolish(en_timeout_prueba(_));
        .abolish(mi_estado_bil(_, _, _, _));
        .abolish(propuesta_cnp(_, _, _, _));
        .abolish(sin_oferta_cnp(_, _));
        .abolish(bil_resp(_, _, _, _));

        // Activar timeout simulado si corresponde a esta vivienda y periodo
        ?config_timeout(ActTO, VivTO, TTO);
        if (ActTO & Id == VivTO & T == TTO) {
            +en_timeout_prueba(T);
            marcarAlertaVivienda(Id, "TIMEOUT")[artifact_id(ArtMetricas)];
            .concat("[TIMEOUT PRUEBA] t=", T + 1, " vivienda_", Id, " queda sin responder en este periodo", MsgTO);
            registrarEventoLog(MsgTO)[artifact_id(ArtMetricas)];
        };

        obtenerClima(T, Clima, FactorSolar)[artifact_id(ArtPerfiles)];
        generacionAsignada(Id, Clima, FactorSolar, Gi)[artifact_id(ArtSolar)];
        obtenerDemanda(Id, T, Di)[artifact_id(ArtPerfiles)];

        Diff = math.round((Gi - Di) * 10000) / 10000;
        if (TieneBat) {
            if (Diff > 0.0000001) {
                cargar(Id, Diff, Qc, NuevoSoc)[artifact_id(ArtBat)];
                Beta = -Qc;
                if (Qc > 0.0000001) {
                    actualizarBateria(Id, NuevoSoc, false)[artifact_id(ArtMetricas)];
                };
            } elif (Diff < -0.0000001) {
                Def = -Diff;
                descargar(Id, Def, Qd, NuevoSoc)[artifact_id(ArtBat)];
                Beta = Qd;
                if (Qd > 0.0000001) {
                    actualizarBateria(Id, NuevoSoc, false)[artifact_id(ArtMetricas)];
                };
            } else {
                Beta = 0.0;
            };
        } else {
            Beta = 0.0;
        };

        Bal = math.round((Diff + Beta) * 10000) / 10000;
        -+balance_actual(Bal);
        registrarEnergiaIntervalo(Id, Gi, Di, Bal)[artifact_id(ArtMetricas)];

        .concat("[FASE 1] t=", T + 1, " vivienda_", Id, " | gen=", Gi, " kWh | dem=", Di,
                " kWh | beta=", Beta, " kWh | bal=", Bal, " kWh", MsgF1);
        registrarDetalleLog(MsgF1)[artifact_id(ArtMetricas)];

        confirmarFinFase(Id)[artifact_id(ArtReloj)].

// ----------------------------------------------------------------------------
// FASE 2 (G2): PUBLICACION DE BALANCES Y EXCEDENTE DE BATERIA (> reserva)
// ----------------------------------------------------------------------------
+fase("FASE_2_BALANCES")
    :   intervalo(T) & id_vivienda(Id) & balance_actual(Bal) & tiene_bateria(TieneBat) &
        art_bat(ArtBat) & art_mercado(ArtMercado) & art_reloj(ArtReloj) & art_metricas(ArtMetricas)
    <-  if (TieneBat & Bal >= -0.0000001) {
            consultarExcedenteOfertable(Id, BatOf)[artifact_id(ArtBat)];
        } else {
            BatOf = 0.0;
        };
        -+bateria_ofertable(BatOf);
        publicarSaldo(Id, Bal, BatOf)[artifact_id(ArtMercado)];

        .concat("[FASE 2] t=", T + 1, " vivienda_", Id, " | bal=", Bal, " kWh | bat_ofertable=", BatOf, " kWh", MsgF2);
        registrarDetalleLog(MsgF2)[artifact_id(ArtMetricas)];

        confirmarFinFase(Id)[artifact_id(ArtReloj)].

// ----------------------------------------------------------------------------
// FASE 3 (G3): INTERCAMBIO INTERNO SEGUN MECANISMO ACTIVO
// ----------------------------------------------------------------------------
+fase("FASE_3_INTERCAMBIO")
    :   intervalo(T) & mecanismo_activo(Mec)
    <-  !despachar_mecanismo(T, Mec).

+!despachar_mecanismo(_T, "SIN_MERCADO") <- true.

+!despachar_mecanismo(T, Mec)
    :   (Mec == "SUBASTA_UNIFORME" | Mec == "SUBASTA_DISCRIMINATORIA") &
        id_vivienda(Id) & art_reloj(ArtReloj)
    <-  if (not en_timeout_prueba(T)) {
            !participar_subasta_doble(T);
        };
        confirmarFinFase(Id)[artifact_id(ArtReloj)].

+!despachar_mecanismo(T, "CNP")
    :   id_vivienda(Id) & art_mercado(ArtMercado) & art_reloj(ArtReloj)
    <-  obtenerDeficitPendiente(Id, Def)[artifact_id(ArtMercado)];
        if (Def > 0.0000001) {
            if (not en_timeout_prueba(T)) {
                !participar_cnp(T, Def);
            };
            confirmarFinFase(Id)[artifact_id(ArtReloj)];
        }.

+!despachar_mecanismo(T, "BILATERAL")
    :   id_vivienda(Id) & art_mercado(ArtMercado) & art_reloj(ArtReloj)
    <-  obtenerDeficitPendiente(Id, Def)[artifact_id(ArtMercado)];
        if (Def > 0.0000001) {
            if (not en_timeout_prueba(T)) {
                !participar_bilateral(T);
            };
            confirmarFinFase(Id)[artifact_id(ArtReloj)];
        }.

{ include("$jacamoJar/templates/common-cartago.asl") }
{ include("$jacamoJar/templates/common-moise.asl") }