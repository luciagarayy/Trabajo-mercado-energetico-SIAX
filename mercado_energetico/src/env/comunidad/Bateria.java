package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;
import cartago.OperationException;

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

    private final Map<Integer, Integer> nochePct = new HashMap<>();
    private final Map<Integer, Boolean> tieneBateria = new HashMap<Integer, Boolean>();
    private final Map<Integer, Double> capacidadKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> socKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Boolean> averiada = new HashMap<Integer, Boolean>();

    // Contabilidad para comprobar el balance energetico al final de la simulacion
    private BigDecimal cargaInicialTotalKwh = BigDecimal.ZERO;
    private BigDecimal perdidasCargaKwh = BigDecimal.ZERO;

    void init() {
        defineObsProperty("num_baterias_registradas", 0);
    }

    @OPERATION
    public void registrarBateria(int idVivienda, boolean tiene, double capacidadMaxKwh, int reservaNoche,
                                 OpFeedbackParam<Double> socInicialOut) {
        if (!esTitular(idVivienda) || tieneBateria.containsKey(idVivienda)
                || reservaNoche < 0 || reservaNoche > 100) {
            failed("alta de bateria no valida o duplicada");
            return;
        }
        nochePct.put(idVivienda, reservaNoche);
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
            cargaInicialTotalKwh = cargaInicialTotalKwh.add(BigDecimal.valueOf(socInicial));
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
        BigDecimal socBD = BigDecimal.valueOf(soc);
        BigDecimal capBD = BigDecimal.valueOf(cap);
        Carga operacion = simularCarga(capBD, socBD, BigDecimal.valueOf(energiaDisponibleKwh));
        BigDecimal qcBD = operacion.entrada();
        BigDecimal guardadoBD = operacion.guardado();
        double nuevoSoc = ConfigSimulacion.redondearKwhBD(socBD.add(guardadoBD)).min(capBD).doubleValue();
        socKwh.put(idVivienda, nuevoSoc);
        // Lo que entra y no queda almacenado es perdida por el rendimiento de carga
        perdidasCargaKwh = perdidasCargaKwh.add(qcBD).subtract(BigDecimal.valueOf(nuevoSoc).subtract(socBD));

        energiaCargadaOut.set(qcBD.doubleValue());
        nuevoSocOut.set(nuevoSoc);
    }

    // Función pura compartida con la referencia sin mercado. El estado real solo lo modifica cargar().
    record Carga(BigDecimal entrada, BigDecimal guardado) {}

    static Carga simularCarga(BigDecimal cap, BigDecimal soc, BigDecimal disponible) {
        BigDecimal libre = ConfigSimulacion.redondearKwhBD(cap.subtract(soc));
        BigDecimal eta = BigDecimal.valueOf(ConfigSimulacion.RENDIMIENTO_BATERIA_ETA);
        int escala = ConfigSimulacion.ESCALA_KWH;
        if (libre.signum() <= 0 || disponible.signum() <= 0) return new Carga(BigDecimal.ZERO, BigDecimal.ZERO);
        BigDecimal q = ConfigSimulacion.redondearKwhBD(disponible).min(libre.divide(eta, escala, RoundingMode.UP));
        BigDecimal guardado = q.multiply(eta).setScale(escala, RoundingMode.DOWN).min(libre);
        return guardado.signum() > 0 ? new Carga(q, guardado) : new Carga(BigDecimal.ZERO, BigDecimal.ZERO);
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

    private int periodoReserva = -1;
    private final Map<Integer, Double> reservaPropia = new HashMap<>();
    private final Map<Integer, Integer> reservaPeriodo = new HashMap<>();

    /** Politica ESTIMADA: una sola vez por periodo y solo el titular. */
    @OPERATION
    public void fijarReservaPropia(int id, int t, double kwh) {
        if (!esTitular(id) || t != periodoReserva || !Double.isFinite(kwh) || kwh < 0
                || reservaPeriodo.getOrDefault(id, -1) >= t) {
            failed("reserva propia no valida");
            return;
        }
        reservaPropia.put(id, kwh);
        reservaPeriodo.put(id, t);
    }

    /** Antes de la apertura. Nadie puede rebajar el umbral entre oferta y entrega. */
    @OPERATION
    public void fijarReservaPeriodo(int t, OpFeedbackParam<Integer> pct) {
        if (!"gestor_comunidad".equals(getOpUserName()) || t != periodoReserva + 1
                || t >= ConfigSimulacion.TOTAL_INTERVALOS) {
            failed("cambio de reserva no autorizado o fuera de secuencia");
            return;
        }
        periodoReserva = t;
        pct.set(ConfigSimulacion.reservaVentaPct(t));
    }

    /** El umbral limita las ventas, nunca el autoconsumo. */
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

        ofertableOut.set(disponibleParaVenta(idVivienda));
    }

    private double disponibleParaVenta(int idVivienda) {
        BigDecimal capBD = BigDecimal.valueOf(capacidadKwh.get(idVivienda));
        BigDecimal socBD = BigDecimal.valueOf(socKwh.get(idVivienda));
        int umbral = periodoReserva < 0 ? 100 :
                ConfigSimulacion.reservaPersonalPct(periodoReserva, nochePct.get(idVivienda));
        BigDecimal reservaBD = capBD.multiply(BigDecimal.valueOf(umbral))
                .divide(BigDecimal.valueOf(100), ConfigSimulacion.ESCALA_KWH, RoundingMode.UP);
        if ("ESTIMADA".equals(ConfigSimulacion.POLITICA_RESERVA)) {
            BigDecimal suelo = capBD.multiply(BigDecimal.valueOf(ConfigSimulacion.RESERVA_MINIMA_PCT))
                    .divide(BigDecimal.valueOf(100));
            reservaBD = reservaPeriodo.getOrDefault(idVivienda, -1) == periodoReserva
                    ? suelo.max(BigDecimal.valueOf(reservaPropia.get(idVivienda))) : capBD;
        }

        BigDecimal ofertableBD = ConfigSimulacion.redondearKwhBD(socBD.subtract(reservaBD));
        if (ofertableBD.signum() < 0) {
            ofertableBD = BigDecimal.ZERO;
        }
        return ofertableBD.doubleValue();
    }

    /**
     * Debito de energia vendida desde bateria (q_v) durante una entrega fisica autorizada.
     * Solo se ejecuta si el Mercado confirma que el llamante tiene reservado ese acuerdo
     * para esa vivienda y esa cantidad (q_v puede ser menor por una entrega parcial de E_max).
     */
    @OPERATION
    public void descontarVenta(String idAcuerdo, int idVivienda, double qvKwh,
                               OpFeedbackParam<Boolean> exitoOut,
                               OpFeedbackParam<String> motivoOut,
                               OpFeedbackParam<Double> nuevoSocOut) {
        OpFeedbackParam<Boolean> autorizado = new OpFeedbackParam<Boolean>();
        try {
            execLinkedOp(lookupArtifact("mercado"), "autorizarDescuentoBateria",
                    idAcuerdo, idVivienda, qvKwh, getOpUserName(), autorizado);
        } catch (OperationException e) {
            log("[BATERIA] No se pudo consultar la reserva " + idAcuerdo + ": " + e.getMessage());
        }

        double socActual = socKwh.getOrDefault(idVivienda, 0.0);
        if (!Boolean.TRUE.equals(autorizado.get())) {
            log("[SEGURIDAD] Descuento denegado en bateria_" + idVivienda + " a " + getOpUserName()
                    + " (acuerdo " + idAcuerdo + " sin reserva valida)");
            exitoOut.set(false);
            motivoOut.set("SIN_RESERVA_VALIDA");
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
        if (disponibleParaVenta(idVivienda) + ConfigSimulacion.EPS_KWH < qvKwh) {
            exitoOut.set(false);
            motivoOut.set("RESERVA_PROTEGIDA");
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

    /** Totales de todas las baterias (kWh) para comprobar que las cuentas cuadran. */
    @OPERATION
    public void obtenerTotalesBaterias(OpFeedbackParam<Double> cargaInicialOut,
                                       OpFeedbackParam<Double> cargaFinalOut,
                                       OpFeedbackParam<Double> perdidasCargaOut) {
        BigDecimal cargaFinal = BigDecimal.ZERO;
        for (Double soc : socKwh.values()) {
            cargaFinal = cargaFinal.add(BigDecimal.valueOf(soc));
        }
        cargaInicialOut.set(ConfigSimulacion.redondearKwhBD(cargaInicialTotalKwh).doubleValue());
        cargaFinalOut.set(ConfigSimulacion.redondearKwhBD(cargaFinal).doubleValue());
        perdidasCargaOut.set(ConfigSimulacion.redondearKwhBD(perdidasCargaKwh).doubleValue());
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