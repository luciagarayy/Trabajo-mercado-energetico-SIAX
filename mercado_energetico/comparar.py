"""Lotes reproducibles de SIAX. Ejecutar por separado del visor y de otros lotes."""
import argparse
import csv
import hashlib
import os
import re
import shutil
import subprocess as sp
import sys
import uuid
from datetime import datetime
from decimal import Decimal as D, InvalidOperation
from pathlib import Path

RAIZ = Path(__file__).resolve().parent
SALIDA = RAIZ / "resultados"
MECANISMOS = ("SIN_MERCADO", "SUBASTA_UNIFORME", "SUBASTA_DISCRIMINATORIA", "CNP", "BILATERAL")
# El control se vuelve a ejecutar para cada combinación de parámetros y semilla.
CASOS = {"base": (4, "0.61"), "solar": (5, "1.0"), "moderado": (4, "0.56")}
CONTROLES = {
    "coste_referencia_eur": "coste_neto_eur", "compra_referencia_kwh": "compra_red_kwh",
    "vertido_referencia_kwh": "vertido_red_kwh", "carga_referencia_kwh": "carga_final_baterias_kwh",
}
INDICADORES = ("energia_p2p_kwh", "compra_red_kwh", "vertido_red_kwh", "margen_p2p_eur",
               "coste_neto_eur", "coste_referencia_eur", "ahorro_vs_sin_mercado_eur",
               "carga_final_baterias_kwh", "delta_carga_final_kwh", "error_balance_kwh",
               "timeouts_bilaterales", "ahorro_con_carga_a_tarifa_eur")


def guardar(ruta, filas, campos=None):
    tmp = ruta.with_suffix(".tmp")
    with tmp.open("w", newline="", encoding="utf-8") as f:
        out = csv.DictWriter(f, fieldnames=campos or list(filas[0]))
        out.writeheader()
        out.writerows(filas)
    tmp.replace(ruta)


def leer(ruta):
    with ruta.open(encoding="utf-8-sig", newline="") as f:
        yield from csv.DictReader(f)


def exigir(condicion, mensaje):
    if not condicion:
        raise ValueError(mensaje)


def incidencias_arranque(consola):
    """Diagnóstico del agente. Una salida de Java con código 0 puede ocultar un fallo."""
    if not consola.is_file():
        return ""
    denegadas = set()
    eventos = False
    with consola.open(encoding="utf-8", errors="replace") as f:
        for linea in f:
            if "RESUMEN FINAL" in linea:
                break  # los avisos al desmontar el MAS no corresponden a admision
            for ag, m in re.findall(r"mission_permission\(([^,()]+),([^,()]+),", linea):
                denegadas.add((ag, m))
            if ("Exception in fetching events from the context" in linea
                    or "at jaca.CAgentArch.perceiveRemovedOP(" in linea):
                eventos = True
    avisos = []
    if denegadas:
        avisos.append("Moise denegó " + ", ".join(f"{m} a {ag}" for ag, m in sorted(denegadas)))
    if eventos:
        avisos.append("JaCa comunicó un fallo de percepción durante la ejecución")
    return " · ".join(avisos)


