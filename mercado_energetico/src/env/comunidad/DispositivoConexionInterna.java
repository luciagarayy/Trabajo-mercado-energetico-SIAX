package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;
import cartago.OperationException;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Artefacto DispositivoConexionInterna (permutador central):
 * valida limite global E_max (con entrega parcial al tope), fusibles gG individuales,
 * idempotencia por idAcuerdo y contadores bidireccionales en kWh (4 decimales).
 */
public class DispositivoConexionInterna extends Artifact {

    private boolean averiado = false;
    private double flujoActualKwh = 0.0;

    // Flujo acumulado en el periodo actual por vivienda (para comprobar fusible gG)
    private final Map<Integer, Double> flujoIntervaloPorViv = new HashMap<Integer, Double>();

    // Contadores bidireccionales totales de toda la simulacion
    private final Map<Integer, Double> entranteTotalKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> salienteTotalKwh = new HashMap<Integer, Double>();

    // Idempotencia: evita ejecutar dos veces el mismo acuerdo
    private final Set<String> entregasEjecutadas = new HashSet<String>();

    void init() {
        defineObsProperty("estado_permutador", "ACTIVO");
        defineObsProperty("flujo_actual_kwh", 0.0);
        defineObsProperty("limite_emax_kwh", ConfigSimulacion.E_MAX_INTERVALO_KWH);
    }

    @OPERATION
    public void reiniciarIntervalo() {
        flujoActualKwh = 0.0;
        flujoIntervaloPorViv.clear();
        entregasEjecutadas.clear();
        updateObsProperty("flujo_actual_kwh", 0.0);
    }

    @OPERATION
    public void inyectarAveria() {
        averiado = true;
        updateObsProperty("estado_permutador", "AVERIADO");
    }

    @OPERATION
    public void reparar() {
        averiado = false;
        updateObsProperty("estado_permutador", "ACTIVO");
    }

