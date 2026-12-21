package comunidad;

import cartago.Artifact;
import cartago.OPERATION;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Artefacto RecolectorMetricas:
 *  1. Calcula metricas (energia, eficiencia, autosuficiencia, ahorro en centimos, Gini, ACL).
 *  2. Escribe el log completo de acciones de los agentes en log/.
 *  3. Exporta los CSVs para el analisis estadistico del Capitulo 6.
 *  4. Expone un servidor HTTP opcional en localhost para visor.html (si falta, no da errores).
 */
public class RecolectorMetricas extends Artifact {

    private static final int MAX_EVENTOS_WEB = 80;

    // --- Metricas globales ---
    private long energiaP2PTotalWh = 0L;
    private long energiaCasableMaxWh = 0L;
    private long consumoTotalWh = 0L;
    private long generacionTotalWh = 0L;

    private long gastoTotalCent = 0L;
    private long ingresoTotalCent = 0L;
    private long ahorroTotalCent = 0L;
    private long ahorroVendCent = 0L;
    private long ahorroCompCent = 0L;

    private long totalMensajesACL = 0L;
    private long totalBytesACL = 0L;
    private int totalAcuerdosOk = 0;
    private int totalRechazos = 0;
    private final Map<String, Integer> rechazosPorMotivo = new HashMap<String, Integer>();

    private long sumaTiemposMs = 0L;
    private int maxTiempoMs = 0;
    private int intervalosCerrados = 0;

    // --- Datos por vivienda (1..N) ---
    private String[] perfilPorViv;
    private int[] plantaPorViv;
    private int[] panelesPorViv;
    private boolean[] tieneBatPorViv;
    private int[] capBatPorVivWh;
    private int[] socPorVivWh;
    private boolean[] batAveriadaPorViv;

    private int[] genIntervaloVivWh;
    private int[] demIntervaloVivWh;
    private int[] balIntervaloVivWh;
    private int[] p2pEntraVivWh;
    private int[] p2pSaleVivWh;
    private String[] alertaViv;

    private long[] consumoPorVivWh;
    private long[] generacionPorVivWh;
    private long[] gastoPorVivCent;
    private long[] ingresoPorVivCent;
    private long[] ahorroPorVivCent;

    // --- Acumulados del intervalo actual ---
    private int p2pIntervaloWh = 0;
    private int casableIntervaloWh = 0;
    private int consumoIntervaloWh = 0;
    private long gastoIntervaloCent = 0L;
    private long ingresoIntervaloCent = 0L;
    private long ahorroIntervaloCent = 0L;
    private int mensajesIntervalo = 0;
    private int rechazosIntervalo = 0;

    // --- Estado para el visor web (protegido por lockWeb) ---
    private final Object lockWeb = new Object();
    private int intervaloVista = 0;
    private String faseVista = "INICIO";
    private String climaVista = "NOCHE";
    private boolean solarAveriadaVista = false;
    private boolean permAveriadoVista = false;
    private int balanceComVistaWh = 0;
    private int flujoPermVistaWh = 0;
    private boolean simulacionTerminada = false;

    private boolean pausado = false;
    private int pausaMsActual = 0;
    private boolean cerrarSolicitado = false;
    private final List<String> eventosWeb = new ArrayList<String>();

    private HttpServer servidorWeb = null;
    private boolean webActiva = false;

    private final StringBuilder bufferCsv = new StringBuilder();
    private PrintWriter logWriter;

    void init() {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        pausaMsActual = ConfigSimulacion.PAUSA_INTERVALO_MS;

        perfilPorViv = new String[n + 1];
        plantaPorViv = new int[n + 1];
        panelesPorViv = new int[n + 1];
        tieneBatPorViv = new boolean[n + 1];
        capBatPorVivWh = new int[n + 1];
        socPorVivWh = new int[n + 1];
        batAveriadaPorViv = new boolean[n + 1];

        genIntervaloVivWh = new int[n + 1];
        demIntervaloVivWh = new int[n + 1];
        balIntervaloVivWh = new int[n + 1];
        p2pEntraVivWh = new int[n + 1];
        p2pSaleVivWh = new int[n + 1];
        alertaViv = new String[n + 1];

        consumoPorVivWh = new long[n + 1];
        generacionPorVivWh = new long[n + 1];
        gastoPorVivCent = new long[n + 1];
        ingresoPorVivCent = new long[n + 1];
        ahorroPorVivCent = new long[n + 1];

        for (int i = 1; i <= n; i++) {
            perfilPorViv[i] = "?";
            alertaViv[i] = "";
        }

        bufferCsv.append("intervalo,hora,mecanismo,semilla,n_viviendas,consumo_wh,casable_max_wh,")
                 .append("energia_p2p_wh,gasto_eur,ingreso_eur,ahorro_eur,mensajes_acl,")
                 .append("rechazos,gini_acumulado,tiempo_ms\n");

        abrirArchivoLog();
        iniciarServidorWebOpcional();
    }

