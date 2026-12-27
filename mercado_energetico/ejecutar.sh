#!/usr/bin/env bash
# ==============================================================================
# COMPARATIVA AUTOMATICA DE LOS 5 MECANISMOS (Linux y macOS)
# Equivalente a ejecutar_comparativa.bat
# Uso opcional: ./ejecutar.sh [numViviendas] [viviendasPorPlanta]
# Ejemplo:      ./ejecutar.sh 100 10
# ==============================================================================
cd "$(dirname "$0")" || exit 1

NUM_VIV="${1:-12}"
VIV_PLANTA="${2:-3}"

# Cambia estas variables para lanzar lotes de 20 semillas o filtrar micro-ventas
SEMILLAS="42"
MIN_KWH=0.01
LOG_DETALLADO=true

# Descomenta la siguiente linea SOLO si quieres empezar resumen_comparativo.csv desde cero:
# rm -f resultados/resumen_comparativo.csv

echo "============================================================================"
echo "Comparativa: N=$NUM_VIV | Viv/planta=$VIV_PLANTA | Min=$MIN_KWH kWh | Semillas=$SEMILLAS"
echo "Los resultados se anaden a resultados/resumen_comparativo.csv"
echo "============================================================================"

for S in $SEMILLAS; do
    for M in SIN_MERCADO SUBASTA_UNIFORME SUBASTA_DISCRIMINATORIA CNP BILATERAL; do
        echo
        echo "------------------------------------------------------------------------"
        echo "[EJECUTANDO] Mecanismo=$M | N=$NUM_VIV | Viv/planta=$VIV_PLANTA | Semilla=$S"
        echo "------------------------------------------------------------------------"
        if ! ./gradlew run -Dmecanismo="$M" -Dsemilla="$S" -DnumViviendas="$NUM_VIV" \
            -DviviendasPorPlanta="$VIV_PLANTA" -DminIntercambioKwh="$MIN_KWH" \
            -DaveriaBateria=false -DmostrarWeb=false -DpausaMs=0 \
            -DlogDetallado="$LOG_DETALLADO" -DsalirAlFinalizar=true; then
            echo "[ERROR] Fallo en el escenario $M (semilla $S)"
            exit 1
        fi
    done
done

echo
echo "============================================================================"
echo "Comparativa finalizada. Revisa resultados/resumen_comparativo.csv y log/"
echo "============================================================================"
