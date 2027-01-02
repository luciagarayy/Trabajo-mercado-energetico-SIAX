// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - casar.java
// [CAS-1] Entrada de accion interna subasta.casar (logica dentro del subastador)
// [CAS-2] Ordenacion de compras (desc.) y ventas (asc.) con desempate por ID
// [CAS-3] Cruce de ordenes compatibles (p_compra >= p_venta) y precio discriminatorio
// [CAS-4] Regla de precio uniforme: punto medio del ultimo cruce compatible
// [CAS-5] Construccion de lista Jason acuerdo(IdV, IdC, Q, P) y unificacion
// [CAS-6] Filtrado de ordenes por minimo_intercambio_kwh y precision decimal
// ============================================================================

package subasta;

import comunidad.ConfigSimulacion;

import jason.asSemantics.DefaultInternalAction;
import jason.asSemantics.TransitionSystem;
import jason.asSemantics.Unifier;
import jason.asSyntax.ASSyntax;
import jason.asSyntax.ListTerm;
import jason.asSyntax.ListTermImpl;
import jason.asSyntax.NumberTerm;
import jason.asSyntax.StringTerm;
import jason.asSyntax.Term;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Accion interna del agente subastador:
 *   subasta.casar(Modalidad, MinKwh, CIds, CCants, CPrecios, VIds, VCants, VPrecios, AcuerdosOut)
 *
 * Trabaja en kWh (4 decimales) y EUR/kWh (5 decimales) con redondeo HALF_UP
 * y desempate determinista por idAgente.
 */
public class casar extends DefaultInternalAction {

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

    private static class Acuerdo {
        int idVendedor;
        int idComprador;
        double cantidadKwh;
        double precioEur;

        Acuerdo(int idVendedor, int idComprador, double cantidadKwh, double precioEur) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.cantidadKwh = cantidadKwh;
            this.precioEur = precioEur;
        }
    }

    @Override
    public Object execute(TransitionSystem ts, Unifier un, Term[] args) throws Exception { // [CAS-1]
        String modalidad = ((StringTerm) args[0]).getString();
        double minKwh = Math.max(0.0001, ConfigSimulacion.redondearKwh(((NumberTerm) args[1]).solve()));

        List<Orden> compras = construirLista((ListTerm) args[2], (ListTerm) args[3], (ListTerm) args[4], minKwh);
        List<Orden> ventas = construirLista((ListTerm) args[5], (ListTerm) args[6], (ListTerm) args[7], minKwh);

        // Compras: mayor a menor precio (desempate determinista por ID menor)
        Collections.sort(compras, new Comparator<Orden>() { // [CAS-2]
            @Override
            public int compare(Orden a, Orden b) {
                int cmpPrecio = Double.compare(b.precioEur, a.precioEur);
                if (cmpPrecio != 0) {
                    return cmpPrecio;
                }
                return a.idAgente - b.idAgente;
            }
        });

        // Ventas: menor a mayor precio (desempate determinista por ID menor)
        Collections.sort(ventas, new Comparator<Orden>() {
            @Override
            public int compare(Orden a, Orden b) {
                int cmpPrecio = Double.compare(a.precioEur, b.precioEur);
                if (cmpPrecio != 0) {
                    return cmpPrecio;
                }
                return a.idAgente - b.idAgente;
            }
        });

        List<Acuerdo> acuerdos = new ArrayList<Acuerdo>();
        int i = 0;
        int j = 0;
        double ultimoCompra = 0.0;
        double ultimoVenta = 0.0;

        while (i < compras.size() && j < ventas.size()) { // [CAS-3]
            Orden c = compras.get(i);
            Orden v = ventas.get(j);

            if (c.cantidadKwh < minKwh - ConfigSimulacion.EPS_KWH || c.cantidadKwh <= ConfigSimulacion.EPS_KWH) {
                i++;
                continue;
            }
            if (v.cantidadKwh < minKwh - ConfigSimulacion.EPS_KWH || v.cantidadKwh <= ConfigSimulacion.EPS_KWH) {
                j++;
                continue;
            }
            if (c.idAgente == v.idAgente) {
                j++;
                continue;
            }
            if (c.precioEur + ConfigSimulacion.EPS_EUR < v.precioEur) {
                break; // No quedan ofertas que se crucen
            }

            double q = ConfigSimulacion.redondearKwh(Math.min(c.cantidadKwh, v.cantidadKwh));
            if (q >= minKwh - ConfigSimulacion.EPS_KWH && q > ConfigSimulacion.EPS_KWH) {
                double precioPar = ConfigSimulacion.puntoMedioEur(c.precioEur, v.precioEur);
                acuerdos.add(new Acuerdo(v.idAgente, c.idAgente, q, precioPar));

                ultimoCompra = c.precioEur;
                ultimoVenta = v.precioEur;

                c.cantidadKwh = ConfigSimulacion.redondearKwh(c.cantidadKwh - q);
                v.cantidadKwh = ConfigSimulacion.redondearKwh(v.cantidadKwh - q);
            }

            if (c.cantidadKwh < minKwh - ConfigSimulacion.EPS_KWH || c.cantidadKwh <= ConfigSimulacion.EPS_KWH) {
                i++;
            }
            if (v.cantidadKwh < minKwh - ConfigSimulacion.EPS_KWH || v.cantidadKwh <= ConfigSimulacion.EPS_KWH) {
                j++;
            }
        }

        // En subasta uniforme: precio unico igual al punto medio del ultimo cruce
        if ("SUBASTA_UNIFORME".equalsIgnoreCase(modalidad) && !acuerdos.isEmpty()) { // [CAS-4]
            double precioUniforme = ConfigSimulacion.puntoMedioEur(ultimoCompra, ultimoVenta);
            for (int k = 0; k < acuerdos.size(); k++) {
                acuerdos.get(k).precioEur = precioUniforme;
            }
        }

        ListTerm salida = new ListTermImpl(); // [CAS-5]
        for (int k = 0; k < acuerdos.size(); k++) {
            Acuerdo a = acuerdos.get(k);
            Term t = ASSyntax.createStructure(
                    "acuerdo",
                    ASSyntax.createNumber(a.idVendedor),
                    ASSyntax.createNumber(a.idComprador),
                    ASSyntax.createNumber(a.cantidadKwh),
                    ASSyntax.createNumber(a.precioEur));
            salida.add(t);
        }

        return un.unifies(args[8], salida);
    }

    private List<Orden> construirLista(ListTerm ids, ListTerm cants, ListTerm precios, double minKwh) throws Exception { // [CAS-6]
        List<Orden> lista = new ArrayList<Orden>();
        int n = ids.size();
        for (int i = 0; i < n; i++) {
            int id = (int) Math.round(((NumberTerm) ids.get(i)).solve());
            double q = ConfigSimulacion.redondearKwh(((NumberTerm) cants.get(i)).solve());
            double p = ConfigSimulacion.redondearEur(((NumberTerm) precios.get(i)).solve());
            if (q >= minKwh - ConfigSimulacion.EPS_KWH && q > ConfigSimulacion.EPS_KWH) {
                lista.add(new Orden(id, q, p));
            }
        }
        return lista;
    }
}