package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashMap;
import java.util.Map;

/**
 * Artefacto InstalacionSolar: calcula la energia fotovoltaica asignada (Wh)
 * segun el numero de paneles de 450 Wp de cada vivienda y el clima del periodo.
 */
public class InstalacionSolar extends Artifact {

    private final Map<Integer, Integer> panelesPorVivienda = new HashMap<Integer, Integer>();
    private boolean averiada = false;
    private int produccionTotalWh = 0;

    void init() {
        defineObsProperty("estado_solar", "ACTIVO");
        defineObsProperty("produccion_total_wh", 0);
    }

    @OPERATION
    public void registrarPaneles(int idVivienda, int numPaneles) {
        panelesPorVivienda.put(idVivienda, numPaneles);
    }

    @OPERATION
    public void generarEnIntervalo(String clima, int factorSolarPct) {
        if (averiada) {
            produccionTotalWh = 0;
            updateObsProperty("produccion_total_wh", 0);
            return;
        }

        int basePanelWh = obtenerBasePanelWh(clima);
        int totalWh = 0;
        for (Integer numPaneles : panelesPorVivienda.values()) {
            totalWh += ConfigSimulacion.porcentajeAlza(numPaneles * basePanelWh, factorSolarPct);
        }
        produccionTotalWh = totalWh;
        updateObsProperty("produccion_total_wh", produccionTotalWh);
    }

    @OPERATION
    public void generacionAsignada(int idVivienda, String clima, int factorSolarPct,
                                   OpFeedbackParam<Integer> genWhOut) {
        if (averiada) {
            genWhOut.set(0);
            return;
        }
        int numPaneles = panelesPorVivienda.getOrDefault(idVivienda, ConfigSimulacion.PANELES_BASE_POR_VIVIENDA);
        int basePanelWh = obtenerBasePanelWh(clima);
        int genWh = ConfigSimulacion.porcentajeAlza(numPaneles * basePanelWh, factorSolarPct);
        genWhOut.set(genWh);
    }

    @OPERATION
    public void inyectarAveria() {
        averiada = true;
        updateObsProperty("estado_solar", "AVERIADO");
    }

    @OPERATION
    public void reparar() {
        averiada = false;
        updateObsProperty("estado_solar", "ACTIVO");
    }

    private int obtenerBasePanelWh(String clima) {
        if ("SOL_FUERTE".equalsIgnoreCase(clima)) {
            return ConfigSimulacion.GEN_PANEL_SOL_FUERTE_WH;
        }
        if ("NUBLADO".equalsIgnoreCase(clima)) {
            return ConfigSimulacion.GEN_PANEL_NUBLADO_WH;
        }
        if ("NOCHE".equalsIgnoreCase(clima)) {
            return 0;
        }
        return ConfigSimulacion.GEN_PANEL_NORMAL_WH;
    }
}