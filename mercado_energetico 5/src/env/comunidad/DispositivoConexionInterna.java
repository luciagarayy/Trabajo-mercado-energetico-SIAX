package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Artefacto DispositivoConexionInterna (permutador central):
 * valida limite global E_max (con entrega parcial al tope), fusibles gG individuales,
 * idempotencia por idAcuerdo y contadores bidireccionales.
 */
public class DispositivoConexionInterna extends Artifact {

    private boolean averiado = false;
    private int flujoActualWh = 0;

    // Flujo acumulado en el periodo actual por vivienda (para comprobar fusible gG)
    private final Map<Integer, Integer> flujoIntervaloPorViv = new HashMap<Integer, Integer>();

    // Contadores bidireccionales totales de toda la simulacion
    private final Map<Integer, Integer> entranteTotalWh = new HashMap<Integer, Integer>();
    private final Map<Integer, Integer> salienteTotalWh = new HashMap<Integer, Integer>();

    // Idempotencia: evita ejecutar dos veces el mismo acuerdo
    private final Set<String> entregasEjecutadas = new HashSet<String>();

    void init() {
        defineObsProperty("estado_permutador", "ACTIVO");
        defineObsProperty("flujo_actual_wh", 0);
        defineObsProperty("limite_emax_wh", ConfigSimulacion.E_MAX_INTERVALO_WH);
    }

    @OPERATION
    public void reiniciarIntervalo() {
        flujoActualWh = 0;
        flujoIntervaloPorViv.clear();
        entregasEjecutadas.clear();
        updateObsProperty("flujo_actual_wh", 0);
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
     * Si el permutador llega casi al limite E_max, permite entrega parcial del hueco restante.
     */
    @OPERATION
    public void ejecutarTransferencia(
            String idAcuerdo,
            int idVendedor,
            int idComprador,
            int qSolicitadaWh,
            OpFeedbackParam<Integer> qEntregadaOut,
            OpFeedbackParam<Boolean> okOut,
            OpFeedbackParam<String> motivoOut,
            OpFeedbackParam<Integer> flujoTotalOut) {

        if (averiado) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("AVERIA_PERMUTADOR");
            flujoTotalOut.set(flujoActualWh);
            return;
        }
        if (entregasEjecutadas.contains(idAcuerdo)) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("TRANSFERENCIA_DUPLICADA");
            flujoTotalOut.set(flujoActualWh);
            return;
        }
        if (qSolicitadaWh <= 0) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("CANTIDAD_NULA");
            flujoTotalOut.set(flujoActualWh);
            return;
        }

        // Limite global del permutador E_max (con entrega parcial al tope)
        int espacioPerm = ConfigSimulacion.E_MAX_INTERVALO_WH - flujoActualWh;
        if (espacioPerm <= 0) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("LIMITE_EMAX_EXCEDIDO");
            flujoTotalOut.set(flujoActualWh);
            return;
        }

        int qEfectiva = Math.min(qSolicitadaWh, espacioPerm);
        String motivo = (qEfectiva < qSolicitadaWh) ? "OK_PARCIAL_EMAX" : "OK";

        // Proteccion por fusible individual gG en vendedor y comprador
        int flujoV = flujoIntervaloPorViv.getOrDefault(idVendedor, 0);
        int flujoC = flujoIntervaloPorViv.getOrDefault(idComprador, 0);
        int limGG = ConfigSimulacion.LIMITE_FUSIBLE_GG_WH;

        if (flujoV + qEfectiva > limGG) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("FUSIBLE_GG_VENDEDOR");
            flujoTotalOut.set(flujoActualWh);
            return;
        }
        if (flujoC + qEfectiva > limGG) {
            qEntregadaOut.set(0);
            okOut.set(false);
            motivoOut.set("FUSIBLE_GG_COMPRADOR");
            flujoTotalOut.set(flujoActualWh);
            return;
        }

        // Registrar transferencia
        entregasEjecutadas.add(idAcuerdo);
        flujoActualWh += qEfectiva;
        flujoIntervaloPorViv.put(idVendedor, flujoV + qEfectiva);
        flujoIntervaloPorViv.put(idComprador, flujoC + qEfectiva);

        salienteTotalWh.put(idVendedor, salienteTotalWh.getOrDefault(idVendedor, 0) + qEfectiva);
        entranteTotalWh.put(idComprador, entranteTotalWh.getOrDefault(idComprador, 0) + qEfectiva);

        updateObsProperty("flujo_actual_wh", flujoActualWh);

        qEntregadaOut.set(qEfectiva);
        okOut.set(true);
        motivoOut.set(motivo);
        flujoTotalOut.set(flujoActualWh);
    }

    /**
     * Revierte una transferencia si el debito posterior en bateria falla por averia.
     */
    @OPERATION
    public void revertirTransferencia(String idAcuerdo, int idVendedor, int idComprador, int qWh,
                                      OpFeedbackParam<Integer> flujoTotalOut) {
        if (qWh > 0 && entregasEjecutadas.contains(idAcuerdo)) {
            flujoActualWh = Math.max(0, flujoActualWh - qWh);
            flujoIntervaloPorViv.put(idVendedor, Math.max(0, flujoIntervaloPorViv.getOrDefault(idVendedor, 0) - qWh));
            flujoIntervaloPorViv.put(idComprador, Math.max(0, flujoIntervaloPorViv.getOrDefault(idComprador, 0) - qWh));

            salienteTotalWh.put(idVendedor, Math.max(0, salienteTotalWh.getOrDefault(idVendedor, 0) - qWh));
            entranteTotalWh.put(idComprador, Math.max(0, entranteTotalWh.getOrDefault(idComprador, 0) - qWh));

            updateObsProperty("flujo_actual_wh", flujoActualWh);
        }
        flujoTotalOut.set(flujoActualWh);
    }

    @OPERATION
    public void obtenerContadoresVivienda(int idVivienda, OpFeedbackParam<Integer> entranteOut,
                                          OpFeedbackParam<Integer> salienteOut) {
        entranteOut.set(entranteTotalWh.getOrDefault(idVivienda, 0));
        salienteOut.set(salienteTotalWh.getOrDefault(idVivienda, 0));
    }
}