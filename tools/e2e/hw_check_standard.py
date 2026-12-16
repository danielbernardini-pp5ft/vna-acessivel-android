#!/usr/bin/env python3
"""Faz uma varredura real e imprime os valores do ponto 1 para identificar o padrão em CH0."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")


def main():
    dev = Device(SERIAL)
    try:
        ns = dev.dump()
        if not dev.by_text(ns, "VNA Acessível", exact=True):
            dev.back_to_main()
        dev.open_area("button_sweep", "Varredura")
        dev.set_field("startField", "30")
        dev.set_field("stopField", "40")
        dev.set_field("pointsField", "11")
        dev.tap_id("buttonStart")
        st = dev.wait_id_text("statusText", "Varredura concluída com 11 pontos", timeout=60.0,
                              what="varredura de identificação")["text"]
        print("STATUS:", st, flush=True)
        dev.tap_id("buttonResults")
        time.sleep(0.6)
        summary = dev.wait_id_text("summaryText", "Resumo da medição", timeout=20.0,
                                   what="resumo")["text"]
        print("=== RESUMO ===")
        print(summary)
        det = dev.wait_id_text("detailText", "Ponto 1 de 11", timeout=15.0, what="ponto 1")["text"]
        print("=== PONTO 1 ===")
        print(det)
        # lê o ponto 6 (35 MHz)
        for _ in range(5):
            dev.tap_id("buttonNext")
        time.sleep(0.4)
        det6 = dev.wait_id_text("detailText", "Ponto 6 de 11", timeout=15.0, what="ponto 6")["text"]
        print("=== PONTO 6 ===")
        print(det6)
        for _ in range(5):
            dev.tap_id("buttonNext")
        time.sleep(0.4)
        det11 = dev.wait_id_text("detailText", "Ponto 11 de 11", timeout=15.0, what="ponto 11")["text"]
        print("=== PONTO 11 ===")
        print(det11)
        dev.back_to_main()
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
