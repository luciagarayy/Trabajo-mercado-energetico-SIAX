package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Artefacto Mercado (estrictamente pasivo):
 * guarda saldos, ordenes declaradas y reservas atomicas con idempotencia por idAcuerdo.
 * No casa ordenes ni decide precios por los agentes.
 */
public class Mercado extends Artifact {

    private static class Orden {
        int idAgente;
        int cantidadWh;
        int precioCent;

        Orden(int idAgente, int cantidadWh, int precioCent) {
            this.idAgente = idAgente;
            this.cantidadWh = cantidadWh;
            this.precioCent = precioCent;
        }
    }

    private static class Reserva {
        int idVendedor;
        int idComprador;
        int qReservadaWh;
        int deDirectoWh;
        int deBateriaWh;

        Reserva(int idVendedor, int idComprador, int qReservadaWh, int deDirectoWh, int deBateriaWh) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.qReservadaWh = qReservadaWh;
            this.deDirectoWh = deDirectoWh;
            this.deBateriaWh = deBateriaWh;
        }
    }

    private final Map<Integer, Integer> balanceInicialWh = new HashMap<Integer, Integer>();
    private final Map<Integer, Integer> saldoDirectoWh = new HashMap<Integer, Integer>();
    private final Map<Integer, Integer> ofertaBateriaWh = new HashMap<Integer, Integer>();

    private final List<Orden> ordenesCompra = new ArrayList<Orden>();
    private final List<Orden> ordenesVenta = new ArrayList<Orden>();

    private final Map<String, Reserva> reservasActivas = new HashMap<String, Reserva>();
    private final Set<String> acuerdosFinalizados = new HashSet<String>();

    void init() {
        defineObsProperty("num_ordenes_compra", 0);
        defineObsProperty("num_ordenes_venta", 0);
        defineObsProperty("balance_comunitario_wh", 0);
    }

    @OPERATION
    public void reiniciarIntervalo() {
        balanceInicialWh.clear();
        saldoDirectoWh.clear();
        ofertaBateriaWh.clear();
        ordenesCompra.clear();
        ordenesVenta.clear();
        reservasActivas.clear();
        acuerdosFinalizados.clear();

        updateObsProperty("num_ordenes_compra", 0);
        updateObsProperty("num_ordenes_venta", 0);
        updateObsProperty("balance_comunitario_wh", 0);
    }

    @OPERATION
    public void publicarSaldo(int idAgente, int balanceWh, int energiaBateriaOfertableWh) {
        int batOf = Math.max(0, energiaBateriaOfertableWh);
        balanceInicialWh.put(idAgente, balanceWh);
        saldoDirectoWh.put(idAgente, balanceWh);
        ofertaBateriaWh.put(idAgente, batOf);
    }

    @OPERATION
    public void calcularBalanceComunitario(OpFeedbackParam<Integer> bComOut) {
        int total = 0;
        for (Integer b : balanceInicialWh.values()) {
            total += b;
        }
        updateObsProperty("balance_comunitario_wh", total);
        bComOut.set(total);
    }

    @OPERATION
    public void calcularMaximoCasable(OpFeedbackParam<Integer> maxWhOut) {
        int ofertaTotal = 0;
        int deficitTotal = 0;
        for (Map.Entry<Integer, Integer> entry : balanceInicialWh.entrySet()) {
            int id = entry.getKey();
            int b = entry.getValue();
            int bat = ofertaBateriaWh.getOrDefault(id, 0);
            if (b < 0) {
                deficitTotal += (-b);
            } else {
                ofertaTotal += b + bat;
            }
        }
        int maxTeorico = Math.min(Math.min(ofertaTotal, deficitTotal), ConfigSimulacion.E_MAX_INTERVALO_WH);
        maxWhOut.set(maxTeorico);
    }

    @OPERATION
    public void consultarSaldo(int idAgente, OpFeedbackParam<Integer> directoOut,
                               OpFeedbackParam<Integer> bateriaOut) {
        directoOut.set(saldoDirectoWh.getOrDefault(idAgente, 0));
        bateriaOut.set(ofertaBateriaWh.getOrDefault(idAgente, 0));
    }

    @OPERATION
    public void obtenerDeficitPendiente(int idAgente, OpFeedbackParam<Integer> deficitOut) {
        int saldo = saldoDirectoWh.getOrDefault(idAgente, 0);
        if (saldo < 0) {
            deficitOut.set(-saldo);
        } else {
            deficitOut.set(0);
        }
    }

    @OPERATION
    public void obtenerNumCompradoresActivos(OpFeedbackParam<Integer> numOut) {
        int count = 0;
        for (Integer s : saldoDirectoWh.values()) {
            if (s < 0) {
                count++;
            }
        }
        numOut.set(count);
    }

    /**
     * Lista de vendedores con energia disponible y su cantidad (Wh) para CNP y Bilateral.
     * No expone precios privados.
     */
    @OPERATION
    public void obtenerVendedoresConEnergia(OpFeedbackParam<Object[]> idsOut,
                                            OpFeedbackParam<Object[]> cantidadesOut) {
        List<Integer> ids = new ArrayList<Integer>();
        List<Integer> cants = new ArrayList<Integer>();

        for (int id = 1; id <= ConfigSimulacion.NUM_VIVIENDAS; id++) {
            int dir = Math.max(0, saldoDirectoWh.getOrDefault(id, 0));
            int bat = Math.max(0, ofertaBateriaWh.getOrDefault(id, 0));
            int total = dir + bat;
            if (total > 0) {
                ids.add(id);
                cants.add(total);
            }
        }
        idsOut.set(ids.toArray());
        cantidadesOut.set(cants.toArray());
    }

    // --- Libro pasivo de ordenes para la subasta doble ---

    @OPERATION
    public void registrarOrdenCompra(int idComprador, int cantidadWh, int precioMaxCent) {
        if (cantidadWh <= 0) {
            return;
        }
        if (precioMaxCent < ConfigSimulacion.PRECIO_RED_VENTA_CENT
                || precioMaxCent > ConfigSimulacion.PRECIO_RED_COMPRA_CENT) {
            return;
        }
        ordenesCompra.add(new Orden(idComprador, cantidadWh, precioMaxCent));
        updateObsProperty("num_ordenes_compra", ordenesCompra.size());
    }

    @OPERATION
    public void registrarOrdenVenta(int idVendedor, int cantidadWh, int precioMinCent) {
        if (cantidadWh <= 0) {
            return;
        }
        if (precioMinCent < ConfigSimulacion.PRECIO_RED_VENTA_CENT
                || precioMinCent > ConfigSimulacion.PRECIO_RED_COMPRA_CENT) {
            return;
        }
        ordenesVenta.add(new Orden(idVendedor, cantidadWh, precioMinCent));
        updateObsProperty("num_ordenes_venta", ordenesVenta.size());
    }

    @OPERATION
    public void obtenerOrdenesCompra(OpFeedbackParam<Object[]> idsOut,
                                     OpFeedbackParam<Object[]> cantsOut,
                                     OpFeedbackParam<Object[]> preciosOut) {
        int m = ordenesCompra.size();
        Object[] ids = new Object[m];
        Object[] cants = new Object[m];
        Object[] precios = new Object[m];
        for (int i = 0; i < m; i++) {
            Orden o = ordenesCompra.get(i);
            ids[i] = o.idAgente;
            cants[i] = o.cantidadWh;
            precios[i] = o.precioCent;
        }
        idsOut.set(ids);
        cantsOut.set(cants);
        preciosOut.set(precios);
    }

    @OPERATION
    public void obtenerOrdenesVenta(OpFeedbackParam<Object[]> idsOut,
                                    OpFeedbackParam<Object[]> cantsOut,
                                    OpFeedbackParam<Object[]> preciosOut) {
        int m = ordenesVenta.size();
        Object[] ids = new Object[m];
        Object[] cants = new Object[m];
        Object[] precios = new Object[m];
        for (int i = 0; i < m; i++) {
            Orden o = ordenesVenta.get(i);
            ids[i] = o.idAgente;
            cants[i] = o.cantidadWh;
            precios[i] = o.precioCent;
        }
        idsOut.set(ids);
        cantsOut.set(cants);
        preciosOut.set(precios);
    }

    // --- Reservas atomicas e idempotencia por idAcuerdo ---

    @OPERATION
    public void reservarAcuerdo(
            String idAcuerdo,
            int idVendedor,
            int idComprador,
            int qSolicitadaWh,
            int precioCent,
            OpFeedbackParam<Integer> qResOut,
            OpFeedbackParam<Integer> deDirOut,
            OpFeedbackParam<Integer> deBatOut,
            OpFeedbackParam<Boolean> okOut,
            OpFeedbackParam<String> motivoOut) {

        if (acuerdosFinalizados.contains(idAcuerdo) || reservasActivas.containsKey(idAcuerdo)) {
            qResOut.set(0); deDirOut.set(0); deBatOut.set(0);
            okOut.set(false); motivoOut.set("ACUERDO_DUPLICADO");
            return;
        }
        if (idVendedor == idComprador || qSolicitadaWh <= 0) {
            qResOut.set(0); deDirOut.set(0); deBatOut.set(0);
            okOut.set(false); motivoOut.set("ACUERDO_INVALIDO");
            return;
        }
        if (precioCent < ConfigSimulacion.PRECIO_RED_VENTA_CENT
                || precioCent > ConfigSimulacion.PRECIO_RED_COMPRA_CENT) {
            qResOut.set(0); deDirOut.set(0); deBatOut.set(0);
            okOut.set(false); motivoOut.set("PRECIO_FUERA_BANDA");
            return;
        }

        int saldoV = saldoDirectoWh.getOrDefault(idVendedor, 0);
        int excV = Math.max(0, saldoV);
        int batV = Math.max(0, ofertaBateriaWh.getOrDefault(idVendedor, 0));
        int dispV = excV + batV;

        int saldoC = saldoDirectoWh.getOrDefault(idComprador, 0);
        int defC = (saldoC < 0) ? (-saldoC) : 0;

        int qValida = Math.min(qSolicitadaWh, Math.min(dispV, defC));
        if (qValida <= 0) {
            qResOut.set(0); deDirOut.set(0); deBatOut.set(0);
            okOut.set(false); motivoOut.set("SIN_SALDO_DISPONIBLE");
            return;
        }

        // Prioridad: primero excedente solar directo, luego bateria
        int deDir = Math.min(qValida, excV);
        int deBat = qValida - deDir;

        saldoDirectoWh.put(idVendedor, saldoV - deDir);
        ofertaBateriaWh.put(idVendedor, batV - deBat);
        saldoDirectoWh.put(idComprador, saldoC + qValida);

        reservasActivas.put(idAcuerdo, new Reserva(idVendedor, idComprador, qValida, deDir, deBat));

        qResOut.set(qValida);
        deDirOut.set(deDir);
        deBatOut.set(deBat);
        okOut.set(true);
        motivoOut.set("OK");
    }

    @OPERATION
    public void confirmarEntrega(String idAcuerdo, int qEntregadaWh) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r == null) {
            return;
        }
        acuerdosFinalizados.add(idAcuerdo);

        int noEntregado = r.qReservadaWh - qEntregadaWh;
        if (noEntregado > 0) {
            int batUsada = Math.max(0, qEntregadaWh - r.deDirectoWh);
            int dirUsado = qEntregadaWh - batUsada;

            int devDir = r.deDirectoWh - dirUsado;
            int devBat = r.deBateriaWh - batUsada;

            saldoDirectoWh.put(r.idVendedor, saldoDirectoWh.getOrDefault(r.idVendedor, 0) + devDir);
            ofertaBateriaWh.put(r.idVendedor, ofertaBateriaWh.getOrDefault(r.idVendedor, 0) + devBat);
            saldoDirectoWh.put(r.idComprador, saldoDirectoWh.getOrDefault(r.idComprador, 0) - noEntregado);
        }
    }

    @OPERATION
    public void cancelarReserva(String idAcuerdo) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r == null) {
            return;
        }
        acuerdosFinalizados.add(idAcuerdo);

        saldoDirectoWh.put(r.idVendedor, saldoDirectoWh.getOrDefault(r.idVendedor, 0) + r.deDirectoWh);
        ofertaBateriaWh.put(r.idVendedor, ofertaBateriaWh.getOrDefault(r.idVendedor, 0) + r.deBateriaWh);
        saldoDirectoWh.put(r.idComprador, saldoDirectoWh.getOrDefault(r.idComprador, 0) - r.qReservadaWh);
    }

    @OPERATION
    public void obtenerSaldoResidual(int idAgente, OpFeedbackParam<Integer> saldoOut) {
        saldoOut.set(saldoDirectoWh.getOrDefault(idAgente, 0));
    }
}