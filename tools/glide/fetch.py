"""Télécharge le jeu FUTO (licence MIT) à une révision fixe et vérifie ses empreintes (environ 6 Go).

Source : https://huggingface.co/datasets/futo-org/swipe.futo.org ; voir docs/DATA.md.
"""

import hashlib
import urllib.request
from pathlib import Path

REVISION = "d71bf5fd7f45b3e7c2ed2d76a21b0dbd3b4ba566"
BASE = f"https://huggingface.co/datasets/futo-org/swipe.futo.org/resolve/{REVISION}"
DATA = Path(__file__).parent / "data"
LAYOUTS = ("azerty", "clearflow", "dvorak", "german", "kasroz", "lithuanian_qwerty", "qwerty", "qwertz", "shavian", "spanish", "toki_pona")
FILES = {
    "train.jsonl": (5157753763, "6e12f113459857e08f235ad7007af5519e6b3f01e0fdaaff39b988827e588365"),
    "dev.jsonl": (304264958, "8d9d34ec1c12f564d02dcb69cf132ba19d45b75632a205af90d3a81290e24972"),
    "test.jsonl": (269612671, "d4e42e34ced1cae925a5ec94672bdaf48b4532598a1e39d72884f9c7b588721e"),
    "swipe-5/swipe5.jsonl": (327143325, "08f1a805dbfc4348959f088ef9f829cbcb41f76af33d3235b4932cb65e215555"),
}


def open_url(url, offset=0):
    headers = {"User-Agent": "generic-client"}
    if offset:
        headers["Range"] = f"bytes={offset}-"
    return urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120)


def sha256_of(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def fetch(name, size, digest):
    target = DATA / Path(name).name
    if target.exists():
        return
    part = target.with_name(target.name + ".part")
    for attempt in range(20):
        offset = part.stat().st_size if part.exists() else 0
        if offset >= size:
            break
        try:
            with open_url(f"{BASE}/{name}", offset) as response, part.open("ab" if response.status == 206 else "wb") as out:
                while block := response.read(1 << 20):
                    out.write(block)
        except OSError as error:
            print(f"{name} : tentative {attempt + 1} interrompue ({error})", flush=True)
    if not part.exists() or sha256_of(part) != digest:
        part.unlink(missing_ok=True)
        raise SystemExit(f"{name} : empreinte incorrecte ou téléchargement incomplet")
    part.rename(target)
    print(f"{name} : OK", flush=True)


def main():
    DATA.mkdir(exist_ok=True)
    for layout in LAYOUTS:
        target = DATA / f"{layout}.json"
        if not target.exists():
            with open_url(f"{BASE}/swipe-5/layouts/{layout}.json") as response:
                target.write_bytes(response.read())
    for name, (size, digest) in FILES.items():
        fetch(name, size, digest)


if __name__ == "__main__":
    main()
