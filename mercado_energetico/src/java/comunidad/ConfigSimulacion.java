// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - ConfigSimulacion.java
// [CFG-1] Precision decimal (BigDecimal), escalas kWh/EUR y listas validas
// [CFG-2] Parametros fisicos: paneles 450 Wp, baterias (eta=0.90) y perfiles
// [CFG-3] Carga de escenario.properties con prioridad de parametros -D
// [CFG-4] Validacion de tarifas (ec. 2), limites fisicos y ventanas de averia
// [CFG-5] Utilidades de redondeo BigDecimal (HALF_UP / DOWN) y punto medio
// [CFG-6] Escalado de potencia maxima del permutador P_max segun N (Sec. 4.5)
// [CFG-7] Politicas de reserva de bateria: FIJA, HORARIA y PREVISION nocturna
// [CFG-8] Aborto seguro ante configuracion invalida y lectores tipados
// ============================================================================

package comunidad;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * Configuracion central de la simulacion (Version 6).
 * Unidades reales con precision decimal controlada mediante BigDecimal:
 *  - Energia: kWh con 4 decimales (0.0001 kWh = 0.1 Wh)
 *  - Precios: EUR/kWh con hasta 5 decimales
 *  - Dinero:  EUR con 5 decimales (0.00001 EUR)
 * Redondeo estandar HALF_UP (y DOWN al cargar bateria para no crear energia).
 */
public final class ConfigSimulacion {

    private ConfigSimulacion() {
    }

    // Precision y tolerancias de comparacion
    public static final int ESCALA_KWH = 4; // [CFG-1]
    public static final int ESCALA_EUR = 5;
    public static final double EPS_KWH = 1e-7;
    public static final double EPS_EUR = 1e-8;
    public static final double DURACION_INTERVALO_H = 0.25;

    public static final List<String> MECANISMOS_VALIDOS = Arrays.asList(
            "SIN_MERCADO", "SUBASTA_UNIFORME", "SUBASTA_DISCRIMINATORIA", "CNP", "BILATERAL");
    public static final List<String> CLIMAS_VALIDOS = Arrays.asList(
            "VARIABLE", "SOL_FUERTE", "NORMAL", "NUBLADO");

    // 1. Escenario y tiempo
    public static final String ID_EXPERIMENTO;
    public static final String MECANISMO_ACTIVO;
    public static final long SEMILLA_ALEATORIA;
    public static final int NUM_VIVIENDAS;
    public static final int VIVIENDAS_POR_PLANTA;
    public static final int NUM_PLANTAS;
    public static final int TOTAL_INTERVALOS;
    public static final double FACTOR_DEMANDA;
    public static final int DESFASE_MAX_INTERVALOS;
    public static final int ADMISION_MS;
    public static final int TRABAJO_MS;
    public static final int VENTANA_RONDA_MS;

    // 2. Precios fijos de la red (EUR/kWh)
    public static final double PRECIO_RED_VENTA_EUR;
    public static final double PRECIO_RED_COMPRA_EUR;

    // 3. Paneles solares de 450 Wp (kWh por panel cada 15 min)
    public static final double GEN_PANEL_SOL_FUERTE_KWH = 0.101; // [CFG-2]
    public static final double GEN_PANEL_NORMAL_KWH = 0.056;
    public static final double GEN_PANEL_NUBLADO_KWH = 0.017;
    public static final int PANELES_BASE_POR_VIVIENDA;
    public static final String CLIMA_SIMULACION;

    // 4. Baterias domesticas (kWh y %)
    public static final int PORCENTAJE_BATERIAS;
    public static final double[] CAPACIDADES_BATERIA_KWH = { 5.0, 10.0, 15.0 };
    public static final double RENDIMIENTO_BATERIA_ETA = 0.90;
    public static final int RESERVA_BATERIA_PCT;
    public static final String POLITICA_RESERVA;
    public static final int RESERVA_MINIMA_PCT = 20; // suelo de seguridad que aplica Bateria.java
    public static final int SOC_INICIAL_PCT;

