@echo off
setlocal

REM ============================================================================
REM COMPARATIVA AUTOMATICA DE LOS 5 MECANISMOS (Version 5)
REM Cambia NUM_VIV y SEMILLAS para lanzar lotes estadisticos (Cap. 6)
REM ============================================================================
set NUM_VIV=12
set SEMILLAS=42
set LOG_DETALLADO=true

echo ============================================================================
echo Lanzando comparativa: N=%NUM_VIV% viviendas | Semillas: %SEMILLAS%
echo Los resultados se guardaran en resultados\resumen_comparativo.csv
echo ============================================================================

for %%S in (%SEMILLAS%) do (
    for %%M in (SIN_MERCADO SUBASTA_UNIFORME SUBASTA_DISCRIMINATORIA CNP BILATERAL) do (
        echo.
        echo ------------------------------------------------------------------------
        echo [EJECUTANDO] Mecanismo=%%M ^| N=%NUM_VIV% ^| Semilla=%%S
        echo ------------------------------------------------------------------------
        call gradlew.bat run -Dmecanismo=%%M -Dsemilla=%%S -DnumViviendas=%NUM_VIV% -DmostrarWeb=false -DpausaMs=0 -DlogDetallado=%LOG_DETALLADO% -DsalirAlFinalizar=true
    )
)

echo.
echo ============================================================================
echo Comparativa finalizada. Revisa resultados\resumen_comparativo.csv y log\
echo ============================================================================
pause