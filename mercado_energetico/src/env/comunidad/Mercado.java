package comunidad;

import cartago.Artifact;
import cartago.GUARD;
import cartago.INTERNAL_OPERATION;
import cartago.LINK;
import cartago.OPERATION;
import cartago.OpFeedbackParam;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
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
        boolean descuentoAutorizado; // evita descontar dos veces la misma venta de la bateria

        Reserva(int idVendedor, int idComprador, double qReservadaKwh, String solicitante) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.qReservadaKwh = qReservadaKwh;
            this.solicitante = solicitante;
        }
    }

    /** Saldo de una vivienda que termino la fase 1 cuando su periodo ya estaba liquidado. */
    private static class SaldoAtrasado {
        int intervalo;
        int idAgente;
        double saldoKwh;

        SaldoAtrasado(int intervalo, int idAgente, double saldoKwh) {
            this.intervalo = intervalo;
            this.idAgente = idAgente;
            this.saldoKwh = saldoKwh;
        }
    }

    private int intervaloActual = -1;
    private boolean intercambioAbierto = false;
    private boolean cierreForzado = false;
    private final Set<Integer> viviendasExcluidas = new HashSet<Integer>();
    private final Set<Integer> viviendasLiquidadas = new HashSet<Integer>();
    private final List<SaldoAtrasado> saldosAtrasados = new ArrayList<SaldoAtrasado>();

    private final Map<Integer, Double> balanceInicialKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> saldoDirectoKwh = new HashMap<Integer, Double>();
    private final Map<Integer, Double> ofertaBateriaKwh = new HashMap<Integer, Double>();

    private final List<Orden> ordenesCompra = new ArrayList<Orden>();
    private final List<Orden> ordenesVenta = new ArrayList<Orden>();

    // Rondas de la subasta (limite de participantes por orden de llegada)
    private int rondaAbierta = 0;
    private int plazasLibres = 0;
    private final Set<Integer> plazasGuardadas = new HashSet<Integer>();
    private final Set<Integer> participantesRonda = new HashSet<Integer>();
    private final Set<Integer> enEspera = new LinkedHashSet<Integer>();

    private final Map<String, Reserva> reservasActivas = new HashMap<String, Reserva>();
    private final Set<String> acuerdosFinalizados = new HashSet<String>();

    void init() {
        defineObsProperty("num_ordenes_compra", 0);
        defineObsProperty("num_ordenes_venta", 0);
        defineObsProperty("balance_comunitario_kwh", 0.0);
    }

    @OPERATION
    public void reiniciarIntervalo(int intervalo) {
        intervaloActual = intervalo;
        intercambioAbierto = false;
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
        plazasGuardadas.clear();
        participantesRonda.clear();
        enEspera.clear();

        updateObsProperty("num_ordenes_compra", 0);
        updateObsProperty("num_ordenes_venta", 0);
        updateObsProperty("balance_comunitario_kwh", 0.0);
    }

    /**
     * Balance de la vivienda al acabar la fase 1. Si llega cuando su periodo ya se ha liquidado,
     * se guarda como atrasado para que el gestor lo liquide con la red y no se pierda energia.
     */
    @OPERATION
    public void publicarBalance(int intervalo, int idAgente, double balanceKwh) {
        double bal = ConfigSimulacion.redondearKwh(balanceKwh);
        if (intervalo != intervaloActual || viviendasLiquidadas.contains(idAgente)) {
            saldosAtrasados.add(new SaldoAtrasado(intervalo, idAgente, bal));
            return;
        }
        balanceInicialKwh.put(idAgente, bal);
        saldoDirectoKwh.put(idAgente, bal);
    }

    /** Energia de bateria por encima de la reserva: lo unico que se puede vender a vecinos. */
    @OPERATION
    public void publicarOfertaBateria(int intervalo, int idAgente, double energiaBateriaOfertableKwh) {
        if (intervalo == intervaloActual && !viviendasExcluidas.contains(idAgente)) {
            ofertaBateriaKwh.put(idAgente,
                    Math.max(0.0, ConfigSimulacion.redondearKwh(energiaBateriaOfertableKwh)));
        }
    }

    /** Vivienda que no confirmo a tiempo: no compra ni vende mas en este periodo. */
    @OPERATION
    public void excluirVivienda(int idAgente) {
        viviendasExcluidas.add(idAgente);
        enEspera.remove(idAgente);
        ofertaBateriaKwh.put(idAgente, 0.0);
    }

    @OPERATION
    public void calcularBalanceComunitario(OpFeedbackParam<Double> bComOut) {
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
            deficitTotal = deficitTotal.add(BigDecimal.valueOf(deficitActivo(id)));
            ofertaTotal = ofertaTotal.add(BigDecimal.valueOf(ofertaBateriaKwh.getOrDefault(id, 0.0)));
        }
        BigDecimal eMax = BigDecimal.valueOf(ConfigSimulacion.E_MAX_INTERVALO_KWH);
        double maxTeorico = ConfigSimulacion.redondearKwhBD(ofertaTotal.min(deficitTotal).min(eMax)).doubleValue();
        maxKwhOut.set(maxTeorico);
    }

    @OPERATION
    public void consultarOfertaBateria(int idAgente, OpFeedbackParam<Double> bateriaOut) {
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

    // --- Apertura y cierre del intercambio entre vecinos (fase 3) ---

    @OPERATION
    public void abrirIntercambio() {
        intercambioAbierto = true;
    }

    /**
     * Cierra el intercambio antes de liquidar: no admite mas reservas y espera a que terminen las
     * entregas ya empezadas (como mucho 2 s). limpioOut=false si alguna se quedo a medias.
     */
    @OPERATION
    public void cerrarIntercambio(OpFeedbackParam<Boolean> limpioOut) {
        intercambioAbierto = false;
        rondaAbierta = 0;
        cierreForzado = false;
        if (!reservasActivas.isEmpty()) {
            execInternalOp("vencerCierre", intervaloActual);
            await("entregasTerminadas");
        }
        limpioOut.set(reservasActivas.isEmpty());
    }

    @GUARD
    boolean entregasTerminadas() {
        return cierreForzado || reservasActivas.isEmpty();
    }

    @INTERNAL_OPERATION
    void vencerCierre(int intervalo) {
        await_time(2000);
        if (intervalo == intervaloActual) {
            cierreForzado = true;
        }
    }

    // --- Libro pasivo de ordenes para la subasta doble (por rondas) ---

    /**
     * Abre una ronda con un libro de ordenes vacio. Entran las primeras limite_participantes_ronda
     * viviendas en llegar; las que se quedaron sin plaza en la ronda anterior tienen preferencia.
     */
    @OPERATION
    public void abrirRondaSubasta(int ronda) {
        ordenesCompra.clear();
        ordenesVenta.clear();
        participantesRonda.clear();
        plazasGuardadas.clear();
        for (Integer id : enEspera) {
            if (plazasGuardadas.size() < ConfigSimulacion.LIMITE_PARTICIPANTES_RONDA) {
                plazasGuardadas.add(id);
            }
        }
        plazasLibres = ConfigSimulacion.LIMITE_PARTICIPANTES_RONDA - plazasGuardadas.size();
        rondaAbierta = ronda;
        updateObsProperty("num_ordenes_compra", 0);
        updateObsProperty("num_ordenes_venta", 0);
    }

    /** Cierra el libro: las ordenes que lleguen despues se rechazan con motivo RONDA_CERRADA. */
    @OPERATION
    public void cerrarRondaSubasta() {
        rondaAbierta = 0;
    }

    /**
     * Informa de si merece la pena otra ronda: viviendas sin plaza que siguen esperando y si aun
     * quedan a la vez algun comprador y algun vendedor con al menos el minimo de intercambio.
     */
    @OPERATION
    public void consultarInteresados(OpFeedbackParam<Integer> enEsperaOut, OpFeedbackParam<Boolean> hayOut) {
        boolean hayComprador = false;
        boolean hayVendedor = false;
        for (int id = 1; id <= ConfigSimulacion.NUM_VIVIENDAS; id++) {
            hayComprador |= alcanzaMinimo(deficitActivo(id));
            hayVendedor |= alcanzaMinimo(ofertaBateriaKwh.getOrDefault(id, 0.0));
        }
        enEsperaOut.set(enEspera.size());
        hayOut.set(hayComprador && hayVendedor);
    }

    /** Envia una orden de compra. Devuelve si se acepta y, si no, el motivo. */
    @OPERATION
    public void registrarOrdenCompra(int intervalo, int ronda, int idComprador, double cantidadKwh,
                                     double precioMaxEur, OpFeedbackParam<Boolean> aceptadaOut,
                                     OpFeedbackParam<String> motivoOut) {
        String motivo = admitirOrden(ordenesCompra, intervalo, ronda, idComprador, cantidadKwh, precioMaxEur);
        aceptadaOut.set("OK".equals(motivo));
        motivoOut.set(motivo);
        updateObsProperty("num_ordenes_compra", ordenesCompra.size());
    }

    /** Envia una orden de venta desde bateria. Devuelve si se acepta y, si no, el motivo. */
    @OPERATION
    public void registrarOrdenVenta(int intervalo, int ronda, int idVendedor, double cantidadKwh,
                                    double precioMinEur, OpFeedbackParam<Boolean> aceptadaOut,
                                    OpFeedbackParam<String> motivoOut) {
        String motivo = admitirOrden(ordenesVenta, intervalo, ronda, idVendedor, cantidadKwh, precioMinEur);
        aceptadaOut.set("OK".equals(motivo));
        motivoOut.set(motivo);
        updateObsProperty("num_ordenes_venta", ordenesVenta.size());
    }

    private String admitirOrden(List<Orden> libro, int intervalo, int ronda, int idAgente,
                                double cantidadKwh, double precioEur) {
        double q = ConfigSimulacion.redondearKwh(cantidadKwh);
        double p = ConfigSimulacion.redondearEur(precioEur);
        if (viviendasExcluidas.contains(idAgente)) {
            return "VIVIENDA_EXCLUIDA";
        }
        if (intervalo != intervaloActual || ronda != rondaAbierta) {
            return "RONDA_CERRADA";
        }
        if (!alcanzaMinimo(q)) {
            return "BAJO_MINIMO_INTERCAMBIO";
        }
        if (!precioEnBanda(p)) {
            return "PRECIO_FUERA_BANDA";
        }
        if (participantesRonda.contains(idAgente)) {
            return "ORDEN_DUPLICADA";
        }
        if (!plazasGuardadas.remove(idAgente)) {
            if (plazasLibres <= 0) {
                enEspera.add(idAgente);
                return "RONDA_LLENA";
            }
            plazasLibres--;
        }
        enEspera.remove(idAgente);
        participantesRonda.add(idAgente);
        libro.add(new Orden(idAgente, q, p));
        return "OK";
    }

    @OPERATION
    public void obtenerOrdenesCompra(OpFeedbackParam<Object[]> idsOut,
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
    public void reservarAcuerdo(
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
        if (!"subastador".equals(solicitante) && !("vivienda_" + idComprador).equals(solicitante)) {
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
    public void validarReserva(String idAcuerdo, int idVendedor, int idComprador, double qKwh,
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
            r.descuentoAutorizado = true;
        }
        okOut.set(ok);
    }

    @OPERATION
    public void confirmarEntrega(String idAcuerdo, double qEntregadaKwh) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r != null) {
            acuerdosFinalizados.add(idAcuerdo);
            devolverNoEntregado(r, r.qReservadaKwh - ConfigSimulacion.redondearKwh(qEntregadaKwh));
        }
    }

    @OPERATION
    public void cancelarReserva(String idAcuerdo) {
        Reserva r = reservasActivas.remove(idAcuerdo);
        if (r != null) {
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

    /** publicadoOut=false si la vivienda no llego a publicar su balance (se liquidara como atrasada). */
    @OPERATION
    public void obtenerSaldoResidual(int idAgente, OpFeedbackParam<Double> saldoOut,
                                     OpFeedbackParam<Boolean> publicadoOut) {
        viviendasLiquidadas.add(idAgente);
        saldoOut.set(saldoDirectoKwh.getOrDefault(idAgente, 0.0));
        publicadoOut.set(balanceInicialKwh.containsKey(idAgente));
    }

    /** Entrega (y olvida) los saldos que llegaron con su periodo ya liquidado. */
    @OPERATION
    public void obtenerSaldosAtrasados(OpFeedbackParam<Object[]> intervalosOut,
                                       OpFeedbackParam<Object[]> idsOut,
                                       OpFeedbackParam<Object[]> saldosOut) {
        int m = saldosAtrasados.size();
        Object[] ts = new Object[m];
        Object[] ids = new Object[m];
        Object[] saldos = new Object[m];
        for (int i = 0; i < m; i++) {
            SaldoAtrasado a = saldosAtrasados.get(i);
            ts[i] = a.intervalo;
            ids[i] = a.idAgente;
            saldos[i] = a.saldoKwh;
        }
        saldosAtrasados.clear();
        intervalosOut.set(ts);
        idsOut.set(ids);
        saldosOut.set(saldos);
    }
}