    // 5. Reparto de perfiles (A, B, C, D)
    public static final int PCT_PERFIL_A;
    public static final int PCT_PERFIL_B;
    public static final int PCT_PERFIL_C;
    public static final int PCT_PERFIL_D;

    // 6. Permutador central, fusible gG y minimo comun
    public static final double POTENCIA_MAX_PERMUTADOR_KW;
    public static final double E_MAX_INTERVALO_KWH;
    public static final double LIMITE_FUSIBLE_GG_KWH;
    public static final double MINIMO_INTERCAMBIO_KWH;

    // 7. Rondas de la subasta y protocolos CNP y Bilateral
    public static final int SUBASTA_MAX_RONDAS;
    public static final int LIMITE_PARTICIPANTES_RONDA;
    public static final int CNP_DEADLINE_MS;
    public static final int CNP_MS_POR_VENDEDOR;
    public static final int BILATERAL_MAX_RONDAS;
    public static final int BILATERAL_MAX_PAREJAS;
    public static final double BILATERAL_PASO_EUR;
    public static final int BILATERAL_TIMEOUT_MS;
    public static final boolean PLAN_B_COMPRADOR;
    public static final boolean PLAN_B_VENDEDOR;

    // 8. Visor web opcional, velocidad y log
    public static final boolean MOSTRAR_WEB;
    public static final int PUERTO_WEB;
    public static final int PAUSA_INTERVALO_MS;
    public static final boolean LOG_DETALLADO;
    public static final boolean SALIR_AL_FINALIZAR;

    // 9. Interruptores para forzar fallos
    public static final boolean ACTIVAR_AVERIA_BATERIA_ENTREGA;
    public static final int INTERVALO_MIN_AVERIA_BATERIA;
    public static final int DURACION_AVERIA_BATERIA;

    public static final boolean ACTIVAR_AVERIA_SOLAR;
    public static final int INTERVALO_INICIO_AVERIA_SOLAR;
    public static final int INTERVALO_FIN_AVERIA_SOLAR;

    public static final boolean ACTIVAR_AVERIA_PERMUTADOR;
    public static final int INTERVALO_INICIO_AVERIA_PERMUTADOR;
    public static final int INTERVALO_FIN_AVERIA_PERMUTADOR;

    public static final boolean ACTIVAR_TIMEOUT_PRUEBA;
    public static final int VIVIENDA_TIMEOUT;
    public static final int INTERVALO_TIMEOUT;

    // 10. Rutas de archivos de salida
    public static final String RUTA_CSV_INTERVALOS;
    public static final String RUTA_CSV_RESUMEN = "resultados/resumen_comparativo.csv";
    public static final String RUTA_LOG;

