#!/usr/bin/env python3
"""Teste de ponta a ponta no aparelho real via ADB + UIAutomator.

Motivo: no MIUI do POCO F2 Pro a instrumentacao (ActivityScenario/Espresso)
e bloqueada por "Permission Denied Activity" (restricao de inicio de
atividade em segundo plano do MIUI).  Este script exercita a interface
real do APK instalado usando toques/entrada do sistema e le a arvore de
acessibilidade (uiautomator dump), incluindo auditoria de rotulos e alvos
de toque de 48 dp.

Uso:
    python tools/e2e/adb_e2e.py [--serial 192.168.1.157:5555]
"""
import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "br.org.vnaacessivel"
DUMP_PATH = "/sdcard/e2e_ui.xml"
REPORT_PATH = os.path.join(os.path.dirname(__file__), "..", "..", "build", "e2e-report.txt")

AREAS = [
    ("button_connection", "Conexão"),
    ("button_sweep", "Varredura"),
    ("button_calibration", "Calibração"),
    ("button_measurements", "Medições"),
    ("button_markers", "Marcadores"),
    ("button_history", "Histórico"),
    ("button_tools", "Ferramentas"),
    ("button_settings", "Configurações"),
]


class Failure(Exception):
    pass


ACTIVITY_BY_TITLE = {
    "Conexão": "ConnectionActivity",
    "Varredura": "SweepActivity",
    "Calibração": "CalibrationActivity",
    "Medições": "MeasurementsActivity",
    "Marcadores": "MarkersActivity",
    "Histórico": "HistoryActivity",
    "Ferramentas": "ToolsActivity",
    "Configurações": "SettingsActivity",
}


