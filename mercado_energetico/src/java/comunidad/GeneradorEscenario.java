// ============================================================================
// INDICE DE BUSQUEDA (Ctrl+F) - GeneradorEscenario.java
// [GEN-1] Semillas deterministas y reparto de baterias heterogeneas (5/10/15 kWh)
// [GEN-2] Instanciacion condicional del agente subastador solo en subasta doble
// [GEN-3] Generacion de valoraciones privadas, ambicion, paneles y planta
// [GEN-4] Lista de afinidades para Perfil D y asignacion de rol Moise en .jcm
// [GEN-5] Declaracion de los 8 artefactos CArtAgO y organizacion Moise (Fig. 1)
// [GEN-6] Reparto exacto de perfiles A/B/C/D por mayores restos (Hamilton)
// ============================================================================

package comunidad;

import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

/**
 * Genera comunidad_energetica.jcm a partir de escenario.properties (un solo hilo, semilla unica).
 * Se ejecuta automaticamente antes de lanzar JaCaMo (tarea generarJcm).
 */
public class GeneradorEscenario {

    public static void main(String[] args) throws Exception { // [GEN-1]
        int n = ConfigSimulacion.NUM_VIVIENDAS;

        Random rng = new Random(ConfigSimulacion.SEMILLA_ALEATORIA);
        // Generador aparte para la ambicion: asi cambiar los porcentajes de perfiles
        // no altera las valoraciones ni los paneles del resto de viviendas.
        Random rngAmbicion = new Random(ConfigSimulacion.SEMILLA_ALEATORIA + 1);

        // 1. Reparto de perfiles A, B, C, D segun porcentajes
        String[] perfiles = asignarPerfiles(n, rng);

        // 2. Asignacion de baterias repartiendo por igual 5.0, 10.0 y 15.0 kWh
        int numConBateria = (int) (((long) n * ConfigSimulacion.PORCENTAJE_BATERIAS + 99) / 100);
        boolean[] tieneBat = new boolean[n + 1];
        double[] capBatKwh = new double[n + 1];

        int[] ordenIds = new int[n];
        for (int i = 0; i < n; i++) {
            ordenIds[i] = i + 1;
        }
        barajar(ordenIds, rng);

        for (int i = 0; i < numConBateria; i++) {
            int id = ordenIds[i];
            tieneBat[id] = true;
            capBatKwh[id] = ConfigSimulacion.CAPACIDADES_BATERIA_KWH[i % ConfigSimulacion.CAPACIDADES_BATERIA_KWH.length];
        }

        // 3. Escribir comunidad_energetica.jcm
        PrintWriter out = new PrintWriter(
                new OutputStreamWriter(new FileOutputStream("comunidad_energetica.jcm"), StandardCharsets.UTF_8));

        out.println("/*");
        out.println(" * FICHERO GENERADO AUTOMATICAMENTE por comunidad.GeneradorEscenario");
        out.println(" * Editar escenario.properties en lugar de tocar este archivo a mano.");
        out.println(" * Experimento: " + ConfigSimulacion.ID_EXPERIMENTO);
        out.println(" * Baterias: " + numConBateria + " de " + n + " | Reserva " + ConfigSimulacion.POLITICA_RESERVA + " de base "
                + ConfigSimulacion.RESERVA_BATERIA_PCT + "% | SoC inicial: " + ConfigSimulacion.SOC_INICIAL_PCT + "%");
        out.println(" * Mecanismo: " + ConfigSimulacion.MECANISMO_ACTIVO
                + " | Viviendas: " + n
                + " | Viv/planta: " + ConfigSimulacion.VIVIENDAS_POR_PLANTA
                + " | Semilla: " + ConfigSimulacion.SEMILLA_ALEATORIA);
        out.println(" */");
        out.println("mas comunidad_energetica {");
        out.println();

        out.println("    // AGENTES");
        out.println("    agent gestor_comunidad : gestor_comunidad.asl {");
        out.println("        join: entorno_comunidad");
        out.println("        roles: gestor in comunidad_grp");
        out.println("    }");

        if (ConfigSimulacion.esModoSubasta()) { // [GEN-2]
            out.println("    agent subastador : subastador.asl {");
            out.println("        join: entorno_comunidad");
            out.println("        roles: subastador in comunidad_grp");
            out.println("    }");
        }
        out.println();

        double pMin = ConfigSimulacion.PRECIO_RED_VENTA_EUR;
        double pMax = ConfigSimulacion.PRECIO_RED_COMPRA_EUR;
        int contadorAfinidades = 0;

        for (int i = 1; i <= n; i++) { // [GEN-3]
            String letra = perfiles[i];
            String rolMoise = "perfil_" + letra.toLowerCase();

            // Valoraciones privadas fijas y moderadas en EUR/kWh dentro de [pMin..pMax]
            double paso = (pMax - pMin) / 15.0;
            double vVenta = pMin + (2 + rng.nextInt(4)) * paso;   // con [0.05..0.20]: 0.07..0.10
            double vCompra = pMax - (5 - rng.nextInt(4)) * paso;  // con [0.05..0.20]: 0.15..0.18
            vVenta = ConfigSimulacion.redondearEur(Math.max(pMin, Math.min(pMax, vVenta)));
            vCompra = ConfigSimulacion.redondearEur(Math.max(pMin, Math.min(pMax, vCompra)));

            // Ambicion (0..100 %): A tira a su favor, B cede a favor del otro, C y D sinceros
            // (se sortea siempre un valor por vivienda para que tampoco se desplacen entre si)
            double sorteoAmbicion = rngAmbicion.nextDouble();
            int ambicion;
            if ("A".equals(letra)) {
                ambicion = 60 + (int) (sorteoAmbicion * 26); // 60..85 %
            } else if ("B".equals(letra)) {
                ambicion = 60 + (int) (sorteoAmbicion * 21); // 60..80 %
            } else {
                ambicion = 0;
            }

            // Paneles heterogeneos (base +/- 1)
            int paneles = Math.max(1, ConfigSimulacion.PANELES_BASE_POR_VIVIENDA + (rng.nextInt(3) - 1));
            int planta = ((i - 1) / ConfigSimulacion.VIVIENDAS_POR_PLANTA) + 1;

            out.println("    agent vivienda_" + i + " : vivienda.asl {");
            out.println("        join: entorno_comunidad");
            out.print("        beliefs: id_vivienda(" + i + ")");
            out.print(", planta(" + planta + ")");
            out.print(", paneles(" + paneles + ")");
            out.print(", tiene_bateria(" + tieneBat[i] + ")");
            out.print(", cap_bateria(" + ConfigSimulacion.formatearNumeroPlano(capBatKwh[i]) + ")");
            out.print(", val_venta(" + ConfigSimulacion.formatearNumeroPlano(vVenta) + ")");
            out.print(", val_compra(" + ConfigSimulacion.formatearNumeroPlano(vCompra) + ")");
            out.print(", ambicion(" + ambicion + ")");

            // Perfil D: afinidad por misma planta (en reglas), adyacentes (+/-1) y 2 vecinos extra
            if ("D".equals(letra) && n >= 3) { // [GEN-4]
                int extra1 = ((i + 2 + contadorAfinidades) % n) + 1;
                int extra2 = ((i + 4 + contadorAfinidades) % n) + 1;
                contadorAfinidades++;
                if (extra1 != i) {
                    out.print(", afinidad(" + extra1 + ")");
                }
                if (extra2 != i && extra2 != extra1) {
                    out.print(", afinidad(" + extra2 + ")");
                }
            }

            out.println();
            out.println("        roles: " + rolMoise + " in comunidad_grp");
            out.println("    }");
        }

        out.println();
        out.println("    // LOS 8 ARTEFACTOS CArtAgO DE LA ARQUITECTURA"); // [GEN-5]
        out.println("    workspace entorno_comunidad {");
        out.println("        artifact reloj               : comunidad.Reloj()");
        out.println("        artifact perfiles_energeticos: comunidad.PerfilesEnergeticos()");
        out.println("        artifact instalacion_solar   : comunidad.InstalacionSolar()");
        out.println("        artifact baterias            : comunidad.Bateria()");
        out.println("        artifact mercado             : comunidad.Mercado()");
        out.println("        artifact permutador          : comunidad.DispositivoConexionInterna()");
        out.println("        artifact red_y_precios       : comunidad.RedYPrecios()");
        out.println("        artifact metricas            : comunidad.RecolectorMetricas()");
        out.println("    }");
        out.println();

        out.println("    // ORGANIZACION MOISE");
        out.println("    organisation comunidad_org : comunidad_org.xml {");
        out.println("        group comunidad_grp : comunidad_energetica {");
        out.println("            responsible-for: esquema_15m");
        out.println("        }");
        out.println("        scheme esquema_15m : ciclo_mercado_15m");
        out.println("    }");
        out.println("}");

        out.close();
        if (out.checkError()) {
            throw new java.io.IOException("No se pudo completar comunidad_energetica.jcm");
        }

        System.out.println("[GENERADOR] comunidad_energetica.jcm creado: N=" + n
                + ", viv/planta=" + ConfigSimulacion.VIVIENDAS_POR_PLANTA
                + ", baterias=" + numConBateria
                + ", mecanismo=" + ConfigSimulacion.MECANISMO_ACTIVO
                + ", min_kwh=" + ConfigSimulacion.formatearKwh(ConfigSimulacion.MINIMO_INTERCAMBIO_KWH));
    }

