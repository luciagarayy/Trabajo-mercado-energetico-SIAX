// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - Reloj.java
// [REL-1]  Propiedades observables del ciclo (intervalo, ofertas, paso_gestor)
// [REL-2]  Confirmacion de alta de viviendas y subastador (recuperacion de aviso)
// [REL-3]  Apertura del periodo t y ventana de admision (Sec. 4.4.6)
// [REL-4]  Admision escalonada y deduplicada en A(t) por par (t, i) (Tabla 8)
// [REL-5]  Vencimiento de plazos de admision y trabajo (vencerPlazo)
// [REL-6]  Registro de publicaciones y disparo de ofertas para CNP/Bilateral
// [REL-7]  Coordinacion de turnos en negociacion directa (tomar/finNegociacion)
// [REL-8]  Evaluacion de transiciones: catalogo completo, rondas y LIQUIDAR
// [REL-9]  Lectura de configuracion para agentes (general, tiempos, Plan B, averias)
// [REL-10] Disparo y reparacion de la prueba de control de averia en bateria (4.5)
// ============================================================================

package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/** Admite individualmente, permite negociar con el catalogo parcial y delimita
 * el cierre. Los conjuntos solo se modifican desde operaciones de este artefacto. */
public class Reloj extends Artifact {
    private int intervaloActual = -1;
    private long inicioIntervaloNanos;
    private boolean admision, activo, subastadorListo;
    private final Set<Integer> altas = new TreeSet<>();
    private final Set<Integer> admitidas = new TreeSet<>();
    private final Set<Integer> publicadas = new TreeSet<>();
    private final Set<Integer> compradoras = new TreeSet<>();
    private final Set<Integer> ocupadas = new TreeSet<>();
    private final Map<Integer, Integer> vendedoresVistos = new HashMap<>();
    private int vendedores, rondas;
    private boolean rondaEnCurso, novedades, catalogoCompleto;

    // Control de la prueba de averia de bateria antes de entrega (Seccion 4.5)
    private boolean averiaControlDisparada = false;
    private boolean reparacionControlHecha = false;
    private int viviendaAveriaControl = -1;
    private int intervaloReparacionControl = -1;

    private boolean gestor() {
        return "gestor_comunidad".equals(getOpUserName());
    }

    private boolean titular(int id) {
        return id >= 1 && id <= ConfigSimulacion.NUM_VIVIENDAS && ("vivienda_" + id).equals(getOpUserName());
    }

    void init() { // [REL-1]
        defineObsProperty("intervalo", -1);
        defineObsProperty("ofertas", -1, 0);
        defineObsProperty("paso_gestor", -1, "ESPERA", 0);
    }

