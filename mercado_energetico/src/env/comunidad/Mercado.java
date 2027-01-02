// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - Mercado.java
// [MER-1]  Reinicio del artefacto pasivo Mercado al abrir periodo
// [MER-2]  Publicacion indivisible de posicion, oferta de bateria y orden (G1)
// [MER-3]  Calculo de balance comunitario B_com(t) (ec. 7) y maximo casable
// [MER-4]  Consultas de saldo pendiente, compradores activos y vendedores disponibles
// [MER-5]  Cierre de intercambio y verificacion de reservas/saldos limpios (Tabla 8)
// [MER-6]  Preparacion y cierre de corte/ronda de subasta con limite de plazas
// [MER-7]  Lectura de ordenes de compra y venta por el agente subastador
// [MER-8]  Reserva atomica e idempotente de acuerdo (restricciones 3, 8, 9 y Tabla 8)
// [MER-9]  LINK validarReserva (permutador) y autorizarDescuentoBateria (bateria)
// [MER-10] Confirmacion de entrega (devolviendo parte parcial no entregada, Tabla 7)
// [MER-11] Cancelacion de reserva y restauracion integra sin cobro ante fallo
// [MER-12] Obtencion unica del saldo residual para liquidacion con la red (G4)
// ============================================================================

package comunidad;

import cartago.Artifact;
import cartago.LINK;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Artefacto Mercado (estrictamente pasivo):
 * guarda saldos (kWh, 4 dec.), ordenes declaradas (EUR/kWh, 5 dec.) y reservas atomicas
 * con idempotencia por idAcuerdo y control de minimo_intercambio_kwh.
 *
 * Entre vecinos solo se vende energia de bateria por encima de la reserva. El excedente solar
 * que no cupo en la bateria queda en el saldo directo y se vierte a la red en la liquidacion.
 */
public class Mercado extends Artifact {

    private static class Orden {
        int idAgente;
        double cantidadKwh;
        double precioEur;

        Orden(int idAgente, double cantidadKwh, double precioEur) {
            this.idAgente = idAgente;
            this.cantidadKwh = cantidadKwh;
            this.precioEur = precioEur;
        }
    }

    private static class Reserva {
        int idVendedor;
        int idComprador;
        double qReservadaKwh;
        String solicitante;         // agente que hizo la reserva: el unico que puede ejecutarla
        double cantidadAutorizada;
        boolean descuentoAutorizado; // evita descontar dos veces la misma venta de la bateria

