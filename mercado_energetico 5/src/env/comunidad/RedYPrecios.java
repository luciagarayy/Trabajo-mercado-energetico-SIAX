package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

/**
 * Artefacto RedYPrecios: expone las tarifas fijas en centimos/kWh ([5, 20])
 * y liquida los saldos residuales con la red externa en Fase 4.
 */
public class RedYPrecios extends Artifact {

    private int precioVentaCent;
    private int precioCompraCent;
    private int energiaCompradaRedWh = 0;
    private int energiaVertidaRedWh = 0;

    void init() {
        precioVentaCent = ConfigSimulacion.PRECIO_RED_VENTA_CENT;
        precioCompraCent = ConfigSimulacion.PRECIO_RED_COMPRA_CENT;
        defineObsProperty("precio_red_venta_cent", precioVentaCent);
        defineObsProperty("precio_red_compra_cent", precioCompraCent);
    }

    @OPERATION
    public void obtenerPrecios(OpFeedbackParam<Integer> pVentaOut, OpFeedbackParam<Integer> pCompraOut) {
        pVentaOut.set(precioVentaCent);
        pCompraOut.set(precioCompraCent);
    }

    @OPERATION
    public void validarPrecioNorma(int precioCent, OpFeedbackParam<Boolean> okOut) {
        boolean valido = (precioCent >= precioVentaCent) && (precioCent <= precioCompraCent);
        okOut.set(valido);
    }

    /**
     * Liquida un saldo residual en Wh y devuelve el importe en CENTIMOS enteros
     * (positivo = ingreso por vertido, negativo = gasto por compra a red).
     */
    @OPERATION
    public void liquidarResidual(int idVivienda, int saldoResidualWh, OpFeedbackParam<Integer> importeCentOut) {
        int importeCent = 0;
        if (saldoResidualWh > 0) {
            energiaVertidaRedWh += saldoResidualWh;
            importeCent = (int) ConfigSimulacion.calcularCentimosAlza(saldoResidualWh, precioVentaCent);
        } else if (saldoResidualWh < 0) {
            int deficit = -saldoResidualWh;
            energiaCompradaRedWh += deficit;
            importeCent = -((int) ConfigSimulacion.calcularCentimosAlza(deficit, precioCompraCent));
        }
        importeCentOut.set(importeCent);
    }

    @OPERATION
    public void obtenerTotalesRed(OpFeedbackParam<Integer> compradaWhOut, OpFeedbackParam<Integer> vertidaWhOut) {
        compradaWhOut.set(energiaCompradaRedWh);
        vertidaWhOut.set(energiaVertidaRedWh);
    }
}