    static { // [CFG-3]
        Properties p = new Properties();
        File fichero = new File("escenario.properties");
        if (fichero.isFile()) {
            try (InputStream in = new FileInputStream(fichero)) {
                p.load(in);
            } catch (Exception e) {
                System.err.println("[CONFIG] Error leyendo escenario.properties: " + e.getMessage());
            }
        } else {
            System.err.println("[CONFIG] escenario.properties no encontrado. Se usan valores por defecto.");
        }

        ID_EXPERIMENTO = leerTexto(p, "idExperimento", "id_experimento", "base");
        if (!ID_EXPERIMENTO.matches("[A-Za-z0-9_.-]+")) {
            abortar("id_experimento='" + ID_EXPERIMENTO
                    + "' no es valido (se usa en nombres de fichero: solo letras, numeros, '_', '-' y '.')");
        }
        MECANISMO_ACTIVO = leerOpcion(p, "mecanismo", "mecanismo_activo", "SUBASTA_UNIFORME", MECANISMOS_VALIDOS);
        SEMILLA_ALEATORIA = leerLong(p, "semilla", "semilla_aleatoria", 42L);
        NUM_VIVIENDAS = leerIntEnRango(p, "numViviendas", "num_viviendas", 12, 2, Integer.MAX_VALUE);
        int vpp = leerIntEnRango(p, "viviendasPorPlanta", "viviendas_por_planta", 5, 1, Integer.MAX_VALUE);
        FACTOR_DEMANDA = leerDouble(p, "factorDemanda", "factor_demanda", 1.0);
        if (FACTOR_DEMANDA <= 0 || FACTOR_DEMANDA > 10) {
            abortar("factor_demanda debe ser mayor que 0 y como maximo 10");
        }
        DESFASE_MAX_INTERVALOS = leerIntEnRango(p, "desfaseMaxIntervalos", "desfase_max_intervalos", 2, 0, 48);
        VIVIENDAS_POR_PLANTA = vpp;
        NUM_PLANTAS = 1 + (NUM_VIVIENDAS - 1) / VIVIENDAS_POR_PLANTA;
        TOTAL_INTERVALOS = leerIntEnRango(p, "totalIntervalos", "total_intervalos", 96, 1, Integer.MAX_VALUE);

        PRECIO_RED_VENTA_EUR = redondearEur(leerDouble(p, "precioRedVentaEur", "precio_red_venta_eur", 0.05));
        PRECIO_RED_COMPRA_EUR = redondearEur(leerDouble(p, "precioRedCompraEur", "precio_red_compra_eur", 0.20));

        PANELES_BASE_POR_VIVIENDA = leerIntEnRango(p, "panelesBasePorVivienda", "paneles_base_por_vivienda", 4, 1, Integer.MAX_VALUE - 1);
        CLIMA_SIMULACION = leerOpcion(p, "clima", "clima_simulacion", "VARIABLE", CLIMAS_VALIDOS);

        PORCENTAJE_BATERIAS = leerIntEnRango(p, "porcentajeBaterias", "porcentaje_baterias", 65, 0, 100);
        POLITICA_RESERVA = leerOpcion(p, "politicaReserva", "politica_reserva", "FIJA",
                Arrays.asList("FIJA", "HORARIA", "PREVISION"));
        int reserva = leerIntEnRango(p, "reservaBatPct", "reserva_bateria_pct", 50, 0, 100);
        RESERVA_BATERIA_PCT = Math.max(RESERVA_MINIMA_PCT, reserva);
        if (reserva < RESERVA_MINIMA_PCT) {
            System.err.println("[CONFIG] AVISO: reserva_bateria_pct=" + reserva
                    + " es menor que el suelo de seguridad; se aplicara " + RESERVA_MINIMA_PCT + " %.");
        }
        SOC_INICIAL_PCT = leerIntEnRango(p, "socInicialPct", "soc_inicial_pct", 30, 0, 100);

        PCT_PERFIL_A = leerIntEnRango(p, "pctPerfilA", "pct_perfil_a", 20, 0, 100);
        PCT_PERFIL_B = leerIntEnRango(p, "pctPerfilB", "pct_perfil_b", 30, 0, 100);
        PCT_PERFIL_C = leerIntEnRango(p, "pctPerfilC", "pct_perfil_c", 30, 0, 100);
        PCT_PERFIL_D = leerIntEnRango(p, "pctPerfilD", "pct_perfil_d", 20, 0, 100);
        int sumaPerfiles = PCT_PERFIL_A + PCT_PERFIL_B + PCT_PERFIL_C + PCT_PERFIL_D;
        if (sumaPerfiles != 100) {
            abortar("los porcentajes de perfiles deben sumar 100 y suman " + sumaPerfiles
                    + " (A=" + PCT_PERFIL_A + ", B=" + PCT_PERFIL_B
                    + ", C=" + PCT_PERFIL_C + ", D=" + PCT_PERFIL_D + ")");
        }

        String potTexto = leerTexto(p, "potenciaMaxKw", "potencia_max_permutador_kw", "");
        if (potTexto.isEmpty()) {
            POTENCIA_MAX_PERMUTADOR_KW = calcularPotenciaPermutadorKw(NUM_VIVIENDAS);
        } else {
            POTENCIA_MAX_PERMUTADOR_KW = leerDouble(p, "potenciaMaxKw", "potencia_max_permutador_kw", 0.0);
        }
        // E_max (kWh) = P_max (kW) * 0.25 h
        E_MAX_INTERVALO_KWH = redondearKwh(POTENCIA_MAX_PERMUTADOR_KW * DURACION_INTERVALO_H);
        LIMITE_FUSIBLE_GG_KWH = redondearKwh(leerDouble(p, "limiteFusibleKwh", "limite_fusible_gg_kwh", 2.3));

        double minCfg = redondearKwh(leerDouble(p, "minIntercambioKwh", "minimo_intercambio_kwh", 0.01));
        MINIMO_INTERCAMBIO_KWH = minCfg;

        SUBASTA_MAX_RONDAS = leerIntEnRango(p, "subastaMaxRondas", "subasta_max_rondas", 3, 1, Integer.MAX_VALUE);
        LIMITE_PARTICIPANTES_RONDA = leerIntEnRango(p, "limiteParticipantesRonda",
                "limite_participantes_ronda", 20, 2, Integer.MAX_VALUE);

        CNP_DEADLINE_MS = leerIntEnRango(p, "cnpDeadlineMs", "cnp_deadline_ms", 250, 1, Integer.MAX_VALUE);
        CNP_MS_POR_VENDEDOR = leerIntEnRango(p, "cnpMsPorVendedor", "cnp_ms_por_vendedor", 2, 0, Integer.MAX_VALUE);

        BILATERAL_MAX_RONDAS = leerIntEnRango(p, "bilateralMaxRondas", "bilateral_max_rondas", 16, 1, Integer.MAX_VALUE);
        BILATERAL_MAX_PAREJAS = leerIntEnRango(p, "bilateralMaxParejas", "bilateral_max_parejas", 3, 1, Integer.MAX_VALUE);
        BILATERAL_PASO_EUR = redondearEur(leerDouble(p, "bilateralPasoEur", "bilateral_paso_eur", 0.01));
        BILATERAL_TIMEOUT_MS = leerIntEnRango(p, "bilateralTimeoutMs", "bilateral_timeout_ms", 100, 1, Integer.MAX_VALUE);
        PLAN_B_COMPRADOR = leerBool(p, "planBComprador", "plan_b_comprador", true);
        PLAN_B_VENDEDOR = leerBool(p, "planBVendedor", "plan_b_vendedor", true);

        MOSTRAR_WEB = leerBool(p, "mostrarWeb", "mostrar_web", true);
        PUERTO_WEB = leerIntEnRango(p, "puertoWeb", "puerto_web", 8080, 1, 65535);
        PAUSA_INTERVALO_MS = leerIntEnRango(p, "pausaMs", "pausa_intervalo_ms", 150, 0, 3000);
        LOG_DETALLADO = leerBool(p, "logDetallado", "log_detallado", true);
        SALIR_AL_FINALIZAR = leerBool(p, "salirAlFinalizar", "salir_al_finalizar", false);

        ACTIVAR_AVERIA_BATERIA_ENTREGA = leerBool(p, "averiaBateria", "activar_averia_bateria_entrega", false);
        INTERVALO_MIN_AVERIA_BATERIA = leerIntEnRango(p, "intervaloMinAveriaBateria", "intervalo_min_averia_bateria", 30, 0, Integer.MAX_VALUE);
        DURACION_AVERIA_BATERIA = leerIntEnRango(p, "duracionAveriaBateria", "duracion_averia_bateria", 4, 1, Integer.MAX_VALUE);

        ACTIVAR_AVERIA_SOLAR = leerBool(p, "averiaSolar", "activar_averia_solar", false);
        INTERVALO_INICIO_AVERIA_SOLAR = leerInt(p, "intervaloInicioAveriaSolar", "intervalo_inicio_averia_solar", 48);
        INTERVALO_FIN_AVERIA_SOLAR = leerInt(p, "intervaloFinAveriaSolar", "intervalo_fin_averia_solar", 52);

        ACTIVAR_AVERIA_PERMUTADOR = leerBool(p, "averiaPermutador", "activar_averia_permutador", false);
        INTERVALO_INICIO_AVERIA_PERMUTADOR = leerInt(p, "intervaloInicioAveriaPermutador",
                "intervalo_inicio_averia_permutador", 60);
        INTERVALO_FIN_AVERIA_PERMUTADOR = leerInt(p, "intervaloFinAveriaPermutador",
                "intervalo_fin_averia_permutador", 64);

        ACTIVAR_TIMEOUT_PRUEBA = leerBool(p, "pruebaTimeout", "activar_timeout_prueba", false);
        VIVIENDA_TIMEOUT = leerInt(p, "viviendaTimeout", "vivienda_timeout", 3);
        INTERVALO_TIMEOUT = leerInt(p, "intervaloTimeout", "intervalo_timeout", 35);

        ADMISION_MS = leerIntEnRango(p, "admisionMs", "admision_ms", 10000, 1, Integer.MAX_VALUE - 1);
        TRABAJO_MS = leerIntEnRango(p, "trabajoMs", "trabajo_ms", 30000, ADMISION_MS + 1, Integer.MAX_VALUE);
        VENTANA_RONDA_MS = leerIntEnRango(p, "ventanaRondaMs", "ventana_ronda_ms", 40, 0, TRABAJO_MS - 1);
        validarEscenario();
        String sufijo = ID_EXPERIMENTO + "_" + MECANISMO_ACTIVO.toLowerCase(Locale.ROOT)
                + "_n" + NUM_VIVIENDAS + "_s" + SEMILLA_ALEATORIA;
        RUTA_CSV_INTERVALOS = "resultados/metricas_" + sufijo + ".csv";
        RUTA_LOG = "log/simulacion_" + sufijo + ".log";
    }

