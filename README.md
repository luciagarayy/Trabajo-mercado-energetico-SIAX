# Mercado energético comunitario

**Sistemas Basados en Agentes · Grado en Inteligencia Artificial · ESEI, Universidade de Vigo · Curso 2026/27**

Este proyecto simula cómo los vecinos de un edificio comparten energía de una instalación fotovoltaica. Cada 15 minutos, los agentes calculan la producción y el consumo de su vivienda, gestionan la batería si disponen de ella y deciden cuánta energía comprar o vender. La red eléctrica externa cubre el déficit restante y recibe los excedentes.

El simulador permite comparar el autoconsumo individual con cuatro formas de intercambio entre vecinos. Se miden la energía intercambiada, el ahorro y su reparto entre viviendas, el número de mensajes y el tiempo de ejecución.

## Puesta en marcha

Necesitas **Git** para clonar el repositorio y un **JDK** para compilar y ejecutar el proyecto. El equipo ha probado el simulador con **JDK 21**. Puedes utilizar cualquier editor o entorno de desarrollo compatible con Java y Gradle.

Comprueba que la terminal reconoce tanto Java como el compilador.

```sh
java -version
javac -version
```

Si todavía no tienes una copia local, clona el repositorio y entra en su directorio.

```sh
git clone https://github.com/luciagarayy/Trabajo-mercado-energetico-SIAX.git
cd Trabajo-mercado-energetico-SIAX
```

Desde la raíz del repositorio, entra en el proyecto Gradle.

```sh
cd mercado_energetico
```

El repositorio incluye el **Gradle Wrapper**. La primera ejecución necesita conexión a Internet para descargar Gradle y las dependencias de JaCaMo.

| Sistema | Ejecutar con visor | Ejecutar sin visor ni pausas |
|---|---|---|
| Windows (PowerShell o CMD) | `.\gradlew.bat run` | `.\gradlew.bat run "-DmostrarWeb=false" "-DpausaMs=0" "-DsalirAlFinalizar=true"` |
| Linux y macOS | `./gradlew run` | `./gradlew run -DmostrarWeb=false -DpausaMs=0 -DsalirAlFinalizar=true` |

Cuando la consola anuncie que el visor está disponible, abre [http://localhost:8080](http://localhost:8080). Al terminar la simulación, el proceso sigue activo para que puedas revisar el estado final. Pulsa **Cerrar simulación** en el visor para finalizar la ejecución.

## Escenarios y configuración

El [escenario predeterminado](mercado_energetico/escenario.properties) utiliza una subasta uniforme con 12 viviendas, semilla 42 y 96 periodos de 15 minutos. La prueba de avería de batería está activada.

| Escenario | Cómo se realiza el intercambio |
|---|---|
| `SIN_MERCADO` | Cada vivienda gestiona su propio consumo e intercambia energía únicamente con la red externa. |
| `SUBASTA_UNIFORME` | El subastador empareja las órdenes compatibles y aplica un precio común a todos los acuerdos del periodo. |
| `SUBASTA_DISCRIMINATORIA` | Cada pareja acuerda un precio igual al punto medio entre el precio pedido por el vendedor y el ofrecido por el comprador. |
| `CNP` | El comprador solicita propuestas a los vendedores y puede adjudicar la compra a varios de ellos. |
| `BILATERAL` | Comprador y vendedor negocian por rondas mediante concesiones de precio. |

Para probar otro mecanismo sin cambiar la configuración compartida, añade `-Dmecanismo=CNP` al comando de ejecución. La [guía de parámetros](mercado_energetico/hiperparametros.txt) y los [ejemplos de ejecución](mercado_energetico/ejecuciones.txt) recogen las opciones disponibles.

## Resultados

Los archivos de cada ejecución se guardan en `mercado_energetico/`.

| Archivo | Contenido |
|---|---|
| `resultados/metricas_*.csv` | Métricas por periodo, con energía en kWh e importes en euros. |
| `resultados/resumen_comparativo.csv` | Una fila por ejecución, añadida al final del archivo. |
| `log/simulacion_*.log` | Registro de la ejecución y de los intercambios entre agentes. |

Repetir un mecanismo con el mismo número de viviendas y semilla puede sobrescribir el CSV por periodos y el log. La tarea `clean` también elimina la carpeta `log/`. Guarda aparte los experimentos que quieras conservar junto con sus parámetros y el identificador del commit.

Si conservas resultados de versiones anteriores, inicia las comparaciones con un resumen nuevo. Algunos registros antiguos expresan la energía en Wh y los actuales utilizan kWh.

## Organización del código

El sistema utiliza **JaCaMo** para integrar agentes, entorno y organización.

| Directorio | Responsabilidad |
|---|---|
| [src/agt](mercado_energetico/src/agt/) | Agentes Jason y planes de gestión energética, negociación y coordinación. |
| [src/env](mercado_energetico/src/env/) | Artefactos CArtAgO que representan el entorno físico, el mercado y las métricas. |
| [src/org](mercado_energetico/src/org/) | Roles, misiones y normas de la organización Moise. |
| [src/java](mercado_energetico/src/java/) | Configuración, generación de escenarios y acción interna de casación. |

La tarea `generarJcm` reconstruye `comunidad_energetica.jcm` antes de cada ejecución. Para cambiar las declaraciones de agentes o artefactos, consulta [GeneradorEscenario.java](mercado_energetico/src/java/comunidad/GeneradorEscenario.java). La [guía técnica](mercado_energetico/README.md) describe la arquitectura y las opciones de ejecución con más detalle.

## Trabajo en equipo

1. Guarda los cambios pendientes y actualiza la rama principal con `git switch main` y `git pull --ff-only`.
2. Crea una rama para la tarea, por ejemplo `git switch -c feature/perfiles-consumo`. Mantén el código en `mercado_energetico/` y utiliza el historial de Git para consultar versiones anteriores.
3. Ejecuta el escenario afectado y revisa los cambios con `git status --short` y `git diff`.
4. Añade los archivos de la tarea con `git add`, comprueba el contenido con `git diff --cached` y crea el commit.
5. Sube la rama con `git push -u origin HEAD` y abre una pull request hacia `main`. Describe el cambio, el escenario de prueba y el resultado obtenido.
