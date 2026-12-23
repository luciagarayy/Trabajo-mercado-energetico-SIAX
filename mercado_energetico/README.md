# Comunidad Energética Local — Sistema Multiagente en JaCaMo

Simulación multiagente de un mercado energético P2P en un bloque de viviendas con instalación solar compartida, almacenamiento doméstico heterogéneo y permutador central, desarrollada en **JaCaMo 1.3.1** (Jason + CArtAgO + Moise).

El proyecto permite comparar bajo las mismas condiciones y semillas cinco escenarios:
* `SIN_MERCADO` (línea base)
* `SUBASTA_UNIFORME` (subasta doble periódica con precio único en el punto medio del último cruce)
* `SUBASTA_DISCRIMINATORIA` (subasta doble periódica con precio en el punto medio de cada pareja)
* `CNP` (Contract Net Protocol multi-vendedor)
* `BILATERAL` (negociación bilateral simultánea con concesión monótona y estrategia de Zeuthen)

---

## Requisitos

* **Java (JDK 17 o superior)** instalado y en el `PATH`.
* No hace falta instalar Gradle ni JaCaMo manualmente: el proyecto incluye `gradlew.bat` / `gradlew` y descarga JaCaMo `1.3.1` de forma automática la primera vez.
* Navegador web moderno (opcional, solo si se activa el visor `visor.html`).

---

## Ejecución rápida

### 1. Ejecutar una simulación con visor web del edificio

Desde la carpeta raíz del proyecto (`mercado_energetico/`):

```cmd
gradlew.bat run
```

*(En Linux/macOS: `./gradlew run`)*

Al arrancar:
1. Gradle compila el proyecto y ejecuta `GeneradorEscenario` para crear `comunidad_energetica.jcm` a partir de `escenario.properties`.
2. Si `mostrar_web=true` y existe `visor.html`, la consola mostrará:
   `[WEB] Visor disponible en: http://localhost:8080`
3. Abre `http://localhost:8080` en tu navegador para ver el edificio por plantas, pausar, cambiar la velocidad o revisar los eventos en tiempo real.
4. Al terminar el periodo 96, el visor permanece abierto para inspeccionar el resultado final hasta que pulses **Cerrar simulación** en la web o `Ctrl + C` en consola.

> **El visor es 100 % opcional:** si borras `visor.html` o pones `mostrar_web=false`, la simulación funciona igual por consola sin producir errores.

### 2. Ejecutar sin interfaz web (modo rápido)

```cmd
gradlew.bat run -DmostrarWeb=false -DpausaMs=0 -DsalirAlFinalizar=true
```

### 3. Lanzar la comparativa de los 5 mecanismos

```cmd
ejecutar_comparativa.bat
```

Por defecto, el lote usa 3 viviendas por planta y el escenario individual usa 5. Para comparar con el escenario individual de 12 viviendas, ejecuta `ejecutar_comparativa.bat 12 5`.

Ejecuta secuencialmente `SIN_MERCADO`, `SUBASTA_UNIFORME`, `SUBASTA_DISCRIMINATORIA`, `CNP` y `BILATERAL` con la misma semilla y guarda una fila por ejecución en `resultados/resumen_comparativo.csv`.

---

## Estructura del proyecto