    // =========================================================================
    // OPERACIONES INVOCADAS POR LOS AGENTES
    // =========================================================================

    @OPERATION
    public void registrarVivienda(int idVivienda, String perfil, int planta, int paneles,
                                  boolean tieneBat, int capBatWh, int socInicialWh) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                perfilPorViv[idVivienda] = perfil;
                plantaPorViv[idVivienda] = planta;
                panelesPorViv[idVivienda] = paneles;
                tieneBatPorViv[idVivienda] = tieneBat;
                capBatPorVivWh[idVivienda] = capBatWh;
                socPorVivWh[idVivienda] = socInicialWh;
                batAveriadaPorViv[idVivienda] = false;
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("[INIT] vivienda_" + idVivienda + " | perfil=" + perfil
                    + " | planta=" + planta + " | paneles=" + paneles
                    + " | bateria=" + (tieneBat ? (socInicialWh + "/" + capBatWh + " Wh") : "NO"));
        }
    }

    @OPERATION
    public void actualizarEstadoGlobal(int intervalo, String fase, String clima,
                                       boolean solarAv, boolean permAv, int bComWh, int flujoPermWh) {
        synchronized (lockWeb) {
            intervaloVista = intervalo;
            faseVista = fase;
            climaVista = clima;
            solarAveriadaVista = solarAv;
            permAveriadoVista = permAv;
            balanceComVistaWh = bComWh;
            flujoPermVistaWh = flujoPermWh;
        }
    }

    @OPERATION
    public void iniciarNuevoIntervaloVista(int intervalo, String clima, boolean solarAv, boolean permAv) {
        synchronized (lockWeb) {
            intervaloVista = intervalo;
            faseVista = "INICIO";
            climaVista = clima;
            solarAveriadaVista = solarAv;
            permAveriadoVista = permAv;
            flujoPermVistaWh = 0;
            for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
                alertaViv[i] = "";
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("--------------------------------------------------------------------------");
            escribirLog("[PERIODO t=" + intervalo + " (" + ConfigSimulacion.formatearHora(intervalo)
                    + ")] Clima=" + clima + " | SolarAv=" + solarAv + " | PermAv=" + permAv);
        }
    }

    @OPERATION
    public void actualizarFase(int intervalo, String fase) {
        synchronized (lockWeb) {
            intervaloVista = intervalo;
            faseVista = fase;
        }
    }

    @OPERATION
    public void actualizarFlujoPermutador(int flujoPermWh) {
        synchronized (lockWeb) {
            flujoPermVistaWh = flujoPermWh;
        }
    }

    @OPERATION
    public void actualizarBateria(int idVivienda, int socWh, boolean averiada) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                socPorVivWh[idVivienda] = socWh;
                batAveriadaPorViv[idVivienda] = averiada;
                if (averiada) {
                    alertaViv[idVivienda] = "AVERIA BAT";
                }
            }
        }
    }

    @OPERATION
    public void marcarAlertaVivienda(int idVivienda, String textoAlerta) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                alertaViv[idVivienda] = textoAlerta;
            }
        }
    }

    @OPERATION
    public void registrarEnergiaIntervalo(int idVivienda, int genWh, int demWh, int balWh) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                genIntervaloVivWh[idVivienda] = genWh;
                demIntervaloVivWh[idVivienda] = demWh;
                balIntervaloVivWh[idVivienda] = balWh;
                generacionPorVivWh[idVivienda] += genWh;
                consumoPorVivWh[idVivienda] += demWh;
                generacionTotalWh += genWh;
                consumoTotalWh += demWh;
                consumoIntervaloWh += demWh;
            }
        }
    }

    @OPERATION
    public void registrarCasableMaximo(int maxCasableWh, int bComWh) {
        synchronized (lockWeb) {
            casableIntervaloWh = maxCasableWh;
            energiaCasableMaxWh += maxCasableWh;
            balanceComVistaWh = bComWh;
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("[FASE 2] B_com=" + bComWh + " Wh | MaxCasable=" + maxCasableWh + " Wh");
        }
    }

    @OPERATION
    public void registrarTransaccion(int idVendedor, int idComprador, int qWh, int precioCent) {
        long importeCent = ConfigSimulacion.calcularCentimosAlza(qWh, precioCent);
        int diffVend = precioCent - ConfigSimulacion.PRECIO_RED_VENTA_CENT;
        int diffComp = ConfigSimulacion.PRECIO_RED_COMPRA_CENT - precioCent;
        long uVend = (diffVend > 0) ? ConfigSimulacion.calcularCentimosAlza(qWh, diffVend) : 0L;
        long uComp = (diffComp > 0) ? ConfigSimulacion.calcularCentimosAlza(qWh, diffComp) : 0L;
        long uTotal = uVend + uComp;

        synchronized (lockWeb) {
            energiaP2PTotalWh += qWh;
            ahorroTotalCent += uTotal;
            ahorroVendCent += uVend;
            ahorroCompCent += uComp;
            gastoTotalCent += importeCent;
            ingresoTotalCent += importeCent;
            totalAcuerdosOk++;

            p2pIntervaloWh += qWh;
            ahorroIntervaloCent += uTotal;
            gastoIntervaloCent += importeCent;
            ingresoIntervaloCent += importeCent;

            p2pSaleVivWh[idVendedor] += qWh;
            p2pEntraVivWh[idComprador] += qWh;

            ingresoPorVivCent[idVendedor] += importeCent;
            gastoPorVivCent[idComprador] += importeCent;
            ahorroPorVivCent[idVendedor] += uVend;
            ahorroPorVivCent[idComprador] += uComp;
        }

        String linea = "[P2P] V=vivienda_" + idVendedor + " -> C=vivienda_" + idComprador
                + " | q=" + qWh + " Wh | p=" + precioCent + " cent/kWh"
                + " | importe=" + importeCent + " cent (ahorro V=" + uVend + ", C=" + uComp + ")";
        escribirLog(linea);
        anadirEventoWeb(linea);
    }

    @OPERATION
    public void registrarRechazo(int idVendedor, int idComprador, int qWh, String motivo) {
        synchronized (lockWeb) {
            totalRechazos++;
            rechazosIntervalo++;
            rechazosPorMotivo.put(motivo, rechazosPorMotivo.getOrDefault(motivo, 0) + 1);
            if ("FUSIBLE_GG_VENDEDOR".equals(motivo)) {
                alertaViv[idVendedor] = "FUSIBLE gG";
            } else if ("FUSIBLE_GG_COMPRADOR".equals(motivo)) {
                alertaViv[idComprador] = "FUSIBLE gG";
            } else if ("AVERIA_BATERIA_VENDEDOR".equals(motivo)) {
                alertaViv[idVendedor] = "AVERIA BAT";
            }
        }

        String linea = "[RECHAZO] V=vivienda_" + idVendedor + " -> C=vivienda_" + idComprador
                + " | q=" + qWh + " Wh | motivo=" + motivo + " (cobro=0)";
        escribirLog(linea);
        anadirEventoWeb(linea);
    }

    @OPERATION
    public void registrarLiquidacionRed(int idVivienda, int saldoWh, int importeCent) {
        synchronized (lockWeb) {
            if (importeCent > 0) {
                ingresoPorVivCent[idVivienda] += importeCent;
                ingresoTotalCent += importeCent;
                ingresoIntervaloCent += importeCent;
            } else if (importeCent < 0) {
                long gasto = -((long) importeCent);
                gastoPorVivCent[idVivienda] += gasto;
                gastoTotalCent += gasto;
                gastoIntervaloCent += gasto;
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO && saldoWh != 0) {
            String tipo = (saldoWh > 0) ? "VERTIDO" : "COMPRA_RED";
            escribirLog("[FASE 4] vivienda_" + idVivienda + " | " + tipo
                    + " | saldo=" + saldoWh + " Wh | importe=" + importeCent + " cent");
        }
    }

    @OPERATION
    public void registrarMensajeACL(int bytesReales) {
        synchronized (lockWeb) {
            totalMensajesACL++;
            if (bytesReales > 0) {
                totalBytesACL += bytesReales;
            }
            mensajesIntervalo++;
        }
    }

    /** Evento importante: va al log en disco y al panel de eventos de la web. */
    @OPERATION
    public void registrarEventoLog(String texto) {
        escribirLog(texto);
        anadirEventoWeb(texto);
    }

    /** Detalle fino de cada agente: solo se escribe al fichero .log si log_detallado=true. */
    @OPERATION
    public void registrarDetalleLog(String texto) {
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog(texto);
        }
    }

    @OPERATION
    public void cerrarIntervalo(int intervalo, int duracionMs) {
        double gini;
        synchronized (lockWeb) {
            gini = calcularGiniSinLock();
            sumaTiemposMs += duracionMs;
            if (duracionMs > maxTiempoMs) {
                maxTiempoMs = duracionMs;
            }
            intervalosCerrados++;

            bufferCsv.append(String.format(Locale.US,
                    "%d,%s,%s,%d,%d,%d,%d,%d,%.2f,%.2f,%.2f,%d,%d,%.4f,%d\n",
                    intervalo,
                    ConfigSimulacion.formatearHora(intervalo),
                    ConfigSimulacion.MECANISMO_ACTIVO,
                    ConfigSimulacion.SEMILLA_ALEATORIA,
                    ConfigSimulacion.NUM_VIVIENDAS,
                    consumoIntervaloWh,
                    casableIntervaloWh,
                    p2pIntervaloWh,
                    gastoIntervaloCent / 100.0,
                    ingresoIntervaloCent / 100.0,
                    ahorroIntervaloCent / 100.0,
                    mensajesIntervalo,
                    rechazosIntervalo,
                    gini,
                    duracionMs));

            p2pIntervaloWh = 0;
            casableIntervaloWh = 0;
            consumoIntervaloWh = 0;
            gastoIntervaloCent = 0L;
            ingresoIntervaloCent = 0L;
            ahorroIntervaloCent = 0L;
            mensajesIntervalo = 0;
            rechazosIntervalo = 0;
        }
    }

    @OPERATION
    public void esperarPausaWeb() {
        while (true) {
            boolean estaPausado;
            boolean cerrar;
            synchronized (lockWeb) {
                estaPausado = pausado;
                cerrar = cerrarSolicitado;
            }
            if (!estaPausado || cerrar) {
                break;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        int pausa;
        synchronized (lockWeb) {
            pausa = pausaMsActual;
        }
        if (pausa > 0) {
            try {
                Thread.sleep(pausa);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @OPERATION
    public void finalizarYExportar(int compradaRedWh, int vertidaRedWh) {
        double gini;
        double eficienciaPct;
        double autosufPct;
        double pctVend;
        double pctComp;
        double tiempoMedioMs;
        double ahorroEur;
        double gastoEur;
        double ingresoEur;
        double netoEur;
        double[] mediaPerfil = new double[4];
        int[] cuentaPerfil = new int[4];
        String[] letras = { "A", "B", "C", "D" };

        synchronized (lockWeb) {
            simulacionTerminada = true;
            faseVista = "FIN_SIMULACION";

            gini = calcularGiniSinLock();
            eficienciaPct = (energiaCasableMaxWh > 0)
                    ? (energiaP2PTotalWh * 100.0) / energiaCasableMaxWh : 0.0;
            autosufPct = (consumoTotalWh > 0)
                    ? (1.0 - ((double) compradaRedWh / (double) consumoTotalWh)) * 100.0 : 0.0;
            pctVend = (ahorroTotalCent > 0)
                    ? (ahorroVendCent * 100.0) / ahorroTotalCent : 0.0;
            pctComp = (ahorroTotalCent > 0)
                    ? (ahorroCompCent * 100.0) / ahorroTotalCent : 0.0;
            tiempoMedioMs = (intervalosCerrados > 0)
                    ? (double) sumaTiemposMs / (double) intervalosCerrados : 0.0;

            ahorroEur = ahorroTotalCent / 100.0;
            gastoEur = gastoTotalCent / 100.0;
            ingresoEur = ingresoTotalCent / 100.0;
            netoEur = ingresoEur - gastoEur;

            for (int p = 0; p < 4; p++) {
                long sumaP = 0L;
                int cntP = 0;
                for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
                    if (letras[p].equals(perfilPorViv[i])) {
                        sumaP += ahorroPorVivCent[i];
                        cntP++;
                    }
                }
                cuentaPerfil[p] = cntP;
                mediaPerfil[p] = (cntP > 0) ? (sumaP / 100.0) / cntP : 0.0;
            }
        }

        log("==========================================================================");
        log("RESUMEN FINAL - MECANISMO: " + ConfigSimulacion.MECANISMO_ACTIVO
                + " | N=" + ConfigSimulacion.NUM_VIVIENDAS + " | Semilla=" + ConfigSimulacion.SEMILLA_ALEATORIA);
        log("==========================================================================");
        log(String.format(Locale.US, "Generacion solar total        : %.3f kWh (%d Wh)", generacionTotalWh / 1000.0, generacionTotalWh));
        log(String.format(Locale.US, "Consumo total comunidad       : %.3f kWh (%d Wh)", consumoTotalWh / 1000.0, consumoTotalWh));
        log(String.format(Locale.US, "Energia maxima casable        : %.3f kWh (%d Wh)", energiaCasableMaxWh / 1000.0, energiaCasableMaxWh));
        log(String.format(Locale.US, "Energia intercambiada P2P     : %.3f kWh (Eficiencia: %.2f %%)", energiaP2PTotalWh / 1000.0, eficienciaPct));
        log(String.format(Locale.US, "Compra red / Vertido red      : %.3f kWh / %.3f kWh", compradaRedWh / 1000.0, vertidaRedWh / 1000.0));
        log(String.format(Locale.US, "Autosuficiencia comunitaria   : %.2f %%", autosufPct));
        log(String.format(Locale.US, "Gasto / Ingreso / Neto        : %.2f / %.2f / %+.2f EUR", gastoEur, ingresoEur, netoEur));
        log(String.format(Locale.US, "Ahorro total frente a red     : %.2f EUR (Vend %.1f%% / Comp %.1f%%)", ahorroEur, pctVend, pctComp));
        log(String.format(Locale.US, "Indice de Gini (ahorros)      : %.4f", gini));
        log(String.format(Locale.US, "Acuerdos OK / Rechazos        : %d / %d %s", totalAcuerdosOk, totalRechazos, rechazosPorMotivo.toString()));
        log(String.format(Locale.US, "Mensajes ACL                  : %d (%d bytes)", totalMensajesACL, totalBytesACL));
        log(String.format(Locale.US, "Tiempo por intervalo (15 min) : media %.2f ms | max %d ms", tiempoMedioMs, maxTiempoMs));
        for (int p = 0; p < 4; p++) {
            log(String.format(Locale.US, "  Perfil %s (%d viv): Media = %.3f EUR/viv", letras[p], cuentaPerfil[p], mediaPerfil[p]));
        }
        log("==========================================================================");

        exportarCsvIntervalos();
        exportarResumenComparativo(
                eficienciaPct, autosufPct, compradaRedWh, vertidaRedWh,
                ahorroEur, netoEur, gini, pctVend, pctComp, tiempoMedioMs, mediaPerfil);

        escribirLog("FIN SIMULACION. Resumen guardado en " + ConfigSimulacion.RUTA_CSV_RESUMEN);
        if (logWriter != null) {
            logWriter.close();
        }
        anadirEventoWeb("=== SIMULACION TERMINADA | Ahorro: " + String.format(Locale.US, "%.2f", ahorroEur) + " EUR ===");
    }

    /**
     * Si el visor web esta activo y no estamos en lote automatico, mantiene localhost abierto
     * hasta que el usuario pulse 'Cerrar' en la web o Ctrl+C en consola.
     */
    @OPERATION
    public void esperarCierreWeb() {
        if (!webActiva || ConfigSimulacion.SALIR_AL_FINALIZAR) {
            detenerServidorWeb();
            return;
        }
        log("[WEB] Visor activo en http://localhost:" + ConfigSimulacion.PUERTO_WEB
                + " (pulsa 'Cerrar simulacion' en la web o Ctrl+C en consola).");
        while (true) {
            boolean cerrar;
            synchronized (lockWeb) {
                cerrar = cerrarSolicitado;
            }
            if (cerrar) {
                break;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        detenerServidorWeb();
    }

    // =========================================================================
    // LOG EN DISCO Y EXPORTACION CSV
    // =========================================================================

    private void abrirArchivoLog() {
        try {
            File f = new File(ConfigSimulacion.RUTA_LOG);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            logWriter = new PrintWriter(new FileWriter(f));
            escribirLog("INICIO SIMULACION | mecanismo=" + ConfigSimulacion.MECANISMO_ACTIVO
                    + " | N=" + ConfigSimulacion.NUM_VIVIENDAS
                    + " | semilla=" + ConfigSimulacion.SEMILLA_ALEATORIA
                    + " | precios=[" + ConfigSimulacion.PRECIO_RED_VENTA_CENT
                    + "," + ConfigSimulacion.PRECIO_RED_COMPRA_CENT + "] cent/kWh");
        } catch (IOException e) {
            System.err.println("[METRICAS] No se pudo abrir el archivo de log: " + e.getMessage());
        }
    }

    private synchronized void escribirLog(String linea) {
        if (logWriter != null) {
            logWriter.println(linea);
            logWriter.flush();
        }
    }

    private void anadirEventoWeb(String linea) {
        synchronized (lockWeb) {
            eventosWeb.add(linea);
            while (eventosWeb.size() > MAX_EVENTOS_WEB) {
                eventosWeb.remove(0);
            }
        }
    }

    private void exportarCsvIntervalos() {
        File archivo = new File(ConfigSimulacion.RUTA_CSV_INTERVALOS);
        if (archivo.getParentFile() != null) {
            archivo.getParentFile().mkdirs();
        }
        try {
            PrintWriter pw = new PrintWriter(new FileWriter(archivo));
            pw.print(bufferCsv.toString());
            pw.close();
            log("[METRICAS] CSV por intervalos: " + archivo.getPath());
        } catch (IOException e) {
            log("[ERROR] No se pudo escribir CSV: " + e.getMessage());
        }
    }

    private void exportarResumenComparativo(
            double eficienciaPct, double autosufPct, int compradaRedWh, int vertidaRedWh,
            double ahorroEur, double netoEur, double gini, double pctVend, double pctComp,
            double tiempoMedioMs, double[] mediaPerfil) {
        File comp = new File(ConfigSimulacion.RUTA_CSV_RESUMEN);
        if (comp.getParentFile() != null) {
            comp.getParentFile().mkdirs();
        }
        boolean existe = comp.exists();
        try {
            PrintWriter pw = new PrintWriter(new FileWriter(comp, true));
            if (!existe) {
                pw.println("mecanismo,n_viviendas,semilla,energia_p2p_wh,eficiencia_pct,autosuficiencia_pct,"
                        + "compra_red_wh,vertido_red_wh,ahorro_total_eur,beneficio_neto_eur,gini,"
                        + "pct_vendedores,pct_compradores,acuerdos_ok,rechazos,mensajes_acl,bytes_acl,"
                        + "tiempo_medio_ms,ahorro_medio_A,ahorro_medio_B,ahorro_medio_C,ahorro_medio_D");
            }
            pw.printf(Locale.US,
                    "%s,%d,%d,%d,%.2f,%.2f,%d,%d,%.2f,%.2f,%.4f,%.2f,%.2f,%d,%d,%d,%d,%.2f,%.3f,%.3f,%.3f,%.3f%n",
                    ConfigSimulacion.MECANISMO_ACTIVO,
                    ConfigSimulacion.NUM_VIVIENDAS,
                    ConfigSimulacion.SEMILLA_ALEATORIA,
                    energiaP2PTotalWh,
                    eficienciaPct,
                    autosufPct,
                    compradaRedWh,
                    vertidaRedWh,
                    ahorroEur,
                    netoEur,
                    gini,
                    pctVend,
                    pctComp,
                    totalAcuerdosOk,
                    totalRechazos,
                    totalMensajesACL,
                    totalBytesACL,
                    tiempoMedioMs,
                    mediaPerfil[0], mediaPerfil[1], mediaPerfil[2], mediaPerfil[3]);
            pw.close();
            log("[METRICAS] Fila anadida a: " + comp.getPath());
        } catch (IOException e) {
            log("[ERROR] No se pudo escribir resumen_comparativo.csv: " + e.getMessage());
        }
    }

    private double calcularGiniSinLock() {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        double[] valores = new double[n];
        double suma = 0.0;
        for (int i = 0; i < n; i++) {
            double v = Math.max(0.0, (double) ahorroPorVivCent[i + 1]);
            valores[i] = v;
            suma += v;
        }
        if (suma <= 0.0000001) {
            return 0.0;
        }
        Arrays.sort(valores);
        double num = 0.0;
        for (int i = 0; i < n; i++) {
            num += (2.0 * (i + 1) - n - 1.0) * valores[i];
        }
        return num / (n * suma);
    }

    // =========================================================================
    // SERVIDOR HTTP OPCIONAL EN LOCALHOST PARA visor.html (SIN LIBRERIAS EXTRA)
    // =========================================================================

    private void iniciarServidorWebOpcional() {
        if (!ConfigSimulacion.MOSTRAR_WEB) {
            return;
        }
        final File archivoHtml = new File("visor.html");
        if (!archivoHtml.isFile()) {
            log("[WEB] visor.html no encontrado. La simulacion sigue solo por consola sin errores.");
            return;
        }

        try {
            servidorWeb = HttpServer.create(new InetSocketAddress("127.0.0.1", ConfigSimulacion.PUERTO_WEB), 0);

            // 1. Servir visor.html
            servidorWeb.createContext("/", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    if (!archivoHtml.isFile()) {
                        enviarRespuesta(ex, 404, "text/plain; charset=utf-8", "visor.html no encontrado");
                        return;
                    }
                    byte[] datos = Files.readAllBytes(archivoHtml.toPath());
                    ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                    ex.sendResponseHeaders(200, datos.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(datos);
                    os.close();
                }
            });

            // 2. Estado en JSON para refrescar el edificio
            servidorWeb.createContext("/estado", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    String json = construirJsonEstado();
                    enviarRespuesta(ex, 200, "application/json; charset=utf-8", json);
                }
            });

            // 3. Alternar pausa
            servidorWeb.createContext("/pausa", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    boolean nuevoEstado;
                    synchronized (lockWeb) {
                        pausado = !pausado;
                        nuevoEstado = pausado;
                    }
                    enviarRespuesta(ex, 200, "text/plain; charset=utf-8", String.valueOf(nuevoEstado));
                }
            });

            // 4. Cambiar velocidad (?ms=150)
            servidorWeb.createContext("/velocidad", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    String query = ex.getRequestURI().getQuery();
                    if (query != null && query.startsWith("ms=")) {
                        try {
                            int ms = Integer.parseInt(query.substring(3));
                            if (ms < 0) { ms = 0; }
                            if (ms > 3000) { ms = 3000; }
                            synchronized (lockWeb) {
                                pausaMsActual = ms;
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    enviarRespuesta(ex, 200, "text/plain; charset=utf-8", "OK");
                }
            });

            // 5. Cerrar simulacion desde boton web
            servidorWeb.createContext("/cerrar", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    synchronized (lockWeb) {
                        pausado = false;
                        cerrarSolicitado = true;
                    }
                    enviarRespuesta(ex, 200, "text/plain; charset=utf-8", "CERRANDO");
                }
            });

            servidorWeb.setExecutor(null);
            servidorWeb.start();
            webActiva = true;
            log("[WEB] Visor disponible en: http://localhost:" + ConfigSimulacion.PUERTO_WEB);
        } catch (IOException e) {
            log("[WEB] No se pudo abrir el puerto " + ConfigSimulacion.PUERTO_WEB
                    + " (" + e.getMessage() + "). La simulacion sigue por consola.");
            webActiva = false;
        }
    }

    private void detenerServidorWeb() {
        if (servidorWeb != null) {
            servidorWeb.stop(0);
            servidorWeb = null;
            webActiva = false;
        }
    }

    private void enviarRespuesta(HttpExchange ex, int codigo, String tipo, String texto) throws IOException {
        byte[] bytes = texto.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", tipo);
        ex.sendResponseHeaders(codigo, bytes.length);
        OutputStream os = ex.getResponseBody();
        os.write(bytes);
        os.close();
    }

    private String construirJsonEstado() {
        StringBuilder sb = new StringBuilder();
        synchronized (lockWeb) {
            double gini = calcularGiniSinLock();
            int n = ConfigSimulacion.NUM_VIVIENDAS;

            sb.append("{");
            sb.append("\"mecanismo\":\"").append(escaparJson(ConfigSimulacion.MECANISMO_ACTIVO)).append("\",");
            sb.append("\"semilla\":").append(ConfigSimulacion.SEMILLA_ALEATORIA).append(",");
            sb.append("\"numViviendas\":").append(n).append(",");
            sb.append("\"viviendasPorPlanta\":").append(ConfigSimulacion.VIVIENDAS_POR_PLANTA).append(",");
            sb.append("\"numPlantas\":").append(ConfigSimulacion.NUM_PLANTAS).append(",");
            sb.append("\"totalIntervalos\":").append(ConfigSimulacion.TOTAL_INTERVALOS).append(",");
            sb.append("\"intervalo\":").append(intervaloVista).append(",");
            sb.append("\"hora\":\"").append(ConfigSimulacion.formatearHora(intervaloVista)).append("\",");
            sb.append("\"fase\":\"").append(escaparJson(faseVista)).append("\",");
            sb.append("\"clima\":\"").append(escaparJson(climaVista)).append("\",");
            sb.append("\"solarAveriada\":").append(solarAveriadaVista).append(",");
            sb.append("\"permutadorAveriado\":").append(permAveriadoVista).append(",");
            sb.append("\"balanceComWh\":").append(balanceComVistaWh).append(",");
            sb.append("\"flujoPermWh\":").append(flujoPermVistaWh).append(",");
            sb.append("\"eMaxWh\":").append(ConfigSimulacion.E_MAX_INTERVALO_WH).append(",");
            sb.append("\"p2pTotalWh\":").append(energiaP2PTotalWh).append(",");
            sb.append("\"ahorroTotalCent\":").append(ahorroTotalCent).append(",");
            sb.append("\"mensajesAcl\":").append(totalMensajesACL).append(",");
            sb.append("\"rechazos\":").append(totalRechazos).append(",");
            sb.append("\"gini\":").append(String.format(Locale.US, "%.4f", gini)).append(",");
            sb.append("\"pausado\":").append(pausado).append(",");
            sb.append("\"pausaMs\":").append(pausaMsActual).append(",");
            sb.append("\"terminada\":").append(simulacionTerminada).append(",");

            sb.append("\"viviendas\":[");
            for (int i = 1; i <= n; i++) {
                if (i > 1) {
                    sb.append(",");
                }
                sb.append("{");
                sb.append("\"id\":").append(i).append(",");
                sb.append("\"perfil\":\"").append(escaparJson(perfilPorViv[i])).append("\",");
                sb.append("\"planta\":").append(plantaPorViv[i]).append(",");
                sb.append("\"paneles\":").append(panelesPorViv[i]).append(",");
                sb.append("\"tieneBat\":").append(tieneBatPorViv[i]).append(",");
                sb.append("\"capBatWh\":").append(capBatPorVivWh[i]).append(",");
                sb.append("\"socWh\":").append(socPorVivWh[i]).append(",");
                sb.append("\"batAveriada\":").append(batAveriadaPorViv[i]).append(",");
                sb.append("\"genWh\":").append(genIntervaloVivWh[i]).append(",");
                sb.append("\"demWh\":").append(demIntervaloVivWh[i]).append(",");
                sb.append("\"balWh\":").append(balIntervaloVivWh[i]).append(",");
                sb.append("\"p2pEntraWh\":").append(p2pEntraVivWh[i]).append(",");
                sb.append("\"p2pSaleWh\":").append(p2pSaleVivWh[i]).append(",");
                sb.append("\"gastoCent\":").append(gastoPorVivCent[i]).append(",");
                sb.append("\"ingresoCent\":").append(ingresoPorVivCent[i]).append(",");
                sb.append("\"ahorroCent\":").append(ahorroPorVivCent[i]).append(",");
                sb.append("\"alerta\":\"").append(escaparJson(alertaViv[i])).append("\"");
                sb.append("}");
            }
            sb.append("],");

            sb.append("\"eventos\":[");
            for (int i = 0; i < eventosWeb.size(); i++) {
                if (i > 0) {
                    sb.append(",");
                }
                sb.append("\"").append(escaparJson(eventosWeb.get(i))).append("\"");
            }
            sb.append("]}");
        }
        return sb.toString();
    }

    private String escaparJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                out.append("\\\\");
            } else if (c == '\"') {
                out.append("\\\"");
            } else if (c == '\n') {
                out.append("\\n");
            } else if (c == '\r') {
                out.append("");
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}