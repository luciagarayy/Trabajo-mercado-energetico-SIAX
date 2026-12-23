package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/**
 * Artefacto Bateria: servicio unico para las baterias individuales (kWh, 4 dec.)
 * con control de titularidad (getOpUserName), rendimiento de carga del 90%
 * (truncado DOWN para no crear energia) y reserva minima para autoconsumo.
 */
public class Bateria extends Artifact {

    private final Map<Integer, Boolean> tieneBateria = new HashMap<Integer, Boolean>();
    private final Map<Integer, Double> capacidadKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> socKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Boolean> averiada = new HashMap<Integer, Boolean>();

    void init() {
        defineObsProperty("num_baterias_registradas", 0);
    }

    @OPERATION
    public void registrarBateria(int idVivienda, boolean tiene, double capacidadMaxKwh,
                                 OpFeedbackParam<Double> socInicialOut) {
        tieneBateria.put(idVivienda, tiene);
        if (tiene && capacidadMaxKwh > ConfigSimulacion.EPS_KWH) {
            double cap = ConfigSimulacion.redondearKwh(capacidadMaxKwh);
            double socInicial = ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(cap)
                            .multiply(BigDecimal.valueOf(ConfigSimulacion.SOC_INICIAL_PCT))
                            .divide(BigDecimal.valueOf(100)))
                    .doubleValue();
            if (socInicial > cap) {
                socInicial = cap;
            }
            capacidadKwh.put(idVivienda, cap);
            socKwh.put(idVivienda, socInicial);
            averiada.put(idVivienda, false);
            socInicialOut.set(socInicial);
        } else {
            capacidadKwh.put(idVivienda, 0.0);
            socKwh.put(idVivienda, 0.0);
            averiada.put(idVivienda, false);
            socInicialOut.set(0.0);
        }
        updateObsProperty("num_baterias_registradas", tieneBateria.size());
    }

    /**
     * Carga excedentes propios aplicando rendimiento del 90% (truncado DOWN a 4 dec.).
     * Si el excedente no alcanza para almacenar al menos 0.0001 kWh, no se consume.
     */
    @OPERATION
    public void cargar(int idVivienda, double energiaDisponibleKwh,
                       OpFeedbackParam<Double> energiaCargadaOut,
                       OpFeedbackParam<Double> nuevoSocOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Carga denegada en bateria_" + idVivienda + " a " + getOpUserName());
            energiaCargadaOut.set(0.0);
            nuevoSocOut.set(socKwh.getOrDefault(idVivienda, 0.0));
            return;
        }
        double soc = socKwh.getOrDefault(idVivienda, 0.0);
        if (!estaOperativa(idVivienda) || energiaDisponibleKwh <= ConfigSimulacion.EPS_KWH) {
            energiaCargadaOut.set(0.0);
            nuevoSocOut.set(soc);
            return;
        }

        double cap = capacidadKwh.get(idVivienda);
        BigDecimal capBD = BigDecimal.valueOf(cap);
        BigDecimal socBD = BigDecimal.valueOf(soc);
        BigDecimal espacioLibre = ConfigSimulacion.redondearKwhBD(capBD.subtract(socBD));
        if (espacioLibre.signum() <= 0) {
            energiaCargadaOut.set(0.0);
            nuevoSocOut.set(soc);
            return;
        }

        BigDecimal eta = BigDecimal.valueOf(ConfigSimulacion.RENDIMIENTO_BATERIA_ETA);
        BigDecimal dispBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(energiaDisponibleKwh));
        BigDecimal maxEntradaBruta = espacioLibre.divide(eta, ConfigSimulacion.ESCALA_KWH, RoundingMode.UP);
        BigDecimal qcBD = dispBD.min(maxEntradaBruta);

        // Guardado neto truncado DOWN para respetar siempre el limite de rendimiento eta = 0.90
        BigDecimal guardadoBD = qcBD.multiply(eta).setScale(ConfigSimulacion.ESCALA_KWH, RoundingMode.DOWN);
        if (guardadoBD.signum() <= 0) {
            energiaCargadaOut.set(0.0);
            nuevoSocOut.set(soc);
            return;
        }
        if (guardadoBD.compareTo(espacioLibre) > 0) {
            guardadoBD = espacioLibre;
        }

        double nuevoSoc = ConfigSimulacion.redondearKwhBD(socBD.add(guardadoBD)).min(capBD).doubleValue();
        socKwh.put(idVivienda, nuevoSoc);

        energiaCargadaOut.set(qcBD.doubleValue());
        nuevoSocOut.set(nuevoSoc);
    }

    /**
     * Descarga energia de la bateria para cubrir el consumo propio (q_d).
     */
    @OPERATION
    public void descargar(int idVivienda, double energiaNecesariaKwh,
                          OpFeedbackParam<Double> descargadaOut,
                          OpFeedbackParam<Double> nuevoSocOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Descarga denegada en bateria_" + idVivienda + " a " + getOpUserName());
            descargadaOut.set(0.0);
            nuevoSocOut.set(socKwh.getOrDefault(idVivienda, 0.0));
            return;
        }
        double soc = socKwh.getOrDefault(idVivienda, 0.0);
        if (!estaOperativa(idVivienda) || energiaNecesariaKwh <= ConfigSimulacion.EPS_KWH) {
            descargadaOut.set(0.0);
            nuevoSocOut.set(soc);
            return;
        }

        BigDecimal necBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(energiaNecesariaKwh));
        BigDecimal socBD = BigDecimal.valueOf(soc);
        BigDecimal qdBD = necBD.min(socBD);
        BigDecimal nuevoSocBD = ConfigSimulacion.redondearKwhBD(socBD.subtract(qdBD));
        if (nuevoSocBD.signum() < 0) {
            nuevoSocBD = BigDecimal.ZERO;
        }

        double nuevoSoc = nuevoSocBD.doubleValue();
        socKwh.put(idVivienda, nuevoSoc);

        descargadaOut.set(qdBD.doubleValue());
        nuevoSocOut.set(nuevoSoc);
    }

    /**
     * Calcula cuanta energia almacenada puede ofrecer el titular al mercado:
     * solo lo que supere la reserva configurada (nunca por debajo del 20%).
     */
    @OPERATION
    public void consultarExcedenteOfertable(int idVivienda, OpFeedbackParam<Double> ofertableOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Consulta denegada en bateria_" + idVivienda + " a " + getOpUserName());
            ofertableOut.set(0.0);
            return;
        }
        if (!estaOperativa(idVivienda)) {
            ofertableOut.set(0.0);
            return;
        }

        BigDecimal capBD = BigDecimal.valueOf(capacidadKwh.get(idVivienda));
        BigDecimal socBD = BigDecimal.valueOf(socKwh.get(idVivienda));
        int reservaPct = Math.max(20, ConfigSimulacion.RESERVA_BATERIA_PCT);
        BigDecimal reservaBD = capBD.multiply(BigDecimal.valueOf(reservaPct))
                .divide(BigDecimal.valueOf(100), ConfigSimulacion.ESCALA_KWH, RoundingMode.UP);

        BigDecimal ofertableBD = ConfigSimulacion.redondearKwhBD(socBD.subtract(reservaBD));
        if (ofertableBD.signum() < 0) {
            ofertableBD = BigDecimal.ZERO;
        }
        ofertableOut.set(ofertableBD.doubleValue());
    }

    /**
     * Debito de energia vendida desde bateria (q_v) durante una entrega fisica autorizada.
     */
    @OPERATION
    public void descontarVenta(int idVivienda, double qvKwh,
                               OpFeedbackParam<Boolean> exitoOut,
                               OpFeedbackParam<String> motivoOut,
                               OpFeedbackParam<Double> nuevoSocOut) {
        double socActual = socKwh.getOrDefault(idVivienda, 0.0);
        if (qvKwh <= ConfigSimulacion.EPS_KWH) {
            exitoOut.set(true);
            motivoOut.set("OK");
            nuevoSocOut.set(socActual);
            return;
        }
        if (!Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            exitoOut.set(false);
            motivoOut.set("SIN_BATERIA");
            nuevoSocOut.set(0.0);
            return;
        }
        if (Boolean.TRUE.equals(averiada.get(idVivienda))) {
            exitoOut.set(false);
            motivoOut.set("AVERIA_BATERIA_VENDEDOR");
            nuevoSocOut.set(socActual);
            return;
        }
        if (socActual + ConfigSimulacion.EPS_KWH < qvKwh) {
            exitoOut.set(false);
            motivoOut.set("SOC_INSUFICIENTE");
            nuevoSocOut.set(socActual);
            return;
        }

        BigDecimal nuevoSocBD = ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(socActual).subtract(BigDecimal.valueOf(qvKwh)));
        if (nuevoSocBD.signum() < 0) {
            nuevoSocBD = BigDecimal.ZERO;
        }
        double nuevoSoc = nuevoSocBD.doubleValue();
        socKwh.put(idVivienda, nuevoSoc);

        exitoOut.set(true);
        motivoOut.set("OK");
        nuevoSocOut.set(nuevoSoc);
    }

    @OPERATION
    public void inyectarAveria(int idVivienda, OpFeedbackParam<Double> socActualOut) {
        if (Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            averiada.put(idVivienda, true);
        }
        socActualOut.set(socKwh.getOrDefault(idVivienda, 0.0));
    }

    @OPERATION
    public void reparar(int idVivienda, OpFeedbackParam<Double> socActualOut) {
        if (Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            averiada.put(idVivienda, false);
        }
        socActualOut.set(socKwh.getOrDefault(idVivienda, 0.0));
    }

    private boolean esTitular(int idVivienda) {
        String llamante = getOpUserName();
        return ("vivienda_" + idVivienda).equals(llamante);
    }

    private boolean estaOperativa(int idVivienda) {
        return Boolean.TRUE.equals(tieneBateria.get(idVivienda))
                && !Boolean.TRUE.equals(averiada.get(idVivienda));
    }
}