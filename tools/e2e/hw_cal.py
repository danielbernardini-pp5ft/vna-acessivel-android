#!/usr/bin/env python3
"""Executa passos de calibração no NanoVNA-H4 real pelo app (sem gravar em slot).

Uso:
  python hw_cal.py prep 30 40 11
  python hw_cal.py step reset short
"""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")

# No firmware real 1.2.44 as respostas de cal costumam ser vazias.
# O log deve conter o rótulo e a resposta (mesmo vazia); o estado vem de calStatusText.
STEPS = {
    "reset": ("buttonReset", "RESET", "", True, False, None),
    "open": ("buttonOpen", "OPEN", "", True, True, None),
    "short": ("buttonShort", "SHORT", "", True, True, None),
    "load": ("buttonLoad", "LOAD", "", True, True, None),
    "thru": ("buttonThru", "THRU", "", True, True, None),
    "isoln": ("buttonIsoln", "ISOLN", "", True, True, None),
    "done": ("buttonDone", "DONE", "", True, False, None),
    "calon": ("buttonCalOn", "CAL ON", "", False, False, None),
    "caloff": ("buttonCalOff", "CAL OFF", "", False, False, None),
}


def ensure_calibration_screen(dev):
    ns = dev.dump()
    if dev.by_id(ns, "calStartField"):
        return
    if not dev.by_text(ns, "VNA Acessível", exact=True):
        try:
            dev.back_to_main()
        except Failure:
            pass
    dev.open_area("button_calibration", "Calibração")
    dev.wait(lambda ns2: dev.by_id(ns2, "calStartField"), timeout=12.0, what="tela Calibração")


def read_log(dev, label, expected, tries=10):
    for _ in range(tries):
        ns = dev.dump()
        n = dev.by_id(ns, "logText")
        if n and (label + ":") in n["text"] and (not expected or expected in n["text"]):
            return n["text"]
        if n is None:
            dev.swipe_up()
        else:
            time.sleep(0.4)
    raise Failure(f"log de {label} não contém '{expected}'")


def prep(dev, start, stop, points):
    ns = dev.dump()
    if not dev.by_text(ns, "VNA Acessível", exact=True):
        dev.back_to_main()
    dev.open_area("button_calibration", "Calibração")
    dev.set_field("calStartField", start)
    dev.set_field("calStopField", stop)
    dev.set_field("calPointsField", points)
    dev.tap_id("buttonApplyRange")
    dev.wait_id_text("logText", "Faixa aplicada no equipamento", timeout=30.0, what="faixa aplicada")
    print("Faixa aplicada:", start, "-", stop, "MHz,", points, "pontos", flush=True)


def run_step(dev, name):
    if name not in STEPS:
        raise Failure(f"passo desconhecido: {name}")
    button_id, label, expected, confirm, check_status, slot = STEPS[name]
    if slot is not None:
        dev.set_field("slotField", slot)
    dev.tap_id(button_id)
    if confirm:
        n = dev.wait(lambda ns: dev.by_text(ns, "Confirmar", cls="Button"),
                     timeout=15.0, what=f"diálogo {label}")
        dev.tap_node(n)
        time.sleep(0.4)
    log = read_log(dev, label, expected)
    tail = [ln for ln in log.strip().split("\n")[-5:]]
    print(f"[{label}] OK: " + " | ".join(tail), flush=True)
    if check_status:
        for _ in range(4):
            dev.swipe_down()
        ns = dev.dump()
        st = dev.by_id(ns, "calStatusText")
        print("  Estado bruto:", st["text"] if st else "não visível", flush=True)
        for _ in range(4):
            dev.swipe_up()
        time.sleep(0.3)
        ns = dev.dump()
        n = dev.by_id(ns, "logText")
        if n:
            tail = n["text"].strip().split("\n")
            print("  Log (últimas linhas):", " | ".join(tail[-3:]), flush=True)


def main():
    args = sys.argv[1:]
    if not args:
        print("uso: hw_cal.py prep <ini> <fim> <pts> | step <passo> [passo...]")
        return 2
    dev = Device(SERIAL)
    try:
        ensure_calibration_screen(dev)
        if args[0] == "prep" and len(args) == 4:
            prep(dev, args[1], args[2], args[3])
            return 0
        if args[0] == "step":
            for name in args[1:]:
                run_step(dev, name)
            return 0
        print("argumentos inválidos")
        return 2
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1


if __name__ == "__main__":
    sys.exit(main())
