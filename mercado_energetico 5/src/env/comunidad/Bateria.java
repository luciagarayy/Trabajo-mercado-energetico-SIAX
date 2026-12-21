package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashMap;
import java.util.Map;

/**
 * Artefacto Bateria: servicio unico para las baterias individuales (Wh)
 * con control de titularidad (getOpUserName), rendimiento de carga del 90%
 * y reserva minima para autoconsumo.
 */
public class Bateria extends Artifact {

    private final Map<Integer, Boolean> tieneBateria = new HashMap<Integer, Boolean>();
    private final Map<Integer, Integer> capacidadWh = new HashMap<Integer, Integer>();
    private final Map<Integer, Integer> socWh = new HashMap<Integer, Integer>();
    private final Map<Integer, Boolean> averiada = new HashMap<Integer, Boolean>();

    void init() {
        defineObsProperty("num_baterias_registradas", 0);
    }

    @OPERATION
    public void registrarBateria(int idVivienda, boolean tiene, int capacidadMaxWh,
                                 OpFeedbackParam<Integer> socInicialOut) {
        tieneBateria.put(idVivienda, tiene);
        if (tiene && capacidadMaxWh > 0) {
            int socInicial = ConfigSimulacion.porcentajeAlza(capacidadMaxWh, ConfigSimulacion.SOC_INICIAL_PCT);
            if (socInicial > capacidadMaxWh) {
                socInicial = capacidadMaxWh;
            }
            capacidadWh.put(idVivienda, capacidadMaxWh);
            socWh.put(idVivienda, socInicial);
            averiada.put(idVivienda, false);
            socInicialOut.set(socInicial);
        } else {
            capacidadWh.put(idVivienda, 0);
            socWh.put(idVivienda, 0);
            averiada.put(idVivienda, false);
            socInicialOut.set(0);
        }
        updateObsProperty("num_baterias_registradas", tieneBateria.size());
    }

    /**
     * Carga excedentes propios aplicando rendimiento del 90%.
     * Solo el titular vivienda_i puede invocarla.
     */
    @OPERATION
    public void cargar(int idVivienda, int energiaDisponibleWh,
                       OpFeedbackParam<Integer> energiaCargadaOut,
                       OpFeedbackParam<Integer> nuevoSocOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Carga denegada en bateria_" + idVivienda + " a " + getOpUserName());
            energiaCargadaOut.set(0);
            nuevoSocOut.set(socWh.getOrDefault(idVivienda, 0));
            return;
        }
        int soc = socWh.getOrDefault(idVivienda, 0);
        if (!estaOperativa(idVivienda) || energiaDisponibleWh <= 0) {
            energiaCargadaOut.set(0);
            nuevoSocOut.set(soc);
            return;
        }

        int cap = capacidadWh.get(idVivienda);
        int espacioLibre = cap - soc;
        if (espacioLibre <= 0) {
            energiaCargadaOut.set(0);
            nuevoSocOut.set(soc);
            return;
        }

        // Energia bruta maxima que admite el hueco libre con rendimiento del 90%
        int maxEntradaBruta = ConfigSimulacion.dividirAlza(
                espacioLibre * 100, ConfigSimulacion.RENDIMIENTO_BATERIA_PCT);
        int qc = Math.min(energiaDisponibleWh, maxEntradaBruta);

        // Guardado neto: minimo 1 Wh si qc > 0, nunca mayor que qc ni que espacioLibre
        int guardado = ConfigSimulacion.porcentajeAlza(qc, ConfigSimulacion.RENDIMIENTO_BATERIA_PCT);
        if (guardado > qc) {
            guardado = qc;
        }
        int nuevoSoc = Math.min(cap, soc + guardado);
        socWh.put(idVivienda, nuevoSoc);

