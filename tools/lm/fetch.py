"""Télécharge le dump daté de Wikipédia FR (articles et discussions) et vérifie ses empreintes.

Source : https://dumps.wikimedia.org/frwiki/ ; licence CC BY-SA 4.0 (voir docs/DATA.md).
"""

import hashlib
import json
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

DUMP_DATE = "20261201"
BASE = "https://dumps.wikimedia.org"
DATA = Path(__file__).parent / "data"
HEADERS = {"User-Agent": "generic-client"}


def open_url(url, offset=0):
    headers = dict(HEADERS)
    if offset:
        headers["Range"] = f"bytes={offset}-"
    return urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=120)


def sha1_of(path):
    digest = hashlib.sha1()
    with path.open("rb") as stream:
        while block := stream.read(1 << 20):
            digest.update(block)
    return digest.hexdigest()


def fetch(item):
    name, info = item
    target = DATA / name
    part = DATA / (name + ".part")
    if not target.exists():
        for attempt in range(5):
            offset = part.stat().st_size if part.exists() else 0
            if offset >= info["size"]:
                break
            try:
                with open_url(BASE + info["url"], offset) as response:
                    mode = "ab" if response.status == 206 else "wb"
                    with part.open(mode) as out:
                        while block := response.read(1 << 20):
                            out.write(block)
            except OSError as error:
                print(f"{name} : tentative {attempt + 1} échouée ({error})", flush=True)
        if not part.exists() or sha1_of(part) != info["sha1"]:
            raise SystemExit(f"{name} : empreinte incorrecte ou téléchargement incomplet")
        part.rename(target)
    print(f"{name} : OK", flush=True)


def main():
    DATA.mkdir(exist_ok=True)
    with open_url(f"{BASE}/frwiki/{DUMP_DATE}/dumpstatus.json") as response:
        job = json.load(response)["jobs"]["metacurrentdump"]
    if job["status"] != "done":
        sys.exit("Dump incomplet chez Wikimedia")
    (DATA / "dump.json").write_text(json.dumps(job["files"], indent=1), encoding="utf-8")
    # Wikimedia limite le nombre de connexions simultanées : deux suffisent.
    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(fetch, job["files"].items()))
    print("Dump complet.")


if __name__ == "__main__":
    main()
