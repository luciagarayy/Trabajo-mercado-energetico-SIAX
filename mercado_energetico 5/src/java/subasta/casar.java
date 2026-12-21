package subasta;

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
 *   subasta.casar(Modalidad, CIds, CCants, CPrecios, VIds, VCants, VPrecios, AcuerdosOut)
 *
 * Ejecuta la casacion dentro del agente (sin meter logica de decision en el artefacto Mercado).
 * Trabaja con enteros: cantidades en Wh y precios en centimos de EUR/kWh.
 */
public class casar extends DefaultInternalAction {

    private static class Orden {
        int idAgente;
        int cantidadWh;
        int precioCent;

        Orden(int idAgente, int cantidadWh, int precioCent) {
            this.idAgente = idAgente;
            this.cantidadWh = cantidadWh;
            this.precioCent = precioCent;
        }
    }

    private static class Acuerdo {
        int idVendedor;
        int idComprador;
        int cantidadWh;
        int precioCent;

        Acuerdo(int idVendedor, int idComprador, int cantidadWh, int precioCent) {
            this.idVendedor = idVendedor;
            this.idComprador = idComprador;
            this.cantidadWh = cantidadWh;
            this.precioCent = precioCent;
        }
    }

    @Override
    public Object execute(TransitionSystem ts, Unifier un, Term[] args) throws Exception {
        String modalidad = ((StringTerm) args[0]).getString();

        List<Orden> compras = construirLista((ListTerm) args[1], (ListTerm) args[2], (ListTerm) args[3]);
        List<Orden> ventas = construirLista((ListTerm) args[4], (ListTerm) args[5], (ListTerm) args[6]);

        // Compras: de mayor a menor precio (desempate determinista por ID menor)
        Collections.sort(compras, new Comparator<Orden>() {
            @Override
            public int compare(Orden a, Orden b) {
                if (b.precioCent != a.precioCent) {
                    return b.precioCent - a.precioCent;
                }
                return a.idAgente - b.idAgente;
            }
        });

        // Ventas: de menor a mayor precio (desempate determinista por ID menor)
        Collections.sort(ventas, new Comparator<Orden>() {
            @Override
            public int compare(Orden a, Orden b) {
                if (a.precioCent != b.precioCent) {
                    return a.precioCent - b.precioCent;
                }
                return a.idAgente - b.idAgente;
            }
        });

        List<Acuerdo> acuerdos = new ArrayList<Acuerdo>();
        int i = 0;
        int j = 0;
        int ultimoCompra = 0;
        int ultimoVenta = 0;

        while (i < compras.size() && j < ventas.size()) {
            Orden c = compras.get(i);
            Orden v = ventas.get(j);

            if (c.idAgente == v.idAgente) {
                j++;
                continue;
            }
            if (c.precioCent < v.precioCent) {
                break; // No quedan ofertas que se crucen
            }

            int q = Math.min(c.cantidadWh, v.cantidadWh);
            if (q > 0) {
                // Punto medio redondeado al alza: siempre queda dentro de [v.precioCent, c.precioCent]
                int precioPar = (c.precioCent + v.precioCent + 1) / 2;
                acuerdos.add(new Acuerdo(v.idAgente, c.idAgente, q, precioPar));

                ultimoCompra = c.precioCent;
                ultimoVenta = v.precioCent;

                c.cantidadWh -= q;
                v.cantidadWh -= q;
            }

            if (c.cantidadWh <= 0) {
                i++;
            }
            if (v.cantidadWh <= 0) {
                j++;
            }
        }

        // En subasta uniforme: precio unico igual al punto medio del ultimo cruce
        if ("SUBASTA_UNIFORME".equalsIgnoreCase(modalidad) && !acuerdos.isEmpty()) {
            int precioUniforme = (ultimoCompra + ultimoVenta + 1) / 2;
            for (int k = 0; k < acuerdos.size(); k++) {
                acuerdos.get(k).precioCent = precioUniforme;
            }
        }

        // Devolver lista de terminos Jason: acuerdo(IdV, IdC, QWh, PrecioCent)
        ListTerm salida = new ListTermImpl();
        for (int k = 0; k < acuerdos.size(); k++) {
            Acuerdo a = acuerdos.get(k);
            Term t = ASSyntax.createStructure(
                    "acuerdo",
                    ASSyntax.createNumber(a.idVendedor),
                    ASSyntax.createNumber(a.idComprador),
                    ASSyntax.createNumber(a.cantidadWh),
                    ASSyntax.createNumber(a.precioCent));
            salida.add(t);
        }

        return un.unifies(args[7], salida);
    }

    private List<Orden> construirLista(ListTerm ids, ListTerm cants, ListTerm precios) throws Exception {
        List<Orden> lista = new ArrayList<Orden>();
        int n = ids.size();
        for (int i = 0; i < n; i++) {
            int id = (int) Math.round(((NumberTerm) ids.get(i)).solve());
            int q = (int) Math.round(((NumberTerm) cants.get(i)).solve());
            int p = (int) Math.round(((NumberTerm) precios.get(i)).solve());
            if (q > 0) {
                lista.add(new Orden(id, q, p));
            }
        }
        return lista;
    }
}