class Device:
    def __init__(self, serial):
        self.serial = serial
        self.density = 2.75
        self.width = 1080
        self.height = 2400
        self.results = []
        self.audit_findings = []
        self._init_device()

    # ------------------------------------------------------------------ adb
    def adb(self, *args, timeout=30):
        cmd = ["adb", "-s", self.serial] + list(args)
        try:
            proc = subprocess.run(
                cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                timeout=timeout,
            )
        except subprocess.TimeoutExpired:
            return 124, "", f"timeout ({timeout}s)"
        return proc.returncode, proc.stdout.decode("utf-8", "replace"), proc.stderr.decode("utf-8", "replace")

    def shell(self, *args, timeout=30):
        code, out, err = self.adb("shell", *args, timeout=timeout)
        return out.replace("\r\n", "\n").strip()

    def _init_device(self):
        self.adb("connect", self.serial)
        self.shell("svc", "power", "stayon", "true")
        self.shell("input", "keyevent", "224")
        size = self.shell("wm", "size")
        m = re.search(r"(\d+)x(\d+)", size)
        if m:
            self.width, self.height = int(m.group(1)), int(m.group(2))
        dens = self.shell("wm", "density")
        m = re.search(r"(\d+)", dens)
        if m:
            self.density = int(m.group(1)) / 160.0
        self.shell("wm", "dismiss-keyguard")

    # ------------------------------------------------------------- ui tree
    def dump(self):
        last = None
        for _ in range(8):
            self.adb("shell", "uiautomator", "dump", DUMP_PATH, timeout=15)
            code, out, _ = self.adb("exec-out", "cat", DUMP_PATH, timeout=20)
            if code == 0 and out.strip().startswith("<?xml"):
                try:
                    root = ET.fromstring(out)
                    return [self._node(n) for n in root.iter("node")]
                except ET.ParseError as exc:
                    last = str(exc)
            last = "dump vazio"
            time.sleep(0.4)
        raise Failure(f"uiautomator dump falhou: {last}")

    def _node(self, n):
        rid = n.get("resource-id", "")
        if ":id/" in rid:
            rid = rid.split(":id/", 1)[1]
        m = re.findall(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
        bounds = tuple(int(x) for x in m[0]) if m else (0, 0, 0, 0)
        return {
            "text": n.get("text", ""),
            "desc": n.get("content-desc", ""),
            "id": rid,
            "cls": n.get("class", "").split(".")[-1],
            "bounds": bounds,
            "clickable": n.get("clickable") == "true",
            "enabled": n.get("enabled") == "true",
            "checkable": n.get("checkable") == "true",
            "checked": n.get("checked") == "true",
            "focusable": n.get("focusable") == "true",
            "scrollable": n.get("scrollable") == "true",
            "focused": n.get("focused") == "true",
        }

    @staticmethod
    def by_id(nodes, rid):
        for n in nodes:
            if n["id"] == rid:
                return n
        return None

    @staticmethod
    def by_text(nodes, text, exact=False, cls=None):
        for n in nodes:
            if cls and n["cls"] != cls:
                continue
            t = n["text"]
            if (t == text) if exact else (text.casefold() in t.casefold()):
                return n
        return None

    @staticmethod
    def by_desc(nodes, desc):
        for n in nodes:
            if n["desc"] == desc:
                return n
        return None

    def text_of(self, rid):
        n = self.by_id(self.dump(), rid)
        return n["text"] if n else ""

    # ------------------------------------------------------------ gestures
    def tap_xy(self, x, y, wait=0.3):
        time.sleep(0.15)
        self.shell("input", "tap", str(int(x)), str(int(y)))
        time.sleep(wait)

    def tap_node(self, n, wait=0.3):
        x1, y1, x2, y2 = n["bounds"]
        self.tap_xy((x1 + x2) / 2, (y1 + y2) / 2, wait=wait)

    def current_activity(self):
        out = self.shell("dumpsys", "window")
        m = re.search(r"mCurrentFocus=Window\{[^ ]+ [^ ]+ ([^}]+)\}", out)
        if not m:
            return ""
        comp = m.group(1)  # ex.: br.org.vnaacessivel/.ui.CalibrationActivity
        return comp.split("/")[-1].split(".")[-1]

    def wait_activity(self, activity, timeout=6.0):
        deadline = time.time() + timeout
        while time.time() < deadline:
            cur = self.current_activity()
            if cur == activity:
                return True
            time.sleep(0.2)
        return False

    def swipe_up(self):
        x = self.width // 2
        self.shell("input", "swipe", str(x), str(int(self.height * 0.72)),
                   str(x), str(int(self.height * 0.30)), "500")
        time.sleep(0.35)

    def swipe_down(self):
        x = self.width // 2
        self.shell("input", "swipe", str(x), str(int(self.height * 0.30)),
                   str(x), str(int(self.height * 0.72)), "500")
        time.sleep(0.35)

    def key(self, code, wait=0.25):
        self.shell("input", "keyevent", str(code))
        time.sleep(wait)

    # ------------------------------------------------------------- helpers
    def wait(self, check, timeout=20.0, what="condição"):
        deadline = time.time() + timeout
        last_nodes = None
        while time.time() < deadline:
            last_nodes = self.dump()
            res = check(last_nodes)
            if res:
                return res
            time.sleep(0.35)
        visible = []
        if last_nodes:
            for n in last_nodes:
                if n["text"] or n["desc"]:
                    visible.append(f"{n['cls']}:{n['text'] or n['desc']}"[:70])
        raise Failure(f"timeout aguardando {what}; tela atual: {visible[:12]}")

    def wait_id_text(self, rid, contains, timeout=20.0, what=None):
        deadline = time.time() + timeout
        tries = 0
        last_nodes = None
        while time.time() < deadline:
            last_nodes = self.dump()
            n = self.by_id(last_nodes, rid)
            if n and contains.casefold() in n["text"].casefold():
                return n
            if n is None and tries < 4:
                deadline = max(deadline, time.time() + 30.0)
                try:
                    self.scroll_to(rid, max_swipes=10)
                except Failure:
                    pass
                tries += 1
            time.sleep(0.3)
        visible = [f"{x['cls']}:{x['text'] or x['desc']}"[:70] for x in (last_nodes or []) if x['text'] or x['desc']]
        raise Failure(f"timeout aguardando {what or rid}; tela atual: {visible[:12]}")

    @staticmethod
    def _sig(nodes):
        return "|".join(f"{n['text']}#{n['desc']}#{n['bounds']}" for n in nodes)

    def scroll_to(self, rid, max_swipes=12):
        nodes = self.dump()
        n = self.by_id(nodes, rid)
        if n:
            return n
        # tenta descer o conteúdo (swipe para cima) e, se travar, sobe (swipe para baixo)
        for swipe in (self.swipe_up, self.swipe_down):
            prev = self._sig(nodes)
            for _ in range(max_swipes):
                swipe()
                nodes = self.dump()
                n = self.by_id(nodes, rid)
                if n:
                    return n
                sig = self._sig(nodes)
                if sig == prev:
                    break  # chegou ao limite do ScrollView nessa direção
                prev = sig
        raise Failure(f"campo/controle '{rid}' não encontrado na tela")

    def tap_id(self, rid, wait=0.4):
        n = self.scroll_to(rid)
        if not n["enabled"]:
            raise Failure(f"controle '{rid}' está desabilitado")
        self.tap_node(n, wait=wait)

    def hide_keyboard(self):
        out = self.shell("dumpsys", "input_method")
        if "mInputShown=true" in out:
            self.key(4, wait=0.35)

    def set_field(self, rid, value):
        n = self.scroll_to(rid)
        self.tap_node(n, wait=0.5)
        self.shell("input", "keyevent", "123")  # MOVE_END
        self.shell("input", "keyevent", *(["67"] * 18))  # apaga conteúdo
        self.shell("input", "text", value)
        time.sleep(0.3)
        self.hide_keyboard()
        n = self.scroll_to(rid)
        if n["text"] != value:
            raise Failure(f"campo {rid}: esperado '{value}', obtido '{n['text']}'")

    def scroll_to_text(self, text, timeout=20.0, what=None):
        deadline = time.time() + timeout
        last_nodes = []
        while time.time() < deadline:
            last_nodes = self.dump()
            n = self.by_text(last_nodes, text, exact=False)
            if n:
                return n
            # tenta rolar em ambas as direcoes
            for swipe in (self.swipe_up, self.swipe_down):
                prev = self._sig(last_nodes)
                for _ in range(6):
                    swipe()
                    last_nodes = self.dump()
                    n = self.by_text(last_nodes, text, exact=False)
                    if n:
                        return n
                    sig = self._sig(last_nodes)
                    if sig == prev:
                        break
                    prev = sig
            time.sleep(0.3)
        visible = [f"{x['cls']}:{x['text'] or x['desc']}"[:70] for x in last_nodes if x['text'] or x['desc']]
        raise Failure(f"timeout aguardando texto {what or text}; tela atual: {visible[:12]}")

    def tap_text(self, text, cls=None, timeout=15.0, what=None):
        n = self.wait(
            lambda ns: self.by_text(ns, text, cls=cls),
            timeout=timeout,
            what=what or f"texto '{text}'",
        )
        self.tap_node(n)
        return n

    def dialog_button(self, label):
        return self.tap_text(label, cls="Button", timeout=15.0, what=f"botão de diálogo '{label}'")

    def tap_back(self):
        n = self.wait(lambda ns: self.by_desc(ns, "Voltar"), timeout=10.0, what="botão Voltar da barra")
        self.tap_node(n, wait=0.6)

    def launch_main(self):
        self.shell("am", "force-stop", PKG)
        out = self.shell("am", "start", "-W", "-n", f"{PKG}/.MainActivity")
        if "Error" in out:
            raise Failure(f"não foi possível abrir MainActivity: {out}")
        self.wait_id_text("heading", "VNA Acessível", timeout=15.0, what="tela principal")

    def open_area(self, button_id, title):
        activity = ACTIVITY_BY_TITLE[title]
        last = ""
        for _ in range(5):
            n = self.scroll_to(button_id)
            self.tap_node(n, wait=0.3)
            if self.wait_activity(activity, timeout=4.0):
                time.sleep(0.45)
                ns = []
                for _ in range(4):
                    ns = self.dump()
                    if self.by_desc(ns, "Voltar") and self.by_text(ns, title, exact=True):
                        time.sleep(0.2)
                        return
                    time.sleep(0.3)
                last = f"atividade {activity} aberta, mas título '{title}' não conferido"
                back = self.by_desc(ns, "Voltar")
                if back:
                    self.tap_node(back, wait=0.5)
            else:
                last = f"toque em '{button_id}' não abriu {activity} (foco atual: {self.current_activity()})"
                time.sleep(0.5)
        raise Failure(f"não foi possível abrir a área {title}: {last}")

    def back_to_main(self):
        for _ in range(4):
            if self.current_activity() == "MainActivity":
                time.sleep(0.4)
                return
            n = self.wait(lambda ns: self.by_desc(ns, "Voltar"), timeout=10.0, what="botão Voltar da barra")
            self.tap_node(n, wait=0.3)
            self.wait_activity("MainActivity", timeout=2.5)
        if self.current_activity() != "MainActivity":
            raise Failure(f"não retornou à principal (foco atual: {self.current_activity()})")
        time.sleep(0.4)

    # ----------------------------------------------------------- auditoria
    def audit_screen(self, screen):
        """Audita a árvore de acessibilidade visível (rótulos e alvos de toque)."""
        nodes = self.dump()
        min_px = 48 * self.density - 1.5
        issues = []
        checked = 0
        for n in nodes:
            if n["bounds"][2] <= 0 or n["bounds"][3] <= 0:
                continue
            cls = n["cls"]
            x1, y1, x2, y2 = n["bounds"]
            w, h = x2 - x1, y2 - y1
            label = (n["text"] or n["desc"]).strip()
            clipped = (y1 <= 4 or y2 >= self.height - 150 or x1 <= 2 or x2 >= self.width - 4)
            if cls == "Spinner":
                checked += 1
                selected = next((c["text"] for c in nodes if c["id"] == "text1" and c["text"]), "")
                if not label and not selected:
                    issues.append(f"{screen}: Spinner id='{n['id']}' sem item selecionado visível")
                if h < min_px and not clipped:
                    issues.append(f"{screen}: Spinner id='{n['id']}' altura {h}px < 48dp ({min_px:.0f}px)")
            elif cls == "EditText":
                checked += 1
                if not label:
                    issues.append(f"{screen}: {cls} id='{n['id']}' sem texto/rótulo visível")
                if h < min_px and not clipped:
                    issues.append(f"{screen}: {cls} id='{n['id']}' altura {h}px < 48dp ({min_px:.0f}px)")
            elif cls in ("Button", "ImageButton"):
                checked += 1
                if not label:
                    issues.append(f"{screen}: {cls} id='{n['id']}' sem rótulo acessível")
                if (h < min_px or w < min_px) and not clipped:
                    issues.append(f"{screen}: {cls} id='{n['id']}' alvo {w}x{h} < 48dp ({min_px:.0f}px)")
            elif cls == "CheckBox":
                checked += 1
                if not label:
                    issues.append(f"{screen}: CheckBox id='{n['id']}' sem texto")
                if h < min_px and not clipped:
                    issues.append(f"{screen}: CheckBox id='{n['id']}' altura {h}px < 48dp")
            elif n["clickable"]:
                checked += 1
                if not label:
                    issues.append(f"{screen}: {cls} clicável id='{n['id']}' sem texto/descrição")
                if h < min_px and cls == "TextView" and not clipped:
                    issues.append(f"{screen}: {cls} clicável id='{n['id']}' altura {h}px < 48dp")
        if not self.by_desc(nodes, "Voltar") and screen != "Principal":
            issues.append(f"{screen}: sem botão Voltar acessível")
        self.audit_findings.append((screen, checked, issues))
        return issues

    def record(self, name, fn):
        print(f"\n=== {name}", flush=True)
        start = time.time()
        try:
            fn()
        except Exception as exc:  # noqa: BLE001
            elapsed = time.time() - start
            self.results.append((name, False, f"{exc}", elapsed))
            print(f"FALHOU ({elapsed:.1f}s): {exc}", flush=True)
            # tenta voltar a um estado conhecido
            try:
                self.launch_main()
            except Exception:
                pass
        else:
            elapsed = time.time() - start
            self.results.append((name, True, "", elapsed))
            print(f"APROVADO ({elapsed:.1f}s)", flush=True)

    # -------------------------------------------------------------- testes
    def test_navigation_and_accessibility(self):
        issues = self.audit_screen("Principal")
        if issues:
            raise Failure("; ".join(issues))
        nodes = self.dump()
        if not self.by_id(nodes, "button_connection"):
            raise Failure("botões das áreas ausentes na tela principal")
        for bid, title in AREAS:
            n = self.scroll_to(bid)
            if n["text"] != title:
                raise Failure(f"{bid}: texto '{n['text']}' != '{title}'")
            if n["desc"]:
                raise Failure(f"{bid}: contentDescription '{n['desc']}' deveria estar vazio")
        for bid, title in AREAS:
            n = self.scroll_to(bid)
            self.tap_node(n, wait=0.6)
            self.wait(lambda ns, t=title: self.by_desc(ns, "Voltar") and self.by_text(ns, t, exact=True),
                      timeout=15.0, what=f"área {title}")
            issues = self.audit_screen(title)
            if issues:
                raise Failure("; ".join(issues))
            self.back_to_main()

    def test_empty_states(self):
        self.open_area("button_measurements", "Medições")
        self.wait_id_text("emptyText", "Nenhuma medição", what="estado vazio de Medições")
        self.back_to_main()
        self.open_area("button_markers", "Marcadores")
        self.wait_id_text("emptyText", "Nenhuma medição", what="estado vazio de Marcadores")
        self.back_to_main()
        self.open_area("button_sweep", "Varredura")
        n = self.scroll_to("buttonStart")
        if n["enabled"]:
            raise Failure("Iniciar varredura deveria estar desabilitado sem conexão")
        self.wait_id_text("limitsText", "Limites do equipamento ainda não consultados",
                          what="limites não consultados")
        self.back_to_main()
        self.open_area("button_calibration", "Calibração")
        n = self.scroll_to("buttonOpen")
        if n["enabled"]:
            raise Failure("Coletar OPEN deveria estar desabilitado sem conexão")
        self.wait_id_text("equipmentText", "Equipamento: desconectado", what="calibração desconectada")
        self.back_to_main()

    def connect_simulator(self):
        self.tap_id("simulatedCheck")
        self.tap_id("buttonConnect")
        self.wait_id_text("statusText", "NanoVNA (simulado)", timeout=20.0, what="conexão simulada")
        info = self.text_of("deviceInfo")
        for part in ("NanoVNA (simulado)", "1.2.44-sim", "Validação com hardware real: pendente"):
            if part not in info:
                raise Failure(f"deviceInfo sem '{part}': {info[:200]}")

    def test_connection(self):
        self.open_area("button_connection", "Conexão")
        self.connect_simulator()
        self.tap_id("buttonDisconnect")
        self.wait_id_text("statusText", "Desconectado.", timeout=10.0, what="desconexão")
        self.wait_id_text("deviceInfo", "Nenhum equipamento conectado", timeout=10.0, what="info vazia")
        self.tap_id("buttonReconnect")
        self.wait_id_text("statusText", "NanoVNA (simulado)", timeout=20.0, what="reconexão")
        # caminho USB sem hardware presente deve mostrar erro claro
        self.tap_id("buttonDisconnect")
        self.wait_id_text("statusText", "Desconectado.", timeout=10.0, what="desconexão 2")
        self.tap_id("simulatedCheck")  # desmarca
        self.tap_id("buttonConnect")
        self.wait(lambda ns: self.by_text(ns, "Nenhum NanoVNA encontrado", exact=False),
                  timeout=15.0, what="diálogo de equipamento ausente")
        self.dialog_button("OK")
        self.wait_id_text("statusText", "Nenhum NanoVNA encontrado", timeout=10.0, what="status USB ausente")
        self.tap_id("simulatedCheck")  # marca de novo
        self.tap_id("buttonConnect")
        self.wait_id_text("statusText", "NanoVNA (simulado)", timeout=20.0, what="conexão simulada final")
        self.back_to_main()

    def ensure_connected(self):
        self.open_area("button_connection", "Conexão")
        status = self.by_id(self.dump(), "statusText")
        if not (status and status["text"].startswith("Conectado")):
            chk = self.scroll_to("simulatedCheck")
            if not chk["checked"]:
                self.tap_node(chk)
            self.tap_id("buttonConnect")
            self.wait_id_text("statusText", "NanoVNA (simulado)", timeout=20.0,
                              what="conexão simulada (preparação)")
        self.back_to_main()

    def test_sweep_and_results(self):
        self.ensure_connected()
        self.open_area("button_sweep", "Varredura")
        self.set_field("startField", "3")
        self.set_field("stopField", "30")
        self.set_field("pointsField", "11")
        self.tap_id("buttonStart")
        self.wait_id_text("statusText", "Varredura concluída com 11 pontos", timeout=30.0, what="fim da varredura")
        status = self.text_of("statusText")
        if "Menor ROE" not in status:
            raise Failure(f"status sem menor ROE: {status}")
        self.wait_id_text("resultText", "pontos: 11", timeout=10.0, what="resultado da varredura")
        result = self.text_of("resultText")
        if "3" not in result or "30" not in result:
            raise Failure(f"resultText sem faixa: {result}")
        # parâmetros inválidos
        self.set_field("startField", "30")
        self.set_field("stopField", "3")
        self.tap_id("buttonStart")
        self.wait(lambda ns: self.by_text(ns, "A frequência inicial deve ser menor que a final.", exact=False),
                  timeout=15.0, what="diálogo de faixa inválida")
        self.dialog_button("OK")
        # ir para Medições pelo botão da tela
        self.tap_id("buttonResults")
        self.wait_id_text("summaryText", "Resumo da medição", timeout=15.0, what="resumo da medição")
        summary = self.text_of("summaryText")
        if "NanoVNA (simulado)" not in summary:
            raise Failure("resumo sem modelo simulado")
        self.wait_id_text("pointCountText", "Pontos medidos: 11", timeout=10.0, what="contagem de pontos")
        self.wait_id_text("detailText", "Ponto 1 de 11", timeout=10.0, what="detalhe do ponto 1")
        detail = self.text_of("detailText")
        if "ROE" not in detail:
            raise Failure(f"detalhe sem ROE: {detail}")
        # seleciona a linha do ponto 1 na lista
        row = self.scroll_to_text("Ponto 1 de 11. Frequência", timeout=20.0, what="linha do ponto 1")
        self.tap_node(row)
        self.wait_id_text("detailText", "Ponto 1 de 11", timeout=10.0, what="seleção do ponto 1")
        # análise de antena
        self.set_field("targetField", "7.1")
        self.set_field("limitField", "2.0")
        self.tap_id("buttonAnalyze")
        self.wait_id_text("analysisText", "Análise de antena", timeout=15.0, what="análise de antena")
        analysis = self.text_of("analysisText")
        if "Menor ROE" not in analysis:
            raise Failure(f"análise sem menor ROE: {analysis[:200]}")
        # navegação entre pontos
        self.tap_id("buttonNext")
        self.wait_id_text("detailText", "Ponto 2 de 11", timeout=10.0, what="próximo ponto")
        self.tap_id("buttonPrev")
        self.wait_id_text("detailText", "Ponto 1 de 11", timeout=10.0, what="ponto anterior")
        self.back_to_main()

    def ensure_measurement(self):
        self.ensure_connected()
        self.open_area("button_sweep", "Varredura")
        self.set_field("startField", "3")
        self.set_field("stopField", "30")
        self.set_field("pointsField", "11")
        self.tap_id("buttonStart")
        self.wait_id_text("statusText", "Varredura concluída com 11 pontos", timeout=30.0,
                          what="varredura de preparação")
        self.back_to_main()

    def test_markers(self):
        self.ensure_measurement()
        self.open_area("button_markers", "Marcadores")
        self.set_field("markerFreqField", "7.1")
        self.tap_id("interpolateCheck")
        self.tap_id("buttonCreateMarker")
        self.wait_id_text("detailText", "Marcador 1", timeout=15.0, what="criação do marcador")
        detail = self.text_of("detailText")
        if "estimativa por interpolação" not in detail:
            raise Failure(f"marcador sem indicação de interpolação: {detail}")
        self.scroll_to("markersContainer")
        rows = [n for n in self.dump()
                if n["id"] != "detailText" and n["cls"] == "TextView" and "Marcador 1" in n["text"]]
        if not rows:
            raise Failure("linha do marcador ausente na lista")
        # renomear
        self.set_field("markerNameField", "Alvo")
        self.tap_id("buttonRenameMarker")
        renamed = False
        for _ in range(6):
            self.scroll_to("markersContainer")
            rows = [n for n in self.dump()
                    if n["id"] != "detailText" and n["cls"] == "TextView" and "Alvo" in n["text"]
                    and "Marcador" in n["text"]]
            if rows:
                renamed = True
                break
            time.sleep(0.3)
        if not renamed:
            raise Failure("marcador renomeado não apareceu na lista")
        detail = self.wait_id_text("detailText", "renomeado", timeout=10.0,
                                   what="detalhe com confirmação de renomeação")["text"]
        # remover
        self.tap_id("buttonRemoveMarker")
        self.wait_id_text("detailText", "Marcador removido.", timeout=10.0, what="remoção do marcador")
        self.wait_id_text("emptyText", "Nenhum marcador", timeout=10.0, what="estado vazio de marcadores")
        self.back_to_main()

    def calibration_step(self, button_id, label, expected, check_status=False, slot=None):
        print(f"    [{label}] preparando", flush=True)
        if slot is not None:
            self.set_field("slotField", slot)
        self.tap_id(button_id)
        self.wait(lambda ns: self.by_text(ns, "Confirmar", cls="Button"),
                  timeout=10.0, what=f"diálogo de confirmação {label}")
        self.dialog_button("Confirmar")
        print(f"    [{label}] confirmado; rolando até o log", flush=True)
        for _ in range(12):
            ns = self.dump()
            n = self.by_id(ns, "logText")
            if n and label + ":" in n["text"] and expected in n["text"]:
                break
            if n is None:
                # desce até o fim do ScrollView
                self.swipe_up()
            else:
                time.sleep(0.4)
        log = self.wait(
            lambda ns: (lambda n: n if n and re.search(re.escape(label) + r":", n["text"]) and
                        expected in n["text"] else None)(self.by_id(ns, "logText")),
            timeout=25.0,
            what=f"log de {label} com '{expected}'",
        )
        print(f"    [{label}] log ok", flush=True)
        if check_status:
            for _ in range(4):
                self.swipe_down()
            ns = self.dump()
            st = self.by_id(ns, "calStatusText")
            if not st or "Estado bruto reportado pelo firmware" not in st["text"]:
                vis = [f"{x['cls']}:{x['id']}:{x['text'][:40]}" for x in ns if x["text"] or x["desc"]][:15]
                raise Failure(
                    f"estado bruto ausente após {label}: "
                    f"{st['text'] if st else 'nó calStatusText não visível'} | {vis}"
                )
            print(f"    [{label}] estado bruto ok", flush=True)
        return log["text"]

    def test_calibration(self):
        self.ensure_connected()
        self.open_area("button_calibration", "Calibração")
        self.set_field("calStartField", "3")
        self.set_field("calStopField", "30")
        self.set_field("calPointsField", "11")
        self.tap_id("buttonApplyRange")
        self.wait_id_text("logText", "Faixa aplicada no equipamento", timeout=20.0, what="faixa aplicada")
        log = self.calibration_step("buttonReset", "RESET", "Calibration reset.")
        log = self.calibration_step("buttonOpen", "OPEN", "Open standard collected.", check_status=True)
        log = self.calibration_step("buttonShort", "SHORT", "Short standard collected.", check_status=True)
        log = self.calibration_step("buttonLoad", "LOAD", "Load standard collected.", check_status=True)
        log = self.calibration_step("buttonDone", "DONE", "cal'ed")
        log = self.calibration_step("buttonSave", "SAVE 0", "Calibration saved to slot 0.", slot="0")
        log = self.calibration_step("buttonRecall", "RECALL 0", "Calibration recalled from slot 0.", slot="0")
        for expected in ("RESET: Calibration reset.", "OPEN: Open standard collected.",
                         "SHORT: Short standard collected.", "LOAD: Load standard collected.",
                         "SAVE 0: Calibration saved to slot 0.",
                         "RECALL 0: Calibration recalled from slot 0."):
            if expected not in log:
                raise Failure(f"log sem '{expected}'")
        # CAL ON / CAL OFF (sem confirmação)
        self.tap_id("buttonCalOn")
        self.wait_id_text("logText", "CAL ON: Calibration correction enabled.", timeout=20.0, what="CAL ON")
        self.tap_id("buttonCalOff")
        self.wait_id_text("logText", "CAL OFF: Calibration correction disabled.", timeout=20.0, what="CAL OFF")
        # slot inválido
        self.set_field("slotField", "9")
        self.tap_id("buttonSave")
        self.wait(lambda ns: self.by_text(ns, "Informe um slot de memória válido (0 a 4).", exact=False),
                  timeout=15.0, what="diálogo de slot inválido")
        self.dialog_button("OK")
        self.wait_id_text("logText", "ERRO: Informe um slot", timeout=10.0, what="erro de slot no log")
        self.back_to_main()

    def test_tools(self):
        self.ensure_connected()
        self.open_area("button_tools", "Ferramentas")
        self.tap_id("buttonDiagnostic")
        self.wait_id_text("diagnosticText", "Comando: info", timeout=30.0, what="diagnóstico")
        diag = self.text_of("diagnosticText")
        for part in ("NanoVNA (simulado)", "somente leitura"):
            if part not in diag:
                raise Failure(f"diagnóstico sem '{part}'")
        self.wait_id_text("statusText", "Diagnóstico concluído", timeout=10.0, what="status do diagnóstico")
        self.back_to_main()

    def test_history(self):
        self.ensure_connected()
        self.open_area("button_markers", "Marcadores")
        self.back_to_main()
        self.open_area("button_history", "Histórico")
        self.wait_id_text("historyText", "Conectado", timeout=15.0, what="histórico")
        history = self.text_of("historyText")
        if "Conectado" not in history:
            raise Failure("histórico sem evento de conexão")
        self.tap_id("buttonCopyHistory")
        time.sleep(0.5)
        self.back_to_main()
        self.open_area("button_history", "Histórico")
        self.wait_id_text("historyText", "Histórico copiado", timeout=10.0, what="registro de cópia")
        self.back_to_main()

    def test_settings_and_persistence(self):
        self.open_area("button_settings", "Configurações")
        self.set_field("decimalsField", "2")
        self.set_field("z0Field", "75")
        self.tap_id("buttonSaveSettings")
        self.wait_id_text("statusText", "Configurações aplicadas: 2 casas decimais, Z0 75.0 ohms.",
                          timeout=10.0, what="confirmação de configurações")
        self.back_to_main()
        # persistência após encerrar o processo
        self.launch_main()
        self.open_area("button_settings", "Configurações")
        n = self.scroll_to("decimalsField")
        if n["text"] != "2":
            raise Failure(f"decimalsField persistido='{n['text']}', esperado '2'")
        n = self.scroll_to("z0Field")
        if n["text"] != "75":
            raise Failure(f"z0Field persistido='{n['text']}', esperado '75'")
        # volta aos padrões para os testes de hardware
        self.set_field("decimalsField", "3")
        self.set_field("z0Field", "50")
        self.tap_id("buttonSaveSettings")
        self.wait_id_text("statusText", "Configurações aplicadas: 3 casas decimais, Z0 50.0 ohms.",
                          timeout=10.0, what="restauração de configurações")
        self.back_to_main()

    def test_stability_repeated_sweeps(self):
        self.ensure_connected()
        self.open_area("button_sweep", "Varredura")
        # parâmetros podem ter sido restaurados da última medição (3 a 30, 11 pontos)
        self.set_field("startField", "3")
        self.set_field("stopField", "30")
        self.set_field("pointsField", "11")
        for i in range(1, 9):
            self.tap_id("buttonStart")
            self.wait_id_text("statusText", "Varredura concluída com 11 pontos", timeout=30.0,
                              what=f"varredura {i} de 8")
            focus = self.shell("dumpsys", "window")
            if "br.org.vnaacessivel" not in focus:
                raise Failure(f"app perdeu foco na varredura {i}")
        self.tap_id("buttonResults")
        self.wait_id_text("pointCountText", "Pontos medidos: 11", timeout=10.0, what="medir após 8 varreduras")
        self.back_to_main()
        self.open_area("button_history", "Histórico")
        history = self.text_of("historyText")
        count = history.count("Medição concluída")
        if count < 9:
            raise Failure(f"histórico com {count} medições concluídas, esperado >= 9")
        self.back_to_main()

    # ---------------------------------------------------------------- run
    def run(self, only=None):
        self.shell("am", "force-stop", PKG)
        self.launch_main()
        tests = [
            (1, "1. Navegação pelas 8 áreas e auditoria de acessibilidade", self.test_navigation_and_accessibility),
            (2, "2. Estados vazios e controles desabilitados sem conexão", self.test_empty_states),
            (3, "3. Conexão: simulador, desconexão, reconexão e USB ausente", self.test_connection),
            (4, "4. Varredura simulada, parâmetros inválidos, resumo/análise e pontos", self.test_sweep_and_results),
            (5, "5. Marcadores: criar, interpolar, renomear e remover", self.test_markers),
            (6, "6. Calibração simulada: faixa, RESET/OPEN/SHORT/LOAD/DONE/SAVE/RECALL, CAL ON/OFF, slot inválido",
             self.test_calibration),
            (7, "7. Ferramentas: diagnóstico somente leitura", self.test_tools),
            (8, "8. Histórico e cópia", self.test_history),
            (9, "9. Configurações: aplicar, persistir após reinício e restaurar", self.test_settings_and_persistence),
            (10, "10. Estabilidade: 8 varreduras seguidas e histórico", self.test_stability_repeated_sweeps),
        ]
        for num, name, fn in tests:
            if only and num not in only:
                continue
            self.record(name, fn)

    def report(self):
        lines = []
        lines.append("RELATORIO E2E NO APARELHO (ADB + UIAutomator)")
        lines.append(f"Dispositivo: {self.shell('getprop ro.product.model')} / Android {self.shell('getprop ro.build.version.release')} (API {self.shell('getprop ro.build.version.sdk')})")
        lines.append(f"Serial ADB: {self.serial}")
        lines.append("")
        passed = sum(1 for r in self.results if r[1])
        lines.append(f"Grupos executados: {len(self.results)}; aprovados: {passed}; reprovados: {len(self.results) - passed}")
        lines.append("")
        for name, ok, msg, elapsed in self.results:
            lines.append(f"[{'APROVADO' if ok else 'REPROVADO'}] {name} ({elapsed:.1f}s)")
            if msg:
                lines.append(f"    {msg}")
        lines.append("")
        lines.append("AUDITORIA DE ACESSIBILIDADE (arvore UIAutomator, 48 dp = %.2f px):" % (48 * self.density))
        for screen, checked, issues in self.audit_findings:
            status = "OK" if not issues else f"{len(issues)} achado(s)"
            lines.append(f"  {screen}: {checked} controles verificados; {status}")
            for issue in issues:
                lines.append(f"    - {issue}")
        text = "\n".join(lines)
        os.makedirs(os.path.dirname(REPORT_PATH), exist_ok=True)
        with open(REPORT_PATH, "w", encoding="utf-8") as fh:
            fh.write(text + "\n")
        print("\n" + text)
        return passed == len(self.results)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", default=os.environ.get("VNA_SERIAL", "192.168.1.157:5555"))
    ap.add_argument("--only", default="", help="lista de grupos, ex.: 4,6,8")
    args = ap.parse_args()
    only = [int(x) for x in args.only.split(",") if x.strip().isdigit()] or None
    dev = Device(args.serial)
    # estado limpo para os testes
    dev.shell("pm", "clear", PKG)
    ok = False
    try:
        dev.run(only=only)
    finally:
        try:
            ok = dev.report()
        except Exception as exc:  # noqa: BLE001
            print(f"Falha ao gerar relatorio: {exc}", file=sys.stderr)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
