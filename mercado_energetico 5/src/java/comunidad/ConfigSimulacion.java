package comunidad;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.Properties;

/**
 * Configuracion central de la simulacion (Version 5).
 * Todas las magnitudes fisicas y economicas son ENTEROS:
 *  - Energia: Wh (1 kWh = 1000 Wh)
 *  - Precios: centimos de EUR/kWh (5 = 0.05 EUR/kWh, 20 = 0.20 EUR/kWh)
 *  - Dinero:  centimos de EUR (long)
 * Si una operacion positiva resulta menor que 1 Wh o 1 centimo, se redondea al alza.
 */
public final class ConfigSimulacion {

    private ConfigSimulacion() {
    }

    // 1. Escenario y tiempo
    public static final String MECANISMO_ACTIVO;
    public static final long SEMILLA_ALEATORIA;
    public static final int NUM_VIVIENDAS;
    public static final int VIVIENDAS_POR_PLANTA;
    public static final int NUM_PLANTAS;
    public static final int TOTAL_INTERVALOS;

    // 2. Precios fijos de la red (centimos de EUR/kWh)
    public static final int PRECIO_RED_VENTA_CENT;
    public static final int PRECIO_RED_COMPRA_CENT;

    // 3. Paneles solares de 450 Wp (Wh por panel cada 15 min)
    public static final int GEN_PANEL_SOL_FUERTE_WH = 101;
    public static final int GEN_PANEL_NORMAL_WH = 56;
    public static final int GEN_PANEL_NUBLADO_WH = 17;
    public static final int PANELES_BASE_POR_VIVIENDA;
    public static final String CLIMA_SIMULACION;

    // 4. Baterias domesticas (Wh y %)
    public static final int PORCENTAJE_BATERIAS;
    public static final int[] CAPACIDADES_BATERIA_WH = { 5000, 10000, 15000 };
    public static final int RENDIMIENTO_BATERIA_PCT = 90;
    public static final int RESERVA_BATERIA_PCT;
    public static final int SOC_INICIAL_PCT;

    // 5. Reparto de perfiles (A, B, C, D)
    public static final int PCT_PERFIL_A;
    public static final int PCT_PERFIL_B;
    public static final int PCT_PERFIL_C;
    public static final int PCT_PERFIL_D;

    // 6. Permutador central y fusible gG
    public static final int POTENCIA_MAX_PERMUTADOR_KW;
    public static final int E_MAX_INTERVALO_WH;
    public static final int LIMITE_FUSIBLE_GG_WH;

