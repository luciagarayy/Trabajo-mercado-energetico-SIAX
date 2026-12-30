package comunidad;

import cartago.Artifact;
import cartago.OPERATION;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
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
 * Artefacto RecolectorMetricas (Version 6):
 *  1. Calcula metricas con BigDecimal exacto (kWh 4 dec., EUR 5 dec., Gini, ACL en chars).
 *  2. Escribe el log completo de acciones de los agentes en log/ (UTF-8, sin notacion cientifica).
 *  3. Exporta los CSVs para el analisis estadistico del Capitulo 6.
 *  4. Expone un servidor HTTP opcional en localhost para visor.html (si falta, no da errores).
 */
public class RecolectorMetricas extends Artifact {

    private static final int MAX_EVENTOS_WEB = 80;

    // --- Metricas globales ---
    private BigDecimal energiaP2PTotalKwh = zeroKwh();
    private BigDecimal energiaCasableMaxKwh = zeroKwh();
    private BigDecimal consumoTotalKwh = zeroKwh();
    private BigDecimal generacionTotalKwh = zeroKwh();

    private BigDecimal gastoTotalEur = zeroEur();
    private BigDecimal ingresoTotalEur = zeroEur();
    private BigDecimal ahorroTotalEur = zeroEur();
    private BigDecimal importeP2PEur = zeroEur();
    private BigDecimal ahorroVendEur = zeroEur();
    private BigDecimal ahorroCompEur = zeroEur();

    private long totalMensajesACL = 0L;
    private long totalCharsACL = 0L;
    private int totalAcuerdosOk = 0;
    private int totalRechazos = 0;
    private int totalAvisosBarrera = 0;
    private final Map<String, Integer> rechazosPorMotivo = new HashMap<String, Integer>();

    /** Diferencia maxima (kWh) admitida al comprobar que las cuentas de energia cuadran. */
    private static final BigDecimal TOLERANCIA_BALANCE_KWH = new BigDecimal("0.001");

    private long sumaTiemposMs = 0L;
    private int maxTiempoMs = 0;
    private int intervalosCerrados = 0;
    private int admitidas, cortes, parciales;
    private volatile String estadoEjecucion = "EN_CURSO";
    private String rutaResumen = ConfigSimulacion.RUTA_CSV_RESUMEN;
    private boolean enPausa, paso;
    private BigDecimal errorWeb;
    private final ReferenciaSinMercado referencia = new ReferenciaSinMercado(ConfigSimulacion.NUM_VIVIENDAS);
    private boolean lecturaInvalida;
    private int timeoutsBilaterales;
    private int usosPlanB;

    // --- Datos por vivienda (1..N) ---
    private String[] perfilPorViv;
    private int[] plantaPorViv;
    private int[] panelesPorViv;
    private boolean[] tieneBatPorViv;
    private int[] nochePct;
    private double[] reservaPropiaKwh; // politica ESTIMADA, solo para el visor
    private double[] capBatPorVivKwh;
    private double[] socPorVivKwh;
    private boolean[] batAveriadaPorViv;

    private double[] genIntervaloVivKwh;
    private double[] demIntervaloVivKwh;
    private double[] balIntervaloVivKwh;
    private BigDecimal[] p2pEntraVivKwh;
    private BigDecimal[] p2pSaleVivKwh;
    private String[] alertaViv;

    private BigDecimal[] consumoPorVivKwh;
    private BigDecimal[] generacionPorVivKwh;
    private BigDecimal[] compraRedPorVivKwh;
    private BigDecimal[] vertidoPorVivKwh;
    private BigDecimal[] gastoPorVivEur;
    private BigDecimal[] ingresoPorVivEur;
    private BigDecimal[] ahorroPorVivEur;

    // --- Acumulados del intervalo actual ---
    private BigDecimal p2pIntervaloKwh = zeroKwh();
    private BigDecimal casableIntervaloKwh = zeroKwh();
    private BigDecimal consumoIntervaloKwh = zeroKwh();
    private BigDecimal gastoIntervaloEur = zeroEur();
    private BigDecimal ingresoIntervaloEur = zeroEur();
    private BigDecimal ahorroIntervaloEur = zeroEur();
    private int mensajesIntervalo = 0;
    private int rechazosIntervalo = 0;

    // --- Estado para el visor web (protegido por lockWeb) ---
    private final Object lockWeb = new Object();
    private int intervaloVista = 0;
    private String faseVista = "INICIO";
    private String climaVista = "NOCHE";
    private boolean solarAveriadaVista = false;
    private boolean permAveriadoVista = false;
    private double balanceComVistaKwh = 0.0;
    private double flujoPermVistaKwh = 0.0;
    private boolean simulacionTerminada = false;

    private boolean pausado = false;
    private int pausaMsActual = 0;
    private boolean cerrarSolicitado = false;
    private final List<String> eventosWeb = new ArrayList<String>();

    private HttpServer servidorWeb = null;
    private boolean webActiva = false;

    private final StringBuilder bufferCsv = new StringBuilder();
    private PrintWriter logWriter;

    private static BigDecimal zeroKwh() {
        return BigDecimal.ZERO.setScale(ConfigSimulacion.ESCALA_KWH, RoundingMode.HALF_UP);
    }

    private static BigDecimal zeroEur() {
        return BigDecimal.ZERO.setScale(ConfigSimulacion.ESCALA_EUR, RoundingMode.HALF_UP);
    }

    void init() {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        pausaMsActual = ConfigSimulacion.PAUSA_INTERVALO_MS;

        perfilPorViv = new String[n + 1];
        plantaPorViv = new int[n + 1];
        panelesPorViv = new int[n + 1];
        tieneBatPorViv = new boolean[n + 1];
        nochePct = new int[n + 1];
        reservaPropiaKwh = new double[n + 1];
        capBatPorVivKwh = new double[n + 1];
        socPorVivKwh = new double[n + 1];
        batAveriadaPorViv = new boolean[n + 1];

        genIntervaloVivKwh = new double[n + 1];
        demIntervaloVivKwh = new double[n + 1];
        balIntervaloVivKwh = new double[n + 1];
        p2pEntraVivKwh = new BigDecimal[n + 1];
        p2pSaleVivKwh = new BigDecimal[n + 1];
        alertaViv = new String[n + 1];

        consumoPorVivKwh = new BigDecimal[n + 1];
        generacionPorVivKwh = new BigDecimal[n + 1];
        compraRedPorVivKwh = new BigDecimal[n + 1];
        vertidoPorVivKwh = new BigDecimal[n + 1];
        gastoPorVivEur = new BigDecimal[n + 1];
        ingresoPorVivEur = new BigDecimal[n + 1];
        ahorroPorVivEur = new BigDecimal[n + 1];

        for (int i = 1; i <= n; i++) {
            perfilPorViv[i] = "?";
            alertaViv[i] = "";
            p2pEntraVivKwh[i] = zeroKwh();
            p2pSaleVivKwh[i] = zeroKwh();
            consumoPorVivKwh[i] = zeroKwh();
            generacionPorVivKwh[i] = zeroKwh();
            compraRedPorVivKwh[i] = zeroKwh();
            vertidoPorVivKwh[i] = zeroKwh();
            gastoPorVivEur[i] = zeroEur();
            ingresoPorVivEur[i] = zeroEur();
            ahorroPorVivEur[i] = zeroEur();
        }

        bufferCsv.append("intervalo,hora,mecanismo,semilla,n_viviendas,consumo_kwh,casable_max_kwh,")
                 .append("energia_p2p_kwh,gasto_eur,ingreso_eur,margen_p2p_eur,mensajes_acl,")
                 .append("rechazos,gini_acumulado,tiempo_ms\n");

        abrirArchivoLog();
        iniciarServidorWebOpcional();
    }

