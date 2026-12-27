@echo off
setlocal

REM ============================================================================
REM COMPARATIVA AUTOMATICA DE LOS 5 MECANISMOS (Version 6)
REM Uso opcional: ejecutar_comparativa.bat [numViviendas] [viviendasPorPlanta]
REM Ejemplo:      ejecutar_comparativa.bat 100 10
REM ============================================================================
set NUM_VIV=%~1
if "%NUM_VIV%"=="" set NUM_VIV=12

set VIV_PLANTA=%~2
if "%VIV_PLANTA%"=="" set VIV_PLANTA=3

REM Cambia estas variables para lanzar lotes de 20 semillas o filtrar micro-ventas
set SEMILLAS=42
set MIN_KWH=0.01
set LOG_DETALLADO=true

REM Descomenta la siguiente linea SOLO si quieres empezar resumen_comparativo.csv desde cero:
REM if exist resultados\resumen_comparativo.csv del /f /q resultados\resumen_comparativo.csv

echo ============================================================================
echo Comparativa: N=%NUM_VIV% ^| Viv/planta=%VIV_PLANTA% ^| Min=%MIN_KWH% kWh ^| Semillas=%SEMILLAS%
echo Los resultados se anaden a resultados\resumen_comparativo.csv
echo ============================================================================

for %%S in (%SEMILLAS%) do (
    for %%M in (SIN_MERCADO SUBASTA_UNIFORME SUBASTA_DISCRIMINATORIA CNP BILATERAL) do (
        echo.
        echo ------------------------------------------------------------------------
        echo [EJECUTANDO] Mecanismo=%%M ^| N=%NUM_VIV% ^| Viv/planta=%VIV_PLANTA% ^| Semilla=%%S
        echo ------------------------------------------------------------------------
        call gradlew.bat run -Dmecanismo=%%M -Dsemilla=%%S -DnumViviendas=%NUM_VIV% -DviviendasPorPlanta=%VIV_PLANTA% -DminIntercambioKwh=%MIN_KWH% -DaveriaBateria=false -DmostrarWeb=false -DpausaMs=0 -DlogDetallado=%LOG_DETALLADO% -DsalirAlFinalizar=true
        if errorlevel 1 (
            echo [ERROR] Fallo en el escenario %%M ^(semilla %%S^)
            exit /b 1
        )
    )
)

echo.
echo ============================================================================
echo Comparativa finalizada. Revisa resultados\resumen_comparativo.csv y log\
echo ============================================================================
pause