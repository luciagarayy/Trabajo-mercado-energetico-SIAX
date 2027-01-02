// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - perfiles.asl
// [PER-1] Oferta de compra por perfil (A, B, C, D) acotada a banda de red (ec. 3)
// [PER-2] Oferta de venta por perfil (A, B, C, D) acotada a banda de red (ec. 3)
// [PER-3] Niveles de afinidad vecinal del Perfil D (misma planta / lista / adyacente)
// ============================================================================

// ============================================================================
// MODULO: perfiles.asl (Version 6)
// Precios ofertados en EUR/kWh (5 dec.) y afinidad por niveles (Perfil D).
// ============================================================================

// Precio ofertado de COMPRA (maximo que ofrece pagar en CNP y subasta)
+!calcular_oferta_compra(PVentaRed, PCompraRed, POut) // [PER-1]
    :   perfil(Perfil) & val_compra(VComp) & ambicion(Amb)
    <-  if (Perfil == "A") {
            // Estrategico: baja su oferta hacia PVentaRed para rascar mas beneficio
            Diff = VComp - PVentaRed;
            if (Diff > 0.00000001 & Amb > 0) {
                Ajuste = math.round(Amb * Diff * 1000) / 100000;
            } else {
                Ajuste = 0.0;
            };
            PBruto = VComp - Ajuste;
        } elif (Perfil == "B") {
            // Cooperativo: sube su oferta hacia PCompraRed para facilitar el acuerdo
            Diff = PCompraRed - VComp;
            if (Diff > 0.00000001 & Amb > 0) {
                Ajuste = math.round(Amb * Diff * 1000) / 100000;
            } else {
                Ajuste = 0.0;
            };
            PBruto = VComp + Ajuste;
        } else {
            // Perfil C (sincero) y Perfil D (afinidad): oferta su valoracion real
            PBruto = VComp;
        };

        if (PBruto < PVentaRed) {
            PClamped = PVentaRed;
        } elif (PBruto > PCompraRed) {
            PClamped = PCompraRed;
        } else {
            PClamped = PBruto;
        };
        POut = math.round(PClamped * 100000) / 100000.

// Precio ofertado de VENTA (minimo que pide cobrar en CNP y subasta)
+!calcular_oferta_venta(PVentaRed, PCompraRed, POut) // [PER-2]
    :   perfil(Perfil) & val_venta(VVent) & ambicion(Amb)
    <-  if (Perfil == "A") {
            // Estrategico: sube lo que pide hacia PCompraRed
            Diff = PCompraRed - VVent;
            if (Diff > 0.00000001 & Amb > 0) {
                Ajuste = math.round(Amb * Diff * 1000) / 100000;
            } else {
                Ajuste = 0.0;
            };
            PBruto = VVent + Ajuste;
        } elif (Perfil == "B") {
            // Cooperativo: baja lo que pide hacia PVentaRed para facilitar el acuerdo
            Diff = VVent - PVentaRed;
            if (Diff > 0.00000001 & Amb > 0) {
                Ajuste = math.round(Amb * Diff * 1000) / 100000;
            } else {
                Ajuste = 0.0;
            };
            PBruto = VVent - Ajuste;
        } else {
            // Perfil C (sincero) y Perfil D (afinidad): oferta su valoracion real
            PBruto = VVent;
        };

        if (PBruto < PVentaRed) {
            PClamped = PVentaRed;
        } elif (PBruto > PCompraRed) {
            PClamped = PCompraRed;
        } else {
            PClamped = PBruto;
        };
        POut = math.round(PClamped * 100000) / 100000.

// Nivel de afinidad para Perfil D usando viv_por_planta:
//   2 = misma planta o vecino en lista afinidad/1
//   1 = planta adyacente (arriba o abajo)
//   0 = resto del edificio (y todos los demas perfiles)
+!nivel_afinidad(IdVecino, Nivel) // [PER-3]
    :   perfil("D") & planta(MiPlanta) & viv_por_planta(VPP)
    <-  PlantaVec = ((IdVecino - 1) div VPP) + 1;
        DiffPlanta = PlantaVec - MiPlanta;
        if (PlantaVec == MiPlanta | afinidad(IdVecino)) {
            Nivel = 2;
        } elif (DiffPlanta == 1 | DiffPlanta == -1) {
            Nivel = 1;
        } else {
            Nivel = 0;
        }.

+!nivel_afinidad(_IdVecino, 0).