package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Artefacto Reloj: sincroniza el periodo actual, las fases (G1-G4),
 * las barreras de arranque/fase y entrega la configuracion a los agentes.
 *
 * Barreras: el gestor no pregunta en bucle, reacciona a los cambios de las propiedades observables
 * listos_count y confirmaciones_fase. Una confirmacion solo cuenta si es del periodo y la fase (o
 * ronda de subasta) en curso, para que una vivienda retrasada no complete la barrera siguiente.
 */
public class Reloj extends Artifact {

    private int intervaloActual = -1;
    private String faseActual = "ESPERA";
    private final Set<Integer> agentesListos = new HashSet<Integer>();
    private final Set<Integer> confirmacionesFase = new HashSet<Integer>();
    private final Set<Integer> viviendasEsperadas = new TreeSet<Integer>();
    private final Set<Integer> viviendasExcluidas = new HashSet<Integer>();
    private String claveBarrera = "";
    private long inicioIntervaloNanos = 0L;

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

    void init() {
        defineObsProperty("intervalo", intervaloActual);
        defineObsProperty("fase", faseActual);
        defineObsProperty("listos_count", 0);
        defineObsProperty("confirmaciones_fase", 0);
        defineObsProperty("ronda_subasta", -1, 0);
    }

    @OPERATION
    public void confirmarListo(int idAgente) {
        if (titular(idAgente) && agentesListos.add(idAgente)) {
            updateObsProperty("listos_count", agentesListos.size());
        }
    }

    /** Viviendas que no se han inicializado todavia. */
    @OPERATION
    public void obtenerNoListos(OpFeedbackParam<Object[]> idsOut) {
        Set<Integer> faltan = todasLasViviendas();
        faltan.removeAll(agentesListos);
        idsOut.set(faltan.toArray());
    }

    @OPERATION
    public void iniciarIntervalo(int nuevoIntervalo) {
        if (!gestor() || nuevoIntervalo != intervaloActual + 1
                || nuevoIntervalo >= ConfigSimulacion.TOTAL_INTERVALOS) {
            failed("apertura no autorizada o fuera de secuencia");
            return;
        }
        intervaloActual = nuevoIntervalo;
        viviendasExcluidas.clear();
        inicioIntervaloNanos = System.nanoTime();
        abrirBarrera("", todasLasViviendas());

        updateObsProperty("intervalo", intervaloActual);
    }

    /** Cambia de fase y espera la confirmacion de todas las viviendas no excluidas del periodo. */
    @OPERATION
    public void establecerFase(String nuevaFase, OpFeedbackParam<Integer> esperadasOut) {
        cambiarFase(nuevaFase, todasLasViviendas(), esperadasOut);
    }

    /** Cambia de fase y espera solo a las viviendas indicadas (compradores en CNP y BILATERAL). */
    @OPERATION
    public void establecerFaseEsperandoA(String nuevaFase, Object[] ids, OpFeedbackParam<Integer> esperadasOut) {
        Set<Integer> esperadas = new TreeSet<Integer>();
        for (Object id : ids) {
            esperadas.add(((Number) id).intValue());
        }
        cambiarFase(nuevaFase, esperadas, esperadasOut);
    }

    /** Avisa a las viviendas de que se abre una ronda de subasta y espera su confirmacion. */
    @OPERATION
    public void iniciarRondaSubasta(int ronda, OpFeedbackParam<Integer> esperadasOut) {
        if (!gestor() || !ConfigSimulacion.esModoSubasta() || !"FASE_3_INTERCAMBIO".equals(faseActual)
                || ronda < 1 || ronda > ConfigSimulacion.SUBASTA_MAX_RONDAS) {
            failed("ronda fuera de la fase de intercambio");
            return;
        }
        abrirBarrera("RONDA_" + ronda, todasLasViviendas());
        esperadasOut.set(viviendasEsperadas.size());
        updateObsProperty("ronda_subasta", intervaloActual, ronda);
    }

    private void cambiarFase(String nuevaFase, Set<Integer> esperadas, OpFeedbackParam<Integer> esperadasOut) {
        if (!gestor()) {
            failed("solo el gestor puede cambiar la fase");
            return;
        }
        faseActual = nuevaFase;
        abrirBarrera(nuevaFase, esperadas);
        esperadasOut.set(viviendasEsperadas.size());
        updateObsProperty("fase", faseActual);
    }

    private void abrirBarrera(String clave, Set<Integer> esperadas) {
        claveBarrera = clave;
        confirmacionesFase.clear();
        viviendasEsperadas.clear();
        viviendasEsperadas.addAll(esperadas);
        viviendasEsperadas.removeAll(viviendasExcluidas);
        updateObsProperty("confirmaciones_fase", 0);
    }

    private static Set<Integer> todasLasViviendas() {
        Set<Integer> ids = new TreeSet<Integer>();
        for (int i = 1; i <= ConfigSimulacion.NUM_VIVIENDAS; i++) {
            ids.add(i);
        }
        return ids;
    }

    @OPERATION
    public void confirmarFinFase(int idAgente, int intervalo, String clave) {
        if (titular(idAgente) && agentesListos.contains(idAgente)
                && intervalo == intervaloActual && !claveBarrera.isEmpty() && claveBarrera.equals(clave)
                && viviendasEsperadas.contains(idAgente) && confirmacionesFase.add(idAgente)) {
            updateObsProperty("confirmaciones_fase", confirmacionesFase.size());
        }
    }

    /** Viviendas esperadas en la barrera actual que aun no han confirmado. */
    @OPERATION
    public void obtenerPendientes(OpFeedbackParam<Object[]> idsOut) {
        Set<Integer> faltan = new TreeSet<Integer>(viviendasEsperadas);
        faltan.removeAll(confirmacionesFase);
        idsOut.set(faltan.toArray());
    }

    /** La vivienda no confirmo a tiempo: no se la vuelve a esperar en este periodo. */
    @OPERATION
    public void excluirVivienda(int idAgente) {
        if (gestor() && viviendasEsperadas.contains(idAgente)) viviendasExcluidas.add(idAgente);
    }

    @OPERATION
    public void obtenerDuracionMs(OpFeedbackParam<Integer> msOut) {
        long nanos = System.nanoTime() - inicioIntervaloNanos;
        int ms = (int) (nanos / 1000000L);
        msOut.set(ms);
    }

    // --- Lectura de configuracion para los agentes ---

    @OPERATION
    public void obtenerConfigGeneral(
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
    public void comprobarAveriaControl(int intervalo, int idVendedor, double deBateriaKwh,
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