        energiaCargadaOut.set(qc);
        nuevoSocOut.set(nuevoSoc);
    }

    /**
     * Descarga energia de la bateria para cubrir el consumo propio (q_d).
     */
    @OPERATION
    public void descargar(int idVivienda, int energiaNecesariaWh,
                          OpFeedbackParam<Integer> descargadaOut,
                          OpFeedbackParam<Integer> nuevoSocOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Descarga denegada en bateria_" + idVivienda + " a " + getOpUserName());
            descargadaOut.set(0);
            nuevoSocOut.set(socWh.getOrDefault(idVivienda, 0));
            return;
        }
        int soc = socWh.getOrDefault(idVivienda, 0);
        if (!estaOperativa(idVivienda) || energiaNecesariaWh <= 0) {
            descargadaOut.set(0);
            nuevoSocOut.set(soc);
            return;
        }

        int qd = Math.min(energiaNecesariaWh, soc);
        int nuevoSoc = soc - qd;
        socWh.put(idVivienda, nuevoSoc);

        descargadaOut.set(qd);
        nuevoSocOut.set(nuevoSoc);
    }

    /**
     * Calcula cuanta energia almacenada puede ofrecer el titular al mercado:
     * solo lo que supere la reserva configurada (nunca por debajo del 20%).
     */
    @OPERATION
    public void consultarExcedenteOfertable(int idVivienda, OpFeedbackParam<Integer> ofertableOut) {
        if (!esTitular(idVivienda)) {
            log("[PRIVACIDAD] Consulta denegada en bateria_" + idVivienda + " a " + getOpUserName());
            ofertableOut.set(0);
            return;
        }
        if (!estaOperativa(idVivienda)) {
            ofertableOut.set(0);
            return;
        }

        int cap = capacidadWh.get(idVivienda);
        int soc = socWh.get(idVivienda);
        int reservaPct = Math.max(20, ConfigSimulacion.RESERVA_BATERIA_PCT);
        int reservaWh = ConfigSimulacion.porcentajeAlza(cap, reservaPct);

        int ofertable = soc - reservaWh;
        if (ofertable < 0) {
            ofertable = 0;
        }
        ofertableOut.set(ofertable);
    }

    /**
     * Debito de energia vendida desde bateria (q_v) durante una entrega fisica autorizada.
     */
    @OPERATION
    public void descontarVenta(int idVivienda, int qvWh,
                               OpFeedbackParam<Boolean> exitoOut,
                               OpFeedbackParam<String> motivoOut,
                               OpFeedbackParam<Integer> nuevoSocOut) {
        int socActual = socWh.getOrDefault(idVivienda, 0);
        if (qvWh <= 0) {
            exitoOut.set(true);
            motivoOut.set("OK");
            nuevoSocOut.set(socActual);
            return;
        }
        if (!Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            exitoOut.set(false);
            motivoOut.set("SIN_BATERIA");
            nuevoSocOut.set(0);
            return;
        }
        if (Boolean.TRUE.equals(averiada.get(idVivienda))) {
            exitoOut.set(false);
            motivoOut.set("AVERIA_BATERIA_VENDEDOR");
            nuevoSocOut.set(socActual);
            return;
        }
        if (socActual < qvWh) {
            exitoOut.set(false);
            motivoOut.set("SOC_INSUFICIENTE");
            nuevoSocOut.set(socActual);
            return;
        }

        int nuevoSoc = socActual - qvWh;
        socWh.put(idVivienda, nuevoSoc);

        exitoOut.set(true);
        motivoOut.set("OK");
        nuevoSocOut.set(nuevoSoc);
    }

    @OPERATION
    public void inyectarAveria(int idVivienda, OpFeedbackParam<Integer> socActualOut) {
        if (Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            averiada.put(idVivienda, true);
        }
        socActualOut.set(socWh.getOrDefault(idVivienda, 0));
    }

    @OPERATION
    public void reparar(int idVivienda, OpFeedbackParam<Integer> socActualOut) {
        if (Boolean.TRUE.equals(tieneBateria.get(idVivienda))) {
            averiada.put(idVivienda, false);
        }
        socActualOut.set(socWh.getOrDefault(idVivienda, 0));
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