#!/usr/bin/env python3
"""Salva ou recupera a calibração em um slot (0..4) do NanoVNA-H4 real pelo app."""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402
from hw_cal import ensure_calibration_screen, read_log  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("save", "recall"):
        print("uso: hw_slot.py save|recall <slot 0..4>")
        return 2
    action, slot = sys.argv[1], sys.argv[2]
    if slot not in ("0", "1", "2", "3", "4"):
        print("slot inválido (0..4)")
        return 2
    label = "SAVE " + slot if action == "save" else "RECALL " + slot
    button = "buttonSave" if action == "save" else "buttonRecall"
    dev = Device(SERIAL)
    try:
        ensure_calibration_screen(dev)
        dev.set_field("slotField", slot)
        dev.tap_id(button)
        n = dev.wait(lambda ns: dev.by_text(ns, "Confirmar", cls="Button"),
                     timeout=15.0, what=f"diálogo {label}")
        dev.tap_node(n)
        time.sleep(0.4)
        log = read_log(dev, label, "")
        tail = [ln for ln in log.strip().split("\n")[-4:]]
        print(f"[{label}] OK: " + " | ".join(tail), flush=True)
        return 0
    except Exception as exc:  # noqa: BLE001
        print("FALHOU:", exc, flush=True)
        return 1


if __name__ == "__main__":
    sys.exit(main())