        Reserva(int idVendedor, int idComprador, double qReservadaKwh, String solicitante) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.qReservadaKwh = qReservadaKwh;
            this.solicitante = solicitante;
        }
    }

    private int intervaloActual = -1;
    private boolean intercambioAbierto;
    private final Set<Integer> viviendasExcluidas = new HashSet<>();
    private final Set<Integer> viviendasLiquidadas = new HashSet<>();
    private final Map<Integer, Double> ofertaInicialKwh = new HashMap<>();

    private final Map<Integer, Double> balanceInicialKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> saldoDirectoKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> ofertaBateriaKwh = new HashMap<Integer, Double>();

    private final List<Orden> ordenesCompra = new ArrayList<Orden>();
    private final List<Orden> ordenesVenta = new ArrayList<Orden>();

    private final Map<Integer, Orden> libro = new LinkedHashMap<>();
    private boolean huboEspera;
    private int rondaAbierta;

    private final Map<String, Reserva> reservasActivas = new HashMap<String, Reserva>();
    private final Set<String> acuerdosFinalizados = new HashSet<String>();

    void init() {
        defineObsProperty("num_ordenes_compra", 0);
        defineObsProperty("num_ordenes_venta", 0);
        defineObsProperty("balance_comunitario_kwh", 0.0);
    }

    @OPERATION
    public void reiniciarIntervalo(int intervalo) { // [MER-1]
        if (!gestor() || intervalo != intervaloActual + 1 || intercambioAbierto || !reservasActivas.isEmpty()) {
            failed("reinicio no permitido");
            return;
        }
        intervaloActual = intervalo;
        intercambioAbierto = true;
        ofertaInicialKwh.clear();
        viviendasExcluidas.clear();
        viviendasLiquidadas.clear();
        balanceInicialKwh.clear();
        saldoDirectoKwh.clear();
        ofertaBateriaKwh.clear();
        ordenesCompra.clear();
        ordenesVenta.clear();
        reservasActivas.clear();
        acuerdosFinalizados.clear();
        rondaAbierta = 0;
        libro.clear();
        updateObsProperty("num_ordenes_compra", 0);
        updateObsProperty("num_ordenes_venta", 0);
        updateObsProperty("balance_comunitario_kwh", 0.0);
    }

    private boolean gestor() {
        return "gestor_comunidad".equals(getOpUserName());
    }

    // Publicacion indivisible. El plan de la vivienda calcula el precio limite.
    @OPERATION
    public void publicarPosicion(int t, int id, double balance, double bateria, double precio, boolean ausente, // [MER-2]
                                 OpFeedbackParam<String> motivo) {
        if (!intercambioAbierto || t != intervaloActual || id < 1 || id > ConfigSimulacion.NUM_VIVIENDAS
                || !("vivienda_" + id).equals(getOpUserName()) || balanceInicialKwh.containsKey(id)
                || !Double.isFinite(balance) || !Double.isFinite(bateria) || !Double.isFinite(precio)) {
            failed("publicacion fuera de turno, duplicada o invalida");
            return;
        }
        double b = ConfigSimulacion.redondearKwh(balance);
        double oferta = ausente || b < 0 ? 0.0 : Math.max(0, ConfigSimulacion.redondearKwh(bateria));
        if (ausente) viviendasExcluidas.add(id);
        balanceInicialKwh.put(id, b);
        saldoDirectoKwh.put(id, b);
        ofertaInicialKwh.put(id, oferta);
        ofertaBateriaKwh.put(id, oferta);
        double cantidad = b < 0 ? -b : oferta;
        if (ausente || cantidad == 0 || "SIN_MERCADO".equals(ConfigSimulacion.MECANISMO_ACTIVO)) {
            motivo.set(ausente ? "TIMEOUT" : "ABSTENCION");
        } else if (!alcanzaMinimo(cantidad)) {
            motivo.set("BAJO_MINIMO_INTERCAMBIO");
        } else if (ConfigSimulacion.esModoSubasta() && !precioEnBanda(precio)) {
            motivo.set("PRECIO_FUERA_BANDA");
        } else {
            if (ConfigSimulacion.esModoSubasta()) {
                libro.put(id, new Orden(id, cantidad, ConfigSimulacion.redondearEur(precio)));
            }
            motivo.set("OK");
        }
    }

    @OPERATION
    public void calcularBalanceComunitario(OpFeedbackParam<Double> bComOut) { // [MER-3]
        BigDecimal total = BigDecimal.ZERO;
        for (Double b : balanceInicialKwh.values()) {
            total = total.add(BigDecimal.valueOf(b));
        }
        double val = ConfigSimulacion.redondearKwhBD(total).doubleValue();
        updateObsProperty("balance_comunitario_kwh", val);
        bComOut.set(val);
    }

    @OPERATION
    public void calcularMaximoCasable(OpFeedbackParam<Double> maxKwhOut) {
        // Oferta = solo bateria por encima de la reserva (el excedente solar directo va a la red)
        BigDecimal ofertaTotal = BigDecimal.ZERO;
        BigDecimal deficitTotal = BigDecimal.ZERO;
        for (int id : balanceInicialKwh.keySet()) {
            if (viviendasExcluidas.contains(id)) continue;
            deficitTotal = deficitTotal.add(BigDecimal.valueOf(Math.max(0.0, -balanceInicialKwh.get(id))));
            ofertaTotal = ofertaTotal.add(BigDecimal.valueOf(ofertaInicialKwh.getOrDefault(id, 0.0)));
        }
        BigDecimal eMax = BigDecimal.valueOf(ConfigSimulacion.E_MAX_INTERVALO_KWH);
        double maxTeorico = ConfigSimulacion.redondearKwhBD(ofertaTotal.min(deficitTotal).min(eMax)).doubleValue();
        maxKwhOut.set(maxTeorico);
    }

    @OPERATION
    public void consultarOfertaBateria(int idAgente, OpFeedbackParam<Double> bateriaOut) { // [MER-4]
        bateriaOut.set(ofertaBateriaKwh.getOrDefault(idAgente, 0.0));
    }

    @OPERATION
    public void obtenerDeficitPendiente(int idAgente, OpFeedbackParam<Double> deficitOut) {
        deficitOut.set(deficitActivo(idAgente));
    }

    /** Viviendas con deficit que participan en el periodo (las que tienen que confirmar en CNP y BILATERAL). */
    @OPERATION
    public void obtenerCompradoresActivos(OpFeedbackParam<Object[]> idsOut) {
        List<Integer> ids = new ArrayList<Integer>();
        for (int id = 1; id <= ConfigSimulacion.NUM_VIVIENDAS; id++) {
            if (deficitActivo(id) > ConfigSimulacion.EPS_KWH) {
                ids.add(id);
            }
        }
        idsOut.set(ids.toArray());
    }

    /**
     * Lista de vendedores con bateria disponible >= minimo_intercambio_kwh.
     * No expone precios privados.
     */
    @OPERATION
    public void obtenerVendedoresConEnergia(OpFeedbackParam<Object[]> idsOut,
                                            OpFeedbackParam<Object[]> cantidadesOut) {
        List<Integer> ids = new ArrayList<Integer>();
        List<Double> cants = new ArrayList<Double>();
        for (int id = 1; id <= ConfigSimulacion.NUM_VIVIENDAS; id++) {
            double bat = ofertaBateriaKwh.getOrDefault(id, 0.0);
            if (alcanzaMinimo(bat)) {
                ids.add(id);
                cants.add(bat);
            }
        }
        idsOut.set(ids.toArray());
        cantidadesOut.set(cants.toArray());
    }

    private double deficitActivo(int idAgente) {
        double saldo = saldoDirectoKwh.getOrDefault(idAgente, 0.0);
        if (viviendasExcluidas.contains(idAgente) || saldo >= -ConfigSimulacion.EPS_KWH) {
            return 0.0;
        }
        return ConfigSimulacion.redondearKwh(-saldo);
    }

    private static boolean alcanzaMinimo(double kwh) {
        return kwh > ConfigSimulacion.EPS_KWH
                && kwh >= ConfigSimulacion.MINIMO_INTERCAMBIO_KWH - ConfigSimulacion.EPS_KWH;
    }

    private static boolean precioEnBanda(double eur) {
        return eur >= ConfigSimulacion.PRECIO_RED_VENTA_EUR - ConfigSimulacion.EPS_EUR
                && eur <= ConfigSimulacion.PRECIO_RED_COMPRA_EUR + ConfigSimulacion.EPS_EUR;
    }

    // Tras el cierre no se puede volver a reservar ni alterar la liquidacion.
    @OPERATION
    public void cerrarIntercambio(int t, Object[] admitidas, OpFeedbackParam<Boolean> limpio) { // [MER-5]
        limpio.set(false);
        if (!gestor() || t != intervaloActual || !intercambioAbierto) return;
        intercambioAbierto = false;
        Set<Integer> ids = new HashSet<>();
        for (Object id : admitidas) ids.add(((Number) id).intValue());
        limpio.set(!ids.isEmpty() && ids.size() == admitidas.length && ids.equals(balanceInicialKwh.keySet())
                && reservasActivas.isEmpty() && rondaAbierta == 0);
    }

    private double restante(Orden o) {
        int id = o.idAgente;
        double saldo = balanceInicialKwh.get(id) < 0 ? deficitActivo(id) : ofertaBateriaKwh.get(id);
        return Math.min(o.cantidadKwh, saldo);
    }

    // Las plazas se asignan por llegada. Solo se ordenan por precio las ordenes
    // dentro del corte. Los remanentes pasan al final de la cola, sin cambiar el limite.
    @OPERATION
    public void prepararCorte(int t, int ronda, OpFeedbackParam<Boolean> ambosLados, // [MER-6]
                              OpFeedbackParam<Boolean> enEspera, OpFeedbackParam<Integer> participantes) {
        if (!gestor() || t != intervaloActual || !intercambioAbierto || rondaAbierta != 0) {
            failed("corte de subasta fuera de turno");
            return;
        }
        libro.values().removeIf(o -> !alcanzaMinimo(restante(o)));
        ordenesCompra.clear();
        ordenesVenta.clear();
        List<Orden> cola = new ArrayList<>(libro.values());
        int n = Math.min(cola.size(), ConfigSimulacion.LIMITE_PARTICIPANTES_RONDA);
        for (Orden o : cola.subList(0, n)) {
            Orden copia = new Orden(o.idAgente, restante(o), o.precioEur);
            if (balanceInicialKwh.get(o.idAgente) < 0) ordenesCompra.add(copia);
            else ordenesVenta.add(copia);
            libro.remove(o.idAgente);
            libro.put(o.idAgente, o);
        }
        huboEspera = cola.size() > n;
        boolean hay = !ordenesCompra.isEmpty() && !ordenesVenta.isEmpty();
        rondaAbierta = hay ? ronda : 0;
        updateObsProperty("num_ordenes_compra", ordenesCompra.size());
        updateObsProperty("num_ordenes_venta", ordenesVenta.size());
        ambosLados.set(hay);
        enEspera.set(huboEspera);
        participantes.set(n);
    }

    @OPERATION
    public void terminarCorte(int t, int ronda, OpFeedbackParam<Boolean> cola) {
        if (!gestor() || t != intervaloActual || ronda != rondaAbierta || ronda <= 0) {
            failed("fin de corte fuera de secuencia");
            return;
        }
        rondaAbierta = 0;
        cola.set(huboEspera);
    }

    @OPERATION
    public void obtenerOrdenesCompra(OpFeedbackParam<Object[]> idsOut, // [MER-7]
                                     OpFeedbackParam<Object[]> cantsOut,
                                     OpFeedbackParam<Object[]> preciosOut) {
        int m = ordenesCompra.size();
        Object[] ids = new Object[m];
        Object[] cants = new Object[m];
        Object[] precios = new Object[m];
        for (int i = 0; i < m; i++) {
            Orden o = ordenesCompra.get(i);
            ids[i] = o.idAgente;
            cants[i] = o.cantidadKwh;
            precios[i] = o.precioEur;
        }
        idsOut.set(ids);
        cantsOut.set(cants);
        preciosOut.set(precios);
    }

    @OPERATION
    public void obtenerOrdenesVenta(OpFeedbackParam<Object[]> idsOut,
                                    OpFeedbackParam<Object[]> cantsOut,
                                    OpFeedbackParam<Object[]> preciosOut) {
        int m = ordenesVenta.size();
        Object[] ids = new Object[m];
        Object[] cants = new Object[m];
        Object[] precios = new Object[m];
        for (int i = 0; i < m; i++) {
            Orden o = ordenesVenta.get(i);
            ids[i] = o.idAgente;
            cants[i] = o.cantidadKwh;
            precios[i] = o.precioEur;
        }
        idsOut.set(ids);
        cantsOut.set(cants);
        preciosOut.set(precios);
    }

    // --- Reservas atomicas e idempotencia por idAcuerdo ---

    @OPERATION
    public void reservarAcuerdo( // [MER-8]
            int intervalo,
            String idAcuerdo,
            int idVendedor,
            int idComprador,
            double qSolicitadaKwh,
            double precioEur,
            OpFeedbackParam<Double> qResOut,
            OpFeedbackParam<Boolean> okOut,
            OpFeedbackParam<String> motivoOut) {

        double qSol = ConfigSimulacion.redondearKwh(qSolicitadaKwh);
        double batV = ofertaBateriaKwh.getOrDefault(idVendedor, 0.0);
        double qValida = ConfigSimulacion.redondearKwh(
                Math.min(qSol, Math.min(batV, deficitActivo(idComprador))));
        String solicitante = getOpUserName();

        String motivo = "OK";
        boolean autorizado = ConfigSimulacion.esModoSubasta()
                ? "subastador".equals(solicitante) && rondaAbierta > 0
                : !"SIN_MERCADO".equals(ConfigSimulacion.MECANISMO_ACTIVO)
                    && ("vivienda_" + idComprador).equals(solicitante);
        if (!autorizado) {
            motivo = "SOLICITANTE_NO_AUTORIZADO";
        } else if (!intercambioAbierto || intervalo != intervaloActual) {
            motivo = "PERIODO_CERRADO";
        } else if (viviendasExcluidas.contains(idVendedor) || viviendasExcluidas.contains(idComprador)) {
            motivo = "VIVIENDA_EXCLUIDA";
        } else if (acuerdosFinalizados.contains(idAcuerdo) || reservasActivas.containsKey(idAcuerdo)) {
            motivo = "ACUERDO_DUPLICADO";
        } else if (idVendedor == idComprador || qSol <= ConfigSimulacion.EPS_KWH) {
            motivo = "ACUERDO_INVALIDO";
        } else if (!precioEnBanda(ConfigSimulacion.redondearEur(precioEur))) {
            motivo = "PRECIO_FUERA_BANDA";
        } else if (qValida <= ConfigSimulacion.EPS_KWH) {
            motivo = "SIN_SALDO_DISPONIBLE";
        } else if (!alcanzaMinimo(qValida)) {
            motivo = "BAJO_MINIMO_INTERCAMBIO";
        }
        if (!"OK".equals(motivo)) {
            qResOut.set(0.0);
            okOut.set(false);
            motivoOut.set(motivo);
            return;
        }

        sumar(ofertaBateriaKwh, idVendedor, -qValida);
        sumar(saldoDirectoKwh, idComprador, qValida);
        reservasActivas.put(idAcuerdo, new Reserva(idVendedor, idComprador, qValida, solicitante));

        qResOut.set(qValida);
        okOut.set(true);
        motivoOut.set("OK");
    }

    /** Consulta del permutador: existe esa reserva, para esas viviendas, esa cantidad y ese agente. */
    @LINK
    public void validarReserva(String idAcuerdo, int idVendedor, int idComprador, double qKwh, // [MER-9]
                               String solicitante, OpFeedbackParam<Boolean> okOut) {
        Reserva r = reservasActivas.get(idAcuerdo);
        okOut.set(r != null
                && r.idVendedor == idVendedor
                && r.idComprador == idComprador
                && Math.abs(r.qReservadaKwh - qKwh) <= ConfigSimulacion.EPS_KWH
                && r.solicitante.equals(solicitante));
    }

    /**
     * Consulta de la bateria: autoriza una sola vez el descuento de una venta reservada, hasta la
     * cantidad reservada (puede ser menor si el permutador hizo una entrega parcial por E_max).
     */
    @LINK
    public void autorizarDescuentoBateria(String idAcuerdo, int idVendedor, double qKwh,
                                          String solicitante, OpFeedbackParam<Boolean> okOut) {
        Reserva r = reservasActivas.get(idAcuerdo);
        boolean ok = r != null
                && !r.descuentoAutorizado
                && r.idVendedor == idVendedor
                && qKwh > ConfigSimulacion.EPS_KWH
                && qKwh <= r.qReservadaKwh + ConfigSimulacion.EPS_KWH
                && r.solicitante.equals(solicitante);
        if (ok) {
            r.cantidadAutorizada = qKwh;
            r.descuentoAutorizado = true;
        }
        okOut.set(ok);
    }

    @OPERATION
    public void confirmarEntrega(String idAcuerdo, double qEntregadaKwh) { // [MER-10]
        Reserva r = reservasActivas.get(idAcuerdo);
        if (r == null || !r.solicitante.equals(getOpUserName()) || !r.descuentoAutorizado
                || !Double.isFinite(qEntregadaKwh)
                || Math.abs(qEntregadaKwh - r.cantidadAutorizada) > ConfigSimulacion.EPS_KWH) {
            failed("la entrega no coincide con la reserva");
            return;
        }
        if (reservasActivas.remove(idAcuerdo) != null) {
            acuerdosFinalizados.add(idAcuerdo);
            devolverNoEntregado(r, r.qReservadaKwh - ConfigSimulacion.redondearKwh(qEntregadaKwh));
        }
    }

    @OPERATION
    public void cancelarReserva(String idAcuerdo) { // [MER-11]
        Reserva r = reservasActivas.get(idAcuerdo);
        if (r != null && r.solicitante.equals(getOpUserName())) {
            reservasActivas.remove(idAcuerdo);
            acuerdosFinalizados.add(idAcuerdo);
            devolverNoEntregado(r, r.qReservadaKwh);
        }
    }

    /** La parte no entregada vuelve a la oferta de bateria del vendedor y al deficit del comprador. */
    private void devolverNoEntregado(Reserva r, double noEntregadoKwh) {
        double q = ConfigSimulacion.redondearKwh(noEntregadoKwh);
        if (q > ConfigSimulacion.EPS_KWH) {
            if (!viviendasExcluidas.contains(r.idVendedor)) {
                sumar(ofertaBateriaKwh, r.idVendedor, q);
            }
            sumar(saldoDirectoKwh, r.idComprador, -q);
        }
    }

    private static void sumar(Map<Integer, Double> mapa, int id, double kwh) {
        mapa.put(id, ConfigSimulacion.redondearKwh(
                BigDecimal.valueOf(mapa.getOrDefault(id, 0.0)).add(BigDecimal.valueOf(kwh)).doubleValue()));
    }

    // --- Liquidacion con la red ---

    @OPERATION
    public void obtenerSaldoResidual(int t, int id, OpFeedbackParam<Double> saldoOut) { // [MER-12]
        if (!gestor() || t != intervaloActual || intercambioAbierto || !reservasActivas.isEmpty()
                || !saldoDirectoKwh.containsKey(id) || !viviendasLiquidadas.add(id)) {
            failed("saldo no liquidable");
            return;
        }
        saldoOut.set(saldoDirectoKwh.get(id));
    }
}