    private static void validarEscenario() { // [CFG-4]
        if (PRECIO_RED_VENTA_EUR < 0 || PRECIO_RED_COMPRA_EUR <= PRECIO_RED_VENTA_EUR) {
            abortar("debe cumplirse 0 <= precio_red_venta_eur < precio_red_compra_eur");
        }
        if (E_MAX_INTERVALO_KWH <= 0 || LIMITE_FUSIBLE_GG_KWH <= 0 || MINIMO_INTERCAMBIO_KWH <= 0) {
            abortar("potencia, limite del fusible y minimo por intercambio deben ser positivos tras redondear");
        }
        if (BILATERAL_PASO_EUR <= 0 || (long) CNP_MS_POR_VENDEDOR * NUM_VIVIENDAS + CNP_DEADLINE_MS > Integer.MAX_VALUE) {
            abortar("paso bilateral o plazo total de CNP fuera de rango");
        }
        if (ACTIVAR_AVERIA_SOLAR) {
            validarVentana("solar", INTERVALO_INICIO_AVERIA_SOLAR, INTERVALO_FIN_AVERIA_SOLAR);
        }
        if (ACTIVAR_AVERIA_PERMUTADOR) {
            validarVentana("permutador", INTERVALO_INICIO_AVERIA_PERMUTADOR, INTERVALO_FIN_AVERIA_PERMUTADOR);
        }
        if (ACTIVAR_AVERIA_BATERIA_ENTREGA && (INTERVALO_MIN_AVERIA_BATERIA >= TOTAL_INTERVALOS
                || (long) TOTAL_INTERVALOS - 1 + DURACION_AVERIA_BATERIA > Integer.MAX_VALUE)) {
            abortar("revisa el inicio y duracion de la averia de bateria");
        }
        if (ACTIVAR_TIMEOUT_PRUEBA && (VIVIENDA_TIMEOUT < 1 || VIVIENDA_TIMEOUT > NUM_VIVIENDAS
                || INTERVALO_TIMEOUT < 0 || INTERVALO_TIMEOUT >= TOTAL_INTERVALOS)) {
            abortar("vivienda o intervalo de la prueba de timeout fuera del escenario");
        }
    }

