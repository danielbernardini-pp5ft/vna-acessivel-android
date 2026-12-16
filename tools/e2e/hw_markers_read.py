#!/usr/bin/env python3
"""Cria marcadores interpolados na medição atual e lê o detalhe de cada um (rolando até o detalhe)."""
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
        dev.open_area("button_markers", "Marcadores")
        time.sleep(0.5)
        ns = dev.dump()
        chk = dev.by_id(ns, "interpolateCheck")
        if chk and not chk["checked"]:
            dev.tap_id("interpolateCheck")
        prev = ""
        for f in FREQS:
            dev.set_field("markerFreqField", f)
            dev.tap_id("buttonCreateMarker")
            detail = ""
            deadline = time.time() + 15.0
            while time.time() < deadline:
                try:
                    dev.scroll_to("detailText", max_swipes=8)
                except Failure:
                    pass
                ns = dev.dump()
                n = dev.by_id(ns, "detailText")
                if n and "ROE" in n["text"] and n["text"] != prev:
                    detail = n["text"]
                    break
                time.sleep(0.3)
            prev = detail
            print(f"=== MARCADOR {f} MHz ===")
            print(detail or "sem detalhe")
        dev.back_to_main()
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