def validar(salida, ident, mecanismo, n, semilla, periodos, caso, planta, control):
    """Una y solo una fila propia, todos los intervalos y un control emparejado."""
    filas = []
    for archivo in ("resumen_comparativo.csv", "resumen_excluidas.csv"):
        ruta = salida / archivo
        if ruta.is_file():
            filas += [(archivo, v) for v in leer(ruta) if v.get("id_experimento") == ident]
    exigir(len(filas) == 1, f"Se esperaban 1 fila propia y hay {len(filas)}")
    archivo, fila = filas[0]
    exigir(archivo == "resumen_comparativo.csv" and fila["estado"] == "COMPLETA",
           f"Excluida por el simulador ({fila['estado']})")
    parametros = {"mecanismo": mecanismo, "n_viviendas": n, "semilla": semilla}
    for k, v in dict(parametros, periodos_cerrados=periodos, intervalos_previstos=periodos,
                     avisos_barrera=0, periodos_parciales=0, viviendas_por_planta=planta,
                     paneles_base=CASOS[caso][0]).items():
        exigir(fila[k] == str(v), f"Campo inesperado {k}={fila[k]}")
    exigir(D(fila["factor_demanda"]) == D(CASOS[caso][1]), "Demanda inesperada")
    exigir(all(D(fila[k]).is_finite() for k in INDICADORES), "Indicador no finito")
    exigir(abs(D(fila["error_balance_kwh"])) <= D("0.001"), "Descuadre energético")
    ruta = salida / f"metricas_{ident}_{mecanismo.lower()}_n{n}_s{semilla}.csv"
    series = list(leer(ruta))
    exigir([int(v["intervalo"]) for v in series] == list(range(1, periodos+1)),
           "Intervalos ausentes, repetidos o desordenados")
    exigir(all(v[k] == str(val) for v in series for k, val in parametros.items()), "Serie de otro caso")
    exigir(sum(D(v["energia_p2p_kwh"]) for v in series) == D(fila["energia_p2p_kwh"]), "P2P incoherente")
    if mecanismo == "SIN_MERCADO":
        exigir(D(fila["energia_p2p_kwh"]) == 0, "Control con compraventa interna")
        control = fila
    exigir(control is not None, "Sin control válido para comparar")
    for k in ("semilla", "n_viviendas", "viviendas_por_planta", "paneles_base", "clima",
              "porcentaje_baterias", "politica_reserva", "plan_b_comprador", "reserva_base_pct", "tarifa_compra", "tarifa_venta", "factor_demanda",
              "desfase_max_intervalos", "solar_kwh", "consumo_kwh", "carga_inicial_baterias_kwh"):
        exigir(fila[k] == control[k], f"Escenario distinto del control en {k}")
    for k, real in CONTROLES.items():
        exigir(D(fila[k]) == D(control[real]), f"Referencia distinta de SIN_MERCADO en {k}")
    coste = D(fila["coste_neto_eur"])
    exigir(coste == -D(fila["beneficio_neto_eur"]), "Signo de la factura incoherente")
    exigir(D(fila["ahorro_vs_sin_mercado_eur"]) == D(control["coste_neto_eur"])-coste,
           "Diferencia de facturas inconsistente")
    exigir(D(fila["delta_carga_final_kwh"]) ==
           D(fila["carga_final_baterias_kwh"])-D(control["carga_final_baterias_kwh"]), "Carga incoherente")
    estimacion = D(fila["ahorro_vs_sin_mercado_eur"]) + D(fila["delta_carga_final_kwh"])*D(fila["tarifa_compra"])
    exigir(abs(estimacion-D(fila["ahorro_con_carga_a_tarifa_eur"])) <= D("0.000005"),
           "Sensibilidad al valor terminal inconsistente")
    return fila


def preparar():
    gradle = "gradlew.bat" if os.name == "nt" else "./gradlew"
    sp.run([gradle, "prepararLote"], cwd=RAIZ, check=True, timeout=900)


def version_codigo():
    """Commit con el que se lanza el lote. Basta para recuperar el codigo sin copiarlo."""
    try:
        def git(*a):
            return sp.run(["git", *a], cwd=RAIZ, capture_output=True, text=True, check=True, timeout=30).stdout.strip()
        cambios = git("diff", "HEAD", "--ignore-space-at-eol", "--stat", "--", ".")
        return git("rev-parse", "HEAD") + (" con cambios sin guardar" if cambios else "")
    except (sp.SubprocessError, OSError):
        return "desconocida"


def huella_codigo():
    """El lote lee el codigo del propio proyecto, sin copiarlo. La huella detecta si cambia a mitad."""
    h = hashlib.sha256()
    for base in (RAIZ / "src", RAIZ / "build/classes"):
        for f in sorted(p for p in base.rglob("*") if p.is_file()):
            h.update(f.relative_to(RAIZ).as_posix().encode())
            h.update(f.read_bytes())
    return h.hexdigest()


