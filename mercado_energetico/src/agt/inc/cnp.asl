// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - cnp.asl
// [CNP-1] Inicio del Contract Net Protocol (CFP, plazo dinamico y recogida)
// [CNP-2] Envio de peticiones CFP por ACL a vendedores disponibles
// [CNP-3] Respuesta del vendedor al CFP (propuesta o sin_oferta; timeout)
// [CNP-4] Adjudicacion multi-vendedor con cantidades parciales y entrega fisica
// [CNP-5] Evaluacion de propuestas: menor precio y afinidad Perfil D (2>1>0)
// [CNP-6] Plan B del comprador en CNP (mejor oferta por debajo de la red)
// [CNP-7] Envio de rechazos (reject-proposal) a propuestas no adjudicadas
// ============================================================================

// ============================================================================
// MODULO: cnp.asl (Version 6)
// Contract Net Protocol: CFP, propuestas/rechazos, adjudicacion multi-vendedor
// con minimo_intercambio_kwh y afinidad por niveles (Perfil D).
// ============================================================================

+!participar_cnp(T, Dem) // [CNP-1]
    :   id_vivienda(Id) & min_kwh(MinKwh) &
        cnp_base_ms(BaseMs) & cnp_por_vend_ms(PorVendMs) &
        art_mercado(ArtMercado) & art_red(ArtRed) & art_metricas(ArtMetricas)
    <-  .abolish(propuesta_cnp(_, _, _, _));
        .abolish(sin_oferta_cnp(_, _));
        if (Dem >= MinKwh - 0.0000001) {
            obtenerVendedoresConEnergia(Todos, _Cants)[artifact_id(ArtMercado)];
            .findall(I, (.member(I, Todos) & not consultado_cnp(T, I)), Vends);
            .length(Vends, NumVends);
            if (NumVends > 0) {
                obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
                !calcular_oferta_compra(PVenta, PCompra, PMax);
                .concat("[CNP] t=", T + 1, " vivienda_", Id, " lanza CFP por ", Dem,
                        " kWh (max ", PMax, " EUR/kWh) a ", NumVends, " vendedores", MsgLog);
                registrarDetalleLog(MsgLog)[artifact_id(ArtMetricas)];

                !enviar_cfp_lista(T, Id, Dem, Vends);
                Plazo = BaseMs + (PorVendMs * NumVends);
                .wait(respuestas_recibidas(T, Vends), Plazo, _);
                .findall(p(IdV, Disp, P), (.member(IdV, Vends) & propuesta_cnp(T, IdV, Disp, P)), ListaProp);
                !adjudicar_multi_cnp(T, Id, PMax, 1, ListaProp);
            };
        }.

+!enviar_cfp_lista(_T, _IdC, _Dem, []).
+!enviar_cfp_lista(T, IdC, Dem, [IdV | Resto]) // [CNP-2]
    :   IdV \== IdC
    <-  +consultado_cnp(T, IdV);
        .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        !enviar_acl(AgV, tell, cfp_cnp(T, IdC, Dem));
        !enviar_cfp_lista(T, IdC, Dem, Resto).
+!enviar_cfp_lista(T, IdC, Dem, [_ | Resto])
    <-  !enviar_cfp_lista(T, IdC, Dem, Resto).

// Incluye respuestas recibidas antes de iniciar la espera y solo de este grupo.
respuestas_recibidas(T, Vends) :-
    .findall(I, (.member(I, Vends) & not propuesta_cnp(T, I, _, _) & not sin_oferta_cnp(T, I)), Faltan)
    & .empty(Faltan).

// Respuesta del vendedor a un CFP (ignora si esta en prueba de timeout)
+cfp_cnp(T, IdC, _Dem)[source(_AgC)]
    :   en_timeout_prueba(T)
    <-  -cfp_cnp(T, IdC, _).

+cfp_cnp(T, IdC, _Dem)[source(AgC)] // [CNP-3]
    :   balance_actual(T, _) & intervalo(T) &
        id_vivienda(IdV) & min_kwh(MinKwh) &
        art_mercado(ArtMercado) & art_red(ArtRed)
    <-  -cfp_cnp(T, IdC, _);
        consultarOfertaBateria(IdV, Disp)[artifact_id(ArtMercado)];
        if (Disp >= MinKwh - 0.0000001) {
            obtenerPrecios(PVenta, PCompra)[artifact_id(ArtRed)];
            !calcular_oferta_venta(PVenta, PCompra, PMin);
            !enviar_acl(AgC, tell, propuesta_cnp(T, IdV, Disp, PMin));
        } else {
            !enviar_acl(AgC, tell, sin_oferta_cnp(T, IdV));
        }.

+cfp_cnp(T, IdC, _Dem) <- -cfp_cnp(T, IdC, _).

