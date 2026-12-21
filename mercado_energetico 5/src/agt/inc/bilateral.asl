// ============================================================================
// MODULO: bilateral.asl
// Negociacion bilateral: ofertas simultaneas, concesion monotona (Zeuthen eq. 13),
// prioridad de afines (Perfil D) y cobertura C_ij, con reintentos sin repetir.
// ============================================================================

+!participar_bilateral(T)
    :   id_vivienda(Id) & bil_max_parejas(MaxPar) &
        art_red(ArtRed) & art_mercado(ArtMercado)
    <-  .abolish(bil_resp(_, _, _, _));
        .abolish(intentado_bil(_, _));
        obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
        !calcular_oferta_compra(PVenta, PCompra, PMaxC);
        !bucle_parejas_bilateral(T, Id, PVenta, PCompra, PMaxC, 1, MaxPar).

+!bucle_parejas_bilateral(_T, _IdC, _PVenta, _PCompra, _PMaxC, Intento, MaxPar)
    :   Intento > MaxPar <- true.

+!bucle_parejas_bilateral(T, IdC, PVenta, PCompra, PMaxC, Intento, MaxPar)
    :   min_cnp_wh(MinWh) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  obtenerDeficitPendiente(IdC, DefPend)[artifact_id(ArtMercado)];
        if (DefPend >= MinWh) {
            obtenerVendedoresConEnergia(Ids, Cants)[artifact_id(ArtMercado)];
            !elegir_candidato_bil(T, IdC, DefPend, Ids, Cants, ninguno, -1, MejorV);
            if (MejorV \== ninguno) {
                +intentado_bil(T, MejorV);
                .concat("[BILATERAL] t=", T, " vivienda_", IdC, " inicia negociacion #", Intento,
                        " con vivienda_", MejorV, " (def=", DefPend, " Wh, maxC=", PMaxC, " cent)", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

                // Inicio simultaneo: comprador arranca en PVenta (5), vendedor en PCompra (20)
                !ronda_zeuthen(T, 1, IdC, MejorV, DefPend, PVenta, 1000, PVenta, PCompra, PMaxC, Intento);
                !bucle_parejas_bilateral(T, IdC, PVenta, PCompra, PMaxC, Intento + 1, MaxPar);
            };
        }.

// Elige vendedor no intentado: Perfil D prioriza afines, luego mayor cobertura min(D, S)
+!elegir_candidato_bil(_T, _IdC, _Def, [], [], CurV, _CurScore, CurV).

+!elegir_candidato_bil(T, IdC, Def, [IdV | RIds], [CantV | RCants], CurV, CurScore, OutV)
    <-  if (IdV \== IdC & not intentado_bil(T, IdV) & CantV > 0) {
            if (Def < CantV) { Cubre = Def; } else { Cubre = CantV; };
            !comprobar_afinidad(IdV, EsAfin);
            if (EsAfin) { Score = Cubre + 1000000; } else { Score = Cubre; };
            if (Score > CurScore) {
                !elegir_candidato_bil(T, IdC, Def, RIds, RCants, IdV, Score, OutV);
            } else {
                !elegir_candidato_bil(T, IdC, Def, RIds, RCants, CurV, CurScore, OutV);
            };
        } else {
            !elegir_candidato_bil(T, IdC, Def, RIds, RCants, CurV, CurScore, OutV);
        }.

// ----------------------------------------------------------------------------
// BUCLE DE RONDAS SIMULTANEAS CON ZEUTHEN (ecuacion 13)
// ----------------------------------------------------------------------------
+!ronda_zeuthen(_T, Ronda, _IdC, _IdV, _Dem, _PC, _RCPrev, _PVenta, _PCompra, _PMaxC, _Seq)
    :   bil_max_rondas(MaxR) & Ronda > MaxR <- true.

+!ronda_zeuthen(T, Ronda, IdC, IdV, Dem, PC, RCPrev, PVenta, PCompra, PMaxC, Seq)
    :   bil_timeout_ms(TO) & art_metricas(ArtMetricas)
    <-  .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        -bil_resp(T, Ronda, IdV, _);
        !enviar_acl(AgV, tell, bil_oferta(T, Ronda, IdC, Dem, PC, RCPrev));

        .wait({ +bil_resp(T, Ronda, IdV, Resp) }, TO, _);
        if (.ground(Resp)) {
            !procesar_resp_zeuthen(T, Ronda, IdC, IdV, Dem, PC, PVenta, PCompra, PMaxC, Seq, Resp);
        } else {
            .concat("[TIMEOUT BILATERAL] t=", T, " vivienda_", IdV, " no respondio a vivienda_", IdC, MsgTO);
            registrarEventoLog(MsgTO)[artifact_id(ArtMetricas)];
        }.

+!procesar_resp_zeuthen(_T, _Ronda, _IdC, _IdV, _Dem, _PC, _PVenta, _PCompra, _PMaxC, _Seq, rechazar) <- true.

+!procesar_resp_zeuthen(T, Ronda, IdC, IdV, Dem, PC, PVenta, PCompra, PMaxC, Seq, oferta(PV, RV))
    :   bil_max_rondas(MaxR) & bil_paso_cent(Paso) & art_metricas(ArtMetricas)
    <-  if (PC >= PV) {
            // Acuerdo alcanzado: punto medio redondeado al alza dentro de [PV, PC]
            PFinal = (PC + PV + 1) div 2;
            .concat("bil_", T, "_", IdC, "_", IdV, "_", Seq, IdAc);
            !ejecutar_entrega_fisica(T, IdAc, IdV, IdC, Dem, PFinal, QEf, Exito, _Mot);
            .concat("vivienda_", IdV, StrV);
            .term2string(AgV, StrV);
            if (Exito) {
                !enviar_acl(AgV, tell, bil_fin(T, IdC, acuerdo(QEf, PFinal)));
            } else {
                !enviar_acl(AgV, tell, bil_fin(T, IdC, fallido));
            };
        } elif (Ronda < MaxR) {
            // Riesgo de conflicto del comprador en esta ronda (ecuacion 13, escala 0..1000)
            if (PC >= PMaxC) {
                RC = 1001; // En su limite de reserva: no puede ceder mas
            } else {
                UOwn = PCompra - PC;
                if (PCompra > PV) { UOther = PCompra - PV; } else { UOther = 0; };
                if (UOwn <= 0) {
                    RC = 1000;
                } else {
                    RC = ((UOwn - UOther) * 1000) div UOwn;
                };
            };

            if (RC >= 1001 & RV >= 1001) {
                .concat("[BILATERAL] t=", T, " vivienda_", IdC, " y vivienda_", IdV,
                        " sin acuerdo (limites PC=", PC, ", PV=", PV, ")", MsgSin);
                registrarDetalleLog(MsgSin)[artifact_id(ArtMetricas)];
                .concat("vivienda_", IdV, StrV);
                .term2string(AgV, StrV);
                !enviar_acl(AgV, tell, bil_fin(T, IdC, sin_acuerdo));
            } else {
                // Cede quien tenga menor o igual riesgo (si empatan, ceden ambos)
                if (RC <= RV & PC < PMaxC) {
                    PCNext = PC + Paso;
                    if (PCNext > PMaxC) { PCNueva = PMaxC; } else { PCNueva = PCNext; };
                } else {
                    PCNueva = PC;
                };
                // Enviamos PCNueva junto con RC de esta ronda para que el vendedor decida su cesion simetrica
                !ronda_zeuthen(T, Ronda + 1, IdC, IdV, Dem, PCNueva, RC, PVenta, PCompra, PMaxC, Seq);
            };
        }.

// ----------------------------------------------------------------------------
// RESPUESTA DEL VENDEDOR (concesion monotona simetrica)
// ----------------------------------------------------------------------------
+bil_oferta(T, Ronda, IdC, _Dem, _PC, _RCPrev)[source(_AgC)]
    :   en_timeout_prueba(T)
    <-  -bil_oferta(T, Ronda, IdC, _, _, _).

+bil_oferta(T, Ronda, IdC, _Dem, PC, RCPrev)[source(AgC)]
    :   fase("FASE_3_INTERCAMBIO") & intervalo(T) &
        id_vivienda(IdV) & min_cnp_wh(MinWh) & bil_paso_cent(Paso) &
        art_mercado(ArtMercado) & art_red(ArtRed)
    <-  -bil_oferta(T, Ronda, IdC, _, _, _);
        consultarSaldo(IdV, Dir, Bat)[artifact_id(ArtMercado)];
        if (Dir > 0) { Exc = Dir; } else { Exc = 0; };
        Disp = Exc + Bat;
        if (Disp < MinWh) {
            !enviar_acl(AgC, tell, bil_resp(T, Ronda, IdV, rechazar));
        } else {
            obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
            !calcular_oferta_venta(PVenta, PCompra, PMinV);

            if (Ronda == 1) {
                // Ronda 1 simultanea: vendedor arranca en PCompra (20)
                PVNueva = PCompra;
            } else {
                !obtener_estado_bil_previo(T, IdC, PCompra, PVenta, PVPrev, PCPrev);
                if (PVPrev <= PMinV) {
                    RVPrev = 1001;
                } else {
                    UOwn = PVPrev - PVenta;
                    if (PCPrev > PVenta) { UOther = PCPrev - PVenta; } else { UOther = 0; };
                    if (UOwn <= 0) {
                        RVPrev = 1000;
                    } else {
                        RVPrev = ((UOwn - UOther) * 1000) div UOwn;
                    };
                };

                if (RVPrev <= RCPrev & PVPrev > PMinV) {
                    PVNext = PVPrev - Paso;
                    if (PVNext < PMinV) { PVNueva = PMinV; } else { PVNueva = PVNext; };
                } else {
                    PVNueva = PVPrev;
                };
            };

            -+mi_estado_bil(T, IdC, PVNueva, PC);

            // Riesgo actualizado del vendedor en la nueva ronda
            if (PVNueva <= PMinV) {
                RVNueva = 1001;
            } else {
                UOwn2 = PVNueva - PVenta;
                if (PC > PVenta) { UOther2 = PC - PVenta; } else { UOther2 = 0; };
                if (UOwn2 <= 0) {
                    RVNueva = 1000;
                } else {
                    RVNueva = ((UOwn2 - UOther2) * 1000) div UOwn2;
                };
            };

            !enviar_acl(AgC, tell, bil_resp(T, Ronda, IdV, oferta(PVNueva, RVNueva)));
        }.

+bil_oferta(T, Ronda, IdC, _Dem, _PC, _RCPrev)
    <-  -bil_oferta(T, Ronda, IdC, _, _, _).

+!obtener_estado_bil_previo(T, IdC, _PCompra, _PVenta, PVPrev, PCPrev)
    :   mi_estado_bil(T, IdC, PVPrev, PCPrev).
+!obtener_estado_bil_previo(_T, _IdC, PCompra, PVenta, PCompra, PVenta).

+bil_fin(_T, _IdC, _Resultado) <- true.