def ejecutar(op, caso, semilla, mecanismo, ident, consola):
    paneles, factor = CASOS[caso]
    ajustes = dict(idExperimento=ident, mecanismo=mecanismo, semilla=semilla, numViviendas=op.n,
                   viviendasPorPlanta=op.planta, totalIntervalos=op.periodos,
                   panelesBasePorVivienda=paneles, factorDemanda=factor, pausaMs=0,
                   mostrarWeb="false", salirAlFinalizar="true", averiaBateria="false",
                   averiaSolar="false", averiaPermutador="false", pruebaTimeout="false",
                   logDetallado="true", rutaFuentes=(RAIZ / "src").as_posix())
    if op.bilateral_ms is not None:
        ajustes["bilateralTimeoutMs"] = op.bilateral_ms
    if op.politica_reserva:
        ajustes["politicaReserva"] = op.politica_reserva
    if op.reserva is not None:
        ajustes["reservaBatPct"] = op.reserva
    if op.plan_b:
        ajustes["planBComprador"] = op.plan_b
    if op.admision_ms is not None:
        ajustes["admisionMs"] = op.admision_ms
    if op.trabajo_ms is not None:
        ajustes["trabajoMs"] = op.trabajo_ms
    if op.clima:
        ajustes["clima"] = op.clima
    if op.limite is not None:
        ajustes["limiteParticipantesRonda"] = op.limite
    if op.pct_a is not None:
        ajustes.update(pctPerfilA=op.pct_a, pctPerfilB=0, pctPerfilC=100 - op.pct_a, pctPerfilD=0)
    if op.prueba:
        ajustes["socInicialPct"] = 90
    cmd = ["java", "@" + str(RAIZ / "build/siax.args"), "-Djava.awt.headless=true"]
    memoria = op.memoria or ("5g" if op.n >= 100 else "")
    if memoria:
        cmd.append("-Xmx" + memoria)
    cmd.extend(f"-D{k}={v}" for k, v in ajustes.items())
    with consola.open("wb") as f:
        for orden in (["comunidad.GeneradorEscenario"],
                      ["jacamo.infra.JaCaMoLauncher", "comunidad_energetica.jcm",
                       "--log-conf", "consola.properties"]):
            sp.run(cmd+orden, cwd=consola.parent.parent, stdout=f, stderr=sp.STDOUT, check=True, timeout=op.timeout)