    private static void validarVentana(String nombre, int inicio, int fin) {
        if (inicio < 0 || inicio >= fin || fin > TOTAL_INTERVALOS) {
            abortar("averia " + nombre + " requiere 0 <= inicio < fin <= total_intervalos");
        }
    }

    // --- Utilidades de precision decimal (BigDecimal) ---

    public static double redondearKwh(double valor) { // [CFG-5]
        if (Math.abs(valor) < EPS_KWH) {
            return 0.0;
        }
        double r = BigDecimal.valueOf(valor)
                .setScale(ESCALA_KWH, RoundingMode.HALF_UP)
                .doubleValue();
        return (Math.abs(r) < EPS_KWH) ? 0.0 : r;
    }

    /** Trunca hacia abajo a 4 decimales (usado al almacenar energia con perdida eta=0.9). */
    public static double redondearKwhAbajo(double valor) {
        if (valor <= EPS_KWH) {
            return 0.0;
        }
        double r = BigDecimal.valueOf(valor)
                .setScale(ESCALA_KWH, RoundingMode.DOWN)
                .doubleValue();
        return (r <= EPS_KWH) ? 0.0 : r;
    }

    public static BigDecimal redondearKwhBD(BigDecimal valor) {
        return valor.setScale(ESCALA_KWH, RoundingMode.HALF_UP);
    }

