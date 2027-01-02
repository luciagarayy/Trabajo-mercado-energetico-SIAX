// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - PerfilesEnergeticos.java
// [PENE-1] Precalculo determinista con semilla: curva solar y clima del dia
// [PENE-2] Generacion de curvas de demanda d_i(t) con desfase y ruido por semilla
// [PENE-3] Arquetipos de consumo residencial (familia, teletrabajo, nocturno, moderado)
// [PENE-4] Estimacion privada de reserva nocturna por vivienda
// [PENE-5] Consulta privada de demanda d_i(t) con control de titularidad (Tabla 8)
// [PENE-6] Consulta publica del clima y factor solar del intervalo
// ============================================================================

package comunidad;

import java.util.Random;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

/**
 * Artefacto PerfilesEnergeticos: precalcula con semilla las curvas de demanda (kWh, 4 dec.)
 * y el clima de los 96 periodos antes de arrancar.
 * Mismos datos exactos para todos los mecanismos bajo la misma semilla.
 */
public class PerfilesEnergeticos extends Artifact {

    private double[] nocheKwh;
    private double[][] demandaKwh;  // [idVivienda 1..N][intervalo 0..T-1]
    private String[] climaIntervalo;
    private int[] factorSolarPct;   // 0..100 % segun la hora del dia

    void init() { // [PENE-1]
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        int totalT = ConfigSimulacion.TOTAL_INTERVALOS;

        nocheKwh = new double[n + 1];
        demandaKwh = new double[n + 1][totalT];
        climaIntervalo = new String[totalT];
        factorSolarPct = new int[totalT];

        Random rng = new Random(ConfigSimulacion.SEMILLA_ALEATORIA + 1000L);

        // 1. Clima y curva solar (07:00 = t=28 hasta 20:00 = t=80)
        for (int t = 0; t < totalT; t++) {
            int tMod = t % 96;
            if (tMod < 28 || tMod > 80) {
                factorSolarPct[t] = 0;
            } else {
                double angulo = Math.PI * (tMod - 28) / 52.0;
                int pct = (int) Math.ceil(Math.sin(angulo) * 100.0);
                if (pct < 0) {
                    pct = 0;
                }
                if (pct > 100) {
                    pct = 100;
                }
                factorSolarPct[t] = pct;
            }

            if ("VARIABLE".equals(ConfigSimulacion.CLIMA_SIMULACION)) {
                if (tMod < 28 || tMod > 80) {
                    climaIntervalo[t] = "NOCHE";
                } else if (tMod >= 44 && tMod <= 56) {
                    climaIntervalo[t] = "SOL_FUERTE";
                } else if (tMod >= 57 && tMod <= 64) {
                    climaIntervalo[t] = "NUBLADO";
                } else {
                    climaIntervalo[t] = "NORMAL";
                }
            } else {
                // SOL_FUERTE, NORMAL o NUBLADO: ConfigSimulacion ya ha rechazado cualquier otro valor
                climaIntervalo[t] = ConfigSimulacion.CLIMA_SIMULACION;
            }
        }

        // 2. Curvas de demanda en kWh (4 decimales) por arquetipo de hogar
        for (int i = 1; i <= n; i++) { // [PENE-2]
            int arquetipo = i % 4; // 0: familia, 1: teletrabajo, 2: nocturno, 3: moderado
            int escalaPct = 75 + rng.nextInt(56); // 75% .. 130%
            int maxDesfase = ConfigSimulacion.DESFASE_MAX_INTERVALOS;
            int desfase = rng.nextInt(2 * maxDesfase + 1) - maxDesfase;
            nocheKwh[i] = consumoNoche(arquetipo, escalaPct, desfase);

            for (int t = 0; t < totalT; t++) {
                int tMod = ((t + desfase) % 96 + 96) % 96;
                int baseWh = demandaBaseWh(arquetipo, tMod);

                // Ruido controlado (+/- 15%) convertido a kWh con 4 decimales
                int ruidoPct = 85 + rng.nextInt(31);
                double valorKwh = ConfigSimulacion.redondearKwh(
                        java.math.BigDecimal.valueOf((long) baseWh * escalaPct * ruidoPct, 7)
                                .multiply(java.math.BigDecimal.valueOf(ConfigSimulacion.FACTOR_DEMANDA)).doubleValue());
                if (valorKwh < 0.03) {
                    valorKwh = 0.03;
                }
                demandaKwh[i][t] = valorKwh;
            }
        }
    }