    // =========================================================================
    // OPERACIONES INVOCADAS POR LOS AGENTES
    // =========================================================================

    @OPERATION
    public void registrarVivienda(int idVivienda, String perfil, int planta, int paneles,
                                  boolean tieneBat, double capBatKwh, double socInicialKwh, int reservaNoche) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                nochePct[idVivienda] = reservaNoche;
                referencia.alta(idVivienda, capBatKwh, socInicialKwh);
                perfilPorViv[idVivienda] = perfil;
                plantaPorViv[idVivienda] = planta;
                panelesPorViv[idVivienda] = paneles;
                tieneBatPorViv[idVivienda] = tieneBat;
                capBatPorVivKwh[idVivienda] = ConfigSimulacion.redondearKwh(capBatKwh);
                socPorVivKwh[idVivienda] = ConfigSimulacion.redondearKwh(socInicialKwh);
                batAveriadaPorViv[idVivienda] = false;
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("[INIT] vivienda_" + idVivienda + " | perfil=" + perfil
                    + " | planta=" + planta + " | paneles=" + paneles
                    + " | bateria=" + (tieneBat
                            ? (ConfigSimulacion.formatearKwh(socInicialKwh) + "/"
                                    + ConfigSimulacion.formatearKwh(capBatKwh) + " kWh")
                            : "NO") + " | prevision_noche_pct=" + reservaNoche);
        }
    }

    @OPERATION
    public void actualizarEstadoGlobal(int intervalo, String fase, String clima,
                                       boolean solarAv, boolean permAv, double bComKwh, double flujoPermKwh) {
        synchronized (lockWeb) {
            intervaloVista = intervalo;
            faseVista = fase;
            climaVista = clima;
            solarAveriadaVista = solarAv;
            permAveriadoVista = permAv;
            balanceComVistaKwh = ConfigSimulacion.redondearKwh(bComKwh);
            flujoPermVistaKwh = ConfigSimulacion.redondearKwh(flujoPermKwh);
        }
    }

    @OPERATION
    public void iniciarNuevoIntervaloVista(int intervalo, String clima, boolean solarAv, boolean permAv) {
        synchronized (lockWeb) {
            intervaloVista = intervalo;
            faseVista = "INICIO";
            admitidas = cortes = 0;
            balanceComVistaKwh = 0;
            java.util.Arrays.fill(genIntervaloVivKwh, 0);
            java.util.Arrays.fill(demIntervaloVivKwh, 0);
            java.util.Arrays.fill(balIntervaloVivKwh, 0);
            climaVista = clima;
            solarAveriadaVista = solarAv;
            permAveriadoVista = permAv;
            flujoPermVistaKwh = 0.0;
            for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
                alertaViv[i] = "";
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("--------------------------------------------------------------------------");
            escribirLog("[PERIODO t=" + (intervalo + 1) + "/" + ConfigSimulacion.TOTAL_INTERVALOS
                    + " (" + ConfigSimulacion.formatearHora(intervalo)
                    + ")] Clima=" + clima + " | SolarAv=" + solarAv + " | PermAv=" + permAv);
        }
    }

    @OPERATION
    public void registrarCobertura(int t, int cantidad, int rondas) {
        synchronized (lockWeb) {
            if (t != intervaloVista || !"gestor_comunidad".equals(getOpUserName()) || admitidas != 0) return;
            admitidas = cantidad;
            cortes = rondas;
            if (cantidad != ConfigSimulacion.NUM_VIVIENDAS) {
                parciales++;
                registrarEventoLog("[COBERTURA] t=" + (t + 1) + " " + cantidad + "/" + ConfigSimulacion.NUM_VIVIENDAS);
            }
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
    public void actualizarFlujoPermutador(double flujoPermKwh) {
        synchronized (lockWeb) {
            flujoPermVistaKwh = ConfigSimulacion.redondearKwh(flujoPermKwh);
        }
    }

    @OPERATION
    public void actualizarBateria(int idVivienda, double socKwh, boolean averiada) {
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                socPorVivKwh[idVivienda] = ConfigSimulacion.redondearKwh(socKwh);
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
    public void registrarEnergiaIntervalo(int idVivienda, double genKwh, double demKwh, double balKwh) {
        BigDecimal genBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(genKwh));
        BigDecimal demBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(demKwh));
        double bal = ConfigSimulacion.redondearKwh(balKwh);
        synchronized (lockWeb) {
            if (idVivienda >= 1 && idVivienda <= ConfigSimulacion.NUM_VIVIENDAS) {
                if (lecturasWeb.get(idVivienda)) {
                    lecturaInvalida = true;
                    failed("lectura de energia repetida en el periodo");
                    return;
                }
                genIntervaloVivKwh[idVivienda] = genBD.doubleValue();
                demIntervaloVivKwh[idVivienda] = demBD.doubleValue();
                balIntervaloVivKwh[idVivienda] = bal;
                lecturasWeb.set(idVivienda);
                referencia.paso(idVivienda, genBD.subtract(demBD));
                generacionPorVivKwh[idVivienda] = generacionPorVivKwh[idVivienda].add(genBD);
                consumoPorVivKwh[idVivienda] = consumoPorVivKwh[idVivienda].add(demBD);
                generacionTotalKwh = generacionTotalKwh.add(genBD);
                consumoTotalKwh = consumoTotalKwh.add(demBD);
                consumoIntervaloKwh = consumoIntervaloKwh.add(demBD);
            }
        }
    }

    @OPERATION
    public void registrarCasableMaximo(double maxCasableKwh, double bComKwh) {
        BigDecimal maxBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(maxCasableKwh));
        double bCom = ConfigSimulacion.redondearKwh(bComKwh);
        synchronized (lockWeb) {
            casableIntervaloKwh = maxBD;
            energiaCasableMaxKwh = energiaCasableMaxKwh.add(maxBD);
            balanceComVistaKwh = bCom;
        }
        if (ConfigSimulacion.LOG_DETALLADO) {
            escribirLog("[FASE 2] B_com=" + ConfigSimulacion.formatearKwh(bCom)
                    + " kWh | MaxCasable=" + ConfigSimulacion.formatearKwh(maxBD.doubleValue()) + " kWh");
        }
    }

    @OPERATION
    public void registrarTransaccion(int idVendedor, int idComprador, double qKwh, double precioEur) {
        double q = ConfigSimulacion.redondearKwh(qKwh);
        double p = ConfigSimulacion.redondearEur(precioEur);

        BigDecimal qBD = BigDecimal.valueOf(q);
        BigDecimal importeEur = ConfigSimulacion.calcularEurBD(q, p);

        BigDecimal diffVend = BigDecimal.valueOf(p)
                .subtract(BigDecimal.valueOf(ConfigSimulacion.PRECIO_RED_VENTA_EUR));
        BigDecimal diffComp = BigDecimal.valueOf(ConfigSimulacion.PRECIO_RED_COMPRA_EUR)
                .subtract(BigDecimal.valueOf(p));

        BigDecimal uVend = (diffVend.signum() > 0)
                ? qBD.multiply(diffVend).setScale(ConfigSimulacion.ESCALA_EUR, RoundingMode.HALF_UP)
                : zeroEur();
        BigDecimal uComp = (diffComp.signum() > 0)
                ? qBD.multiply(diffComp).setScale(ConfigSimulacion.ESCALA_EUR, RoundingMode.HALF_UP)
                : zeroEur();
        BigDecimal uTotal = uVend.add(uComp);

        synchronized (lockWeb) {
            energiaP2PTotalKwh = energiaP2PTotalKwh.add(qBD);
            ahorroTotalEur = ahorroTotalEur.add(uTotal);
            importeP2PEur = importeP2PEur.add(importeEur);
            ahorroVendEur = ahorroVendEur.add(uVend);
            ahorroCompEur = ahorroCompEur.add(uComp);
            gastoTotalEur = gastoTotalEur.add(importeEur);
            ingresoTotalEur = ingresoTotalEur.add(importeEur);
            totalAcuerdosOk++;

            p2pIntervaloKwh = p2pIntervaloKwh.add(qBD);
            ahorroIntervaloEur = ahorroIntervaloEur.add(uTotal);
            gastoIntervaloEur = gastoIntervaloEur.add(importeEur);
            ingresoIntervaloEur = ingresoIntervaloEur.add(importeEur);

            p2pSaleVivKwh[idVendedor] = p2pSaleVivKwh[idVendedor].add(qBD);
            p2pEntraVivKwh[idComprador] = p2pEntraVivKwh[idComprador].add(qBD);

            ingresoPorVivEur[idVendedor] = ingresoPorVivEur[idVendedor].add(importeEur);
            gastoPorVivEur[idComprador] = gastoPorVivEur[idComprador].add(importeEur);
            ahorroPorVivEur[idVendedor] = ahorroPorVivEur[idVendedor].add(uVend);
            ahorroPorVivEur[idComprador] = ahorroPorVivEur[idComprador].add(uComp);
        }

        String linea = "[P2P] V=vivienda_" + idVendedor + " -> C=vivienda_" + idComprador
                + " | q=" + ConfigSimulacion.formatearKwh(q) + " kWh"
                + " | p=" + ConfigSimulacion.formatearEur(p) + " EUR/kWh"
                + " | importe=" + ConfigSimulacion.formatearEur(importeEur) + " EUR"
                + " (margen V=" + ConfigSimulacion.formatearEur(uVend)
                + ", C=" + ConfigSimulacion.formatearEur(uComp) + ")";
        escribirLog(linea);
        anadirEventoWeb(linea);
    }

    @OPERATION
    public void registrarRechazo(int idVendedor, int idComprador, double qKwh, String motivo) {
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
                + " | q=" + ConfigSimulacion.formatearKwh(qKwh) + " kWh | motivo=" + motivo + " (cobro=0)";
        escribirLog(linea);
        anadirEventoWeb(linea);
    }

    @OPERATION
    public void registrarLiquidacionRed(int idVivienda, double saldoKwh, double importeEur) {
        BigDecimal impBD = ConfigSimulacion.redondearEurBD(BigDecimal.valueOf(importeEur));
        synchronized (lockWeb) {
            if (webActiva) {
                // Se mide la energia liquidada, sin reconstruirla a partir de euros redondeados.
                BigDecimal saldo = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(saldoKwh));
                if (saldo.signum() < 0) {
                    compraRedPorVivKwh[idVivienda] = compraRedPorVivKwh[idVivienda].subtract(saldo);
                } else {
                    vertidoPorVivKwh[idVivienda] = vertidoPorVivKwh[idVivienda].add(saldo);
                }
            }
            if (impBD.signum() > 0) {
                ingresoPorVivEur[idVivienda] = ingresoPorVivEur[idVivienda].add(impBD);
                ingresoTotalEur = ingresoTotalEur.add(impBD);
                ingresoIntervaloEur = ingresoIntervaloEur.add(impBD);
            } else if (impBD.signum() < 0) {
                BigDecimal gasto = impBD.negate();
                gastoPorVivEur[idVivienda] = gastoPorVivEur[idVivienda].add(gasto);
                gastoTotalEur = gastoTotalEur.add(gasto);
                gastoIntervaloEur = gastoIntervaloEur.add(gasto);
            }
        }
        if (ConfigSimulacion.LOG_DETALLADO && Math.abs(saldoKwh) > ConfigSimulacion.EPS_KWH) {
            String tipo = (saldoKwh > 0) ? "VERTIDO" : "COMPRA_RED";
            escribirLog("[FASE 4] vivienda_" + idVivienda + " | " + tipo
                    + " | saldo=" + ConfigSimulacion.formatearKwh(saldoKwh) + " kWh"
                    + " | importe=" + ConfigSimulacion.formatearEur(impBD) + " EUR");
        }
    }

    // /estado incluye todos los cierres de esta ejecucion. Solo se conserva la ultima
    // foto acumulada por casa. Coste de almacenamiento O(periodos + viviendas).
    private final StringBuilder serieWeb = new StringBuilder();
    private final java.util.BitSet lecturasWeb = new java.util.BitSet();
    private String resumenWeb = "\"viviendas\":[]";
    private BigDecimal solarCerrada = zeroKwh(), compraCerrada = zeroKwh(), vertidoCerrado = zeroKwh();

    /** Se invoca bajo lockWeb, antes de reiniciar los contadores del periodo. */
    private void guardarCierreWeb(int t) {
        BigDecimal compra = zeroKwh(), vertido = zeroKwh();
        int deficit = 0, excedente = 0;
        StringBuilder foto = new StringBuilder("\"viviendas\":[");
        for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
            // Una lectura ausente no equivale a equilibrio ni hereda el saldo anterior.
            if (lecturasWeb.get(i)) {
                if (balIntervaloVivKwh[i] < 0) deficit++;
                if (balIntervaloVivKwh[i] > 0) excedente++;
            }
            compra = compra.add(compraRedPorVivKwh[i]);
            vertido = vertido.add(vertidoPorVivKwh[i]);
            if (i > 1) foto.append(',');
            foto.append("{\"id\":").append(i)
                .append(",\"genKwh\":").append(generacionPorVivKwh[i])
                .append(",\"demKwh\":").append(consumoPorVivKwh[i])
                .append(",\"compraRed\":").append(compraRedPorVivKwh[i])
                .append(",\"vertido\":").append(vertidoPorVivKwh[i])
                .append(",\"socKwh\":").append(ConfigSimulacion.formatearKwh(socPorVivKwh[i]))
                .append(",\"p2pEntraKwh\":").append(p2pEntraVivKwh[i])
                .append(",\"p2pSaleKwh\":").append(p2pSaleVivKwh[i])
                .append(",\"gastoEur\":").append(gastoPorVivEur[i])
                .append(",\"ingresoEur\":").append(ingresoPorVivEur[i])
                .append(",\"ahorroEur\":").append(ahorroPorVivEur[i]).append('}');
        }
        resumenWeb = foto.append("],\"acuerdos\":").append(totalAcuerdosOk)
                .append(",\"p2p\":").append(energiaP2PTotalKwh)
                .append(",\"coste\":").append(gastoTotalEur.subtract(ingresoTotalEur))
                .append(",\"margen\":").append(ahorroTotalEur)
                .append(",\"solar\":").append(generacionTotalKwh)
                .append(",\"demanda\":").append(consumoTotalKwh)
                .append(",\"compraRed\":").append(compra)
                .append(",\"vertido\":").append(vertido).toString();

        if (serieWeb.length() > 0) serieWeb.append(',');
        serieWeb.append("{\"t\":").append(t)
                .append(",\"solar\":").append(generacionTotalKwh.subtract(solarCerrada))
                .append(",\"demanda\":").append(consumoIntervaloKwh)
                .append(",\"compraRed\":").append(compra.subtract(compraCerrada))
                .append(",\"vertido\":").append(vertido.subtract(vertidoCerrado))
                .append(",\"p2p\":").append(p2pIntervaloKwh)
                .append(",\"casable\":").append(casableIntervaloKwh)
                .append(",\"admitidas\":").append(admitidas)
                .append(",\"cortes\":").append(cortes)
                .append(",\"lecturas\":").append(lecturasWeb.cardinality())
                .append(",\"deficit\":").append(deficit)
                .append(",\"excedente\":").append(excedente)
                .append(",\"coste\":").append(gastoIntervaloEur.subtract(ingresoIntervaloEur))
                .append(",\"margen\":").append(ahorroIntervaloEur).append('}');
        solarCerrada = generacionTotalKwh;
        compraCerrada = compra;
        vertidoCerrado = vertido;
    }

    /** Contabiliza mensajes ACL midiendo caracteres del contenido serializado (.term2string). */
    @OPERATION
    public void registrarMensajeACL(int charsContenido) {
        synchronized (lockWeb) {
            totalMensajesACL++;
            if (charsContenido > 0) {
                totalCharsACL += charsContenido;
            }
            mensajesIntervalo++;
        }
    }

    /** Evento importante: va al log en disco y al panel de eventos de la web. */
    @OPERATION
    public void registrarEventoLog(String texto) {
        if (texto.startsWith("[TIMEOUT BILATERAL]")) timeoutsBilaterales++;
        if (texto.startsWith("[PLAN B]")) usosPlanB++;
        escribirLog(texto);
        anadirEventoWeb(texto);
    }

    /** Alguien no termino a tiempo en una barrera: va siempre al log y se cuenta en el resumen. */
    @OPERATION
    public void registrarAvisoBarrera(String texto) {
        synchronized (lockWeb) {
            totalAvisosBarrera++;
        }
        String linea = "[AVISO BARRERA] " + texto;
        escribirLog(linea);
        anadirEventoWeb(linea);
        log(linea);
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
                    "%d,%s,%s,%d,%d,%s,%s,%s,%s,%s,%s,%d,%d,%.4f,%d\n",
                    intervalo + 1,
                    ConfigSimulacion.formatearHora(intervalo),
                    ConfigSimulacion.MECANISMO_ACTIVO,
                    ConfigSimulacion.SEMILLA_ALEATORIA,
                    ConfigSimulacion.NUM_VIVIENDAS,
                    consumoIntervaloKwh.toPlainString(),
                    casableIntervaloKwh.toPlainString(),
                    p2pIntervaloKwh.toPlainString(),
                    ConfigSimulacion.formatearEur(gastoIntervaloEur),
                    ConfigSimulacion.formatearEur(ingresoIntervaloEur),
                    ConfigSimulacion.formatearEur(ahorroIntervaloEur),
                    mensajesIntervalo,
                    rechazosIntervalo,
                    gini,
                    duracionMs));

            if (lecturasWeb.cardinality() != admitidas || intervalo != intervalosCerrados - 1) lecturaInvalida = true;
            if (webActiva) guardarCierreWeb(intervalo);
            lecturasWeb.clear();
            p2pIntervaloKwh = zeroKwh();
            casableIntervaloKwh = zeroKwh();
            consumoIntervaloKwh = zeroKwh();
            gastoIntervaloEur = zeroEur();
            ingresoIntervaloEur = zeroEur();
            ahorroIntervaloEur = zeroEur();
            mensajesIntervalo = 0;
            rechazosIntervalo = 0;
        }
    }

    @OPERATION
    public void esperarPausaWeb() {
        if (!webActiva) return;
        // La pausa afecta a la frontera del periodo, nunca a una reserva en curso.
        synchronized (lockWeb) {
            long inicio = System.nanoTime();
            try {
                while (!cerrarSolicitado) {
                    if (pausado) {
                        enPausa = true;
                        if (paso) break;
                        lockWeb.wait();
                    } else {
                        long pendiente = pausaMsActual - (System.nanoTime() - inicio) / 1_000_000L;
                        if (pendiente <= 0) break;
                        lockWeb.wait(pendiente);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                enPausa = paso = false;
            }
        }
    }

    @OPERATION
    public void finalizarYExportar(double compradaRedKwh, double vertidaRedKwh,
                                   double cargaInicialBatKwh, double cargaFinalBatKwh, double perdidasCargaKwh) {
        double gini;
        double eficienciaPct;
        double autosufPct;
        double pctVend;
        double pctComp;
        double tiempoMedioMs;
        BigDecimal compRedBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(compradaRedKwh));
        BigDecimal vertRedBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(vertidaRedKwh));
        BigDecimal cargaIniBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(cargaInicialBatKwh));
        BigDecimal cargaFinBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(cargaFinalBatKwh));
        BigDecimal perdidasBD = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(perdidasCargaKwh));
        BigDecimal errorBalance;
        BigDecimal ahorroFinal;
        BigDecimal gastoFinal;
        BigDecimal ingresoFinal;
        BigDecimal netoFinal;
        BigDecimal genTotalFinal;
        BigDecimal consTotalFinal;
        BigDecimal casableTotalFinal;
        BigDecimal p2pTotalFinal;
        BigDecimal[] mediaPerfil = new BigDecimal[4];
        int[] cuentaPerfil = new int[4];
        String[] letras = { "A", "B", "C", "D" };

        synchronized (lockWeb) {
            faseVista = "EXPORTANDO";

            gini = calcularGiniSinLock();
            genTotalFinal = generacionTotalKwh;
            consTotalFinal = consumoTotalKwh;
            casableTotalFinal = energiaCasableMaxKwh;
            p2pTotalFinal = energiaP2PTotalKwh;

            // Lo que entra (sol, red, carga inicial) menos lo que sale (consumo, vertido, carga final, perdidas)
            errorBalance = genTotalFinal.add(compRedBD).add(cargaIniBD)
                    .subtract(consTotalFinal).subtract(vertRedBD).subtract(cargaFinBD).subtract(perdidasBD);

            errorWeb = errorBalance;
            if (lecturaInvalida || intervalosCerrados != ConfigSimulacion.TOTAL_INTERVALOS || totalAvisosBarrera > 0) {
                estadoEjecucion = "INCOMPLETA";
            } else if (errorBalance.abs().compareTo(TOLERANCIA_BALANCE_KWH) > 0) {
                estadoEjecucion = "DESCUADRE";
            } else if (parciales > 0) {
                estadoEjecucion = "COBERTURA_PARCIAL";
            } else if (ConfigSimulacion.ACTIVAR_TIMEOUT_PRUEBA || ConfigSimulacion.ACTIVAR_AVERIA_BATERIA_ENTREGA
                    || ConfigSimulacion.ACTIVAR_AVERIA_SOLAR || ConfigSimulacion.ACTIVAR_AVERIA_PERMUTADOR) {
                estadoEjecucion = "PRUEBA_FALLO";
            } else {
                estadoEjecucion = "COMPLETA";
            }
            if ("COMPLETA".equals(estadoEjecucion) && "SIN_MERCADO".equals(ConfigSimulacion.MECANISMO_ACTIVO)
                    && !referencia.coincide(compRedBD, vertRedBD, cargaFinBD, gastoTotalEur.subtract(ingresoTotalEur))) {
                estadoEjecucion = "REFERENCIA_INCONSISTENTE";
            }
            if (!"COMPLETA".equals(estadoEjecucion)) rutaResumen = "resultados/resumen_excluidas.csv";

            eficienciaPct = (casableTotalFinal.signum() > 0)
                    ? (p2pTotalFinal.doubleValue() * 100.0) / casableTotalFinal.doubleValue() : 0.0;
            autosufPct = (consTotalFinal.signum() > 0)
                    ? (1.0 - (compRedBD.doubleValue() / consTotalFinal.doubleValue())) * 100.0 : 0.0;
            pctVend = (ahorroTotalEur.signum() > 0)
                    ? (ahorroVendEur.doubleValue() * 100.0) / ahorroTotalEur.doubleValue() : 0.0;
            pctComp = (ahorroTotalEur.signum() > 0)
                    ? (ahorroCompEur.doubleValue() * 100.0) / ahorroTotalEur.doubleValue() : 0.0;
            tiempoMedioMs = (intervalosCerrados > 0)
                    ? (double) sumaTiemposMs / (double) intervalosCerrados : 0.0;

            ahorroFinal = ahorroTotalEur;
            gastoFinal = gastoTotalEur;
            ingresoFinal = ingresoTotalEur;
            netoFinal = ingresoFinal.subtract(gastoFinal);

            for (int p = 0; p < 4; p++) {
                BigDecimal sumaP = zeroEur();
                int cntP = 0;
                for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
                    if (letras[p].equals(perfilPorViv[i])) {
                        sumaP = sumaP.add(ahorroPorVivEur[i]);
                        cntP++;
                    }
                }
                cuentaPerfil[p] = cntP;
                mediaPerfil[p] = (cntP > 0)
                        ? sumaP.divide(BigDecimal.valueOf(cntP), ConfigSimulacion.ESCALA_EUR, RoundingMode.HALF_UP)
                        : zeroEur();
            }
        }

        log("==========================================================================");
        log("RESUMEN FINAL - EXPERIMENTO: " + ConfigSimulacion.ID_EXPERIMENTO + " | MECANISMO: " + ConfigSimulacion.MECANISMO_ACTIVO
                + " | N=" + ConfigSimulacion.NUM_VIVIENDAS
                + " | Viv/planta=" + ConfigSimulacion.VIVIENDAS_POR_PLANTA
                + " | Semilla=" + ConfigSimulacion.SEMILLA_ALEATORIA);
        log("==========================================================================");
        log("Generacion solar total        : " + genTotalFinal.toPlainString() + " kWh");
        log("Consumo total comunidad       : " + consTotalFinal.toPlainString() + " kWh");
        log("Energia maxima casable        : " + casableTotalFinal.toPlainString() + " kWh");
        log(String.format(Locale.US, "Energia intercambiada P2P     : %s kWh (Eficiencia: %.2f %%)",
                p2pTotalFinal.toPlainString(), eficienciaPct));
        log("Compra red / Vertido red      : " + compRedBD.toPlainString() + " kWh / "
                + vertRedBD.toPlainString() + " kWh");
        log("Baterias inicial / final      : " + cargaIniBD.toPlainString() + " kWh / "
                + cargaFinBD.toPlainString() + " kWh (perdidas de carga: " + perdidasBD.toPlainString() + " kWh)");
        log("Error de balance energetico   : " + errorBalance.toPlainString() + " kWh");
        log("Avisos de barrera             : " + totalAvisosBarrera);
        log(String.format(Locale.US, "Autosuficiencia comunitaria   : %.2f %%", autosufPct));
        log("Gasto / Ingreso / Neto        : "
                + ConfigSimulacion.formatearEur(gastoFinal) + " / "
                + ConfigSimulacion.formatearEur(ingresoFinal) + " / "
                + (netoFinal.signum() >= 0 ? "+" : "") + ConfigSimulacion.formatearEur(netoFinal) + " EUR");
        log(String.format(Locale.US, "Margen P2P sobre tarifas     : %s EUR (%s EUR | Vend %.1f%% / Comp %.1f%%)",
                ConfigSimulacion.formatearEur(ahorroFinal),
                ConfigSimulacion.formatearEurResumen(ahorroFinal),
                pctVend, pctComp));
        log(String.format(Locale.US, "Indice de Gini (margenes)      : %.4f", gini));
        log(String.format(Locale.US, "Acuerdos OK / Rechazos        : %d / %d %s",
                totalAcuerdosOk, totalRechazos, rechazosPorMotivo.toString()));
        log(String.format(Locale.US, "Mensajes ACL                  : %d (%d chars serializados)",
                totalMensajesACL, totalCharsACL));
        log(String.format(Locale.US, "Tiempo por intervalo (15 min) : media %.2f ms | max %d ms",
                tiempoMedioMs, maxTiempoMs));
        for (int p = 0; p < 4; p++) {
            log("  Perfil " + letras[p] + " (" + cuentaPerfil[p] + " viv): Media = "
                    + ConfigSimulacion.formatearEur(mediaPerfil[p]) + " EUR/viv");
        }
        log("==========================================================================");

        if ("COMPLETA".equals(estadoEjecucion)) {
            log("[CONTROL] Coste sin mercado=" + referencia.coste() + " EUR | diferencia de factura="
                + referencia.coste().add(netoFinal) + " EUR | delta de carga final="
                + cargaFinBD.subtract(referencia.carga()) + " kWh");
        }
        if (errorBalance.abs().compareTo(TOLERANCIA_BALANCE_KWH) > 0) {
            String aviso = "[AVISO BALANCE] Las cuentas de energia no cuadran: error_balance_kwh="
                    + errorBalance.toPlainString();
            escribirLog(aviso);
            log(aviso);
        }

        exportarViviendas();
        exportarCsvIntervalos();
        escribirLog("[CIERRE] " + estadoEjecucion);
        exportarResumenComparativo(
                p2pTotalFinal, eficienciaPct, autosufPct, compRedBD, vertRedBD,
                ahorroFinal, netoFinal, gini, pctVend, pctComp, tiempoMedioMs, mediaPerfil,
                cargaIniBD, cargaFinBD, perdidasBD, errorBalance);

        escribirLog("FIN SIMULACION. Estado " + estadoEjecucion + " | destino " + rutaResumen);
        synchronized (lockWeb) {
            simulacionTerminada = true;
            faseVista = "FIN_SIMULACION";
        }
        if (logWriter != null) {
            logWriter.close();
        }
        anadirEventoWeb("=== SIMULACION TERMINADA | Margen P2P: "
                + ConfigSimulacion.formatearEur(ahorroFinal) + " EUR ===");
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
    // LOG EN DISCO Y EXPORTACION CSV (UTF-8)
    // =========================================================================

    private void abrirArchivoLog() {
        try {
            File f = new File(ConfigSimulacion.RUTA_LOG);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            logWriter = new PrintWriter(
                    new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
            escribirLog("INICIO SIMULACION | experimento=" + ConfigSimulacion.ID_EXPERIMENTO
                    + " | mecanismo=" + ConfigSimulacion.MECANISMO_ACTIVO
                    + " | N=" + ConfigSimulacion.NUM_VIVIENDAS
                    + " | viv/planta=" + ConfigSimulacion.VIVIENDAS_POR_PLANTA
                    + " | semilla=" + ConfigSimulacion.SEMILLA_ALEATORIA
                    + " | min_kwh=" + ConfigSimulacion.formatearKwh(ConfigSimulacion.MINIMO_INTERCAMBIO_KWH)
                    + " | precios=[" + ConfigSimulacion.formatearEur(ConfigSimulacion.PRECIO_RED_VENTA_EUR)
                    + "," + ConfigSimulacion.formatearEur(ConfigSimulacion.PRECIO_RED_COMPRA_EUR) + "] EUR/kWh");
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
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(new FileOutputStream(archivo), StandardCharsets.UTF_8))) {
            pw.print(bufferCsv.toString());
            if (pw.checkError()) throw new IOException("Escritura incompleta de " + archivo);
            log("[METRICAS] CSV por intervalos: " + archivo.getPath());
        } catch (IOException e) {
            estadoEjecucion = "ERROR_CSV";
            rutaResumen = "resultados/resumen_excluidas.csv";
            log("[ERROR] No se pudo escribir CSV: " + e.getMessage());
        }
    }

    private BigDecimal ahorroConCarga(BigDecimal beneficio, BigDecimal carga) {
        BigDecimal inventario = carga.subtract(referencia.carga())
                .multiply(BigDecimal.valueOf(ConfigSimulacion.PRECIO_RED_COMPRA_EUR));
        return ConfigSimulacion.redondearEurBD(referencia.coste().add(beneficio).add(inventario));
    }

    private static final String CABECERA_RESUMEN =
            "id_experimento,mecanismo,n_viviendas,semilla,energia_p2p_kwh,eficiencia_pct,autosuficiencia_pct,"
            + "compra_red_kwh,vertido_red_kwh,margen_p2p_eur,beneficio_neto_eur,gini,"
            + "pct_vendedores,pct_compradores,acuerdos_ok,rechazos,mensajes_acl,chars_acl,"
            + "tiempo_medio_ms,margen_medio_A,margen_medio_B,margen_medio_C,margen_medio_D,"
            + "carga_inicial_baterias_kwh,carga_final_baterias_kwh,perdidas_carga_kwh,error_balance_kwh,"
            + "avisos_barrera,clima,pct_perfil_A,pct_perfil_B,pct_perfil_C,pct_perfil_D,"
            + "porcentaje_baterias,subasta_max_rondas,limite_participantes_ronda,"
            + "estado,periodos_cerrados,periodos_parciales,admision_ms,trabajo_ms,ventana_ronda_ms,"
            + "paneles_base,reserva_base_pct,soc_inicial_pct,minimo_kwh,tarifa_venta,tarifa_compra,emax_kwh,fusible_kwh,"
            + "factor_demanda,desfase_max_intervalos,viviendas_por_planta,intervalos_previstos,solar_kwh,consumo_kwh,"
            + "coste_neto_eur,compra_referencia_kwh,vertido_referencia_kwh,coste_referencia_eur,ahorro_vs_sin_mercado_eur,"
            + "carga_referencia_kwh,delta_carga_final_kwh,timeouts_bilaterales,timeout_bilateral_ms,cnp_deadline_ms,politica_reserva,ahorro_con_carga_a_tarifa_eur,"
            + "plan_b_comprador,usos_plan_b,precio_medio_eur,gini_ahorro_real,viviendas_que_pierden";

    /**
     * Si el resumen existente es de una version con otras columnas, lo renombra (sin borrarlo)
     * para no mezclar filas que no corresponden con la cabecera.
     */
    private boolean apartarResumenAntiguo(File comp) {
        if (!comp.isFile()) return true;
        try {
            String cabecera;
            try (BufferedReader br = Files.newBufferedReader(comp.toPath(), StandardCharsets.UTF_8)) {
                cabecera = br.readLine();
            }
            if (!CABECERA_RESUMEN.equals(cabecera)) {
                File antiguo = new File(comp.getParentFile(),
                        "resumen_comparativo_anterior_" + System.currentTimeMillis() + ".csv");
                Files.move(comp.toPath(), antiguo.toPath());
                log("[METRICAS] Se conserva la tabla anterior en " + antiguo.getPath());
            }
        } catch (IOException e) {
            log("[ERROR] No se pudo revisar la cabecera del resumen: " + e.getMessage());
            return false;
        }
        return true;
    }

    private void exportarResumenComparativo(
            BigDecimal p2pTotalKwh, double eficienciaPct, double autosufPct,
            BigDecimal compradaRedKwh, BigDecimal vertidaRedKwh,
            BigDecimal ahorroEur, BigDecimal netoEur, double gini,
            double pctVend, double pctComp, double tiempoMedioMs, BigDecimal[] mediaPerfil,
            BigDecimal cargaIniKwh, BigDecimal cargaFinKwh, BigDecimal perdidasKwh, BigDecimal errorBalanceKwh) {
        File comp = new File(rutaResumen);
        if (comp.getParentFile() != null) {
            comp.getParentFile().mkdirs();
        }
        if (!apartarResumenAntiguo(comp)) {
            estadoEjecucion = "ERROR_RESUMEN";
            return;
        }
        boolean existe = comp.exists();
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(new FileOutputStream(comp, true), StandardCharsets.UTF_8))) {
            if (!existe) {
                pw.println(CABECERA_RESUMEN);
            }
            pw.printf(Locale.US,
                    "%s,%s,%d,%d,%s,%.2f,%.2f,%s,%s,%s,%s,%.4f,%.2f,%.2f,%d,%d,%d,%d,%.2f,%s,%s,%s,%s,"
                            + "%s,%s,%s,%s,%d,%s,%d,%d,%d,%d,%d,%d,%d,%s,%d,%d,%d,%d,%d,%d,%d,%d,%s,%s,%s,%s,%s,",
                    ConfigSimulacion.ID_EXPERIMENTO,
                    ConfigSimulacion.MECANISMO_ACTIVO,
                    ConfigSimulacion.NUM_VIVIENDAS,
                    ConfigSimulacion.SEMILLA_ALEATORIA,
                    p2pTotalKwh.toPlainString(),
                    eficienciaPct,
                    autosufPct,
                    compradaRedKwh.toPlainString(),
                    vertidaRedKwh.toPlainString(),
                    ConfigSimulacion.formatearEur(ahorroEur),
                    ConfigSimulacion.formatearEur(netoEur),
                    gini,
                    pctVend,
                    pctComp,
                    totalAcuerdosOk,
                    totalRechazos,
                    totalMensajesACL,
                    totalCharsACL,
                    tiempoMedioMs,
                    ConfigSimulacion.formatearEur(mediaPerfil[0]),
                    ConfigSimulacion.formatearEur(mediaPerfil[1]),
                    ConfigSimulacion.formatearEur(mediaPerfil[2]),
                    ConfigSimulacion.formatearEur(mediaPerfil[3]),
                    cargaIniKwh.toPlainString(),
                    cargaFinKwh.toPlainString(),
                    perdidasKwh.toPlainString(),
                    errorBalanceKwh.toPlainString(),
                    totalAvisosBarrera,
                    ConfigSimulacion.CLIMA_SIMULACION,
                    ConfigSimulacion.PCT_PERFIL_A,
                    ConfigSimulacion.PCT_PERFIL_B,
                    ConfigSimulacion.PCT_PERFIL_C,
                    ConfigSimulacion.PCT_PERFIL_D,
                    ConfigSimulacion.PORCENTAJE_BATERIAS,
                    ConfigSimulacion.SUBASTA_MAX_RONDAS,
                    ConfigSimulacion.LIMITE_PARTICIPANTES_RONDA, estadoEjecucion, intervalosCerrados, parciales,
                    ConfigSimulacion.ADMISION_MS, ConfigSimulacion.TRABAJO_MS, ConfigSimulacion.VENTANA_RONDA_MS,
                    ConfigSimulacion.PANELES_BASE_POR_VIVIENDA, ConfigSimulacion.RESERVA_BATERIA_PCT,
                    ConfigSimulacion.SOC_INICIAL_PCT, ConfigSimulacion.MINIMO_INTERCAMBIO_KWH,
                    ConfigSimulacion.PRECIO_RED_VENTA_EUR, ConfigSimulacion.PRECIO_RED_COMPRA_EUR,
                    ConfigSimulacion.E_MAX_INTERVALO_KWH, ConfigSimulacion.LIMITE_FUSIBLE_GG_KWH);
            pw.print(String.join(",", Double.toString(ConfigSimulacion.FACTOR_DEMANDA),
                    Integer.toString(ConfigSimulacion.DESFASE_MAX_INTERVALOS), Integer.toString(ConfigSimulacion.VIVIENDAS_POR_PLANTA),
                    Integer.toString(ConfigSimulacion.TOTAL_INTERVALOS), generacionTotalKwh.toPlainString(),
                    consumoTotalKwh.toPlainString(), netoEur.negate().toPlainString()) + ",");
            // Una prueba de fallo o incompleta nunca publica un ahorro comparable.
            if ("COMPLETA".equals(estadoEjecucion)) {
                pw.print(String.join(",", referencia.compra().toPlainString(), referencia.vertido().toPlainString(),
                        referencia.coste().toPlainString(), referencia.coste().add(netoEur).toPlainString(),
                        referencia.carga().toPlainString(), cargaFinKwh.subtract(referencia.carga()).toPlainString()));
            } else pw.print(",,,,,");
            pw.print("," + timeoutsBilaterales + "," + ConfigSimulacion.BILATERAL_TIMEOUT_MS + ","
                    + ConfigSimulacion.CNP_DEADLINE_MS + "," + ConfigSimulacion.POLITICA_RESERVA + ",");
            // Sensibilidad al valor terminal, separada de la factura efectivamente pagada.
            if ("COMPLETA".equals(estadoEjecucion)) {
                pw.print(ahorroConCarga(netoEur, cargaFinKwh).toPlainString());
            }
            pw.println("," + ConfigSimulacion.PLAN_B_COMPRADOR + "," + usosPlanB + "," + precioMedio()
                    + "," + giniReal() + "," + pierden());
            if (pw.checkError()) throw new IOException("Escritura incompleta de " + comp);
            log("[METRICAS] Fila anadida a: " + comp.getPath());
        } catch (IOException e) {
            estadoEjecucion = "ERROR_RESUMEN";
            log("[ERROR] No se pudo escribir " + comp + ": " + e.getMessage());
        }
    }

    /** Una fila por vivienda, para ver quien gana y quien pierde respecto a no tener mercado. */
    private void exportarViviendas() {
        String nombre = "viviendas_" + ConfigSimulacion.ID_EXPERIMENTO + "_"
                + ConfigSimulacion.MECANISMO_ACTIVO.toLowerCase(Locale.ROOT)
                + "_n" + ConfigSimulacion.NUM_VIVIENDAS + "_s" + ConfigSimulacion.SEMILLA_ALEATORIA + ".csv";
        try (PrintWriter pw = new PrintWriter(new File("resultados", nombre), "UTF-8")) {
            pw.println("id,perfil,tiene_bateria,coste_referencia_eur,coste_eur,delta_carga_kwh,ahorro_real_eur,"
                    + "vendido_p2p_kwh,comprado_p2p_kwh");
            for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
                pw.println(i + "," + perfilPorViv[i] + "," + tieneBatPorViv[i] + ","
                        + referencia.coste(i).toPlainString() + ","
                        + gastoPorVivEur[i].subtract(ingresoPorVivEur[i]).toPlainString() + ","
                        + deltaCarga(i).toPlainString() + "," + ahorroReal(i).toPlainString() + ","
                        + p2pSaleVivKwh[i].toPlainString() + "," + p2pEntraVivKwh[i].toPlainString());
            }
            if (pw.checkError()) throw new IOException("Escritura incompleta de " + nombre);
        } catch (IOException e) {
            log("[METRICAS] No se pudo escribir " + nombre + ": " + e.getMessage());
        }
    }

    private BigDecimal deltaCarga(int i) {
        return ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(socPorVivKwh[i]).subtract(referencia.carga(i)));
    }

    /** Ahorro real: lo que habria pagado sin mercado menos lo que ha pagado, con la carga final valorada. */
    private BigDecimal ahorroReal(int i) {
        BigDecimal coste = gastoPorVivEur[i].subtract(ingresoPorVivEur[i]);
        BigDecimal carga = deltaCarga(i).multiply(BigDecimal.valueOf(
                ConfigSimulacion.PRECIO_RED_VENTA_EUR / ConfigSimulacion.RENDIMIENTO_BATERIA_ETA));
        return ConfigSimulacion.redondearEurBD(referencia.coste(i).subtract(coste).add(carga));
    }

    /** Umbral de venta que muestra el visor. Con ESTIMADA cambia por hogar y periodo. */
    private int umbralVista(int i, int t) {
        if (!"ESTIMADA".equals(ConfigSimulacion.POLITICA_RESERVA)) return ConfigSimulacion.reservaPersonalPct(t, nochePct[i]);
        if (capBatPorVivKwh[i] <= 0) return ConfigSimulacion.RESERVA_MINIMA_PCT;
        int pct = (int) Math.ceil(100 * reservaPropiaKwh[i] / capBatPorVivKwh[i] - 1e-9);
        return Math.max(ConfigSimulacion.RESERVA_MINIMA_PCT, Math.min(100, pct));
    }

    @OPERATION
    public void registrarReservaPropia(int id, double kwh) {
        if (id < 1 || id >= reservaPropiaKwh.length || !("vivienda_" + id).equals(getOpUserName())) {
            failed("solo el titular puede registrar su reserva");
            return;
        }
        synchronized (lockWeb) {
            reservaPropiaKwh[id] = kwh;
        }
    }

    private String precioMedio() {
        return energiaP2PTotalKwh.signum() == 0 ? ""
                : importeP2PEur.divide(energiaP2PTotalKwh, 5, RoundingMode.HALF_UP).toPlainString();
    }

    private long pierden() {
        return java.util.stream.IntStream.rangeClosed(1, ConfigSimulacion.NUM_VIVIENDAS)
                .filter(i -> ahorroReal(i).doubleValue() < -0.001).count();
    }

    private String giniReal() {
        double[] v = new double[ConfigSimulacion.NUM_VIVIENDAS];
        for (int i = 0; i < v.length; i++) v[i] = ahorroReal(i + 1).doubleValue();
        return String.format(Locale.US, "%.4f", gini(v));
    }

    private double calcularGiniSinLock() {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        double[] valores = new double[n];
        for (int i = 0; i < n; i++) valores[i] = ahorroPorVivEur[i + 1].doubleValue();
        return gini(valores);
    }

    private static double gini(double[] valores) {
        int n = valores.length;
        double suma = 0.0;
        for (int i = 0; i < n; i++) {
            valores[i] = Math.max(0.0, valores[i]);
            suma += valores[i];
        }
        if (suma <= 1e-12) return 0.0;
        Arrays.sort(valores);
        double num = 0.0;
        for (int i = 0; i < n; i++) num += (2.0 * (i + 1) - n - 1.0) * valores[i];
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

            servidorWeb.createContext("/", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    String ruta = ex.getRequestURI().getPath();
                    File pagina;
                    if ("/".equals(ruta) || "/visor.html".equals(ruta)) pagina = archivoHtml;
                    else if ("/clasico".equals(ruta) || "/clasico/".equals(ruta)) pagina = new File("visor_clasico.html");
                    else {
                        enviarRespuesta(ex, 404, "text/plain; charset=utf-8", "Ruta desconocida");
                        return;
                    }
                    if (!pagina.isFile()) {
                        enviarRespuesta(ex, 404, "text/plain; charset=utf-8", "visor.html no encontrado");
                        return;
                    }
                    byte[] datos = Files.readAllBytes(pagina.toPath());
                    ex.getResponseHeaders().set("Cache-Control", "no-store");
                    ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                    ex.sendResponseHeaders(200, datos.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(datos);
                    os.close();
                }
            });

            servidorWeb.createContext("/estado", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    String json = construirJsonEstado();
                    enviarRespuesta(ex, 200, "application/json; charset=utf-8", json);
                }
            });

            servidorWeb.createContext("/pausa", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    boolean nuevoEstado;
                    synchronized (lockWeb) {
                        pausado = !pausado;
                        lockWeb.notifyAll();
                        nuevoEstado = pausado;
                    }
                    enviarRespuesta(ex, 200, "text/plain; charset=utf-8", String.valueOf(nuevoEstado));
                }
            });

            servidorWeb.createContext("/paso", ex -> {
                boolean aceptado;
                synchronized (lockWeb) {
                    aceptado = enPausa && pausado && !paso && !simulacionTerminada;
                    if (aceptado) {
                        paso = true;
                        lockWeb.notifyAll();
                    }
                }
                enviarRespuesta(ex, aceptado ? 200 : 409, "text/plain", aceptado ? "OK" : "ESPERA");
            });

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
                                lockWeb.notifyAll();
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    enviarRespuesta(ex, 200, "text/plain; charset=utf-8", "OK");
                }
            });

            servidorWeb.createContext("/cerrar", new HttpHandler() {
                @Override
                public void handle(HttpExchange ex) throws IOException {
                    synchronized (lockWeb) {
                        pausado = false;
                        cerrarSolicitado = true;
                        lockWeb.notifyAll();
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
        ex.getResponseHeaders().set("Cache-Control", "no-store");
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
            sb.append("\"factorDemanda\":").append(ConfigSimulacion.FACTOR_DEMANDA).append(',');
            if (simulacionTerminada && "COMPLETA".equals(estadoEjecucion)) {
                sb.append("\"costeSinMercado\":").append(referencia.coste()).append(',');
                sb.append("\"ahorroVsSinMercado\":").append(referencia.coste().add(ingresoTotalEur).subtract(gastoTotalEur)).append(',');
                sb.append("\"cargaSinMercado\":").append(referencia.carga()).append(',');
            }
            sb.append("\"dia\":{").append(resumenWeb)
              .append(",\"serie\":[").append(serieWeb).append("]},");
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
            sb.append("\"balanceComKwh\":").append(ConfigSimulacion.formatearKwh(balanceComVistaKwh)).append(",");
            sb.append("\"flujoPermKwh\":").append(ConfigSimulacion.formatearKwh(flujoPermVistaKwh)).append(",");
            sb.append("\"eMaxKwh\":").append(ConfigSimulacion.formatearKwh(ConfigSimulacion.E_MAX_INTERVALO_KWH)).append(",");
            sb.append("\"p2pTotalKwh\":").append(energiaP2PTotalKwh.toPlainString()).append(",");
            sb.append("\"ahorroTotalEur\":").append(ConfigSimulacion.formatearEur(ahorroTotalEur)).append(",");
            sb.append("\"mensajesAcl\":").append(totalMensajesACL).append(",");
            sb.append("\"charsAcl\":").append(totalCharsACL).append(",");
            sb.append("\"rechazos\":").append(totalRechazos).append(",");
            sb.append("\"gini\":").append(String.format(Locale.US, "%.4f", gini)).append(",");
            sb.append("\"pausado\":").append(pausado).append(",");
            sb.append("\"pausaMs\":").append(pausaMsActual).append(",");
            sb.append("\"terminada\":").append(simulacionTerminada).append(",");

            sb.append("\"idExperimento\":\"").append(escaparJson(ConfigSimulacion.ID_EXPERIMENTO)).append("\",");
            sb.append("\"estadoEjecucion\":\"").append(estadoEjecucion).append("\",");
            sb.append("\"acuerdos\":").append(totalAcuerdosOk).append(",");
            sb.append("\"reservaPct\":").append(ConfigSimulacion.reservaVentaPct(intervaloVista)).append(",");
            sb.append("\"politicaReserva\":\"").append(ConfigSimulacion.POLITICA_RESERVA).append("\",");
            sb.append("\"tarifaCompra\":").append(ConfigSimulacion.PRECIO_RED_COMPRA_EUR).append(",");
            sb.append("\"enPausa\":").append(enPausa).append(",");
            sb.append("\"errorKwh\":").append(errorWeb == null ? "null" : errorWeb.toPlainString()).append(",");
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
                sb.append("\"umbralVentaPct\":").append(umbralVista(i, intervaloVista)).append(",");
                sb.append("\"capBatKwh\":").append(ConfigSimulacion.formatearKwh(capBatPorVivKwh[i])).append(",");
                sb.append("\"socKwh\":").append(ConfigSimulacion.formatearKwh(socPorVivKwh[i])).append(",");
                sb.append("\"batAveriada\":").append(batAveriadaPorViv[i]).append(",");
                sb.append("\"genKwh\":").append(ConfigSimulacion.formatearKwh(genIntervaloVivKwh[i])).append(",");
                sb.append("\"demKwh\":").append(ConfigSimulacion.formatearKwh(demIntervaloVivKwh[i])).append(",");
                sb.append("\"balKwh\":").append(ConfigSimulacion.formatearKwh(balIntervaloVivKwh[i])).append(",");
                sb.append("\"p2pEntraKwh\":").append(p2pEntraVivKwh[i].toPlainString()).append(",");
                sb.append("\"p2pSaleKwh\":").append(p2pSaleVivKwh[i].toPlainString()).append(",");
                sb.append("\"gastoEur\":").append(ConfigSimulacion.formatearEur(gastoPorVivEur[i])).append(",");
                sb.append("\"ingresoEur\":").append(ConfigSimulacion.formatearEur(ingresoPorVivEur[i])).append(",");
                sb.append("\"ahorroEur\":").append(ConfigSimulacion.formatearEur(ahorroPorVivEur[i])).append(",");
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