#!/usr/bin/env python3
"""Valida a calibração de faixa completa: varre 10 kHz-1,5 GHz (401 pts) e lê marcadores em várias frequências."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")
FREQS = ["0.01", "1", "30", "100", "500", "1000", "1500"]


def main():
    dev = Device(SERIAL)
    try:
        ns = dev.dump()
        if not dev.by_text(ns, "VNA Acessível", exact=True):
            dev.back_to_main()
        dev.open_area("button_sweep", "Varredura")
        dev.set_field("startField", "0.01")
        dev.set_field("stopField", "1500")
        dev.set_field("pointsField", "401")
        dev.tap_id("buttonStart")
        st = dev.wait_id_text("statusText", "Varredura concluída com 401 pontos", timeout=90.0,
                              what="varredura completa")["text"]
        print("STATUS:", st, flush=True)
        dev.back_to_main()
        dev.open_area("button_markers", "Marcadores")
        time.sleep(0.5)
        ns = dev.dump()
        chk = dev.by_id(ns, "interpolateCheck")
        if chk and not chk["checked"]:
            dev.tap_id("interpolateCheck")
        for f in FREQS:
            dev.set_field("markerFreqField", f)
            dev.tap_id("buttonCreateMarker")
            deadline = time.time() + 8.0
            detail = ""
            while time.time() < deadline:
                ns = dev.dump()
                n = dev.by_id(ns, "detailText")
                if n and "MHz" in n["text"]:
                    detail = n["text"]
                    break
                time.sleep(0.3)
            print(f"=== MARCADOR {f} MHz ===")
            print(detail or "sem detalhe")
        dev.back_to_main()
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