    private static int demandaBaseWh(int arquetipo, int tMod) { // [PENE-3]
        int baseWh = 12; // consumo de fondo: nevera y aparatos en espera (~0.05 kW, antes del minimo de 0.03 kWh)

        if (arquetipo == 0) {
            // Familia estandar: picos manana, mediodia y noche
            if (tMod >= 28 && tMod <= 38) { baseWh += 240; }
            if (tMod >= 52 && tMod <= 60) { baseWh += 220; }
            if (tMod >= 74 && tMod <= 88) { baseWh += 420; }
        } else if (arquetipo == 1) {
            // Teletrabajo: consumo fuerte al mediodia (compra durante horas de sol)
            if (tMod >= 36 && tMod <= 68) { baseWh += 260; }
            if (tMod >= 50 && tMod <= 60) { baseWh += 200; }
            if (tMod >= 76 && tMod <= 86) { baseWh += 250; }
        } else if (arquetipo == 2) {
            // Perfil nocturno: casi vacio al mediodia (vende mucho) y pico fuerte de noche
            if (tMod >= 30 && tMod <= 36) { baseWh += 120; }
            if (tMod >= 72 && tMod <= 92) { baseWh += 480; }
        } else {
            // Consumo moderado y repartido
            if (tMod >= 32 && tMod <= 84) { baseWh += 150; }
            if (tMod >= 76 && tMod <= 86) { baseWh += 220; }
        }
        return baseWh;
    }

    // Horario y potencia habituales del propio hogar. Sin leer demanda realizada ni ruido futuro.
    private static double consumoNoche(int arquetipo, int escalaPct, int desfase) {
        double suma = 0;
        for (int t = 18 * 4; t < (24 + 7) * 4; t++) {
            int wh = demandaBaseWh(arquetipo, Math.floorMod(t + desfase, 96));
            double kwh = wh * escalaPct * ConfigSimulacion.FACTOR_DEMANDA / 100000.0;
            suma += Math.max(0.03, kwh);
        }
        return ConfigSimulacion.redondearKwh(suma);
    }

    @OPERATION
    public void estimarReservaNocturna(int id, double capacidad, OpFeedbackParam<Integer> pct) { // [PENE-4]
        if (id < 1 || id >= nocheKwh.length || !("vivienda_" + id).equals(getOpUserName())) {
            failed("solo el titular puede estimar su reserva");
            return;
        }
        pct.set(capacidad <= 0 ? 0 : (int) Math.min(100, Math.ceil(100 * nocheKwh[id] / capacidad)));
    }

    /**
     * Consulta privada de demanda: solo el titular vivienda_i puede leer su propio consumo.
     */
    @OPERATION
    public void obtenerDemanda(int idVivienda, int intervalo, OpFeedbackParam<Double> demOut) { // [PENE-5]
        String llamante = getOpUserName();
        String esperado = "vivienda_" + idVivienda;
        if (!esperado.equals(llamante)) {
            log("[PRIVACIDAD] Acceso denegado a demanda de vivienda_" + idVivienda + " por " + llamante);
            demOut.set(-1.0);
            return;
        }
        if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS
                && intervalo >= 0 && intervalo < ConfigSimulacion.TOTAL_INTERVALOS) {
            demOut.set(demandaKwh[idVivienda][intervalo]);
        } else {
            demOut.set(0.0);
        }
    }

    @OPERATION
    public void obtenerClima(int intervalo, OpFeedbackParam<String> climaOut, // [PENE-6]
                             OpFeedbackParam<Integer> factorSolarOut) {
        if (intervalo >= 0 && intervalo < ConfigSimulacion.TOTAL_INTERVALOS) {
            climaOut.set(climaIntervalo[intervalo]);
            factorSolarOut.set(factorSolarPct[intervalo]);
        } else {
            failed("Intervalo " + intervalo + " fuera de la simulacion: no hay clima definido");
        }
    }
}