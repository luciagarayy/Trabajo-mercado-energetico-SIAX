package comunidad;

import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * Genera comunidad_energetica.jcm a partir de escenario.properties.
 * Se ejecuta automaticamente antes de lanzar JaCaMo (tarea generarJcm).
 */
public class GeneradorEscenario {

    public static void main(String[] args) throws Exception {
        int n = ConfigSimulacion.NUM_VIVIENDAS;
        if (n < 2) {
            throw new IllegalArgumentException("num_viviendas debe ser >= 2");
        }

        Random rng = new Random(ConfigSimulacion.SEMILLA_ALEATORIA);

        // 1. Reparto de perfiles A, B, C, D segun porcentajes
        String[] perfiles = asignarPerfiles(n, rng);

        // 2. Asignacion de baterias repartiendo por igual 5000, 10000 y 15000 Wh
        int numConBateria = ConfigSimulacion.porcentajeAlza(n, ConfigSimulacion.PORCENTAJE_BATERIAS);
        if (numConBateria > n) {
            numConBateria = n;
        }
        boolean[] tieneBat = new boolean[n + 1];
        int[] capBatWh = new int[n + 1];

        int[] ordenIds = new int[n];
        for (int i = 0; i < n; i++) {
            ordenIds[i] = i + 1;
        }
        barajar(ordenIds, rng);

        for (int i = 0; i < numConBateria; i++) {
            int id = ordenIds[i];
            tieneBat[id] = true;
            capBatWh[id] = ConfigSimulacion.CAPACIDADES_BATERIA_WH[i % ConfigSimulacion.CAPACIDADES_BATERIA_WH.length];
        }

        // 3. Escribir comunidad_energetica.jcm
        PrintWriter out = new PrintWriter(
                new OutputStreamWriter(new FileOutputStream("comunidad_energetica.jcm"), StandardCharsets.UTF_8));

        out.println("/*");
        out.println(" * FICHERO GENERADO AUTOMATICAMENTE por comunidad.GeneradorEscenario");
        out.println(" * Editar escenario.properties en lugar de tocar este archivo a mano.");
        out.println(" * Mecanismo: " + ConfigSimulacion.MECANISMO_ACTIVO + " | Viviendas: " + n
                + " | Semilla: " + ConfigSimulacion.SEMILLA_ALEATORIA);
        out.println(" */");
        out.println("mas comunidad_energetica {");
        out.println();

        out.println("    // AGENTES");
        out.println("    agent gestor_comunidad : gestor_comunidad.asl {");
        out.println("        join: entorno_comunidad");
        out.println("        roles: gestor in comunidad_grp");
        out.println("    }");

        if (ConfigSimulacion.esModoSubasta()) {
            out.println("    agent subastador : subastador.asl {");
            out.println("        join: entorno_comunidad");
            out.println("        roles: subastador in comunidad_grp");
            out.println("    }");
        }
        out.println();

        int pMin = ConfigSimulacion.PRECIO_RED_VENTA_CENT;
        int pMax = ConfigSimulacion.PRECIO_RED_COMPRA_CENT;
        int contadorAfinidades = 0;

        for (int i = 1; i <= n; i++) {
            String letra = perfiles[i];
            String rolMoise = "perfil_" + letra.toLowerCase();

            // Valoraciones privadas fijas y moderadas en centimos/kWh dentro de [pMin..pMax]
            int vVenta = pMin + 2 + rng.nextInt(4);   // con [5..20]: 7..10 cent/kWh
            int vCompra = pMax - 5 + rng.nextInt(4);  // con [5..20]: 15..18 cent/kWh
            if (vVenta < pMin) { vVenta = pMin; }
            if (vVenta > pMax) { vVenta = pMax; }
            if (vCompra < pMin) { vCompra = pMin; }
            if (vCompra > pMax) { vCompra = pMax; }

            // Ambicion (0..100 %): A tira a su favor, B cede a favor del otro, C y D sinceros
            int ambicion;
            if ("A".equals(letra)) {
                ambicion = 60 + rng.nextInt(26); // 60..85 %
            } else if ("B".equals(letra)) {
                ambicion = 60 + rng.nextInt(21); // 60..80 %
            } else {
                ambicion = 0;
            }

            // Paneles heterogeneos (base +/- 1)
            int paneles = ConfigSimulacion.PANELES_BASE_POR_VIVIENDA + (rng.nextInt(3) - 1);
            if (paneles < 1) {
                paneles = 1;
            }

            int planta = ((i - 1) / ConfigSimulacion.VIVIENDAS_POR_PLANTA) + 1;

            out.println("    agent vivienda_" + i + " : vivienda.asl {");
            out.println("        join: entorno_comunidad");
            out.print("        beliefs: id_vivienda(" + i + ")");
            out.print(", planta(" + planta + ")");
            out.print(", paneles(" + paneles + ")");
            out.print(", tiene_bateria(" + tieneBat[i] + ")");
            out.print(", cap_bateria(" + capBatWh[i] + ")");
            out.print(", val_venta(" + vVenta + ")");
            out.print(", val_compra(" + vCompra + ")");
            out.print(", ambicion(" + ambicion + ")");

            // Perfil D: afinidad con vecinos de su planta + 2 vecinos extra
            if ("D".equals(letra) && n >= 3) {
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
        out.println("    // LOS 8 ARTEFACTOS CArtAgO DE LA ARQUITECTURA");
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

        System.out.println("[GENERADOR] comunidad_energetica.jcm creado: N=" + n
                + ", baterias=" + numConBateria
                + ", mecanismo=" + ConfigSimulacion.MECANISMO_ACTIVO);
    }

    private static String[] asignarPerfiles(int n, Random rng) {
        int suma = ConfigSimulacion.PCT_PERFIL_A
                + ConfigSimulacion.PCT_PERFIL_B
                + ConfigSimulacion.PCT_PERFIL_C
                + ConfigSimulacion.PCT_PERFIL_D;
        if (suma <= 0) {
            suma = 100;
        }

        int nA = (n * ConfigSimulacion.PCT_PERFIL_A) / suma;
        int nB = (n * ConfigSimulacion.PCT_PERFIL_B) / suma;
        int nC = (n * ConfigSimulacion.PCT_PERFIL_C) / suma;

        String[] bolsa = new String[n];
        int idx = 0;
        for (int i = 0; i < nA && idx < n; i++) { bolsa[idx++] = "A"; }
        for (int i = 0; i < nB && idx < n; i++) { bolsa[idx++] = "B"; }
        for (int i = 0; i < nC && idx < n; i++) { bolsa[idx++] = "C"; }
        while (idx < n) { bolsa[idx++] = "D"; }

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