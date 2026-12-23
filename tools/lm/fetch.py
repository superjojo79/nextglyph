"""Télécharge le dump daté de Wikipédia (articles et discussions) d'une langue et vérifie ses empreintes.

Usage : python fetch.py [--lang fr|en|es]. Source : https://dumps.wikimedia.org/<wiki>/ ; licence CC BY-SA 4.0 (voir docs/DATA.md).
La liste des parties et leurs empreintes viennent de Wikimedia, les fichiers d'un miroir officiel.
"""

import hashlib
import json
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from functools import partial
from pathlib import Path

import languages

DUMP_DATE = "20261201"
BASE = "https://dumps.wikimedia.org"
# Wikimedia répond 404 sur les parties « meta-current » : elles restent servies par ce miroir.
MIRROR = "https://dumps.wikimedia.your.org"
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


def select(files, count):
    """Au plus `count` parties réparties régulièrement sur tout le dump (déterministe)."""
    names = list(files)
    if len(names) <= count:
        return files
    return {name: files[name] for name in (names[i * len(names) // count] for i in range(count))}


def fetch(data, item):
    name, info = item
    target = data / name
    part = data / (name + ".part")
    if not target.exists():
        for attempt in range(5):
            offset = part.stat().st_size if part.exists() else 0
            if offset >= info["size"]:
                break
            try:
                with open_url(MIRROR + info["url"], offset) as response:
                    mode = "ab" if response.status == 206 else "wb"
                    with part.open(mode) as out:
                        while block := response.read(1 << 20):
                            out.write(block)
            except OSError as error:
                print(f"{name} : tentative {attempt + 1} échouée ({error})", flush=True)
        if not part.exists() or sha1_of(part) != info["sha1"]:
            # Complet mais faux : sans suppression, les exécutions suivantes ne le retéléchargeraient pas.
            if part.exists() and part.stat().st_size >= info["size"]:
                part.unlink()
            raise SystemExit(f"{name} : empreinte incorrecte ou téléchargement incomplet")
        part.rename(target)
    print(f"{name} : OK", flush=True)


def main():
    language, _ = languages.parse()
    data = language.data
    data.mkdir(parents=True, exist_ok=True)
    with open_url(f"{BASE}/{language.wiki}/{DUMP_DATE}/dumpstatus.json") as response:
        job = json.load(response)["jobs"]["metacurrentdump"]
    if job["status"] != "done":
        sys.exit("Dump incomplet chez Wikimedia")
    files = select(job["files"], language.max_files)
    print(f"{len(files)} parties sur {len(job['files'])}, {sum(f['size'] for f in files.values()) / 1e9:.1f} Go", flush=True)
    (data / "dump.json").write_text(json.dumps(files, indent=1), encoding="utf-8")
    # Wikimedia limite le nombre de connexions simultanées : deux suffisent.
    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(partial(fetch, data), files.items()))
    print("Dump complet.")


if __name__ == "__main__":
    main()
