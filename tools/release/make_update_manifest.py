#!/usr/bin/env python3
"""Gera o manifesto update.json com SHA-256 do APK para a atualização automática."""
import argparse
import hashlib
import json
import pathlib
import sys


def sha256_file(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description="Gera update.json do VNA Acessível")
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--apk-url", required=True)
    parser.add_argument("--apk", required=True, help="APK local para calcular o SHA-256")
    parser.add_argument("--notes", default="")
    parser.add_argument("--output", help="Arquivo de saída (padrão: imprimir na tela)")
    args = parser.parse_args()

    if args.version_code <= 0:
        print("version-code deve ser maior que zero", file=sys.stderr)
        return 2
    if not args.apk_url.startswith(("https://", "http://")):
        print("apk-url deve começar com https:// ou http://", file=sys.stderr)
        return 2
    apk = pathlib.Path(args.apk)
    if not apk.is_file():
        print(f"APK não encontrado: {apk}", file=sys.stderr)
        return 2
    manifest = {
        "versionCode": args.version_code,
        "versionName": args.version_name,
        "apkUrl": args.apk_url,
        "sha256": sha256_file(apk),
        "releaseNotes": args.notes,
    }
    text = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    if args.output:
        pathlib.Path(args.output).write_text(text, encoding="utf-8")
        print(f"Manifesto gravado em {args.output}")
    else:
        print(text, end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
