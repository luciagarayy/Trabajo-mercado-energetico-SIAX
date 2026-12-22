package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;

/**
 * Artefacto RedYPrecios: expone las tarifas fijas en EUR/kWh ([0.05, 0.20])
 * y liquida los saldos residuales con la red externa en Fase 4 (5 dec. en EUR).
 */
public class RedYPrecios extends Artifact {

    private double precioVentaEur;
    private double precioCompraEur;
    private BigDecimal energiaCompradaRedKwh = BigDecimal.ZERO;
    private BigDecimal energiaVertidaRedKwh = BigDecimal.ZERO;

    void init() {
        precioVentaEur = ConfigSimulacion.PRECIO_RED_VENTA_EUR;
        precioCompraEur = ConfigSimulacion.PRECIO_RED_COMPRA_EUR;
        defineObsProperty("precio_red_venta_eur", precioVentaEur);
        defineObsProperty("precio_red_compra_eur", precioCompraEur);
    }

    @OPERATION
    public void obtenerPrecios(OpFeedbackParam<Double> pVentaOut, OpFeedbackParam<Double> pCompraOut) {
        pVentaOut.set(precioVentaEur);
        pCompraOut.set(precioCompraEur);
    }

    @OPERATION
    public void validarPrecioNorma(double precioEur, OpFeedbackParam<Boolean> okOut) {
        boolean valido = (precioEur >= precioVentaEur - ConfigSimulacion.EPS_EUR)
                && (precioEur <= precioCompraEur + ConfigSimulacion.EPS_EUR);
        okOut.set(valido);
    }

    /**
     * Liquida un saldo residual en kWh y devuelve el importe en EUR (5 decimales):
     * positivo = ingreso por vertido, negativo = gasto por compra a red.
     */
    @OPERATION
    public void liquidarResidual(int idVivienda, double saldoResidualKwh, OpFeedbackParam<Double> importeEurOut) {
        double saldo = ConfigSimulacion.redondearKwh(saldoResidualKwh);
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
    }

    @OPERATION
    public void obtenerTotalesRed(OpFeedbackParam<Double> compradaKwhOut, OpFeedbackParam<Double> vertidaKwhOut) {
        compradaKwhOut.set(ConfigSimulacion.redondearKwhBD(energiaCompradaRedKwh).doubleValue());
        vertidaKwhOut.set(ConfigSimulacion.redondearKwhBD(energiaVertidaRedKwh).doubleValue());
    }
}