    private static String[] asignarPerfiles(int n, Random rng) { // [GEN-6]
        // Mayores restos (Hamilton). En empate se respeta el orden A, B, C, D.
        int[] pesos = { ConfigSimulacion.PCT_PERFIL_A, ConfigSimulacion.PCT_PERFIL_B,
                ConfigSimulacion.PCT_PERFIL_C, ConfigSimulacion.PCT_PERFIL_D };
        int[] cupos = new int[4];
        int[] restos = new int[4];
        int faltan = n;
        for (int i = 0; i < pesos.length; i++) {
            long puntos = (long) n * pesos[i];
            cupos[i] = (int) (puntos / 100);
            restos[i] = (int) (puntos % 100);
            faltan -= cupos[i];
        }
        while (faltan-- > 0) {
            int mayor = 0;
            for (int i = 1; i < restos.length; i++) {
                if (restos[i] > restos[mayor]) mayor = i;
            }
            cupos[mayor]++;
            restos[mayor] = -1;
        }
        System.out.println("[GENERADOR] Perfiles A/B/C/D " + Arrays.toString(cupos)
                + ", reserva " + ConfigSimulacion.POLITICA_RESERVA + " de base " + ConfigSimulacion.RESERVA_BATERIA_PCT + "%");
        String[] bolsa = new String[n];
        int idx = 0;
        for (int i = 0; i < cupos.length; i++) {
            Arrays.fill(bolsa, idx, idx + cupos[i], String.valueOf("ABCD".charAt(i)));
            idx += cupos[i];
        }

        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            String tmp = bolsa[i];
            bolsa[i] = bolsa[j];
            bolsa[j] = tmp;
        }

        String[] resultado = new String[n + 1];
        for (int i = 0; i < n; i++) {
            resultado[i + 1] = bolsa[i];
        }
        return resultado;
    }

    private static void barajar(int[] array, Random rng) {
        for (int i = array.length - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int tmp = array[i];
            array[i] = array[j];
            array[j] = tmp;
        }
    }
}