"""Gera vetores de paridade a partir do projeto Windows (somente leitura).

Lê os módulos Python de C:\\Users\\Daniel\\Documents\\vna-acessivel\\src e grava
app/src/test/resources/parity.json no projeto Android.
"""
from __future__ import annotations

import json
import math
import sys
import tempfile
from pathlib import Path

WINDOWS_SRC = Path(r"C:\Users\Daniel\Documents\vna-acessivel\src")
ANDROID_TEST_RES = Path(__file__).resolve().parents[2] / "app" / "src" / "test" / "resources"
sys.path.insert(0, str(WINDOWS_SRC))

from vna_acessivel.application.analysis import analyze, compare, format_analysis, format_comparison
from vna_acessivel.application.export_service import (
    export_csv,
    export_touchstone_s1p,
    export_txt,
)
from vna_acessivel.devices.transports.fake_transport import (
    synthetic_s11,
    synthetic_s21,
)
from vna_acessivel.domain.calculations import metrics_for_point
from vna_acessivel.domain.formatting import (
    format_db,
    format_fm_channel,
    format_frequency_hz,
    format_impedance,
    format_marker,
    format_measurement_summary,
    format_metrics,
    format_point,
    format_swr,
)
from vna_acessivel.domain.frequency_profiles import (
    channel_for_frequency,
    fm_channel_category,
    fm_channel_frequency_hz,
)
from vna_acessivel.domain.models import (
    DeviceInfo,
    Marker,
    Measurement,
    SweepConfig,
    SweepPoint,
)
from vna_acessivel.persistence.storage import measurement_to_dict


def build_measurement() -> Measurement:
    start, stop, points = 3_000_000, 30_000_000, 11
    step = (stop - start) / (points - 1)
    frequencies = [int(round(start + step * i)) for i in range(points)]
    sweep_points = [
        SweepPoint(f, synthetic_s11(f), synthetic_s21(f)) for f in frequencies
    ]
    markers = [
        Marker(1, "M1", 7_100_000, False, "nota"),
        Marker(2, "Interpolado", 7_150_000, True, ""),
    ]
    return Measurement(
        config=SweepConfig(start, stop, points),
        points=sweep_points,
        timestamp="2026-12-15T12:00:00+00:00",
        device=DeviceInfo(
            model="NanoVNA-H4",
            firmware="1.2.44",
            serial="TESTE",
            identified=True,
        ),
        z0=50.0,
        notes="Teste de paridade",
        markers=markers,
    )


def main() -> None:
    measurement = build_measurement()
    decimals = 3
    point_vectors = []
    for point in measurement.points:
        metrics = metrics_for_point(point, measurement.z0)
        point_vectors.append(
            {
                "frequency_hz": point.frequency_hz,
                "s11_re": point.s11.real,
                "s11_im": point.s11.imag,
                "s21_re": point.s21.real if point.s21 is not None else None,
                "s21_im": point.s21.imag if point.s21 is not None else None,
                "s11_db": metrics.s11_db,
                "swr": metrics.swr,
                "return_loss_db": metrics.return_loss_db,
                "s11_phase_deg": metrics.s11_phase_deg,
                "z_magnitude": metrics.z_magnitude,
                "z_angle_deg": metrics.z_angle_deg,
                "impedance_re": (
                    metrics.impedance.real if metrics.impedance is not None else None
                ),
                "impedance_im": (
                    metrics.impedance.imag if metrics.impedance is not None else None
                ),
                "formatted": format_point(point, measurement.z0, decimals),
                "formatted2": format_point(point, measurement.z0, 2),
                "metrics_text": format_metrics(metrics, decimals),
            }
        )

    analysis = analyze(measurement, 7_100_000, 2.0)
    analysis_no_target = analyze(measurement, None, 2.0)
    comparison = compare(measurement, measurement, 7_100_000, 2.0)

    exports = {}
    with tempfile.TemporaryDirectory() as directory:
        base = Path(directory)
        csv_path = base / "sample.csv"
        txt_path = base / "sample.txt"
        s1p_path = base / "sample.s1p"
        export_csv(csv_path, measurement)
        export_txt(txt_path, measurement, 2.0, 7_100_000)
        export_touchstone_s1p(s1p_path, measurement)
        for name, path in (("csv", csv_path), ("txt", txt_path), ("s1p", s1p_path)):
            raw = path.read_text(encoding="utf-8", newline="")
            exports[name] = raw.replace("\r\n", "\n")

    vector = {
        "measurement_json": json.dumps(
            measurement_to_dict(measurement), indent=2, ensure_ascii=False
        ),
        "points": point_vectors,
        "summary": format_measurement_summary(measurement, decimals),
        "analysis_text": format_analysis(analysis, decimals),
        "analysis_no_target_text": format_analysis(analysis_no_target, decimals),
        "comparison_text": format_comparison(comparison, decimals),
        "marker_texts": [
            format_marker(marker, measurement, decimals)
            for marker in measurement.markers
        ],
        "exports": exports,
        "frequency_formats": {
            "7050000": format_frequency_hz(7_050_000),
            "50000": format_frequency_hz(50_000),
            "1500000000": format_frequency_hz(1_500_000_000),
            "999": format_frequency_hz(999),
        },
        "fm": {
            "channels": {
                str(n): {
                    "frequency_hz": fm_channel_frequency_hz(n),
                    "category": fm_channel_category(n),
                    "text": format_fm_channel(n),
                }
                for n in (141, 197, 198, 200, 300)
            },
            "channel_for_frequency": {
                "76100000": channel_for_frequency(76_100_000),
                "76150000": channel_for_frequency(76_150_000),
                "108000000": channel_for_frequency(108_000_000),
            },
        },
        "edges": {
            "swr_inf": format_swr(math.inf),
            "db_neg_inf": format_db(-math.inf),
            "db_pos_inf": format_db(math.inf),
            "impedance_none": format_impedance(None),
        },
    }

    ANDROID_TEST_RES.mkdir(parents=True, exist_ok=True)
    target = ANDROID_TEST_RES / "parity.json"
    target.write_text(
        json.dumps(vector, indent=2, ensure_ascii=False), encoding="utf-8"
    )
    (ANDROID_TEST_RES / "windows_sample_measurement.json").write_text(
        vector["measurement_json"], encoding="utf-8"
    )
    print(f"Gravado {target} ({target.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
