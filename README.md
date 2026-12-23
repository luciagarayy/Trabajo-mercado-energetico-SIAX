# Trabajo Mercado Energético – SIAX

Sistemas Basados en Agentes · 4.º Grado en Inteligencia Artificial

El código se mantiene en [mercado_energetico](mercado_energetico/README.md). Consulta los [ejemplos de ejecución](mercado_energetico/ejecuciones.txt) y la [guía de parámetros](mercado_energetico/hiperparametros.txt).

## Ejecutar la simulación

Usamos **JDK 21** como referencia. Comprueba que `java -version` y `javac -version` muestran la versión esperada en la misma terminal que vas a usar. El Gradle Wrapper del proyecto descarga Gradle 9.2.0 y las dependencias en la primera ejecución. Necesitarás conexión a Internet.

Abre la raíz del repositorio en VS Code. El proyecto Gradle está dentro de la carpeta `mercado_energetico`. En WSL, abre VS Code desde Arch Linux con `code .` y utiliza la terminal de WSL.

### Linux, WSL o macOS

```bash
cd "mercado_energetico"
./gradlew run
```

### Windows con PowerShell

```powershell
Set-Location "mercado_energetico"
.\gradlew.bat run
```

Con la configuración inicial, abre [el visor local](http://127.0.0.1:8080) cuando arranque el servidor. El escenario usa subasta uniforme, 12 viviendas, 5 por planta, semilla 42 y 96 periodos. La prueba de avería de batería está activada. Al terminar, usa el botón de cierre del visor o pulsa Ctrl+C en la terminal.

### Probar sin cambiar la configuración del grupo

Desde la carpeta del proyecto, este ejemplo usa el escenario sin mercado y desactiva el visor y la pausa. En PowerShell sustituye `./gradlew` por `.\gradlew.bat`.

```bash
./gradlew run -Dmecanismo=SIN_MERCADO -DmostrarWeb=false -DpausaMs=0 -DsalirAlFinalizar=true
```

- **Configuración compartida.** `escenario.properties` define los valores por defecto. Consulta `propsPermitidas` en `build.gradle` para ver qué parámetros puedes cambiar desde la terminal.
- **Arranque.** La tarea `generarJcm` reconstruye `comunidad_energetica.jcm` antes de `run`. Para cambiar las declaraciones de agentes, revisa `src/java/comunidad/GeneradorEscenario.java`.
- **Resultados.** Otra ejecución con el mismo mecanismo, tamaño y semilla puede sobrescribir el log y el CSV por intervalos. El resumen comparativo acumula filas. Guarda aparte los experimentos que quieras conservar. La tarea `clean` borra también `log/`.
- **Ejemplo inicial.** El [log](https://github.com/luciagarayy/Trabajo-mercado-energetico-SIAX/tree/5d2d132b9eb951a353439abefa45fd3c533f2ea0/mercado_energetico%205/log) y los [CSV](https://github.com/luciagarayy/Trabajo-mercado-energetico-SIAX/tree/5d2d132b9eb951a353439abefa45fd3c533f2ea0/mercado_energetico%205/resultados) del commit `5d2d132` siguen disponibles en el historial.
- **Datos anteriores.** El [commit 86149ac](https://github.com/luciagarayy/Trabajo-mercado-energetico-SIAX/tree/86149acec0c10f86851507d4745659e1d1fda77e) conserva las versiones 5 y 6. El resumen de esa copia mezcla Wh y kWh. Genera un resumen nuevo para comparar mecanismos. Guarda los resultados que quieras publicar en una carpeta separada con su configuración y commit.

## Trabajo en equipo

Usa siempre la carpeta `mercado_energetico/`. Crea ramas para las tareas y consulta el historial de Git para recuperar versiones anteriores.

1. Desde la raíz y con los cambios anteriores guardados, actualiza `main` con `git switch main` y `git pull --ff-only`.
2. Crea una rama por tarea, por ejemplo `git switch -c fix/ahorro`.
3. Prueba el cambio. Revisa `git status --short` y `git diff`. Añade rutas concretas con `git add` y comprueba `git diff --cached` antes del commit.
4. Sube tu rama con `git push -u origin HEAD` y abre una pull request hacia `main`. Indica qué cambiaste, cómo lo probaste y qué resultado obtuviste.

## Integrantes
