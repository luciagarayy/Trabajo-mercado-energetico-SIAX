// ============================================================================
// MODULO: cnp.asl
// Contract Net Protocol: CFP, propuestas/rechazos, adjudicacion multi-vendedor
// con cantidad minima y envio explicito de reject-proposal.
// ============================================================================

+!participar_cnp(T, Dem)
    :   id_vivienda(Id) & min_cnp_wh(MinWh) &
        cnp_base_ms(BaseMs) & cnp_por_vend_ms(PorVendMs) &
        art_mercado(ArtMercado) & art_red(ArtRed) & art_metricas(ArtMetricas)
    <-  .abolish(propuesta_cnp(_, _, _, _));
        .abolish(sin_oferta_cnp(_, _));
        if (Dem >= MinWh) {
            obtenerVendedoresConEnergia(Vends, _Cants)[artifact_id(ArtMercado)];
            .length(Vends, NumVends);
            // Regla de tutoria: no pedir energia si no hay proveedores disponibles
            if (NumVends > 0) {
                obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
                !calcular_oferta_compra(PVenta, PCompra, PMax);
                .concat("[CNP] t=", T, " vivienda_", Id, " lanza CFP por ", Dem,
                        " Wh (max ", PMax, " cent/kWh) a ", NumVends, " vendedores", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

                !enviar_cfp_lista(T, Id, Dem, Vends);
                MaxPasos = (BaseMs + (PorVendMs * NumVends)) div 10;
                !esperar_respuestas_cnp(T, NumVends, 0, MaxPasos);
                .findall(p(IdV, Disp, P), propuesta_cnp(T, IdV, Disp, P), ListaProp);
                !adjudicar_multi_cnp(T, Id, PMax, 1, ListaProp);
            };
        }.

+!enviar_cfp_lista(_T, _IdC, _Dem, []).
+!enviar_cfp_lista(T, IdC, Dem, [IdV | Resto])
    :   IdV \== IdC
    <-  .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        !enviar_acl(AgV, tell, cfp_cnp(T, IdC, Dem));
        !enviar_cfp_lista(T, IdC, Dem, Resto).
+!enviar_cfp_lista(T, IdC, Dem, [_ | Resto])
    <-  !enviar_cfp_lista(T, IdC, Dem, Resto).

+!esperar_respuestas_cnp(T, NumVends, Int, MaxPasos)
    <-  .count(propuesta_cnp(T, _, _, _), NProp);
        .count(sin_oferta_cnp(T, _), NSin);
        if (NProp + NSin < NumVends & Int < MaxPasos) {
            .wait(10);
            !esperar_respuestas_cnp(T, NumVends, Int + 1, MaxPasos);
        }.

// Respuesta del vendedor a un CFP (ignora si esta en prueba de timeout)
+cfp_cnp(T, IdC, _Dem)[source(_AgC)]
    :   en_timeout_prueba(T)
    <-  -cfp_cnp(T, IdC, _).

+cfp_cnp(T, IdC, _Dem)[source(AgC)]
    :   fase("FASE_3_INTERCAMBIO") & intervalo(T) &
        id_vivienda(IdV) & min_cnp_wh(MinWh) &
        art_mercado(ArtMercado) & art_red(ArtRed)
    <-  -cfp_cnp(T, IdC, _);
        consultarSaldo(IdV, Dir, Bat)[artifact_id(ArtMercado)];
        if (Dir > 0) { Exc = Dir; } else { Exc = 0; };
        Disp = Exc + Bat;
        if (Disp >= MinWh) {
            obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
            !calcular_oferta_venta(PVenta, PCompra, PMin);
            !enviar_acl(AgC, tell, propuesta_cnp(T, IdV, Disp, PMin));
        } else {
            !enviar_acl(AgC, tell, sin_oferta_cnp(T, IdV));
        }.

+cfp_cnp(T, IdC, _Dem) <- -cfp_cnp(T, IdC, _).

// Adjudicacion multi-vendedor: ordena de mas barata a mas cara (Perfil D prioriza afines)
+!adjudicar_multi_cnp(_T, _IdC, _PMax, _Seq, []).

+!adjudicar_multi_cnp(T, IdC, PMax, Seq, ListaProp)
    :   min_cnp_wh(MinWh) & art_mercado(ArtMercado)
    <-  obtenerDeficitPendiente(IdC, DefPend)[artifact_id(ArtMercado)];
        if (DefPend < MinWh) {
            !enviar_rechazos_cnp(T, IdC, ListaProp);
        } else {
            !elegir_mejor_cnp(ListaProp, PMax, ninguno, 99999, 0, 0, MejorV, MejorDisp, MejorP);
            if (MejorV == ninguno) {
                !enviar_rechazos_cnp(T, IdC, ListaProp);
            } else {
                .delete(p(MejorV, MejorDisp, MejorP), ListaProp, Resto);
                if (DefPend < MejorDisp) { QPedir = DefPend; } else { QPedir = MejorDisp; };
                .concat("cnp_", T, "_", IdC, "_", MejorV, "_", Seq, IdAc);
                !ejecutar_entrega_fisica(T, IdAc, MejorV, IdC, QPedir, MejorP, QEf, Exito, _Mot);

                .concat("vivienda_", MejorV, StrV);
                .term2string(AgV, StrV);
                if (Exito) {
                    !enviar_acl(AgV, tell, aceptar_cnp(T, IdC, QEf, MejorP));
                } else {
                    !enviar_acl(AgV, tell, rechazar_cnp(T, IdC));
                };
                !adjudicar_multi_cnp(T, IdC, PMax, Seq + 1, Resto);
            };
        }.

// Si es afin (Perfil D), resta 1000 a su puntuacion para ir antes que no afines
+!elegir_mejor_cnp([], _PMax, CurV, _CurNota, CurD, CurP, CurV, CurD, CurP).

+!elegir_mejor_cnp([p(IdV, Disp, P) | Resto], PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP)
    <-  if (P <= PMax) {
            !comprobar_afinidad(IdV, EsAfin);
            if (EsAfin) { Nota = P - 1000; } else { Nota = P; };
            if (Nota < CurNota) {
                !elegir_mejor_cnp(Resto, PMax, IdV, Nota, Disp, P, OutV, OutD, OutP);
            } else {
                !elegir_mejor_cnp(Resto, PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP);
            };
        } else {
            !elegir_mejor_cnp(Resto, PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP);
        }.

+!enviar_rechazos_cnp(_T, _IdC, []).
+!enviar_rechazos_cnp(T, IdC, [p(IdV, _, _) | Resto])
    <-  .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        !enviar_acl(AgV, tell, rechazar_cnp(T, IdC));
        !enviar_rechazos_cnp(T, IdC, Resto).

+aceptar_cnp(_T, _IdC, _Q, _P) <- true.
+rechazar_cnp(_T, _IdC) <- true.