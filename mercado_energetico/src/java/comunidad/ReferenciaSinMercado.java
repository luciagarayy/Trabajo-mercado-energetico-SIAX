// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - ReferenciaSinMercado.java
// [REF-1] Alta de bateria y carga inicial en el contrafactual sin mercado
// [REF-2] Simulacion de periodo sin P2P: carga (eta=0.9), descarga y red (Sec. 4.1)
// [REF-3] Consulta de totales de referencia (compra, vertido, coste y carga final)
// [REF-4] Comprobacion de coincidencia exacta con la ejecucion SIN_MERCADO
// ============================================================================

package comunidad;

import java.math.BigDecimal;
import java.util.Arrays;

/**
 * Contrafactual contable, sin agentes adicionales ni acceso a decisiones futuras.
 * Misma generación, demanda, batería inicial y red. Solo se suprimen las ventas y
 * compras entre vecinos. Para validar el cálculo se ejecuta también SIN_MERCADO.
 * Solo es comparable en ejecuciones completas sin averías. Se usa bajo lockWeb.
 */
final class ReferenciaSinMercado {
    private final BigDecimal[] capacidad, soc;
    private BigDecimal compras = BigDecimal.ZERO.setScale(4);
    private BigDecimal vertidos = BigDecimal.ZERO.setScale(4);
    private BigDecimal coste = BigDecimal.ZERO.setScale(5);

    ReferenciaSinMercado(int n) {
        capacidad = new BigDecimal[n + 1];
        soc = new BigDecimal[n + 1];
        Arrays.fill(soc, BigDecimal.ZERO);
    }

    void alta(int id, double cap, double inicial) { // [REF-1]
        capacidad[id] = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(cap));
        soc[id] = ConfigSimulacion.redondearKwhBD(BigDecimal.valueOf(inicial));
    }

    void paso(int id, BigDecimal saldo) { // [REF-2]
        if (saldo.signum() > 0) {
            var carga = Bateria.simularCarga(capacidad[id], soc[id], saldo);
            soc[id] = soc[id].add(carga.guardado());
            BigDecimal vertido = saldo.subtract(carga.entrada());
            vertidos = vertidos.add(vertido);
            coste = coste.subtract(ConfigSimulacion.calcularEurBD(vertido.doubleValue(), ConfigSimulacion.PRECIO_RED_VENTA_EUR));
        } else if (saldo.signum() < 0) {
            BigDecimal descarga = soc[id].min(saldo.negate());
            soc[id] = soc[id].subtract(descarga);
            BigDecimal compra = saldo.negate().subtract(descarga);
            compras = compras.add(compra);
            coste = coste.add(ConfigSimulacion.calcularEurBD(compra.doubleValue(), ConfigSimulacion.PRECIO_RED_COMPRA_EUR));
        }
    }

    BigDecimal compra() { return compras; } // [REF-3]
    BigDecimal vertido() { return vertidos; }
    BigDecimal coste() { return coste; }
    BigDecimal carga() { return Arrays.stream(soc).reduce(BigDecimal.ZERO, BigDecimal::add); }

    boolean coincide(BigDecimal compra, BigDecimal vertido, BigDecimal carga, BigDecimal factura) { // [REF-4]
        return compras.compareTo(compra) == 0 && vertidos.compareTo(vertido) == 0
                && carga().compareTo(carga) == 0 && coste.compareTo(factura) == 0;
    }
}