package comunidad;

import cartago.Artifact;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.util.HashSet;
import java.util.Set;

/**
 * Artefacto Reloj: sincroniza el periodo actual, las fases (G1-G4),
 * las barreras de arranque/fase y entrega la configuracion a los agentes.
 */
public class Reloj extends Artifact {

    private int intervaloActual = -1;
    private String faseActual = "ESPERA";
    private final Set<Integer> agentesListos = new HashSet<Integer>();
    private final Set<Integer> confirmacionesFase = new HashSet<Integer>();
    private long inicioIntervaloNanos = 0L;

    // Control de la prueba de averia de bateria antes de entrega (Seccion 4.5)
    private boolean averiaControlDisparada = false;
    private boolean reparacionControlHecha = false;
    private int viviendaAveriaControl = -1;
    private int intervaloReparacionControl = -1;

    void init() {
        defineObsProperty("intervalo", intervaloActual);
        defineObsProperty("fase", faseActual);
        defineObsProperty("listos_count", 0);
        defineObsProperty("confirmaciones_fase", 0);
    }

    @OPERATION
    public void confirmarListo(int idAgente) {
        if (agentesListos.add(idAgente)) {
            updateObsProperty("listos_count", agentesListos.size());
        }
    }

    @OPERATION
    public void obtenerListos(OpFeedbackParam<Integer> totalOut) {
        totalOut.set(agentesListos.size());
    }

    @OPERATION
    public void iniciarIntervalo(int nuevoIntervalo) {
        intervaloActual = nuevoIntervalo;
        confirmacionesFase.clear();
        inicioIntervaloNanos = System.nanoTime();

        updateObsProperty("intervalo", intervaloActual);
        updateObsProperty("confirmaciones_fase", 0);
    }

    @OPERATION
    public void establecerFase(String nuevaFase) {
        faseActual = nuevaFase;
        confirmacionesFase.clear();

        updateObsProperty("fase", faseActual);
        updateObsProperty("confirmaciones_fase", 0);
    }

    @OPERATION
    public void confirmarFinFase(int idAgente) {
        if (confirmacionesFase.add(idAgente)) {
            updateObsProperty("confirmaciones_fase", confirmacionesFase.size());
        }
    }

    @OPERATION
    public void obtenerConfirmaciones(OpFeedbackParam<Integer> totalOut) {
        totalOut.set(confirmacionesFase.size());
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
        if (ConfigSimulacion.ACTIVAR_AVERIA_BATERIA_ENTREGA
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
        if (averiaControlDisparada && !reparacionControlHecha && intervalo >= intervaloReparacionControl) {
            reparacionControlHecha = true;
            idVivOut.set(viviendaAveriaControl);
        } else {
            idVivOut.set(-1);
        }
    }
}