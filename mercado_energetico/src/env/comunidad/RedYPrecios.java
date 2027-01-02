// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - RedYPrecios.java
// [RED-1] Inicializacion de tarifas fijas de red externa (ec. 2)
// [RED-2] Consulta de precios de referencia por los agentes
// [RED-3] Validacion de norma de banda de precios internos (restriccion 3)
// [RED-4] Liquidacion residual unica por vivienda y periodo en Fase 4 (G4)
// [RED-5] Consulta de totales acumulados de compra y vertido a la red
// ============================================================================

package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * Artefacto RedYPrecios: expone las tarifas fijas en EUR/kWh ([0.05, 0.20])
 * y liquida los saldos residuales con la red externa en Fase 4 (5 dec. en EUR).
 */
public class RedYPrecios extends Artifact {

    private double precioVentaEur;
    private double precioCompraEur;
    private BigDecimal energiaCompradaRedKwh = BigDecimal.ZERO;
    private BigDecimal energiaVertidaRedKwh = BigDecimal.ZERO;

    // Viviendas ya liquidadas ("periodo_vivienda"): impide cobrar dos veces el mismo periodo
    private final Map<String, Double> liquidaciones = new HashMap<>();

    void init() { // [RED-1]
        precioVentaEur = ConfigSimulacion.PRECIO_RED_VENTA_EUR;
        precioCompraEur = ConfigSimulacion.PRECIO_RED_COMPRA_EUR;
        defineObsProperty("precio_red_venta_eur", precioVentaEur);
        defineObsProperty("precio_red_compra_eur", precioCompraEur);
    }

    @OPERATION
    public void obtenerPrecios(OpFeedbackParam<Double> pVentaOut, OpFeedbackParam<Double> pCompraOut) { // [RED-2]
        pVentaOut.set(precioVentaEur);
        pCompraOut.set(precioCompraEur);
    }

    @OPERATION
    public void validarPrecioNorma(double precioEur, OpFeedbackParam<Boolean> okOut) { // [RED-3]
        boolean valido = (precioEur >= precioVentaEur - ConfigSimulacion.EPS_EUR)
                && (precioEur <= precioCompraEur + ConfigSimulacion.EPS_EUR);
        okOut.set(valido);
    }

    /**
     * Liquida un saldo residual en kWh y devuelve el importe en EUR (5 decimales):
     * positivo = ingreso por vertido, negativo = gasto por compra a red.
     * Solo puede liquidar el gestor, y una unica vez por vivienda y periodo (okOut=false si no).
     */
    @OPERATION
    public void liquidarResidual(int intervalo, int idVivienda, double saldoResidualKwh, // [RED-4]
                                 OpFeedbackParam<Double> importeEurOut, OpFeedbackParam<Boolean> okOut) {
        okOut.set(false);
        importeEurOut.set(0.0);
        if (!"gestor_comunidad".equals(getOpUserName()) || intervalo < 0
                || intervalo >= ConfigSimulacion.TOTAL_INTERVALOS || idVivienda < 1
                || idVivienda > ConfigSimulacion.NUM_VIVIENDAS || !Double.isFinite(saldoResidualKwh)) {
            log("[LIQUIDACION] Llamante, periodo, vivienda o saldo incorrecto");
            return;
        }
        String clave = intervalo + "_" + idVivienda;
        double saldo = ConfigSimulacion.redondearKwh(saldoResidualKwh);
        Double anterior = liquidaciones.putIfAbsent(clave, saldo);
        if (anterior != null) {
            log("[LIQUIDACION] " + clave + (anterior == saldo ? " repetida" : " con saldo contradictorio"));
            return;
        }
        double importeEur = 0.0;
        if (saldo > ConfigSimulacion.EPS_KWH) {
            energiaVertidaRedKwh = energiaVertidaRedKwh.add(BigDecimal.valueOf(saldo));
            importeEur = ConfigSimulacion.calcularEur(saldo, precioVentaEur);
        } else if (saldo < -ConfigSimulacion.EPS_KWH) {
            double deficit = ConfigSimulacion.redondearKwh(-saldo);
            energiaCompradaRedKwh = energiaCompradaRedKwh.add(BigDecimal.valueOf(deficit));
            importeEur = -ConfigSimulacion.calcularEur(deficit, precioCompraEur);
        }
        importeEurOut.set(importeEur);
        okOut.set(true);
    }

    @OPERATION
    public void obtenerTotalesRed(OpFeedbackParam<Double> compradaKwhOut, OpFeedbackParam<Double> vertidaKwhOut) { // [RED-5]
        compradaKwhOut.set(ConfigSimulacion.redondearKwhBD(energiaCompradaRedKwh).doubleValue());
        vertidaKwhOut.set(ConfigSimulacion.redondearKwhBD(energiaVertidaRedKwh).doubleValue());
    }
}