    /**
     * Valida y ejecuta la transferencia fisica.
     * Si el permutador llega casi al limite E_max, permite entrega parcial del hueco restante
     * (siempre que respete minimo_intercambio_kwh).
     * Solo se ejecuta si el Mercado confirma que el llamante tiene reservado ese acuerdo
     * para esas viviendas y esa cantidad.
     */
    @OPERATION
    public void ejecutarTransferencia(
            String idAcuerdo,
            int idVendedor,
            int idComprador,
            double qSolicitadaKwh,
            OpFeedbackParam<Double> qEntregadaOut,
            OpFeedbackParam<Boolean> okOut,
            OpFeedbackParam<String> motivoOut,
            OpFeedbackParam<Double> flujoTotalOut) {

        double qSol = ConfigSimulacion.redondearKwh(qSolicitadaKwh);

        OpFeedbackParam<Boolean> autorizada = new OpFeedbackParam<Boolean>();
        try {
            execLinkedOp(lookupArtifact("mercado"), "validarReserva",
                    idAcuerdo, idVendedor, idComprador, qSol, getOpUserName(), autorizada);
        } catch (OperationException e) {
            log("[PERMUTADOR] No se pudo consultar la reserva " + idAcuerdo + ": " + e.getMessage());
        }
        if (!Boolean.TRUE.equals(autorizada.get())) {
            log("[SEGURIDAD] Transferencia denegada a " + getOpUserName()
                    + " (acuerdo " + idAcuerdo + " sin reserva valida)");
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("SIN_RESERVA_VALIDA");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }

        if (averiado) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("AVERIA_PERMUTADOR");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }
        if (entregasEjecutadas.contains(idAcuerdo)) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("TRANSFERENCIA_DUPLICADA");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }
        if (qSol <= ConfigSimulacion.EPS_KWH) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("CANTIDAD_NULA");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }

        // Limite global del permutador E_max (con entrega parcial al tope)
        double espacioPerm = ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(ConfigSimulacion.E_MAX_INTERVALO_KWH)
                        .subtract(BigDecimal.valueOf(flujoActualKwh)).doubleValue());
        if (espacioPerm <= ConfigSimulacion.EPS_KWH) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("LIMITE_EMAX_EXCEDIDO");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }

        double qEfectiva = ConfigSimulacion.redondearKwh(Math.min(qSol, espacioPerm));
        if (qEfectiva < ConfigSimulacion.MINIMO_INTERCAMBIO_KWH - ConfigSimulacion.EPS_KWH) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("LIMITE_EMAX_EXCEDIDO");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }
        String motivo = (qEfectiva + ConfigSimulacion.EPS_KWH < qSol) ? "OK_PARCIAL_EMAX" : "OK";

        // Proteccion por fusible individual gG en vendedor y comprador
        double flujoV = flujoIntervaloPorViv.getOrDefault(idVendedor, 0.0);
        double flujoC = flujoIntervaloPorViv.getOrDefault(idComprador, 0.0);
        double limGG = ConfigSimulacion.LIMITE_FUSIBLE_GG_KWH;

        if (flujoV + qEfectiva > limGG + ConfigSimulacion.EPS_KWH) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("FUSIBLE_GG_VENDEDOR");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }
        if (flujoC + qEfectiva > limGG + ConfigSimulacion.EPS_KWH) {
            qEntregadaOut.set(0.0);
            okOut.set(false);
            motivoOut.set("FUSIBLE_GG_COMPRADOR");
            flujoTotalOut.set(flujoActualKwh);
            return;
        }

        // Registrar transferencia
        entregasEjecutadas.add(idAcuerdo);
        BigDecimal qBD = BigDecimal.valueOf(qEfectiva);

        flujoActualKwh = ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(flujoActualKwh).add(qBD)).doubleValue();
        flujoIntervaloPorViv.put(idVendedor, ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(flujoV).add(qBD)).doubleValue());
        flujoIntervaloPorViv.put(idComprador, ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(flujoC).add(qBD)).doubleValue());

        salienteTotalKwh.put(idVendedor, ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(salienteTotalKwh.getOrDefault(idVendedor, 0.0)).add(qBD)).doubleValue());
        entranteTotalKwh.put(idComprador, ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(entranteTotalKwh.getOrDefault(idComprador, 0.0)).add(qBD)).doubleValue());

        updateObsProperty("flujo_actual_kwh", flujoActualKwh);

        qEntregadaOut.set(qEfectiva);
        okOut.set(true);
        motivoOut.set(motivo);
        flujoTotalOut.set(flujoActualKwh);
    }

    /**
     * Revierte una transferencia si el debito posterior en bateria falla por averia.
     */
    @OPERATION
    public void revertirTransferencia(String idAcuerdo, int idVendedor, int idComprador, double qKwh,
                                      OpFeedbackParam<Double> flujoTotalOut) {
        double q = ConfigSimulacion.redondearKwh(qKwh);
        if (q > ConfigSimulacion.EPS_KWH && entregasEjecutadas.contains(idAcuerdo)) {
            BigDecimal qBD = BigDecimal.valueOf(q);
            flujoActualKwh = Math.max(0.0, ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(flujoActualKwh).subtract(qBD)).doubleValue());
            flujoIntervaloPorViv.put(idVendedor, Math.max(0.0, ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(flujoIntervaloPorViv.getOrDefault(idVendedor, 0.0)).subtract(qBD)).doubleValue()));
            flujoIntervaloPorViv.put(idComprador, Math.max(0.0, ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(flujoIntervaloPorViv.getOrDefault(idComprador, 0.0)).subtract(qBD)).doubleValue()));

            salienteTotalKwh.put(idVendedor, Math.max(0.0, ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(salienteTotalKwh.getOrDefault(idVendedor, 0.0)).subtract(qBD)).doubleValue()));
            entranteTotalKwh.put(idComprador, Math.max(0.0, ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(entranteTotalKwh.getOrDefault(idComprador, 0.0)).subtract(qBD)).doubleValue()));

            updateObsProperty("flujo_actual_kwh", flujoActualKwh);
        }
        flujoTotalOut.set(flujoActualKwh);
    }

    @OPERATION
    public void obtenerContadoresVivienda(int idVivienda, OpFeedbackParam<Double> entranteOut,
                                          OpFeedbackParam<Double> salienteOut) {
        entranteOut.set(entranteTotalKwh.getOrDefault(idVivienda, 0.0));
        salienteOut.set(salienteTotalKwh.getOrDefault(idVivienda, 0.0));
    }
}