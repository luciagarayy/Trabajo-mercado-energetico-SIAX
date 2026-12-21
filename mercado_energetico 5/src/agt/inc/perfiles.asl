// ============================================================================
// MODULO: perfiles.asl
// Precios ofertados en centimos/kWh segun perfil (A-D) y afinidad de Perfil D.
// ============================================================================

// Precio ofertado de COMPRA (maximo que ofrece pagar en CNP y subasta)
+!calcular_oferta_compra(PVentaRed, PCompraRed, POut)
    :   perfil(Perfil) & val_compra(VComp) & ambicion(Amb)
    <-  if (Perfil == "A") {
            // Estrategico: baja su oferta hacia PVentaRed para rascar mas beneficio
            Diff = VComp - PVentaRed;
            if (Diff > 0 & Amb > 0) {
                Ajuste = ((Amb * Diff) + 99) div 100;
            } else {
                Ajuste = 0;
            };
            PBruto = VComp - Ajuste;
        } elif (Perfil == "B") {
            // Cooperativo: sube su oferta hacia PCompraRed para facilitar el acuerdo
            Diff = PCompraRed - VComp;
            if (Diff > 0 & Amb > 0) {
                Ajuste = ((Amb * Diff) + 99) div 100;
            } else {
                Ajuste = 0;
            };
            PBruto = VComp + Ajuste;
        } else {
            // Perfil C (sincero) y Perfil D (afinidad): oferta su valoracion real
            PBruto = VComp;
        };

        if (PBruto < PVentaRed) {
            POut = PVentaRed;
        } elif (PBruto > PCompraRed) {
            POut = PCompraRed;
        } else {
            POut = PBruto;
        }.

// Precio ofertado de VENTA (minimo que pide cobrar en CNP y subasta)
+!calcular_oferta_venta(PVentaRed, PCompraRed, POut)
    :   perfil(Perfil) & val_venta(VVent) & ambicion(Amb)
    <-  if (Perfil == "A") {
            // Estrategico: sube lo que pide hacia PCompraRed
            Diff = PCompraRed - VVent;
            if (Diff > 0 & Amb > 0) {
                Ajuste = ((Amb * Diff) + 99) div 100;
            } else {
                Ajuste = 0;
            };
            PBruto = VVent + Ajuste;
        } elif (Perfil == "B") {
            // Cooperativo: baja lo que pide hacia PVentaRed para facilitar el acuerdo
            Diff = VVent - PVentaRed;
            if (Diff > 0 & Amb > 0) {
                Ajuste = ((Amb * Diff) + 99) div 100;
            } else {
                Ajuste = 0;
            };
            PBruto = VVent - Ajuste;
        } else {
            // Perfil C (sincero) y Perfil D (afinidad): oferta su valoracion real
            PBruto = VVent;
        };

        if (PBruto < PVentaRed) {
            POut = PVentaRed;
        } elif (PBruto > PCompraRed) {
            POut = PCompraRed;
        } else {
            POut = PBruto;
        }.

// Comprueba si un vecino es afin (Perfil D: lista afinidad/1 o misma planta)
+!comprobar_afinidad(IdVecino, EsAfin)
    :   perfil("D") & planta(MiPlanta) & viv_por_planta(VPP)
    <-  PlantaVec = ((IdVecino - 1) div VPP) + 1;
        if (afinidad(IdVecino) | PlantaVec == MiPlanta) {
            EsAfin = true;
        } else {
            EsAfin = false;
        }.

+!comprobar_afinidad(_IdVecino, false).