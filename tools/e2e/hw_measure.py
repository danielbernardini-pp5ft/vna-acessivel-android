#!/usr/bin/env python3
"""Faz uma varredura real no app e imprime resumo e pontos 1, 6 e 11 (robusto a toques perdidos)."""
import os
import re
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")


def main():
    start = sys.argv[1] if len(sys.argv) > 1 else "30"
    stop = sys.argv[2] if len(sys.argv) > 2 else "40"
    points = sys.argv[3] if len(sys.argv) > 3 else "11"
    dev = Device(SERIAL)
    try:
        ns = dev.dump()
        if not dev.by_text(ns, "VNA Acessível", exact=True):
            dev.back_to_main()
        dev.open_area("button_sweep", "Varredura")
        dev.set_field("startField", start)
        dev.set_field("stopField", stop)
        dev.set_field("pointsField", points)
        dev.tap_id("buttonStart")
        st = dev.wait_id_text(
            "statusText", f"Varredura concluída com {points} pontos", timeout=60.0,
            what="varredura")["text"]
        print("STATUS:", st, flush=True)
        dev.tap_id("buttonResults")
        time.sleep(0.6)
        summary = dev.wait_id_text("summaryText", "Resumo da medição", timeout=20.0,
                                   what="resumo")["text"]
        print("=== RESUMO ===")
        print(summary)
        target = 1
        detail = dev.wait_id_text("detailText", "Ponto 1 de", timeout=15.0, what="ponto 1")["text"]
        for want in (1, 6, 11):
            while True:
                m = re.search(r"Ponto (\d+) de", detail)
                cur = int(m.group(1)) if m else 0
                if cur >= want:
                    break
                try:
                    dev.tap_id("buttonNext", wait=0.6)
                except Failure:
                    pass
                deadline = time.time() + 8.0
                while time.time() < deadline:
                    ns = dev.dump()
                    n = dev.by_id(ns, "detailText")
                    if n and n["text"] != detail:
                        detail = n["text"]
                        break
                    time.sleep(0.3)
            print(f"=== PONTO {want} ===")
            print(detail)
        dev.back_to_main()
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