def lote(op):
    marca = datetime.now().strftime("%Y%m%d_%H%M%S_") + uuid.uuid4().hex[:6]
    if op.nombre:
        marca = op.nombre + "_" + marca
    if op.prueba:
        marca = "prueba_" + marca
    carpeta = SALIDA / "lotes" / marca
    # Arriba, solo resultados. Lo necesario para revisar una ejecución va en detalle/.
    detalle = carpeta / "detalle"
    datos = detalle / "resultados"
    for d in (carpeta / "viviendas", detalle / "log", detalle / "consola", datos):
        d.mkdir(parents=True)
    # El manejador gráfico que JaCaMo carga por defecto requiere una pantalla.
    (detalle / "consola.properties").write_text(
        "handlers=java.util.logging.ConsoleHandler\n.level=INFO\njava.util.logging.ConsoleHandler.level=INFO\n",
        encoding="ascii")
    (detalle / "opciones.txt").write_text(
        f"codigo={version_codigo()}\n" + "".join(f"{k}={v}\n" for k, v in vars(op).items()), encoding="utf-8")
    shutil.copy2(RAIZ / "escenario.properties", detalle)
    plan = [dict(caso=c, semilla=s, mecanismo=m, estado="PENDIENTE", id_experimento="", motivo="")
            for c in op.casos for s in op.semillas for m in MECANISMOS]
    print(f"{len(plan)} ejecuciones previstas. Seguimiento en {carpeta}", flush=True)
    guardar(detalle / "estado.csv", plan)
    preparar()
    huella = huella_codigo()
    control = None
    intentos, buenas = [], []
    for i, fila in enumerate(plan, 1):
        caso, semilla, m = fila["caso"], fila["semilla"], fila["mecanismo"]
        if m == "SIN_MERCADO":
            control = None
        for vuelta in range(op.reintentos+1):
            ident = f"{marca}_{caso}_{i}_{vuelta+1}"
            fila.update(estado="EN_CURSO", id_experimento=ident, motivo="")
            guardar(detalle / "estado.csv", plan)
            print(f"[{i}/{len(plan)}] {caso} s{semilla} {m} · intento {vuelta+1}", flush=True)
            consola = detalle / "consola" / (ident + ".txt")
            incidencia = ""
            try:
                ejecutar(op, caso, semilla, m, ident, consola)
                exigir(huella_codigo() == huella, "El código cambió durante la ejecución")
                incidencia = incidencias_arranque(consola)
                exigir(not incidencia, incidencia)
                r = validar(datos, ident, m, op.n, semilla, op.periodos, caso, op.planta, control)
                if op.politica_reserva:
                    exigir(r["politica_reserva"] == op.politica_reserva, "Política inesperada")
                if op.plan_b:
                    exigir(r["plan_b_comprador"] == op.plan_b, "Plan B inesperado")
                if op.reserva is not None:
                    exigir(int(r["reserva_base_pct"]) == max(20, op.reserva), "Reserva inesperada")
            except (sp.SubprocessError, OSError, ValueError, KeyError, TypeError, InvalidOperation, csv.Error) as e:
                motivo = str(e)
                if not incidencia:
                    traza = incidencias_arranque(consola)
                    if traza:
                        motivo += " · " + traza
                log = detalle / "log" / f"simulacion_{ident}_{m.lower()}_n{op.n}_s{semilla}.log"
                if log.is_file():
                    with log.open(encoding="utf-8", errors="replace") as f:
                        aviso = next((v.strip() for v in f if "[INCOMPLETA]" in v), "")
                    if aviso:
                        motivo += " · " + aviso
                fila.update(estado="EXCLUIDA", motivo=motivo)
                print("  EXCLUIDA", motivo, "· Traza", consola.name, flush=True)
            else:
                if m == "SIN_MERCADO":
                    control = r
                fila.update(estado="VALIDADA")
                buenas.append(dict(caso=caso, id_control=control["id_experimento"], **r))
                guardar(carpeta / "comparacion.csv", buenas)
                sufijo = f"{m.lower()}_n{op.n}_s{semilla}.csv"
                shutil.copy2(datos / f"viviendas_{ident}_{sufijo}",
                             carpeta / "viviendas" / f"{caso}_semilla{semilla:02d}_{m.lower()}.csv")
                print("  Ahorro", r["ahorro_vs_sin_mercado_eur"], "€ · Δ carga",
                      r["delta_carga_final_kwh"], "kWh · esperas bilaterales agotadas",
                      r["timeouts_bilaterales"], flush=True)
            intentos.append(fila.copy())
            guardar(detalle / "intentos.csv", intentos)
            guardar(detalle / "estado.csv", plan)
            if huella_codigo() != huella:
                print("Lote detenido: el código del proyecto ha cambiado (¿otra rama?). "
                      f"Lo validado hasta ahora sirve. Vuelve a lanzarlo. {carpeta}")
                return 2
            if fila["estado"] == "VALIDADA" or (control is None and m != "SIN_MERCADO"):
                break
    print(f"Validadas {len(buenas)}/{len(plan)}. Intentos {len(intentos)}. Revisa {carpeta}")
    if op.prueba:
        print("Prueba técnica de tres intervalos. Excluir de los resultados del trabajo.")
    return 0 if len(buenas) == len(plan) else 1


