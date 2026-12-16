#!/usr/bin/env python3
"""Testes somente leitura no NanoVNA-H4 real conectado por USB OTG.

Nao envia calibracao, nao salva slots, nao altera configuracao persistente.
Usa o app ja conectado (nao encerra o processo para manter a conexao USB).
"""
import os
import sys
import time

sys.path.insert(0, os.path.dirname(__file__))
from adb_e2e import Device, Failure  # noqa: E402

SERIAL = os.environ.get("VNA_SERIAL", "192.168.1.157:5555")
REPORT = os.path.join(os.path.dirname(__file__), "..", "..", "build", "hardware_readonly_report.txt")


def main():
    dev = Device(SERIAL)
    lines = []
    ok = True

    def log(msg):
        print(msg, flush=True)
        lines.append(msg)

    try:
        if dev.current_activity() != "MainActivity":
            dev.back_to_main()
        # 1. Estado da conexão
        dev.open_area("button_connection", "Conexão")
        status = dev.wait_id_text("statusText", "Conectado:", timeout=10.0, what="status USB")["text"]
        info = dev.scroll_to("deviceInfo")["text"]
        log("CONEXAO: " + status)
        for part in ("USB", "NanoVNA-H", "1.2.44"):
            if part not in status and part not in info:
                raise Failure(f"conexão real sem '{part}': {status}")
        log("INFO: " + info.split("\n")[0] + " | " + info.split("\n")[1] if "\n" in info else info[:120])
        dev.back_to_main()

        # 2. Varredura real 144-148 MHz, 101 pontos
        dev.open_area("button_sweep", "Varredura")
        dev.set_field("startField", "144")
        dev.set_field("stopField", "148")
        dev.set_field("pointsField", "101")
        dev.tap_id("buttonStart")
        st = dev.wait_id_text("statusText", "Varredura concluída com 101 pontos", timeout=90.0,
                              what="varredura real")["text"]
        log("VARREDURA: " + st)
        res = dev.scroll_to("resultText")["text"]
        log("RESULTADO: " + res)
        if "144" not in res or "148" not in res or "101" not in res:
            raise Failure(f"resultado da varredura inesperado: {res}")

        # 3. Medições: resumo, pontos, análise e navegação
        dev.tap_id("buttonResults")
        time.sleep(0.6)
        summary = dev.wait_id_text("summaryText", "Resumo da medição", timeout=20.0,
                                   what="resumo real")["text"].split("\n")[0:3]
        log("RESUMO: " + " / ".join(summary))
        if "NanoVNA-H" not in "\n".join(summary):
            # o resumo completo pode trazer o modelo em linha seguinte
            full = dev.wait_id_text("summaryText", "Resumo da medição", timeout=5.0)["text"]
            if "NanoVNA-H" not in full:
                raise Failure("resumo não cita o equipamento real")
        cnt = dev.wait_id_text("pointCountText", "Pontos medidos: 101", timeout=20.0,
                               what="contagem real")["text"]
        log("PONTOS: " + cnt)
        det = dev.wait_id_text("detailText", "Ponto 1 de 101", timeout=15.0, what="ponto 1 real")["text"]
        log("PONTO 1: " + det[:140])
        if "ROE" not in det:
            raise Failure("detalhe do ponto sem ROE")
        dev.set_field("targetField", "146")
        dev.set_field("limitField", "2.0")
        dev.tap_id("buttonAnalyze")
        ana = dev.wait_id_text("analysisText", "Análise de antena", timeout=20.0, what="análise real")["text"]
        log("ANALISE: " + " | ".join(ana.split("\n")[:4]))
        if "Menor ROE" not in ana:
            raise Failure("análise sem menor ROE")
        dev.tap_id("buttonNext")
        dev.wait_id_text("detailText", "Ponto 2 de 101", timeout=15.0, what="próximo ponto real")
        dev.tap_id("buttonPrev")
        dev.wait_id_text("detailText", "Ponto 1 de 101", timeout=15.0, what="ponto anterior real")
        log("NAVEGACAO DE PONTOS: OK (1 -> 2 -> 1)")
        dev.back_to_main()

        # 4. Marcadores sobre medição real
        dev.open_area("button_markers", "Marcadores")
        dev.set_field("markerFreqField", "146.012")
        chk = dev.scroll_to("interpolateCheck")
        if not chk["checked"]:
            dev.tap_node(chk)
            time.sleep(0.4)
        chk = dev.scroll_to("interpolateCheck")
        if not chk["checked"]:
            raise Failure("não foi possível marcar a opção de interpolar")
        dev.tap_id("buttonCreateMarker")
        det = dev.wait_id_text("detailText", "estimativa por interpolação", timeout=20.0,
                               what="marcador real interpolado")["text"]
        log("MARCADOR INTERPOLADO: " + det[:180])
        dev.scroll_to("markersContainer")
        rows = [n for n in dev.dump()
                if n["id"] != "detailText" and "Marcador" in n["text"] and "interpolação" in n["text"]]
        if not rows:
            raise Failure("linha do marcador real ausente")
        dev.set_field("markerNameField", "Teste")
        dev.tap_id("buttonRenameMarker")
        time.sleep(0.6)
        det = dev.wait_id_text("detailText", "Teste", timeout=15.0, what="renomeação real")["text"]
        log("MARCADOR RENOMEADO: " + det[:140])
        dev.back_to_main()
        log("RESULTADO GERAL: APROVADO nos testes somente leitura com hardware real")
    except Exception as exc:  # noqa: BLE001
        ok = False
        log("RESULTADO GERAL: FALHOU - " + str(exc))
    try:
        os.makedirs(os.path.dirname(REPORT), exist_ok=True)
        with open(REPORT, "w", encoding="utf-8") as fh:
            fh.write("\n".join(lines) + "\n")
    except Exception as exc:  # noqa: BLE001
        print("erro ao gravar relatorio:", exc, file=sys.stderr)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
