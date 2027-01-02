// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - InstalacionSolar.java
// [SOL-1] Registro de cuota de paneles solares (450 Wp) por vivienda
// [SOL-2] Calculo de produccion solar comunitaria del intervalo segun clima
// [SOL-3] Consulta privada de generacion asignada g_i(t) (titularidad, Tabla 8)
// [SOL-4] Inyeccion de averia (generacion = 0) y reparacion (Sec. 4.5)
// [SOL-5] Produccion base por panel de 450 Wp segun clima (Sec. 4.5)
// ============================================================================

package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

/**
 * Artefacto InstalacionSolar: calcula la energia fotovoltaica asignada (kWh, 4 dec.)
 * segun el numero de paneles de 450 Wp de cada vivienda y el clima del periodo.
 */
public class InstalacionSolar extends Artifact {

    private final Map<Integer, Integer> panelesPorVivienda = new HashMap<Integer, Integer>();
    private boolean averiada = false;
    private double produccionTotalKwh = 0.0;

    void init() {
        defineObsProperty("estado_solar", "ACTIVO");
        defineObsProperty("produccion_total_kwh", 0.0);
    }

    @OPERATION
    public void registrarPaneles(int idVivienda, int numPaneles) { // [SOL-1]
        panelesPorVivienda.put(idVivienda, numPaneles);
    }

    @OPERATION
    public void generarEnIntervalo(String clima, int factorSolarPct) { // [SOL-2]
        if (averiada) {
            produccionTotalKwh = 0.0;
            updateObsProperty("produccion_total_kwh", 0.0);
            return;
        }

        double basePanelKwh = obtenerBasePanelKwh(clima);
        BigDecimal factor = BigDecimal.valueOf(factorSolarPct).divide(BigDecimal.valueOf(100));
        BigDecimal total = BigDecimal.ZERO;

        for (Integer numPaneles : panelesPorVivienda.values()) {
            BigDecimal genViv = ConfigSimulacion.redondearKwhBD(
                    BigDecimal.valueOf(numPaneles)
                            .multiply(BigDecimal.valueOf(basePanelKwh))
                            .multiply(factor));
            total = total.add(genViv);
        }
        produccionTotalKwh = ConfigSimulacion.redondearKwhBD(total).doubleValue();
        updateObsProperty("produccion_total_kwh", produccionTotalKwh);
    }

    /**
     * Consulta privada de produccion: solo el titular vivienda_i puede leer la suya.
     */
    @OPERATION
    public void generacionAsignada(int idVivienda, String clima, int factorSolarPct, // [SOL-3]
                                   OpFeedbackParam<Double> genKwhOut) {
        String llamante = getOpUserName();
        if (!("vivienda_" + idVivienda).equals(llamante)) {
            log("[PRIVACIDAD] Acceso denegado a produccion de vivienda_" + idVivienda + " por " + llamante);
            genKwhOut.set(-1.0);
            return;
        }
        if (averiada) {
            genKwhOut.set(0.0);
            return;
        }
        int numPaneles = panelesPorVivienda.getOrDefault(idVivienda, ConfigSimulacion.PANELES_BASE_POR_VIVIENDA);
        double basePanelKwh = obtenerBasePanelKwh(clima);
        BigDecimal genViv = ConfigSimulacion.redondearKwhBD(
                BigDecimal.valueOf(numPaneles)
                        .multiply(BigDecimal.valueOf(basePanelKwh))
                        .multiply(BigDecimal.valueOf(factorSolarPct))
                        .divide(BigDecimal.valueOf(100)));
        genKwhOut.set(genViv.doubleValue());
    }

    @OPERATION
    public void inyectarAveria() { // [SOL-4]
        averiada = true;
        updateObsProperty("estado_solar", "AVERIADO");
    }

    @OPERATION
    public void reparar() {
        averiada = false;
        updateObsProperty("estado_solar", "ACTIVO");
    }

    private double obtenerBasePanelKwh(String clima) { // [SOL-5]
        if ("SOL_FUERTE".equalsIgnoreCase(clima)) {
            return ConfigSimulacion.GEN_PANEL_SOL_FUERTE_KWH;
        }
        if ("NUBLADO".equalsIgnoreCase(clima)) {
            return ConfigSimulacion.GEN_PANEL_NUBLADO_KWH;
        }
        if ("NOCHE".equalsIgnoreCase(clima)) {
            return 0.0;
        }
        if ("NORMAL".equalsIgnoreCase(clima)) {
            return ConfigSimulacion.GEN_PANEL_NORMAL_KWH;
        }
        failed("Clima desconocido en la instalacion solar: '" + clima + "'");
        return 0.0;
    }
}