    public static double redondearEur(double valor) {
        if (Math.abs(valor) < EPS_EUR) {
            return 0.0;
        }
        double r = BigDecimal.valueOf(valor)
                .setScale(ESCALA_EUR, RoundingMode.HALF_UP)
                .doubleValue();
        return (Math.abs(r) < EPS_EUR) ? 0.0 : r;
    }

    public static BigDecimal redondearEurBD(BigDecimal valor) {
        return valor.setScale(ESCALA_EUR, RoundingMode.HALF_UP);
    }

    /** Calcula importe exacto (kWh * EUR/kWh) redondeado HALF_UP a 5 decimales. */
    public static BigDecimal calcularEurBD(double cantidadKwh, double precioEurKwh) {
        if (Math.abs(cantidadKwh) < EPS_KWH || Math.abs(precioEurKwh) < EPS_EUR) {
            return BigDecimal.ZERO.setScale(ESCALA_EUR, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(cantidadKwh)
                .multiply(BigDecimal.valueOf(precioEurKwh))
                .setScale(ESCALA_EUR, RoundingMode.HALF_UP);
    }

    public static double calcularEur(double cantidadKwh, double precioEurKwh) {
        return calcularEurBD(cantidadKwh, precioEurKwh).doubleValue();
    }

    public static double puntoMedioEur(double p1, double p2) {
        return BigDecimal.valueOf(p1)
                .add(BigDecimal.valueOf(p2))
                .divide(BigDecimal.valueOf(2), ESCALA_EUR, RoundingMode.HALF_UP)
                .doubleValue();
    }

    public static String formatearKwh(double kwh) {
        return String.format(Locale.US, "%.4f", kwh);
    }

    public static String formatearEur(double eur) {
        return String.format(Locale.US, "%.5f", eur);
    }

    public static String formatearEur(BigDecimal eur) {
        return eur.setScale(ESCALA_EUR, RoundingMode.HALF_UP).toPlainString();
    }

    public static String formatearEurResumen(BigDecimal eur) {
        return eur.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    public static String formatearNumeroPlano(double v) {
        if (v == 0.0) {
            return "0.0";
        }
        return BigDecimal.valueOf(v).toPlainString();
    }

    /**
     * Escala la potencia del permutador por tramos:
     * 12 -> 36 kW | 50 -> 150 kW | 100 -> 280 kW | 200 -> 500 kW
     */
    private static double calcularPotenciaPermutadorKw(int n) { // [CFG-6]
        if (n <= 0) {
            return 0.0;
        }
        if (n <= 50) {
            return n * 3.0;
        }
        if (n <= 100) {
            return 150.0 + (n - 50) * 2.6;
        }
        if (n <= 200) {
            return 280.0 + (n - 100) * 2.2;
        }
        return 500.0 + (n - 200) * 2.2;
    }

    public static boolean esModoSubasta() {
        return "SUBASTA_UNIFORME".equals(MECANISMO_ACTIVO)
                || "SUBASTA_DISCRIMINATORIA".equals(MECANISMO_ACTIVO);
    }

    public static String formatearHora(int intervalo) {
        int minutos = (intervalo % 96) * 15;
        int hh = minutos / 60;
        int mm = minutos % 60;
        return String.format("%02d:%02d", hh, mm);
    }

    /** Configuracion incorrecta: mensaje claro y fin del programa (nunca se sigue con otro valor). */
    private static void abortar(String detalle) { // [CFG-8]
        System.err.println();
        System.err.println("[CONFIG][ERROR] Configuracion incorrecta: " + detalle);
        System.err.println("[CONFIG][ERROR] Corrige escenario.properties o el parametro -D. Simulacion cancelada.");
        System.err.flush();
        System.exit(1);
    }

    private static String leerTexto(Properties p, String propJvm, String claveArchivo, String defecto) {
        String valJvm = System.getProperty(propJvm);
        if (valJvm != null) {
            return valJvm.trim();
        }
        return p.getProperty(claveArchivo, defecto).trim();
    }

    /** Umbral de venta. El periodo 0 empieza a las 00:00 y cada dia tiene 96 cuartos. */
    public static int reservaVentaPct(int t) { // [CFG-7]
        int base = RESERVA_BATERIA_PCT;
        if ("FIJA".equals(POLITICA_RESERVA) || base == 100) return base;
        if (t < 0) return 100;
        int hora = (t % 96) / 4;
        if (hora < 7 || hora >= 18) return 100;
        if (hora < 11) return Math.max(RESERVA_MINIMA_PCT, base - 20);
        if (hora < 15) return base;
        return Math.min(100, base + 20);
    }

    /** Desde las 11, proteger tambien la noche tipica que calcula cada hogar. */
    public static int reservaPersonalPct(int t, int nochePct) {
        int base = reservaVentaPct(t);
        if (!"PREVISION".equals(POLITICA_RESERVA) || t < 0 || t % 96 < 44) return base;
        return Math.max(base, Math.min(100, nochePct));
    }

    private static String leerOpcion(Properties p, String propJvm, String claveArchivo, String defecto,
                                     List<String> validos) {
        String txt = leerTexto(p, propJvm, claveArchivo, defecto).toUpperCase(Locale.ROOT);
        if (!validos.contains(txt)) {
            abortar(claveArchivo + "='" + txt + "' no existe. Valores validos: " + String.join(", ", validos));
        }
        return txt;
    }

    private static long leerLong(Properties p, String propJvm, String claveArchivo, long defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, "");
        if (txt.isEmpty()) {
            return defecto;
        }
        try {
            return Long.parseLong(txt);
        } catch (NumberFormatException e) {
            abortar(claveArchivo + "='" + txt + "' no es un numero entero");
            return defecto;
        }
    }

    private static int leerInt(Properties p, String propJvm, String claveArchivo, int defecto) {
        return leerIntEnRango(p, propJvm, claveArchivo, defecto, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    private static int leerIntEnRango(Properties p, String propJvm, String claveArchivo, int defecto,
                                      int min, int max) {
        long valor = leerLong(p, propJvm, claveArchivo, defecto);
        if (valor < min || valor > max) {
            abortar(claveArchivo + "=" + valor + " fuera de rango ("
                    + (max == Integer.MAX_VALUE ? "minimo " + min : "de " + min + " a " + max) + ")");
        }
        return (int) valor;
    }

    private static double leerDouble(Properties p, String propJvm, String claveArchivo, double defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, "");
        if (txt.isEmpty()) {
            return defecto;
        }
        try {
            double valor = Double.parseDouble(txt.replace(',', '.'));
            if (!Double.isFinite(valor)) abortar(claveArchivo + " debe ser un numero finito");
            return valor;
        } catch (NumberFormatException e) {
            abortar(claveArchivo + "='" + txt + "' no es un numero");
            return defecto;
        }
    }

    private static boolean leerBool(Properties p, String propJvm, String claveArchivo, boolean defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, "");
        if (txt.isEmpty()) {
            return defecto;
        }
        if (!"true".equalsIgnoreCase(txt) && !"false".equalsIgnoreCase(txt)) {
            abortar(claveArchivo + "='" + txt + "' debe ser true o false");
        }
        return Boolean.parseBoolean(txt);
    }
}