// Adjudicacion multi-vendedor: ordena de mas barata a mas cara (Perfil D prioriza niveles 2 > 1 > 0)
+!adjudicar_multi_cnp(_T, _IdC, _PMax, _Seq, []).

+!adjudicar_multi_cnp(T, IdC, PMax, Seq, ListaProp) // [CNP-4]
    :   min_kwh(MinKwh) & art_mercado(ArtMercado)
    <-  obtenerDeficitPendiente(IdC, DefPend)[artifact_id(ArtMercado)];
        if (DefPend < MinKwh - 0.0000001) {
            !enviar_rechazos_cnp(T, IdC, ListaProp);
        } else {
            !elegir_mejor_cnp(ListaProp, PMax, ninguno, 99999.0, 0.0, 0.0, V1, D1, P1);
            if (V1 == ninguno) {
                !elegir_plan_b_cnp(ListaProp, MejorV, MejorDisp, MejorP);
                PlanB = true;
            } else {
                MejorV = V1; MejorDisp = D1; MejorP = P1;
                PlanB = false;
            };
            if (MejorV == ninguno) {
                !enviar_rechazos_cnp(T, IdC, ListaProp);
            } else {
                .delete(p(MejorV, MejorDisp, MejorP), ListaProp, Resto);
                if (DefPend < MejorDisp) { QPedir = DefPend; } else { QPedir = MejorDisp; };
                .concat("cnp_", T, "_", IdC, "_", MejorV, "_", Seq, IdAc);
                !ejecutar_entrega_fisica(T, IdAc, MejorV, IdC, QPedir, MejorP, QEf, Exito, Mot);
                if (PlanB) {
                    !anotar_plan_b("CNP", T, IdC, MejorV, PMax, MejorP, QEf, Exito, Mot);
                };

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

// Nivel 2 (misma planta/afin) resta 2000; nivel 1 (adyacente) resta 1000; nivel 0 resta 0
+!elegir_mejor_cnp([], _PMax, CurV, _CurNota, CurD, CurP, CurV, CurD, CurP).

+!elegir_mejor_cnp([p(IdV, Disp, P) | Resto], PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP) // [CNP-5]
    <-  if (P <= PMax + 0.00000001) {
            !nivel_afinidad(IdV, Nivel);
            Nota = P - (Nivel * 1000);
            if (Nota < CurNota) {
                !elegir_mejor_cnp(Resto, PMax, IdV, Nota, Disp, P, OutV, OutD, OutP);
            } else {
                !elegir_mejor_cnp(Resto, PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP);
            };
        } else {
            !elegir_mejor_cnp(Resto, PMax, CurV, CurNota, CurD, CurP, OutV, OutD, OutP);
        }.

// Plan B: ninguna propuesta pendiente entra en PMax. Se toma la mas barata si mejora a la red.
+!elegir_plan_b_cnp(ListaProp, OutV, OutD, OutP) // [CNP-6]
    :   plan_b_comprador(true) & art_red(ArtRed)
    <-  obtenerPrecios(_PVenta, PCompra)[artifact_id(ArtRed)];
        !mas_barata_cnp(ListaProp, PCompra, ninguno, 99999.0, -1, 0.0, OutV, OutD, OutP).
+!elegir_plan_b_cnp(_ListaProp, ninguno, 0.0, 0.0).

// Manda el precio. En empate, mayor afinidad (Perfil D) y despues la primera de la lista,
// igual que en elegir_mejor_cnp.
+!mas_barata_cnp([], _PCompra, CurV, CurP, _CurNivel, CurD, CurV, CurD, CurP).

+!mas_barata_cnp([p(IdV, Disp, P) | Resto], PCompra, CurV, CurP, CurNivel, CurD, OutV, OutD, OutP)
    <-  !nivel_afinidad(IdV, Nivel);
        if (P < PCompra - 0.00000001 &
            (P < CurP - 0.00000001 | (P <= CurP + 0.00000001 & Nivel > CurNivel))) {
            !mas_barata_cnp(Resto, PCompra, IdV, P, Nivel, Disp, OutV, OutD, OutP);
        } else {
            !mas_barata_cnp(Resto, PCompra, CurV, CurP, CurNivel, CurD, OutV, OutD, OutP);
        }.

+!enviar_rechazos_cnp(_T, _IdC, []).
+!enviar_rechazos_cnp(T, IdC, [p(IdV, _, _) | Resto]) // [CNP-7]
    <-  .concat("vivienda_", IdV, StrV);
        .term2string(AgV, StrV);
        !enviar_acl(AgV, tell, rechazar_cnp(T, IdC));
        !enviar_rechazos_cnp(T, IdC, Resto).

+aceptar_cnp(_T, _IdC, _Q, _P) <- true.
+rechazar_cnp(_T, _IdC) <- true.