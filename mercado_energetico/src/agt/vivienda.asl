// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - vivienda.asl
// [VIV-1] Inicio del prosumidor, equipos, configuracion y misiones Moise
// [VIV-2] Deteccion del perfil de comportamiento (A/B/C/D) desde el rol Moise
// [VIV-3] Entrada escalonada y deduplicada en A(t) al abrirse el periodo
// [VIV-4] Fase 1 (G1): prueba de timeout, generacion solar g_i(t) y demanda d_i(t)
// [VIV-5] Gestion local de bateria: carga/descarga propia (ec. 11 y 12)
// [VIV-6] Balance neto b_i(t) (ec. 1) y excedente ofertable de bateria O_i
// [VIV-7] Publicacion de posicion/orden en Mercado y disparo de negociacion
// [VIV-8] Acreditacion colectiva de metas Moise G1 y G3 al cierre
// [VIV-9] Activacion reactiva de CNP o Bilateral ante ofertas disponibles
// ============================================================================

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

+!iniciar_vivienda // [VIV-1]
    :   id_vivienda(Id) & planta(Planta) & paneles(NumPaneles) &
        tiene_bateria(TieneBat) & cap_bateria(CapBat)
    <-  !vincular_esquema;
        !detectar_rol_moise;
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
        obtenerConfigPlanB(PlanB)[artifact_id(ArtReloj)];
        obtenerConfigPlanBVendedor(PlanBV)[artifact_id(ArtReloj)];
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
        +plan_b_comprador(PlanB);
        +plan_b_vendedor(PlanBV);
        +config_timeout(ActTO, VivTO, TTO);

        registrarPaneles(Id, NumPaneles)[artifact_id(ArtSolar)];
        estimarReservaNocturna(Id, CapBat, NochePct)[artifact_id(ArtPerfiles)];
        registrarBateria(Id, TieneBat, CapBat, NochePct, SocIni)[artifact_id(ArtBat)];
        registrarVivienda(Id, Perfil, Planta, NumPaneles, TieneBat, CapBat, SocIni, NochePct)[artifact_id(ArtMetricas)];

        !asumir(m_preparacion);
        !asumir(m_intercambio);
        +preparada;
        confirmarListo(Id, T)[artifact_id(ArtReloj)];
        if (T >= 0) { !entrar(T); }.

// Lee el perfil desde el rol Moise adoptado en comunidad_grp
+!detectar_rol_moise : .my_name(Me) & (play(Me, perfil_a, _) | comunidad_org::play(Me, perfil_a, _)) <- -+perfil("A"). // [VIV-2]
+!detectar_rol_moise : .my_name(Me) & (play(Me, perfil_b, _) | comunidad_org::play(Me, perfil_b, _)) <- -+perfil("B").
+!detectar_rol_moise : .my_name(Me) & (play(Me, perfil_c, _) | comunidad_org::play(Me, perfil_c, _)) <- -+perfil("C").
+!detectar_rol_moise : .my_name(Me) & (play(Me, perfil_d, _) | comunidad_org::play(Me, perfil_d, _)) <- -+perfil("D").

// Evento y consulta al completar el alta pueden coincidir. El Reloj deduplica.
+intervalo(T) : preparada & T >= 0 <- !entrar(T).
+!entrar(T) : id_vivienda(Id) & art_reloj(R) // [VIV-3]
    <-  intentarEntrada(T, Id, Ok)[artifact_id(R)];
        if (Ok) { !fase1(T); }.

+!fase1(T) // [VIV-4]
    :   id_vivienda(Id) & tiene_bateria(TieneBat) & art_mercado(ArtMercado) &
        art_reloj(ArtReloj) & art_perfiles(ArtPerfiles) &
        art_solar(ArtSolar) & art_bat(ArtBat) & art_metricas(ArtMetricas)
    <-  .abolish(en_timeout_prueba(_));
        .abolish(intentado_bil(_, _));
        .abolish(consultado_cnp(_, _));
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
        if (TieneBat) { // [VIV-5]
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

        Bal = math.round((Diff + Beta) * 10000) / 10000; // [VIV-6]
        registrarEnergiaIntervalo(Id, Gi, Di, Bal)[artifact_id(ArtMetricas)];
        -+balance_actual(T, Bal);
        if (TieneBat & Bal >= 0) {
            consultarExcedenteOfertable(Id, Of)[artifact_id(ArtBat)];
        } else { Of = 0.0; };
        !publicar(T, Id, Bal, Of).

+!publicar(T, Id, Bal, Of) // [VIV-7]
    :   mecanismo_activo(Mec) & art_reloj(R) & art_mercado(M) & art_metricas(A)
    <-  if (en_timeout_prueba(T)) { Ausente = true; } else { Ausente = false; };
        !precio_orden(Mec, Bal, Of, P);
        publicarPosicion(T, Id, Bal, Of, P, Ausente, Motivo)[artifact_id(M)];
        .concat("[POSICION] t=", T + 1, " vivienda_", Id, " saldo=", Bal,
                " bateria=", Of, " limite=", P, " ", Motivo, Msg);
        registrarDetalleLog(Msg)[artifact_id(A)];
        if (Motivo == "OK" & Bal < 0) { Compra = true; } else { Compra = false; };
        if (Motivo == "OK" & Of > 0) { Vende = true; } else { Vende = false; };
        terminarPublicacion(T, Id, Compra, Vende)[artifact_id(R)];
        if (Compra & (Mec == "CNP" | Mec == "BILATERAL")) {
            !negociar_si_procede(T);
        }.

// G1 y G3 son logros colectivos. Una vivienda de A(t) los acredita en Moise
// cuando el gestor ya comprobo que se completo el trabajo de todas las admitidas.
+!acreditar_cierre(T)[source(gestor_comunidad)] // [VIV-8]
    :   mi_esquema(E) & balance_actual(T, _)
    <-  goalAchieved(fase1_gestion_baterias)[artifact_id(E)];
        goalAchieved(fase3_intercambio_interno)[artifact_id(E)];
        !enviar_acl(gestor_comunidad, tell, acreditado(T)).

+ofertas(T, _) : preparada & balance_actual(T, B) & B < 0 <- !negociar_si_procede(T).

+!negociar_si_procede(T) // [VIV-9]
    :   id_vivienda(Id) & art_reloj(R) & art_mercado(M) & mecanismo_activo(Mec)
    <-  tomarNegociacion(T, Id, Iniciar)[artifact_id(R)];
        if (Iniciar) {
            obtenerDeficitPendiente(Id, Dem)[artifact_id(M)];
            if (Mec == "CNP") { !participar_cnp(T, Dem); }
            else { !participar_bilateral(T); };
            finNegociacion(T, Id, Revisar)[artifact_id(R)];
            if (Revisar) { !negociar_si_procede(T); };
        }.

{ include("$jacamoJar/templates/common-cartago.asl") }
{ include("$jacamoJar/templates/common-moise.asl") }