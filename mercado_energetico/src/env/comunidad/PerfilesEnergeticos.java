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
    private int[] escala, desfaseViv;
    private final java.util.Map<Integer, double[]> reservaKwh = new java.util.HashMap<>();
    private double[][] demandaKwh;  // [idVivienda 1..N][intervalo 0..T-1]
    private String[] climaIntervalo;
    private int[] factorSolarPct;   // 0..100 % segun la hora del dia

    void init() {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        int totalT = ConfigSimulacion.TOTAL_INTERVALOS;

        nocheKwh = new double[n + 1];
        escala = new int[n + 1];
        desfaseViv = new int[n + 1];
        demandaKwh = new double[n + 1][totalT];
        climaIntervalo = new String[totalT];
        factorSolarPct = new int[totalT];

        Random rng = new Random(ConfigSimulacion.SEMILLA_ALEATORIA + 1000L);

        // 1. Clima y curva solar (07:00 = t=28 hasta 20:00 = t=80)
        for (int t = 0; t < totalT; t++) {
            int tMod = t % 96;
            factorSolarPct[t] = factorSolar(tMod);
            climaIntervalo[t] = climaPrevisto(tMod);
        }

        // 2. Curvas de demanda en kWh (4 decimales) por arquetipo de hogar
        for (int i = 1; i <= n; i++) {
            int arquetipo = i % 4; // 0: familia, 1: teletrabajo, 2: nocturno, 3: moderado
            int escalaPct = 75 + rng.nextInt(56); // 75% .. 130%
            int maxDesfase = ConfigSimulacion.DESFASE_MAX_INTERVALOS;
            int desfase = rng.nextInt(2 * maxDesfase + 1) - maxDesfase;
            escala[i] = escalaPct;
            desfaseViv[i] = desfase;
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

    /** Curva solar del dia tipo, 0..100. La usan la simulacion y la prevision de cada hogar. */
    private static int factorSolar(int tMod) {
        if (tMod < 28 || tMod > 80) return 0;
        int pct = (int) Math.ceil(Math.sin(Math.PI * (tMod - 28) / 52.0) * 100.0);
        return Math.max(0, Math.min(100, pct));
    }

    // La franja nublada se mueve con la semilla. Generador aparte: no altera el edificio ni la demanda.
    private static final int DESPLAZAMIENTO_NUBES = new Random(ConfigSimulacion.SEMILLA_ALEATORIA + 2000L)
            .nextInt(2 * ConfigSimulacion.NUBES_DESPLAZAMIENTO_MAX + 1) - ConfigSimulacion.NUBES_DESPLAZAMIENTO_MAX;

    private static String climaPrevisto(int tMod) {
        if (!"VARIABLE".equals(ConfigSimulacion.CLIMA_SIMULACION)) return ConfigSimulacion.CLIMA_SIMULACION;
        if (tMod < 28 || tMod > 80) return "NOCHE";
        int nubes = tMod - DESPLAZAMIENTO_NUBES;
        if (nubes >= 57 && nubes <= 64) return "NUBLADO";
        if (tMod >= 44 && tMod <= 56) return "SOL_FUERTE";
        return "NORMAL";
    }

    private static int demandaBaseWh(int arquetipo, int tMod) {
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
    public void estimarReservaNocturna(int id, double capacidad, OpFeedbackParam<Integer> pct) {
        if (id < 1 || id >= nocheKwh.length || !("vivienda_" + id).equals(getOpUserName())) {
            failed("solo el titular puede estimar su reserva");
            return;
        }
        pct.set(capacidad <= 0 ? 0 : (int) Math.min(100, Math.ceil(100 * nocheKwh[id] / capacidad)));
    }

    /** Reserva R(t): carga minima al cierre de t que evita comprar mas tarde. Sin demanda real ni ruido. */
    @OPERATION
    public void estimarReservaPeriodo(int id, int t, double capacidad, int paneles, OpFeedbackParam<Double> kwh) {
        if (id < 1 || id >= nocheKwh.length || !("vivienda_" + id).equals(getOpUserName())) {
            failed("solo el titular puede estimar su reserva");
            return;
        }
        double[] r = reservaKwh.computeIfAbsent(id, k -> calcularReserva(id, capacidad, paneles));
        kwh.set(ConfigSimulacion.redondearKwh(r[Math.floorMod(t, 96)]));
    }

    private double[] calcularReserva(int id, double cap, int paneles) {
        double[] r = new double[96];
        double sig = 0;
        for (int s = 3 * 96 - 1; s >= 0; s--) {   // tres vueltas: el ultimo dia ya es periodico
            int h = (s + 1) % 96;
            double dem = Math.max(0.03, demandaBaseWh(id % 4, Math.floorMod(h + desfaseViv[id], 96))
                    * escala[id] * ConfigSimulacion.FACTOR_DEMANDA / 100000.0);
            double sol = paneles * panelKwh(climaPrevisto(h)) * factorSolar(h) / 100.0;
            double x = dem * (1 + ConfigSimulacion.RESERVA_MARGEN_PCT / 100.0) - sol;
            if (x < 0) x *= ConfigSimulacion.RENDIMIENTO_BATERIA_ETA;
            sig = Math.min(cap, Math.max(0, sig + x));
            r[s % 96] = sig;
        }
        return r;
    }

    private static double panelKwh(String c) {
        return "SOL_FUERTE".equals(c) ? ConfigSimulacion.GEN_PANEL_SOL_FUERTE_KWH
                : "NUBLADO".equals(c) ? ConfigSimulacion.GEN_PANEL_NUBLADO_KWH
                : "NOCHE".equals(c) ? 0 : ConfigSimulacion.GEN_PANEL_NORMAL_KWH;
    }

    /**
     * Consulta privada de demanda: solo el titular vivienda_i puede leer su propio consumo.
     */
    @OPERATION
    public void obtenerDemanda(int idVivienda, int intervalo, OpFeedbackParam<Double> demOut) {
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
    public void obtenerClima(int intervalo, OpFeedbackParam<String> climaOut,
                             OpFeedbackParam<Integer> factorSolarOut) {
        if (intervalo >= 0 && intervalo < ConfigSimulacion.TOTAL_INTERVALOS) {
            climaOut.set(climaIntervalo[intervalo]);
            factorSolarOut.set(factorSolarPct[intervalo]);
        } else {
            failed("Intervalo " + intervalo + " fuera de la simulacion: no hay clima definido");
        }
    }
}