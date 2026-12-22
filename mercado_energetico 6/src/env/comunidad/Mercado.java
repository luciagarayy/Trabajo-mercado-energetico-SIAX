package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Artefacto Mercado (estrictamente pasivo):
 * guarda saldos (kWh, 4 dec.), ordenes declaradas (EUR/kWh, 5 dec.) y reservas atomicas
 * con idempotencia por idAcuerdo y control de minimo_intercambio_kwh.
 */
public class Mercado extends Artifact {

    private static class Orden {
        int idAgente;
        double cantidadKwh;
        double precioEur;

        Orden(int idAgente, double cantidadKwh, double precioEur) {
            this.idAgente = idAgente;
            this.cantidadKwh = cantidadKwh;
            this.precioEur = precioEur;
        }
    }

    private static class Reserva {
        int idVendedor;
        int idComprador;
        double qReservadaKwh;
        double deDirectoKwh;
        double deBateriaKwh;

        Reserva(int idVendedor, int idComprador, double qReservadaKwh, double deDirectoKwh, double deBateriaKwh) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.qReservadaKwh = qReservadaKwh;
            this.deDirectoKwh = deDirectoKwh;
            this.deBateriaKwh = deBateriaKwh;
        }
    }

    private final Map<Integer, Double> balanceInicialKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> saldoDirectoKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> ofertaBateriaKwh = new HashMap<Integer, Double>();

    private final List<Orden> ordenesCompra = new ArrayList<Orden>();
    private final List<Orden> ordenesVenta = new ArrayList<Orden>();

    private final Map<String, Reserva> reservasActivas = new HashMap<String, Reserva>();
    private final Set<String> acuerdosFinalizados = new HashSet<String>();

    void init() {
        defineObsProperty("num_ordenes_compra", 0);
        defineObsProperty("num_ordenes_venta", 0);
        defineObsProperty("balance_comunitario_kwh", 0.0);
    }

    @OPERATION
    public void reiniciarIntervalo() {
        balanceInicialKwh.clear();
        saldoDirectoKwh.clear();
        ofertaBateriaKwh.clear();
        ordenesCompra.clear();
        ordenesVenta.clear();
        reservasActivas.clear();
        acuerdosFinalizados.clear();

        updateObsProperty("num_ordenes_compra", 0);
        updateObsProperty("num_ordenes_venta", 0);
        updateObsProperty("balance_comunitario_kwh", 0.0);
    }

    @OPERATION
    public void publicarSaldo(int idAgente, double balanceKwh, double energiaBateriaOfertableKwh) {
        double bal = ConfigSimulacion.redondearKwh(balanceKwh);
        double batOf = Math.max(0.0, ConfigSimulacion.redondearKwh(energiaBateriaOfertableKwh));
        balanceInicialKwh.put(idAgente, bal);
        saldoDirectoKwh.put(idAgente, bal);
        ofertaBateriaKwh.put(idAgente, batOf);
    }

    @OPERATION
    public void calcularBalanceComunitario(OpFeedbackParam<Double> bComOut) {
        BigDecimal total = BigDecimal.ZERO;
        for (Double b : balanceInicialKwh.values()) {
            total = total.add(BigDecimal.valueOf(b));
        }
        double val = ConfigSimulacion.redondearKwhBD(total).doubleValue();
        updateObsProperty("balance_comunitario_kwh", val);
        bComOut.set(val);
    }

    @OPERATION
    public void calcularMaximoCasable(OpFeedbackParam<Double> maxKwhOut) {
        BigDecimal ofertaTotal = BigDecimal.ZERO;
        BigDecimal deficitTotal = BigDecimal.ZERO;
        for (Map.Entry<Integer, Double> entry : balanceInicialKwh.entrySet()) {
            int id = entry.getKey();
            double b = entry.getValue();
            double bat = ofertaBateriaKwh.getOrDefault(id, 0.0);
            if (b < -ConfigSimulacion.EPS_KWH) {
                deficitTotal = deficitTotal.add(BigDecimal.valueOf(-b));
            } else {
                ofertaTotal = ofertaTotal.add(BigDecimal.valueOf(Math.max(0.0, b)))
                        .add(BigDecimal.valueOf(bat));
            }
        }
        BigDecimal eMax = BigDecimal.valueOf(ConfigSimulacion.E_MAX_INTERVALO_KWH);
        double maxTeorico = ConfigSimulacion.redondearKwhBD(ofertaTotal.min(deficitTotal).min(eMax)).doubleValue();
        maxKwhOut.set(maxTeorico);
    }

    @OPERATION
    public void consultarSaldo(int idAgente, OpFeedbackParam<Double> directoOut,
                               OpFeedbackParam<Double> bateriaOut) {
        directoOut.set(saldoDirectoKwh.getOrDefault(idAgente, 0.0));
        bateriaOut.set(ofertaBateriaKwh.getOrDefault(idAgente, 0.0));
    }

    @OPERATION
    public void obtenerDeficitPendiente(int idAgente, OpFeedbackParam<Double> deficitOut) {
        double saldo = saldoDirectoKwh.getOrDefault(idAgente, 0.0);
        if (saldo < -ConfigSimulacion.EPS_KWH) {
            deficitOut.set(ConfigSimulacion.redondearKwh(-saldo));
        } else {
            deficitOut.set(0.0);
        }
    }

    @OPERATION
    public void obtenerNumCompradoresActivos(OpFeedbackParam<Integer> numOut) {
        int count = 0;
        for (Double s : saldoDirectoKwh.values()) {
            if (s < -ConfigSimulacion.EPS_KWH) {
                count++;
            }
        }
        numOut.set(count);
    }

    /**
     * Lista de vendedores con energia disponible >= minimo_intercambio_kwh.
     * No expone precios privados.
     */
    @OPERATION
    public void obtenerVendedoresConEnergia(OpFeedbackParam<Object[]> idsOut,
                                            OpFeedbackParam<Object[]> cantidadesOut) {
        List<Integer> ids = new ArrayList<Integer>();
        List<Double> cants = new ArrayList<Double>();
        double minKwh = ConfigSimulacion.MINIMO_INTERCAMBIO_KWH;

        for (int id = 1; id <= ConfigSimulacion.NUM_VIVIENDAS; id++) {
            double dir = Math.max(0.0, saldoDirectoKwh.getOrDefault(id, 0.0));
            double bat = Math.max(0.0, ofertaBateriaKwh.getOrDefault(id, 0.0));
            double total = ConfigSimulacion.redondearKwh(dir + bat);
            if (total >= minKwh - ConfigSimulacion.EPS_KWH && total > ConfigSimulacion.EPS_KWH) {
                ids.add(id);
                cants.add(total);
            }
        }
        idsOut.set(ids.toArray());
        cantidadesOut.set(cants.toArray());
    }

    // --- Libro pasivo de ordenes para la subasta doble ---

    @OPERATION
    public void registrarOrdenCompra(int idComprador, double cantidadKwh, double precioMaxEur) {
        double q = ConfigSimulacion.redondearKwh(cantidadKwh);
        double p = ConfigSimulacion.redondearEur(precioMaxEur);
        if (q < ConfigSimulacion.MINIMO_INTERCAMBIO_KWH - ConfigSimulacion.EPS_KWH || q <= ConfigSimulacion.EPS_KWH) {
            return;
        }
        if (p < ConfigSimulacion.PRECIO_RED_VENTA_EUR - ConfigSimulacion.EPS_EUR
                || p > ConfigSimulacion.PRECIO_RED_COMPRA_EUR + ConfigSimulacion.EPS_EUR) {
            return;
        }
        ordenesCompra.add(new Orden(idComprador, q, p));
        updateObsProperty("num_ordenes_compra", ordenesCompra.size());
    }

    @OPERATION
    public void registrarOrdenVenta(int idVendedor, double cantidadKwh, double precioMinEur) {
        double q = ConfigSimulacion.redondearKwh(cantidadKwh);
        double p = ConfigSimulacion.redondearEur(precioMinEur);
        if (q < ConfigSimulacion.MINIMO_INTERCAMBIO_KWH - ConfigSimulacion.EPS_KWH || q <= ConfigSimulacion.EPS_KWH) {
            return;
        }
        if (p < ConfigSimulacion.PRECIO_RED_VENTA_EUR - ConfigSimulacion.EPS_EUR
                || p > ConfigSimulacion.PRECIO_RED_COMPRA_EUR + ConfigSimulacion.EPS_EUR) {
            return;
        }
        ordenesVenta.add(new Orden(idVendedor, q, p));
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
            cants[i] = o.cantidadKwh;
            precios[i] = o.precioEur;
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
            cants[i] = o.cantidadKwh;
            precios[i] = o.precioEur;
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
            double qSolicitadaKwh,
            double precioEur,
            OpFeedbackParam<Double> qResOut,
            OpFeedbackParam<Double> deDirOut,
            OpFeedbackParam<Double> deBatOut,
            OpFeedbackParam<Boolean> okOut,
            OpFeedbackParam<String> motivoOut) {

        double qSol = ConfigSimulacion.redondearKwh(qSolicitadaKwh);
        double p = ConfigSimulacion.redondearEur(precioEur);

        if (acuerdosFinalizados.contains(idAcuerdo) || reservasActivas.containsKey(idAcuerdo)) {
            qResOut.set(0.0); deDirOut.set(0.0); deBatOut.set(0.0);
            okOut.set(false); motivoOut.set("ACUERDO_DUPLICADO");
            return;
        }
        if (idVendedor == idComprador || qSol <= ConfigSimulacion.EPS_KWH) {
            qResOut.set(0.0); deDirOut.set(0.0); deBatOut.set(0.0);
            okOut.set(false); motivoOut.set("ACUERDO_INVALIDO");
            return;
        }
        if (p < ConfigSimulacion.PRECIO_RED_VENTA_EUR - ConfigSimulacion.EPS_EUR
                || p > ConfigSimulacion.PRECIO_RED_COMPRA_EUR + ConfigSimulacion.EPS_EUR) {
            qResOut.set(0.0); deDirOut.set(0.0); deBatOut.set(0.0);
            okOut.set(false); motivoOut.set("PRECIO_FUERA_BANDA");
            return;
        }

        double saldoV = saldoDirectoKwh.getOrDefault(idVendedor, 0.0);
        double excV = Math.max(0.0, saldoV);
        double batV = Math.max(0.0, ofertaBateriaKwh.getOrDefault(idVendedor, 0.0));
        double dispV = ConfigSimulacion.redondearKwh(excV + batV);

        double saldoC = saldoDirectoKwh.getOrDefault(idComprador, 0.0);
        double defC = (saldoC < -ConfigSimulacion.EPS_KWH) ? ConfigSimulacion.redondearKwh(-saldoC) : 0.0;

        double qValida = ConfigSimulacion.redondearKwh(Math.min(qSol, Math.min(dispV, defC)));
        if (qValida <= ConfigSimulacion.EPS_KWH) {
            qResOut.set(0.0); deDirOut.set(0.0); deBatOut.set(0.0);
            okOut.set(false); motivoOut.set("SIN_SALDO_DISPONIBLE");
            return;
        }
        if (qValida < ConfigSimulacion.MINIMO_INTERCAMBIO_KWH - ConfigSimulacion.EPS_KWH) {
            qResOut.set(0.0); deDirOut.set(0.0); deBatOut.set(0.0);
            okOut.set(false); motivoOut.set("BAJO_MINIMO_INTERCAMBIO");
            return;
        }

        // Prioridad: primero excedente solar directo, luego bateria
        double deDir = ConfigSimulacion.redondearKwh(Math.min(qValida, excV));
        double deBat = ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(qValida).subtract(BigDecimal.valueOf(deDir)).doubleValue());

        saldoDirectoKwh.put(idVendedor, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(saldoV).subtract(BigDecimal.valueOf(deDir)).doubleValue()));
        ofertaBateriaKwh.put(idVendedor, Math.max(0.0, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(batV).subtract(BigDecimal.valueOf(deBat)).doubleValue())));
        saldoDirectoKwh.put(idComprador, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(saldoC).add(BigDecimal.valueOf(qValida)).doubleValue()));

        reservasActivas.put(idAcuerdo, new Reserva(idVendedor, idComprador, qValida, deDir, deBat));

        qResOut.set(qValida);
        deDirOut.set(deDir);
        deBatOut.set(deBat);
        okOut.set(true);
        motivoOut.set("OK");
    }

    @OPERATION
    public void confirmarEntrega(String idAcuerdo, double qEntregadaKwh) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r == null) {
            return;
        }
        acuerdosFinalizados.add(idAcuerdo);

        double qEnt = ConfigSimulacion.redondearKwh(qEntregadaKwh);
        double noEntregado = ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(r.qReservadaKwh).subtract(BigDecimal.valueOf(qEnt)).doubleValue());
        if (noEntregado > ConfigSimulacion.EPS_KWH) {
            double batUsada = Math.max(0.0, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(qEnt).subtract(BigDecimal.valueOf(r.deDirectoKwh)).doubleValue()));
            double dirUsado = ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(qEnt).subtract(BigDecimal.valueOf(batUsada)).doubleValue());

            double devDir = Math.max(0.0, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(r.deDirectoKwh).subtract(BigDecimal.valueOf(dirUsado)).doubleValue()));
            double devBat = Math.max(0.0, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(r.deBateriaKwh).subtract(BigDecimal.valueOf(batUsada)).doubleValue()));

            saldoDirectoKwh.put(r.idVendedor, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(saldoDirectoKwh.getOrDefault(r.idVendedor, 0.0))
                            .add(BigDecimal.valueOf(devDir)).doubleValue()));
            ofertaBateriaKwh.put(r.idVendedor, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(ofertaBateriaKwh.getOrDefault(r.idVendedor, 0.0))
                            .add(BigDecimal.valueOf(devBat)).doubleValue()));
            saldoDirectoKwh.put(r.idComprador, ConfigSimulacion.redondearKwh(
                    BigDecimal.valueOf(saldoDirectoKwh.getOrDefault(r.idComprador, 0.0))
                            .subtract(BigDecimal.valueOf(noEntregado)).doubleValue()));
        }
    }

    @OPERATION
    public void cancelarReserva(String idAcuerdo) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r == null) {
            return;
        }
        acuerdosFinalizados.add(idAcuerdo);

        saldoDirectoKwh.put(r.idVendedor, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(saldoDirectoKwh.getOrDefault(r.idVendedor, 0.0))
                        .add(BigDecimal.valueOf(r.deDirectoKwh)).doubleValue()));
        ofertaBateriaKwh.put(r.idVendedor, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(ofertaBateriaKwh.getOrDefault(r.idVendedor, 0.0))
                        .add(BigDecimal.valueOf(r.deBateriaKwh)).doubleValue()));
        saldoDirectoKwh.put(r.idComprador, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(saldoDirectoKwh.getOrDefault(r.idComprador, 0.0))
                        .subtract(BigDecimal.valueOf(r.qReservadaKwh)).doubleValue()));
    }

    @OPERATION
    public void obtenerSaldoResidual(int idAgente, OpFeedbackParam<Double> saldoOut) {
        saldoOut.set(saldoDirectoKwh.getOrDefault(idAgente, 0.0));
    }
}