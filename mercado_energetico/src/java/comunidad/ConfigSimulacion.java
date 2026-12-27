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
    public static final int ESCALA_KWH = 4;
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

    // 2. Precios fijos de la red (EUR/kWh)
    public static final double PRECIO_RED_VENTA_EUR;
    public static final double PRECIO_RED_COMPRA_EUR;

    // 3. Paneles solares de 450 Wp (kWh por panel cada 15 min)
    public static final double GEN_PANEL_SOL_FUERTE_KWH = 0.101;
    public static final double GEN_PANEL_NORMAL_KWH = 0.056;
    public static final double GEN_PANEL_NUBLADO_KWH = 0.017;
    public static final int PANELES_BASE_POR_VIVIENDA;
    public static final String CLIMA_SIMULACION;

    // 4. Baterias domesticas (kWh y %)
    public static final int PORCENTAJE_BATERIAS;
    public static final double[] CAPACIDADES_BATERIA_KWH = { 5.0, 10.0, 15.0 };
    public static final double RENDIMIENTO_BATERIA_ETA = 0.90;
    public static final int RESERVA_BATERIA_PCT;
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

    static {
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
        int vpp = leerInt(p, "viviendasPorPlanta", "viviendas_por_planta", 3);
        VIVIENDAS_POR_PLANTA = Math.max(1, vpp);
        NUM_PLANTAS = (NUM_VIVIENDAS + VIVIENDAS_POR_PLANTA - 1) / VIVIENDAS_POR_PLANTA;
        TOTAL_INTERVALOS = leerInt(p, "totalIntervalos", "total_intervalos", 96);

        PRECIO_RED_VENTA_EUR = redondearEur(leerDouble(p, "precioRedVentaEur", "precio_red_venta_eur", 0.05));
        PRECIO_RED_COMPRA_EUR = redondearEur(leerDouble(p, "precioRedCompraEur", "precio_red_compra_eur", 0.20));

        PANELES_BASE_POR_VIVIENDA = leerInt(p, "panelesBasePorVivienda", "paneles_base_por_vivienda", 4);
        CLIMA_SIMULACION = leerOpcion(p, "clima", "clima_simulacion", "VARIABLE", CLIMAS_VALIDOS);

        PORCENTAJE_BATERIAS = leerIntEnRango(p, "porcentajeBaterias", "porcentaje_baterias", 65, 0, 100);
        RESERVA_BATERIA_PCT = leerIntEnRango(p, "reservaBatPct", "reserva_bateria_pct", 50, 0, 100);
        if (RESERVA_BATERIA_PCT < RESERVA_MINIMA_PCT) {
            System.err.println("[CONFIG] AVISO: reserva_bateria_pct=" + RESERVA_BATERIA_PCT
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
        MINIMO_INTERCAMBIO_KWH = (minCfg < 0.0001) ? 0.0001 : minCfg;

        SUBASTA_MAX_RONDAS = leerIntEnRango(p, "subastaMaxRondas", "subasta_max_rondas", 3, 1, Integer.MAX_VALUE);
        LIMITE_PARTICIPANTES_RONDA = leerIntEnRango(p, "limiteParticipantesRonda",
                "limite_participantes_ronda", 20, 2, Integer.MAX_VALUE);

        CNP_DEADLINE_MS = leerInt(p, "cnpDeadlineMs", "cnp_deadline_ms", 250);
        CNP_MS_POR_VENDEDOR = leerInt(p, "cnpMsPorVendedor", "cnp_ms_por_vendedor", 2);

        BILATERAL_MAX_RONDAS = leerInt(p, "bilateralMaxRondas", "bilateral_max_rondas", 16);
        BILATERAL_MAX_PAREJAS = leerInt(p, "bilateralMaxParejas", "bilateral_max_parejas", 3);
        BILATERAL_PASO_EUR = redondearEur(leerDouble(p, "bilateralPasoEur", "bilateral_paso_eur", 0.01));
        BILATERAL_TIMEOUT_MS = leerInt(p, "bilateralTimeoutMs", "bilateral_timeout_ms", 100);

        MOSTRAR_WEB = leerBool(p, "mostrarWeb", "mostrar_web", true);
        PUERTO_WEB = leerInt(p, "puertoWeb", "puerto_web", 8080);
        PAUSA_INTERVALO_MS = leerInt(p, "pausaMs", "pausa_intervalo_ms", 150);
        LOG_DETALLADO = leerBool(p, "logDetallado", "log_detallado", true);
        SALIR_AL_FINALIZAR = Boolean.parseBoolean(System.getProperty("salirAlFinalizar", "false"));

        ACTIVAR_AVERIA_BATERIA_ENTREGA = leerBool(p, "averiaBateria", "activar_averia_bateria_entrega", false);
        INTERVALO_MIN_AVERIA_BATERIA = leerInt(p, "intervaloMinAveriaBateria", "intervalo_min_averia_bateria", 30);
        DURACION_AVERIA_BATERIA = leerInt(p, "duracionAveriaBateria", "duracion_averia_bateria", 4);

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

        String sufijo = ID_EXPERIMENTO + "_" + MECANISMO_ACTIVO.toLowerCase(Locale.ROOT)
                + "_n" + NUM_VIVIENDAS + "_s" + SEMILLA_ALEATORIA;
        RUTA_CSV_INTERVALOS = "resultados/metricas_" + sufijo + ".csv";
        RUTA_LOG = "log/simulacion_" + sufijo + ".log";
    }

    // --- Utilidades de precision decimal (BigDecimal) ---

    public static double redondearKwh(double valor) {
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
    private static double calcularPotenciaPermutadorKw(int n) {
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
    private static void abortar(String detalle) {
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
            return Double.parseDouble(txt.replace(',', '.'));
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
