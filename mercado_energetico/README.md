# Comunidad Energética Local — Sistema Multiagente en JaCaMo

Simulación multiagente de un mercado energético P2P en un bloque de viviendas con instalación solar compartida, almacenamiento doméstico heterogéneo y permutador central, desarrollada en **JaCaMo 1.3.1** (Jason + CArtAgO + Moise).

## Ejecución

En esta carpeta utiliza `./gradlew run -DidExperimento=demostracion` con JDK 21. En Windows usa `.\gradlew.bat`. Gradle genera el JCM desde [escenario.properties](escenario.properties). Las opciones `-D` prevalecen para esa ejecución. Véanse [parámetros](hiperparametros.txt) y [ejemplos](ejecuciones.txt).

- [Visor principal](http://127.0.0.1:8080/). En Resumen, elige acumulado o periodo para la ficha y la tabla. El gráfico recupera la serie del servidor. En Edificio, el saldo local corresponde a los 15 minutos indicados, después del uso propio de batería y antes de P2P. Para el conjunto de periodos cerrados elige la capa de red acumulada.
- [Visor clásico](http://127.0.0.1:8080/clasico). Es la interfaz anterior con etiquetas de margen corregidas. Ambas vistas controlan la misma ejecución. Si el puerto está ocupado, cambia `-DpuertoWeb=8081` y adapta ambas URL.
- Al finalizar, guarda el resumen si quieres consultarlo sin el servidor. El botón de cierre finaliza la ejecución compartida. Los controles de red requieren el servidor abierto.

## Qué coordina cada agente

1. El gestor inicializa los servicios comunes y abre el periodo. La ventana de admisión se cierra al entrar todas las viviendas o al vencer el plazo. Un alta tardía puede recuperar la apertura vigente. El reloj admite una única entrada por identidad y periodo. Una vivienda que pierde la ventana vuelve a intentarlo en el siguiente.
2. Una vivienda admitida obtiene su demanda y su producción, prioriza el consumo propio, carga o descarga su batería y publica su posición sin esperar a las demás. Solo vende energía almacenada por encima de la reserva. La reserva protege frente a ventas. La vivienda puede gastarla para autoconsumo. Sin batería puede comprar para su déficit y verter sobrantes a la red.
3. En subasta se agrupan las órdenes por orden de llegada y cupo. Cada corte requiere ambas partes para casar. La ronda final se reserva para el catálogo cerrado. El precio uniforme se fija por ronda y el discriminatorio por cruce. En CNP y bilateral los compradores pueden empezar cuando aparecen ofertas y revisar nuevos vendedores al cierre. Con `plan_b_comprador=true`, si ningún vecino entra en la puja máxima del comprador, este acepta el precio más barato (CNP) o el mínimo del vendedor (bilateral) siempre que mejore a la red. Cada uso se anota como `[PLAN B]` en el log y se cuenta en `usos_plan_b`. Las respuestas y entregas pendientes deben resolverse antes de liquidar.
4. El gestor comprueba el conjunto admitido y la ausencia de reservas pendientes. Una vivienda admitida acredita las metas colectivas de preparación e intercambio tras esa verificación. El gestor calcula el balance y liquida una vez por vivienda admitida. Solo entonces abre el siguiente intervalo de 15 minutos.

En Moise el plan paralelo de G1, G2 y G3 permite solapamiento entre viviendas. El plan de cada vivienda exige G1 antes de publicar para G3. El cierre de G2 consolida el balance del grupo. La secuencia hacia G4 impone una sincronización de cierre. El XML define roles y obligaciones, Jason lleva las decisiones y CArtAgO registra el estado y comprueba restricciones. El fichero JCM generado asigna los roles.

## Qué significan los resultados

- La energía se anota en kWh con cuatro decimales. Los importes se redondean por operación a cinco decimales. El balance se comprueba como solar + compra a red + carga inicial − consumo − vertido − carga final − pérdidas. La tolerancia es 0,001 kWh.
- `coste_neto_eur` suma gastos menos ingresos. `beneficio_neto_eur` tiene el signo inverso. El pago interno de un comprador es el ingreso de otro vecino. Con las tarifas fijas importan las compras y los vertidos externos, y el redondeo por operación.
- `margen_p2p_eur` sustituye a la antigua columna `ahorro_total_eur`. Compara los acuerdos con las tarifas de compra y vertido en ese momento. El Gini y las medias por perfil describen ese margen. Puede ser positivo aunque el coste conjunto permanezca igual.
- `ahorro_vs_sin_mercado_eur` es la factura de referencia menos la observada. `ReferenciaSinMercado` reproduce por vivienda la misma generación, consumo, batería inicial y regla de autoconsumo sin intercambios. Es un contador pasivo. El lote lo contrasta con una ejecución efectiva de `SIN_MERCADO`.
- `delta_carga_final_kwh` es la carga observada menos la de referencia. Un ahorro con carga menor puede trasladar compras al día siguiente. Se informa por separado. El modelo no incluye inversión, degradación, impuestos, términos fijos ni una valoración automática de la batería al cierre.
- La semilla fija el escenario sintético. El orden de llegada, los cupos y los tiempos de negociación pueden variar. Registrar los plazos, los `timeouts_bilaterales` y el equipo. Comparar mecanismos dentro de cada semilla y escenario antes de agregar resultados. Para una comparación conjunta de cinco mecanismos usar únicamente grupos completos e informar de todas las exclusiones.

## Ejecuciones y lotes

Las ejecuciones individuales escriben `log/simulacion_*.log` y `resultados/metricas_*.csv` con identificador, mecanismo, N y semilla. El resumen compatible se amplía. Un cambio de cabecera conserva la tabla anterior en otro archivo. Las averías forzadas, coberturas parciales o cierres inválidos se separan en `resumen_excluidas.csv` cuando es posible exportar.

`python3 comparar.py 12 5 --casos base,solar --semillas 42` compila una vez mediante Gradle y arranca una JVM independiente por caso e intento. Usa Python 3.9+ sin paquetes adicionales. Los resultados quedan en `resultados/lotes/<id>/`, sin copiar el proyecto: `detalle/opciones.txt` anota el commit con el que se lanzó. El lote lee el código del propio proyecto. Si cambia a mitad (por ejemplo, al cambiar de rama), se detiene y conserva lo validado. Las opciones del lote fijan semilla, mecanismo, tamaño, planta, paneles, factor de demanda y duración. El plazo bilateral solo se fija con `--bilateral-ms`. Se desactivan averías y visor. Los demás valores proceden de `escenario.properties`, que se guarda en `detalle/`. No lances otra simulación durante una tanda, porque alteraría los tiempos.

| Fichero del lote | Cómo se usa |
|---|---|
| `comparacion.csv` | Solo parejas validadas contra el control real. Se crea cuando hay resultados válidos. |
| `viviendas/` | Un CSV por ejecución validada, con el coste y el ahorro real de cada vivienda. |
| `detalle/estado.csv` | Una fila por ejecución prevista, desde antes de compilar. Permite localizar pendientes y exclusiones. |
| `detalle/intentos.csv` | Conserva los intentos fallidos y sus reintentos, cada uno con ID propio. |
| `detalle/resultados/`, `detalle/log/` y `detalle/consola/` | Resultados brutos e incidencias de cada proceso, incluso si falta una fila. |

Un fallo de preparación impide arrancar el lote. Un fallo individual deja constancia y se continúa con la siguiente ejecución. Un acuerdo de estado incierto invalida la ejecución porque liquidar de nuevo podría duplicar energía o dinero. Si el control falla, el grupo queda sin comparación. El proceso termina con código distinto de cero cuando quedan ejecuciones sin validar. Los vencimientos bilaterales ordinarios son resultados del protocolo y se contabilizan aparte.

## Estructura del proyecto

```text
mercado_energetico/
├── build.gradle                      Compilación y tareas JaCaMo/Gradle
├── escenario.properties              Configuración principal de hiperparámetros
├── comunidad_energetica.jcm          Generado automáticamente (no editar a mano)
├── visor.html                        Interfaz web opcional del edificio (HTML+CSS+JS)
├── visor_clasico.html                Interfaz original alternativa
├── comparar.py                       Verificación de experimentos y controles
├── ejecutar.sh                       Lanzador para Linux y macOS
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
    │   │   ├── ReferenciaSinMercado.java   Control contable sin intercambios
    │   │   └── GeneradorEscenario.java   Genera comunidad_energetica.jcm para N viviendas
    │   └── subasta/
    │       └── casar.java                Acción interna del agente subastador
    ├── env/comunidad/                Los 8 artefactos CArtAgO pasivos
    │   ├── Reloj.java                    Admisión, plazos, rondas y cierre por eventos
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

## Reserva y comparación de facturas

La política predeterminada es `ESTIMADA`: cada hogar vende solo lo que no va a necesitar hasta volver a cargar.
Para compararla con `FIJA`, `HORARIA` y `PREVISION` utiliza la misma semilla,
el mismo tamaño y el mismo factor de demanda. Consulta las franjas en `hiperparametros.txt`.
Los cuatro modos limitan la venta desde batería y permiten el autoconsumo por debajo del umbral.

```bash
./gradlew run -DidExperimento=hogar_p -DfactorDemanda=0.56 -DpoliticaReserva=PREVISION -DaveriaBateria=false
python3 comparar.py 12 5 --casos moderado --semillas 42 --politica-reserva PREVISION --reserva 50
```

El resumen conserva la factura y registra `politica_reserva` y `reserva_base_pct`. Al cambiar
la cabecera se guarda la tabla anterior en otro CSV. En una ejecución completa,
`ahorro_con_carga_a_tarifa_eur` suma al ahorro en factura el cambio de carga final respecto
al control multiplicado por la tarifa de compra. Es una sensibilidad al valor de la energía
al cierre.

Para ver quién gana y quién pierde, cada ejecución escribe `resultados/viviendas_*.csv` con el coste de cada
hogar, su coste sin mercado y su ahorro real. Ahí la carga final se valora a lo que daría verterla. El resumen
añade `precio_medio_eur`, `gini_ahorro_real` y `viviendas_que_pierden`.

`comparar.py` simula dos días por defecto. `--experimento` lanza E2 (clima), E3 (0, 25, 50 y 100 % de
estratégicos) o E4 (12, 50 y 100 viviendas), con un lote por variante.

Las simulaciones se reparten entre los núcleos. `comparar.py` mira los hilos y la memoria libre de cada equipo y
decide cuántas lanza a la vez; lo indica al empezar. Con `--paralelo 4` se fija a mano y con `--paralelo 1` van de
una en una, que es lo adecuado para comparar `tiempo_medio_ms`. La columna `simultaneas` deja constancia. Si
`timeouts_bilaterales` deja de ser 0, baja el número. Con 100
viviendas Java necesita unos 5 GB de memoria libre. Opciones para los experimentos: `--dias`, `--clima`, `--limite`
(viviendas por ronda) y `--pct-a` (porcentaje de estratégicos, el resto sinceros):

```bash
python3 comparar.py 12 5 --semillas 1-20 --reintentos 1
python3 comparar.py 12 5 --experimento E2 --semillas 1-20 --reintentos 1
python3 comparar.py 12 5 --experimento E3 --semillas 1-20 --reintentos 1
python3 comparar.py 12 5 --experimento E4 --semillas 1-3 --dias 1 --reintentos 1 --timeout 3600
```

Al finalizar, el visor conserva el último estado recibido. Recarga la página para ver otra ejecución.