# Experimentos del plan. E1 es la orden normal, sin --experimento. Cada variante es un lote.
EXPERIMENTOS = {
    "E2": [dict(nombre="E2_sol_fuerte", clima="SOL_FUERTE"), dict(nombre="E2_nublado", clima="NUBLADO")],
    "E3": [dict(nombre=f"E3_estrategicos_{p:03d}", pct_a=p) for p in (0, 25, 50, 100)],
    # Con mas viviendas el primer periodo tarda mas. El plazo solo se agota si falta alguien.
    "E4": [dict(nombre=f"E4_viviendas_{n:03d}", n=n, limite=n, admision_ms=a, trabajo_ms=3 * a)
           for n, a in ((12, 10000), (50, 60000), (100, 180000))],
}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("n", type=int, nargs="?", default=12)
    p.add_argument("planta", type=int, nargs="?", default=5)
    p.add_argument("--politica-reserva", choices=("FIJA", "HORARIA", "PREVISION", "ESTIMADA"))
    p.add_argument("--reserva", type=int, help="Porcentaje base para ventas, de 0 a 100")
    p.add_argument("--plan-b", choices=("true", "false"),
                   help="Plan B del comprador en CNP y BILATERAL. Sin indicarlo, el de escenario.properties")
    p.add_argument("--semillas", default="42", help="Una semilla, lista 1,4,42 o rango inclusivo 1-20")
    p.add_argument("--casos", default="base", help="Lista de base,solar,moderado")
    p.add_argument("--prueba", action="store_true", help="Solo 3 periodos con carga inicial del 90 por ciento")
    p.add_argument("--timeout", type=int, default=1800, help="Segundos máximos por proceso Java")
    p.add_argument("--reintentos", type=int, default=0)
    p.add_argument("--bilateral-ms", type=int, help="Sin indicarlo, el de escenario.properties")
    p.add_argument("--admision-ms", type=int, help="Plazo de entrada contado desde la apertura")
    p.add_argument("--trabajo-ms", type=int, help="Plazo total del periodo desde la misma apertura")
    p.add_argument("--dias", type=int, default=2, help="Dias simulados, de 96 periodos")
    p.add_argument("--clima", choices=("VARIABLE", "SOL_FUERTE", "NORMAL", "NUBLADO"))
    p.add_argument("--pct-a", type=int, help="Porcentaje de estrategicos; el resto son sinceros (C)")
    p.add_argument("--limite", type=int, help="Viviendas por ronda de subasta")
    p.add_argument("--memoria", help="Memoria de Java, por ejemplo 6g. Con 100 viviendas o mas usa 5g")
    p.add_argument("--experimento", choices=tuple(EXPERIMENTOS),
                   help="E2 clima, E3 porcentaje de estrategicos o E4 tamano, un lote por variante")
    op = p.parse_args()
    op.nombre = ""
    if op.dias < 1 or (op.limite is not None and op.limite < 2) or (op.pct_a is not None and not 0 <= op.pct_a <= 100):
        p.error("Comprueba --dias, --limite y --pct-a")
    if any(v is not None and v <= 0 for v in (op.admision_ms, op.trabajo_ms, op.bilateral_ms)):
        p.error("Los plazos deben ser positivos")
    if op.admision_ms and op.trabajo_ms and op.admision_ms >= op.trabajo_ms:
        p.error("El plazo total debe ser mayor que el de admisión")
    if op.reserva is not None and not 0 <= op.reserva <= 100:
        p.error("Reserva fuera de 0..100")
    op.periodos = 3 if op.prueba else 96 * op.dias
    op.casos = list(dict.fromkeys(op.casos.split(",")))
    if not set(op.casos) <= set(CASOS) or min(op.n-1, op.planta, op.timeout) < 1 or op.reintentos < 0:
        p.error("Comprueba los casos, viviendas, plazos y reintentos")
    try:
        if "-" in op.semillas:
            a, b = map(int, op.semillas.split("-"))
            op.semillas = range(a, b+1)
        else:
            op.semillas = list(dict.fromkeys(map(int, op.semillas.split(","))))
        exigir(len(op.semillas) > 0, "Rango vacío")
    except (ValueError, OverflowError):
        p.error("Usa una lista como 1,2,42 o un rango creciente como 1-20")
    if not op.experimento:
        return lote(op)
    salida = 0
    for variante in EXPERIMENTOS[op.experimento]:
        print(f"== {variante['nombre']}", flush=True)
        codigo = lote(argparse.Namespace(**{**vars(op), **variante}))
        if codigo == 2:
            return codigo
        salida = max(salida, codigo)
    return salida


if __name__ == "__main__":
    sys.exit(main())