```text
mercado_energetico/
├── build.gradle                      Compilación y tareas JaCaMo/Gradle
├── escenario.properties              Configuración principal de hiperparámetros
├── comunidad_energetica.jcm          Generado automáticamente (no editar a mano)
├── visor.html                        Interfaz web opcional del edificio (HTML+CSS+JS)
├── ejecutar_comparativa.bat          Lote automático de los 5 mecanismos
├── README.md                         Este archivo
├── hiperparametros.txt               Guía detallada de parámetros y escenarios
├── ejecuciones.txt                   Ejemplos de ejecución
└── src/
    ├── org/
    │   └── comunidad_org.xml         Organización Moise (roles, metas G1-G4 y normas)
    ├── java/
    │   ├── comunidad/
    │   │   ├── ConfigSimulacion.java     Lectura de escenario.properties y precisión decimal
    │   │   └── GeneradorEscenario.java   Genera comunidad_energetica.jcm para N viviendas
    │   └── subasta/
    │       └── casar.java                Acción interna del agente subastador
    ├── env/comunidad/                Los 8 artefactos CArtAgO pasivos
    │   ├── Reloj.java                    Fases, periodos, barreras y parámetros
    │   ├── PerfilesEnergeticos.java      Curvas sintéticas de demanda (kWh) y clima con semilla
    │   ├── InstalacionSolar.java         Paneles 450 Wp y estado operativo solar
    │   ├── Bateria.java                  Servicio de baterías individuales con control de titular
    │   ├── Mercado.java                  Tablón pasivo de órdenes, saldos y reservas atómicas
    │   ├── DispositivoConexionInterna.java Permutador (E_max parcial), fusible gG e idempotencia
    │   ├── RedYPrecios.java              Tarifas fijas de red y liquidación residual
    │   └── RecolectorMetricas.java       Métricas, Gini, CSV, log y servidor HTTP opcional
    └── agt/                          Agentes BDI en Jason (AgentSpeak)
        ├── gestor_comunidad.asl          Coordinación de fases, averías y liquidación
        ├── subastador.asl                Casación centralizada (solo en modo subasta)
        ├── vivienda.asl                  Ciclo de cada prosumidor (batería, balance y mercado)
        └── inc/
            ├── comun.asl                 Workspace, envío ACL y gestión de la entrega física
            ├── perfiles.asl              Estrategias de precio (A, B, C, D) y afinidad
            ├── subasta.asl               Registro de órdenes en subasta doble
            ├── cnp.asl                   Protocolo CNP multi-vendedor
            └── bilateral.asl             Negociación bilateral simultánea con Zeuthen
```

---

## Arquitectura y convenciones técnicas

* **Agentes vs. Artefactos:** Toda la toma de decisiones (ofertas, negociación, casación y activación de entregas) reside en los agentes Jason (`src/agt/` y la acción interna `subasta/casar.java`). Los 8 artefactos CArtAgO (`src/env/comunidad/`) son instrumentos pasivos sin llamadas ocultas entre sí.
* **Unidades y precisión.** La energía se expresa en kWh con cuatro decimales. Los precios se expresan en €/kWh y los importes en euros con cinco decimales. Las tarifas iniciales son 0,05 €/kWh por verter y 0,20 €/kWh por comprar.
* **Privacidad:** `PerfilesEnergeticos` y `Bateria` comprueban `getOpUserName()` para asegurar que cada vivienda solo accede a su propia demanda y batería.

---

## Archivos generados tras cada ejecución

El programa crea automáticamente dos carpetas en la raíz:

* **`resultados/metricas_<mecanismo>_n<N>_s<semilla>.csv`**: evolución periodo a periodo (consumo, energía máxima casable, P2P, gasto, ingreso, ahorro, mensajes ACL, rechazos, Gini acumulado y tiempo en ms).
* **`resultados/resumen_comparativo.csv`**: resumen global acumulativo (una fila por ejecución) listo para análisis estadístico (medias, IC 95 %, Wilcoxon/Mann-Whitney).
* **`log/simulacion_<mecanismo>_n<N>_s<semilla>.log`**: traza completa de eventos y acciones de los agentes (si `log_detallado=true`).

---

## Solución de problemas frecuentes

* **El puerto 8080 está ocupado:** cambia `puerto_web=8081` en `escenario.properties` o lanza con `-DpuertoWeb=8081`.
* **Cambios en `comunidad_energetica.jcm` desaparecen:** es normal; ese archivo se regenera automáticamente en cada ejecución. Edita siempre `escenario.properties`.
* **Limpia compilaciones antiguas si editas mucho código Java:** ejecuta `gradlew.bat clean classes`. Antes guarda las trazas que quieras conservar, ya que `clean` borra `log/`.