    // 7. Protocolos CNP y Bilateral
    public static final int CNP_MINIMO_COMPRA_WH;
    public static final int CNP_DEADLINE_MS;
    public static final int CNP_MS_POR_VENDEDOR;
    public static final int BILATERAL_MAX_RONDAS;
    public static final int BILATERAL_MAX_PAREJAS;
    public static final int BILATERAL_PASO_CENT;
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
            try {
                InputStream in = new FileInputStream(fichero);
                p.load(in);
                in.close();
            } catch (Exception e) {
                System.err.println("[CONFIG] Error leyendo escenario.properties: " + e.getMessage());
            }
        } else {
            System.err.println("[CONFIG] escenario.properties no encontrado. Se usan valores por defecto.");
        }

        MECANISMO_ACTIVO = leerTexto(p, "mecanismo", "mecanismo_activo", "SUBASTA_UNIFORME").toUpperCase();
        SEMILLA_ALEATORIA = leerLong(p, "semilla", "semilla_aleatoria", 42L);
        NUM_VIVIENDAS = leerInt(p, "numViviendas", "num_viviendas", 12);
        VIVIENDAS_POR_PLANTA = leerInt(p, null, "viviendas_por_planta", 3);
        NUM_PLANTAS = dividirAlza(NUM_VIVIENDAS, VIVIENDAS_POR_PLANTA);
        TOTAL_INTERVALOS = leerInt(p, null, "total_intervalos", 96);

        PRECIO_RED_VENTA_CENT = leerInt(p, null, "precio_red_venta_cent", 5);
        PRECIO_RED_COMPRA_CENT = leerInt(p, null, "precio_red_compra_cent", 20);

        PANELES_BASE_POR_VIVIENDA = leerInt(p, null, "paneles_base_por_vivienda", 4);
        CLIMA_SIMULACION = leerTexto(p, null, "clima_simulacion", "VARIABLE").toUpperCase();

        PORCENTAJE_BATERIAS = leerInt(p, null, "porcentaje_baterias", 65);
        RESERVA_BATERIA_PCT = leerInt(p, "reservaBatPct", "reserva_bateria_pct", 50);
        SOC_INICIAL_PCT = leerInt(p, null, "soc_inicial_pct", 30);

        PCT_PERFIL_A = leerInt(p, null, "pct_perfil_a", 20);
        PCT_PERFIL_B = leerInt(p, null, "pct_perfil_b", 30);
        PCT_PERFIL_C = leerInt(p, null, "pct_perfil_c", 30);
        PCT_PERFIL_D = leerInt(p, null, "pct_perfil_d", 20);

        String potTexto = leerTexto(p, "potenciaMaxKw", "potencia_max_permutador_kw", "");
        if (potTexto.isEmpty()) {
            POTENCIA_MAX_PERMUTADOR_KW = calcularPotenciaPermutador(NUM_VIVIENDAS);
        } else {
            POTENCIA_MAX_PERMUTADOR_KW = Integer.parseInt(potTexto);
        }
        // E_max (Wh) = P_max (kW) * 1000 * 0.25 h
        E_MAX_INTERVALO_WH = dividirAlza(POTENCIA_MAX_PERMUTADOR_KW * 1000, 4);
        LIMITE_FUSIBLE_GG_WH = leerInt(p, "limiteFusibleWh", "limite_fusible_gg_wh", 2300);

        CNP_MINIMO_COMPRA_WH = leerInt(p, null, "cnp_minimo_compra_wh", 50);
        CNP_DEADLINE_MS = leerInt(p, null, "cnp_deadline_ms", 250);
        CNP_MS_POR_VENDEDOR = leerInt(p, null, "cnp_ms_por_vendedor", 2);

        BILATERAL_MAX_RONDAS = leerInt(p, null, "bilateral_max_rondas", 16);
        BILATERAL_MAX_PAREJAS = leerInt(p, null, "bilateral_max_parejas", 3);
        BILATERAL_PASO_CENT = leerInt(p, null, "bilateral_paso_cent", 1);
        BILATERAL_TIMEOUT_MS = leerInt(p, null, "bilateral_timeout_ms", 100);

        MOSTRAR_WEB = leerBool(p, "mostrarWeb", "mostrar_web", true);
        PUERTO_WEB = leerInt(p, "puertoWeb", "puerto_web", 8080);
        PAUSA_INTERVALO_MS = leerInt(p, "pausaMs", "pausa_intervalo_ms", 150);
        LOG_DETALLADO = leerBool(p, "logDetallado", "log_detallado", true);
        SALIR_AL_FINALIZAR = Boolean.parseBoolean(System.getProperty("salirAlFinalizar", "false"));

        ACTIVAR_AVERIA_BATERIA_ENTREGA = leerBool(p, "averiaBateria", "activar_averia_bateria_entrega", true);
        INTERVALO_MIN_AVERIA_BATERIA = leerInt(p, null, "intervalo_min_averia_bateria", 30);
        DURACION_AVERIA_BATERIA = leerInt(p, null, "duracion_averia_bateria", 4);

        ACTIVAR_AVERIA_SOLAR = leerBool(p, "averiaSolar", "activar_averia_solar", false);
        INTERVALO_INICIO_AVERIA_SOLAR = leerInt(p, null, "intervalo_inicio_averia_solar", 48);
        INTERVALO_FIN_AVERIA_SOLAR = leerInt(p, null, "intervalo_fin_averia_solar", 52);

        ACTIVAR_AVERIA_PERMUTADOR = leerBool(p, "averiaPermutador", "activar_averia_permutador", false);
        INTERVALO_INICIO_AVERIA_PERMUTADOR = leerInt(p, null, "intervalo_inicio_averia_permutador", 60);
        INTERVALO_FIN_AVERIA_PERMUTADOR = leerInt(p, null, "intervalo_fin_averia_permutador", 64);

        ACTIVAR_TIMEOUT_PRUEBA = leerBool(p, "pruebaTimeout", "activar_timeout_prueba", false);
        VIVIENDA_TIMEOUT = leerInt(p, null, "vivienda_timeout", 3);
        INTERVALO_TIMEOUT = leerInt(p, null, "intervalo_timeout", 35);

        String sufijo = MECANISMO_ACTIVO.toLowerCase() + "_n" + NUM_VIVIENDAS + "_s" + SEMILLA_ALEATORIA;
        RUTA_CSV_INTERVALOS = "resultados/metricas_" + sufijo + ".csv";
        RUTA_LOG = "log/simulacion_" + sufijo + ".log";
    }

    // --- Utilidades de enteros con redondeo AL ALZA (minimo 1 Wh / 1 centimo si > 0) ---

    public static int dividirAlza(int numerador, int denominador) {
        if (numerador <= 0 || denominador <= 0) {
            return 0;
        }
        return (numerador + denominador - 1) / denominador;
    }

    public static long dividirAlzaLong(long numerador, long denominador) {
        if (numerador <= 0L || denominador <= 0L) {
            return 0L;
        }
        return (numerador + denominador - 1L) / denominador;
    }

    public static int porcentajeAlza(int valor, int porcentaje) {
        if (valor <= 0 || porcentaje <= 0) {
            return 0;
        }
        return dividirAlza(valor * porcentaje, 100);
    }

    /**
     * Convierte (cantidadWh * precioCentKwh / 1000) a centimos enteros redondeando al alza.
     * Si el resultado real es mayor que 0 y menor que 1 centimo, devuelve 1 centimo.
     */
    public static long calcularCentimosAlza(int cantidadWh, int precioCentKwh) {
        if (cantidadWh <= 0 || precioCentKwh <= 0) {
            return 0L;
        }
        return dividirAlzaLong((long) cantidadWh * (long) precioCentKwh, 1000L);
    }

    public static String formatearCentimosAEuros(long centimos) {
        return String.format(Locale.US, "%.2f", centimos / 100.0);
    }

    /**
     * Escala la potencia del permutador segun la Seccion 4.5:
     * 50 viv -> 150 kW | 100 viv -> 280 kW | 200 viv -> 500 kW
     */
    private static int calcularPotenciaPermutador(int n) {
        if (n <= 50) {
            return 3 * n;
        }
        if (n <= 100) {
            return 150 + dividirAlza((n - 50) * 26, 10);
        }
        return 280 + dividirAlza((n - 100) * 22, 10);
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

    private static String leerTexto(Properties p, String propJvm, String claveArchivo, String defecto) {
        if (propJvm != null) {
            String valJvm = System.getProperty(propJvm);
            if (valJvm != null) {
                return valJvm.trim();
            }
        }
        return p.getProperty(claveArchivo, defecto).trim();
    }

    private static int leerInt(Properties p, String propJvm, String claveArchivo, int defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, String.valueOf(defecto));
        if (txt.isEmpty()) {
            return defecto;
        }
        return Integer.parseInt(txt);
    }

    private static long leerLong(Properties p, String propJvm, String claveArchivo, long defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, String.valueOf(defecto));
        if (txt.isEmpty()) {
            return defecto;
        }
        return Long.parseLong(txt);
    }

    private static boolean leerBool(Properties p, String propJvm, String claveArchivo, boolean defecto) {
        String txt = leerTexto(p, propJvm, claveArchivo, String.valueOf(defecto));
        if (txt.isEmpty()) {
            return defecto;
        }
        return Boolean.parseBoolean(txt);
    }
}