    private long tiempoMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioIntervaloNanos);
    }

    @OPERATION
    public void obtenerPlazos(OpFeedbackParam<Integer> entrada, OpFeedbackParam<Integer> trabajo,
                              OpFeedbackParam<Integer> ventana) {
        entrada.set(ConfigSimulacion.ADMISION_MS);
        trabajo.set(ConfigSimulacion.TRABAJO_MS);
        ventana.set(ConfigSimulacion.VENTANA_RONDA_MS);
    }

    // Si la apertura ya se publico durante el alta, la vivienda recupera el aviso.
    @OPERATION
    public void confirmarListo(int id, OpFeedbackParam<Integer> periodo) { // [REL-2]
        if (titular(id)) altas.add(id);
        periodo.set(titular(id) && activo && admision ? intervaloActual : -1);
    }

    @OPERATION
    public void confirmarSubastador() {
        if ("subastador".equals(getOpUserName())) {
            subastadorListo = true;
            evaluar();
        }
    }

    @OPERATION
    public void abrirPeriodo(int t) { // [REL-3]
        if (!gestor() || activo || t != intervaloActual + 1 || t >= ConfigSimulacion.TOTAL_INTERVALOS) {
            failed("apertura no autorizada o fuera de secuencia");
            return;
        }
        intervaloActual = t;
        admitidas.clear();
        publicadas.clear();
        compradoras.clear();
        ocupadas.clear();
        vendedoresVistos.clear();
        vendedores = rondas = 0;
        rondaEnCurso = novedades = catalogoCompleto = false;
        inicioIntervaloNanos = System.nanoTime();
        activo = admision = true;
        updateObsProperty("intervalo", t);
    }

    @OPERATION
    public void intentarEntrada(int t, int id, OpFeedbackParam<Boolean> aceptada) { // [REL-4]
        aceptada.set(false);
        if (!activo || !admision || t != intervaloActual || !titular(id) || !altas.contains(id)) return;
        if (tiempoMs() >= ConfigSimulacion.ADMISION_MS) {
            admision = false;
            evaluar();
            return;
        }
        aceptada.set(admitidas.add(id));
        if (admitidas.size() == ConfigSimulacion.NUM_VIVIENDAS) admision = false;
    }

    // Avisos unicos del gestor. Un aviso atrasado nunca cierra otro periodo.
    @OPERATION
    public void vencerPlazo(int t, boolean trabajo) { // [REL-5]
        if (!gestor() || !activo || t != intervaloActual) return;
        if (trabajo) finalizarPorPlazo();
        else {
            admision = false;
            evaluar();
        }
    }

    @OPERATION
    public void terminarPublicacion(int t, int id, boolean compra, boolean vende) { // [REL-6]
        if (!activo || t != intervaloActual || !titular(id) || !admitidas.contains(id)
                || (compra && vende) || !publicadas.add(id)) return;
        if (compra) compradoras.add(id);
        if (vende) vendedores++;
        if (compra || vende) novedades = true;
        if (vende && vendedores == 1 && directa()) updateObsProperty("ofertas", t, 1);
        evaluar();
    }

    private boolean directa() {
        return "CNP".equals(ConfigSimulacion.MECANISMO_ACTIVO)
                || "BILATERAL".equals(ConfigSimulacion.MECANISMO_ACTIVO);
    }

    // Primera consulta al aparecer una oferta. Otra al cerrar si hay vendedores nuevos.
    @OPERATION
    public void tomarNegociacion(int t, int id, OpFeedbackParam<Boolean> ejecutar) { // [REL-7]
        boolean procede = directa() && activo && t == intervaloActual && titular(id)
                && compradoras.contains(id) && vendedores > vendedoresVistos.getOrDefault(id, 0)
                && (catalogoCompleto || !vendedoresVistos.containsKey(id)) && ocupadas.add(id);
        if (procede) vendedoresVistos.put(id, vendedores);
        ejecutar.set(procede);
    }

    @OPERATION
    public void finNegociacion(int t, int id, OpFeedbackParam<Boolean> revisar) {
        revisar.set(false);
        if (!activo || t != intervaloActual || !titular(id) || !ocupadas.remove(id)) return;
        revisar.set(catalogoCompleto && vendedoresVistos.get(id) < vendedores);
        evaluar();
    }

    @OPERATION
    public void finRonda(int t, int ronda, boolean hayCola) {
        if (!gestor() || !activo || t != intervaloActual || !rondaEnCurso || ronda != rondas) return;
        rondaEnCurso = false;
        novedades |= hayCola;
        evaluar();
    }

    private void evaluar() { // [REL-8]
        if (!activo) return;
        if (tiempoMs() >= ConfigSimulacion.TRABAJO_MS) {
            finalizarPorPlazo();
            return;
        }
        if (!admision && admitidas.isEmpty()) {
            terminar("VACIO");
            return;
        }
        if (!admision && !catalogoCompleto && publicadas.size() == admitidas.size()) {
            catalogoCompleto = true;
            if (directa() && vendedores > 0) updateObsProperty("ofertas", intervaloActual, 2);
        }
        if (ConfigSimulacion.esModoSubasta()) {
            if (rondaEnCurso || !subastadorListo) return;
            int max = ConfigSimulacion.SUBASTA_MAX_RONDAS;
            // Reservar el ultimo corte para las ordenes que entren mientras se casa.
            if (novedades && vendedores > 0 && !compradoras.isEmpty() && rondas < max) {
                if (rondas + 1 == max && !catalogoCompleto) return;
                novedades = false;
                rondaEnCurso = true;
                updateObsProperty("paso_gestor", intervaloActual, "RONDA", ++rondas);
                return;
            }
        }
        if (!catalogoCompleto || !ocupadas.isEmpty()) return;
        if (directa() && vendedores > 0) {
            for (int id : compradoras) {
                if (vendedoresVistos.getOrDefault(id, 0) < vendedores) return;
            }
        }
        terminar("LIQUIDAR");
    }

    private void finalizarPorPlazo() {
        String razon = rondaEnCurso ? "CASACION_SIN_CONFIRMAR"
                : ocupadas.isEmpty() ? "TRABAJO_AGOTADO" : "NEGOCIACION_PENDIENTE";
        terminar(razon);
    }

    private void terminar(String estado) {
        activo = admision = false;
        updateObsProperty("paso_gestor", intervaloActual, estado, rondas);
    }

    @OPERATION
    public void obtenerAdmitidas(int t, OpFeedbackParam<Object[]> ids) {
        ids.set(gestor() && t == intervaloActual ? admitidas.toArray() : new Object[0]);
    }

    @OPERATION
    public void obtenerDuracionMs(OpFeedbackParam<Integer> msOut) {
        long nanos = System.nanoTime() - inicioIntervaloNanos;
        int ms = (int) (nanos / 1000000L);
        msOut.set(ms);
    }

    // --- Lectura de configuracion para los agentes ---

    @OPERATION
    public void obtenerConfigGeneral( // [REL-9]
            OpFeedbackParam<Integer> totalTOut,
            OpFeedbackParam<String> mecOut,
            OpFeedbackParam<Integer> numVivOut,
            OpFeedbackParam<Double> minKwhOut,
            OpFeedbackParam<Integer> reservaBatPctOut,
            OpFeedbackParam<Integer> vivPorPlantaOut) {
        totalTOut.set(ConfigSimulacion.TOTAL_INTERVALOS);
        mecOut.set(ConfigSimulacion.MECANISMO_ACTIVO);
        numVivOut.set(ConfigSimulacion.NUM_VIVIENDAS);
        minKwhOut.set(ConfigSimulacion.MINIMO_INTERCAMBIO_KWH);
        reservaBatPctOut.set(ConfigSimulacion.RESERVA_BATERIA_PCT);
        vivPorPlantaOut.set(ConfigSimulacion.VIVIENDAS_POR_PLANTA);
    }

    @OPERATION
    public void obtenerConfigTiempos(
            OpFeedbackParam<Integer> cnpBaseOut,
            OpFeedbackParam<Integer> cnpPorVendOut,
            OpFeedbackParam<Integer> bilMaxRondasOut,
            OpFeedbackParam<Integer> bilMaxParejasOut,
            OpFeedbackParam<Double> bilPasoEurOut,
            OpFeedbackParam<Integer> bilTimeoutOut) {
        cnpBaseOut.set(ConfigSimulacion.CNP_DEADLINE_MS);
        cnpPorVendOut.set(ConfigSimulacion.CNP_MS_POR_VENDEDOR);
        bilMaxRondasOut.set(ConfigSimulacion.BILATERAL_MAX_RONDAS);
        bilMaxParejasOut.set(ConfigSimulacion.BILATERAL_MAX_PAREJAS);
        bilPasoEurOut.set(ConfigSimulacion.BILATERAL_PASO_EUR);
        bilTimeoutOut.set(ConfigSimulacion.BILATERAL_TIMEOUT_MS);
    }

    /** Plan B del vendedor en BILATERAL (ver plan_b_vendedor en escenario.properties). */
    @OPERATION
    public void obtenerConfigPlanBVendedor(OpFeedbackParam<Boolean> activoOut) {
        activoOut.set(ConfigSimulacion.PLAN_B_VENDEDOR);
    }

    /** Plan B del comprador en CNP y BILATERAL (ver plan_b_comprador en escenario.properties). */
    @OPERATION
    public void obtenerConfigPlanB(OpFeedbackParam<Boolean> activoOut) {
        activoOut.set(ConfigSimulacion.PLAN_B_COMPRADOR);
    }

    @OPERATION
    public void obtenerConfigSubasta(OpFeedbackParam<Integer> maxRondasOut,
                                     OpFeedbackParam<Integer> limiteParticipantesOut) {
        maxRondasOut.set(ConfigSimulacion.SUBASTA_MAX_RONDAS);
        limiteParticipantesOut.set(ConfigSimulacion.LIMITE_PARTICIPANTES_RONDA);
    }

    @OPERATION
    public void obtenerConfigAverias(
            OpFeedbackParam<Boolean> avSolOut,
            OpFeedbackParam<Integer> tIniSolOut,
            OpFeedbackParam<Integer> tFinSolOut,
            OpFeedbackParam<Boolean> avPermOut,
            OpFeedbackParam<Integer> tIniPermOut,
            OpFeedbackParam<Integer> tFinPermOut) {
        avSolOut.set(ConfigSimulacion.ACTIVAR_AVERIA_SOLAR);
        tIniSolOut.set(ConfigSimulacion.INTERVALO_INICIO_AVERIA_SOLAR);
        tFinSolOut.set(ConfigSimulacion.INTERVALO_FIN_AVERIA_SOLAR);
        avPermOut.set(ConfigSimulacion.ACTIVAR_AVERIA_PERMUTADOR);
        tIniPermOut.set(ConfigSimulacion.INTERVALO_INICIO_AVERIA_PERMUTADOR);
        tFinPermOut.set(ConfigSimulacion.INTERVALO_FIN_AVERIA_PERMUTADOR);
    }

    @OPERATION
    public void obtenerConfigTimeoutPrueba(
            OpFeedbackParam<Boolean> activarOut,
            OpFeedbackParam<Integer> idVivOut,
            OpFeedbackParam<Integer> tTimeoutOut) {
        activarOut.set(ConfigSimulacion.ACTIVAR_TIMEOUT_PRUEBA);
        idVivOut.set(ConfigSimulacion.VIVIENDA_TIMEOUT);
        tTimeoutOut.set(ConfigSimulacion.INTERVALO_TIMEOUT);
    }

    /**
     * Indica al agente si toca disparar la prueba de control (averia de bateria antes de entrega).
     * Solo devuelve true una vez; el agente sera quien llame a Bateria.inyectarAveria.
     */
    @OPERATION
    public void comprobarAveriaControl(int intervalo, int idVendedor, double deBateriaKwh, // [REL-10]
                                       OpFeedbackParam<Boolean> dispararOut) {
        if (intervalo == intervaloActual && idVendedor >= 1 && idVendedor <= ConfigSimulacion.NUM_VIVIENDAS
                && Double.isFinite(deBateriaKwh) && ConfigSimulacion.ACTIVAR_AVERIA_BATERIA_ENTREGA
                && !averiaControlDisparada
                && intervalo >= ConfigSimulacion.INTERVALO_MIN_AVERIA_BATERIA
                && deBateriaKwh > ConfigSimulacion.EPS_KWH) {
            averiaControlDisparada = true;
            viviendaAveriaControl = idVendedor;
            intervaloReparacionControl = intervalo + ConfigSimulacion.DURACION_AVERIA_BATERIA;
            dispararOut.set(true);
        } else {
            dispararOut.set(false);
        }
    }

    @OPERATION
    public void consultarReparacionControl(int intervalo, OpFeedbackParam<Integer> idVivOut) {
        if (gestor() && averiaControlDisparada && !reparacionControlHecha && intervalo >= intervaloReparacionControl) {
            reparacionControlHecha = true;
            idVivOut.set(viviendaAveriaControl);
        } else {
            idVivOut.set(-1);
        }
    }
}