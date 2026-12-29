// ============================================================================
// MODULO: bilateral.asl (Version 6)
// Negociacion bilateral simultanea con concesion monotona (Zeuthen eq. 13),
// precios en EUR/kWh (5 dec.), prioridad por niveles (Perfil D) y cobertura.
// ============================================================================

+!participar_bilateral(T)
    :   id_vivienda(Id) & bil_max_parejas(MaxPar) &
        art_red(ArtRed) & art_mercado(ArtMercado)
    <-  .abolish(bil_resp(_, _, _, _));
        .count(intentado_bil(T, _), Intentadas);
        obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
        !calcular_oferta_compra(PVenta, PCompra, PMaxC);
        !bucle_parejas_bilateral(T, Id, PVenta, PCompra, PMaxC, Intentadas + 1, MaxPar).

+!bucle_parejas_bilateral(_T, _IdC, _PVenta, _PCompra, _PMaxC, Intento, MaxPar)
    :   Intento > MaxPar <- true.

+!bucle_parejas_bilateral(T, IdC, PVenta, PCompra, PMaxC, Intento, MaxPar)
    :   min_kwh(MinKwh) & art_mercado(ArtMercado) & art_metricas(ArtMetricas)
    <-  obtenerDeficitPendiente(IdC, DefPend)[artifact_id(ArtMercado)];
        if (DefPend >= MinKwh - 0.0000001) {
            obtenerVendedoresConEnergia(Ids, Cants)[artifact_id(ArtMercado)];
            !elegir_candidato_bil(T, IdC, DefPend, Ids, Cants, ninguno, -1.0, MejorV);
            if (MejorV \== ninguno) {
                +intentado_bil(T, MejorV);
                .concat("[BILATERAL] t=", T + 1, " vivienda_", IdC, " inicia negociacion #", Intento,
                        " con vivienda_", MejorV, " (def=", DefPend, " kWh, maxC=", PMaxC, " EUR/kWh)", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

                // Inicio simultaneo: comprador arranca en PVenta, vendedor en PCompra
                !ronda_zeuthen(T, 1, IdC, MejorV, DefPend, PVenta, 1.0, PVenta, PCompra, PMaxC, Intento);
                !bucle_parejas_bilateral(T, IdC, PVenta, PCompra, PMaxC, Intento + 1, MaxPar);
            };
        }.

// Elige vendedor no intentado: Perfil D prioriza niveles 2 > 1 > 0, luego mayor cobertura min(D, S)
+!elegir_candidato_bil(_T, _IdC, _Def, [], [], CurV, _CurScore, CurV).

+!elegir_candidato_bil(T, IdC, Def, [IdV | RIds], [CantV | RCants], CurV, CurScore, OutV)
    :   min_kwh(MinKwh)
    <-  if (IdV \== IdC & not intentado_bil(T, IdV) & CantV >= MinKwh - 0.0000001) {
            if (Def < CantV) { Cubre = Def; } else { Cubre = CantV; };
            !nivel_afinidad(IdV, Nivel);
            Score = Cubre + (Nivel * 1000000);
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

        .wait(bil_resp(T, Ronda, IdV, _)[source(AgV)], TO, _);
        if (bil_resp(T, Ronda, IdV, Resp)[source(AgV)]) {
            !procesar_resp_zeuthen(T, Ronda, IdC, IdV, Dem, PC, PVenta, PCompra, PMaxC, Seq, Resp);
        } else {
            .concat("[TIMEOUT BILATERAL] t=", T + 1, " vivienda_", IdV, " no respondio a vivienda_", IdC, MsgTO);
            registrarEventoLog(MsgTO)[artifact_id(ArtMetricas)];
        }.

+!procesar_resp_zeuthen(_T, _Ronda, _IdC, _IdV, _Dem, _PC, _PVenta, _PCompra, _PMaxC, _Seq, rechazar) <- true.

+!procesar_resp_zeuthen(T, Ronda, IdC, IdV, Dem, PC, PVenta, PCompra, PMaxC, Seq, oferta(PV, RV))
    :   bil_max_rondas(MaxR) & bil_paso_eur(Paso) & art_metricas(ArtMetricas)
    <-  if (PC + 0.00000001 >= PV) {
            // Acuerdo alcanzado: punto medio redondeado HALF_UP a 5 decimales
            PFinal = math.round(((PC + PV) / 2) * 100000) / 100000;
            !entregar_acuerdo_bil(T, IdC, IdV, Dem, PFinal, Seq, _QEf, _Exito, _Mot);
        } elif (Ronda < MaxR) {
            // Riesgo de conflicto del comprador (ecuacion 13; 2.0 = en su limite de reserva)
            if (PC >= PMaxC - 0.00000001) {
                RC = 2.0;
            } else {
                UOwn = PCompra - PC;
                if (PCompra > PV + 0.00000001) { UOther = PCompra - PV; } else { UOther = 0.0; };
                if (UOwn <= 0.00000001) {
                    RC = 1.0;
                } else {
                    RC = (UOwn - UOther) / UOwn;
                };
            };

            if (RC > 1.5 & RV > 1.5) {
                .concat("[BILATERAL] t=", T + 1, " vivienda_", IdC, " y vivienda_", IdV,
                        " sin acuerdo (limites PC=", PC, ", PV=", PV, ")", MsgSin);
                registrarDetalleLog(MsgSin)[artifact_id(ArtMetricas)];
                !cerrar_sin_acuerdo_bil(T, IdC, IdV, Dem, PV, RV, PCompra, PMaxC, Seq);
            } else {
                // Cede quien tenga menor o igual riesgo (si empatan, ceden ambos)
                if (RC <= RV + 0.00000001 & PC < PMaxC - 0.00000001) {
                    PCNext = math.round((PC + Paso) * 100000) / 100000;
                    if (PCNext > PMaxC) { PCNueva = PMaxC; } else { PCNueva = PCNext; };
                } else {
                    PCNueva = PC;
                };
                !ronda_zeuthen(T, Ronda + 1, IdC, IdV, Dem, PCNueva, RC, PVenta, PCompra, PMaxC, Seq);
            };
        } else {
            .concat("[BILATERAL] t=", T + 1, " vivienda_", IdC, " y vivienda_", IdV,
                    " sin acuerdo al agotar rondas (PC=", PC, ", PV=", PV, ")", MsgMax);
            registrarDetalleLog(MsgMax)[artifact_id(ArtMetricas)];
            !cerrar_sin_acuerdo_bil(T, IdC, IdV, Dem, PV, RV, PCompra, PMaxC, Seq);
        }.

+!entregar_acuerdo_bil(T, IdC, IdV, Dem, Precio, Seq, QEf, Exito, Mot)
    <-  .concat("bil_", T, "_", IdC, "_", IdV, "_", Seq, IdAc);
        !ejecutar_entrega_fisica(T, IdAc, IdV, IdC, Dem, Precio, QEf, Exito, Mot);
        .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        if (Exito) {
            !enviar_acl(AgV, tell, bil_fin(T, IdC, acuerdo(QEf, Precio)));
        } else {
            !enviar_acl(AgV, tell, bil_fin(T, IdC, fallido));
        }.

// Plan B: RV = 2.0 indica que PV ya es el minimo del vendedor. Si supera el limite del
// comprador pero sigue siendo mas barato que la red, se compra a ese minimo.
+!cerrar_sin_acuerdo_bil(T, IdC, IdV, Dem, PV, RV, PCompra, PMaxC, Seq)
    :   plan_b_comprador(true) & RV > 1.5 & PV > PMaxC + 0.00000001 & PV < PCompra - 0.00000001
    <-  !entregar_acuerdo_bil(T, IdC, IdV, Dem, PV, Seq, QEf, Exito, Mot);
        !anotar_plan_b("BILATERAL", T, IdC, IdV, PMaxC, PV, QEf, Exito, Mot).
+!cerrar_sin_acuerdo_bil(T, IdC, IdV, _Dem, _PV, _RV, _PCompra, _PMaxC, _Seq)
    <-  .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        !enviar_acl(AgV, tell, bil_fin(T, IdC, sin_acuerdo)).

// ----------------------------------------------------------------------------
// RESPUESTA DEL VENDEDOR (concesion monotona simetrica)
// ----------------------------------------------------------------------------
+bil_oferta(T, Ronda, IdC, _Dem, _PC, _RCPrev)[source(_AgC)]
    :   en_timeout_prueba(T)
    <-  -bil_oferta(T, Ronda, IdC, _, _, _).

+bil_oferta(T, Ronda, IdC, _Dem, PC, RCPrev)[source(AgC)]
    :   balance_actual(T, _) & intervalo(T) &
        id_vivienda(IdV) & min_kwh(MinKwh) & bil_paso_eur(Paso) &
        art_mercado(ArtMercado) & art_red(ArtRed)
    <-  -bil_oferta(T, Ronda, IdC, _, _, _);
        consultarOfertaBateria(IdV, Disp)[artifact_id(ArtMercado)];
        if (Disp < MinKwh - 0.0000001) {
            !enviar_acl(AgC, tell, bil_resp(T, Ronda, IdV, rechazar));
        } else {
            obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
            !calcular_oferta_venta(PVenta, PCompra, PMinV);

            if (Ronda == 1) {
                PVNueva = PCompra;
            } else {
                !obtener_estado_bil_previo(T, IdC, PCompra, PVenta, PVPrev, PCPrev);
                if (PVPrev <= PMinV + 0.00000001) {
                    RVPrev = 2.0;
                } else {
                    UOwn = PVPrev - PVenta;
                    if (PCPrev > PVenta + 0.00000001) { UOther = PCPrev - PVenta; } else { UOther = 0.0; };
                    if (UOwn <= 0.00000001) {
                        RVPrev = 1.0;
                    } else {
                        RVPrev = (UOwn - UOther) / UOwn;
                    };
                };

                if (RVPrev <= RCPrev + 0.00000001 & PVPrev > PMinV + 0.00000001) {
                    PVNext = math.round((PVPrev - Paso) * 100000) / 100000;
                    if (PVNext < PMinV) { PVNueva = PMinV; } else { PVNueva = PVNext; };
                } else {
                    PVNueva = PVPrev;
                };
            };

            -+mi_estado_bil(T, IdC, PVNueva, PC);

            // Riesgo actualizado del vendedor en la nueva ronda
            if (PVNueva <= PMinV + 0.00000001) {
                RVNueva = 2.0;
            } else {
                UOwn2 = PVNueva - PVenta;
                if (PC > PVenta + 0.00000001) { UOther2 = PC - PVenta; } else { UOther2 = 0.0; };
                if (UOwn2 <= 0.00000001) {
                    RVNueva = 1.0;
                } else {
                    RVNueva = (UOwn2 - UOther2) / UOwn2;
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