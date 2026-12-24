"""Convertit les tracés FUTO en tableaux compacts : 64 points par tracé, en unités de touche, et touches à atteindre.

Usage : python prepare.py. Sorties : data/train.npz, data/dev.npz (anglais) et data/other.npz (allemand et espagnol,
jamais vus à l'entraînement : ils disent si le modèle sort de l'anglais sans regarder le français de la mesure).

Aucun tracé de mesure n'entre dans l'entraînement : ni test.jsonl, ni le français de swipe5, ni aucune autre saisie des
sessions qu'on y trouve. L'anglais QWERTY de swipe5 reste au réglage du décodeur (Kotlin).
"""

import json
import unicodedata
from concurrent.futures import ProcessPoolExecutor
from itertools import islice
from pathlib import Path

import numpy as np

DATA = Path(__file__).parent / "data"
POINTS, MAX_LABELS, MAX_KEYS = 64, 24, 64
SCALE = np.array([10.0, 3 * 1.2])  # mêmes unités que GlideConfig (10 colonnes, 3 rangées de hauteur 1,2)
SENTINEL = 1000  # le jeu marque d'une distance d'environ 100 000 les tracés sans rapport avec le mot
CHUNK = 4000
OTHER_LANGUAGES = ("de", "es")


def load_layouts():
    layouts = {}
    for path in sorted(DATA.glob("*.json")):
        keys = json.loads(path.read_text(encoding="utf-8"))["keys"]
        layouts[path.stem] = {k["letter"].lower(): (k["cx"] * SCALE[0], k["cy"] * SCALE[1]) for k in keys}
    return layouts


def labels(word, keys):
    """Indices des touches du mot, doublons fusionnés, apostrophes ignorées ; None si le mot ne se trace pas."""
    order = {letter: i for i, letter in enumerate(keys)}
    result = []
    for letter in word.strip().lower():
        if letter not in order:
            letter = unicodedata.normalize("NFD", letter)[0]
        if not letter.isalpha():
            if letter.isdigit():
                return None
            continue
        if letter not in order:
            return None
        if not result or result[-1] != order[letter]:
            result.append(order[letter])
    return result if 2 <= len(result) <= MAX_LABELS else None


def resample(path, count=POINTS):
    """Même rééchantillonnage que GlideGeometry.resample : pas constant le long du tracé."""
    lengths = np.concatenate([[0.0], np.cumsum(np.hypot(*np.diff(path, axis=0).T))])
    if lengths[-1] == 0.0:
        return np.repeat(path[:1], count, axis=0)
    wanted = np.linspace(0.0, lengths[-1], count)
    return np.stack([np.interp(wanted, lengths, path[:, axis]) for axis in (0, 1)], axis=1)


def convert(lines, names, layouts, excluded, languages):
    traces, targets, ids, skipped = [], [], [], 0
    for line in lines:
        row = json.loads(line)
        layout = row.get("layout", "qwerty")
        language = row.get("language", "en")
        held_out = ("layout" in row and layout == "qwerty" and language == "en") or (languages and language not in languages)
        if row["session"] in excluded or held_out or row.get("dual_finger") or row["distance"] > SENTINEL:
            skipped += 1
            continue
        target = labels(row["word"], layouts[layout])
        if target is None or not row["data"]:
            skipped += 1
            continue
        path = np.array([(p["x"], p["y"]) for p in row["data"]], dtype=np.float64) * SCALE
        if not np.isfinite(path).all():
            skipped += 1
            continue
        traces.append(resample(path).astype(np.float16))
        targets.append(np.array(target + [-1] * (MAX_LABELS - len(target)), dtype=np.int8))
        ids.append(names.index(layout))
    return traces, targets, ids, skipped


def held_out_sessions():
    """Sessions de la mesure, puis sessions du jeu de validation allemand et espagnol."""
    sessions, validation = set(), set()
    for name in ("test.jsonl", "swipe5.jsonl"):
        with (DATA / name).open(encoding="utf-8") as stream:
            for line in stream:
                row = json.loads(line)
                if name == "test.jsonl" or row["language"] == "fr":
                    sessions.add(row["session"])
                elif row["language"] in OTHER_LANGUAGES:
                    validation.add(row["session"])
    return sessions, validation


def build(files, output, layouts, excluded, languages=()):
    names = list(layouts)
    traces, targets, ids, skipped = [], [], [], 0
    with ProcessPoolExecutor() as pool:
        for name in files:
            with (DATA / name).open(encoding="utf-8") as stream:
                pending = []
                while True:
                    lines = list(islice(stream, CHUNK))
                    if lines:
                        pending.append(pool.submit(convert, lines, names, layouts, excluded, languages))
                    # File d'attente bornée : le fichier de 5 Go ne tient pas en mémoire.
                    while pending and (len(pending) > 16 or not lines):
                        part = pending.pop(0).result()
                        traces += part[0]
                        targets += part[1]
                        ids += part[2]
                        skipped += part[3]
                    if not lines:
                        break
            print(f"{name} : {len(traces)} tracés gardés au total, {skipped} écartés", flush=True)
    centres = np.zeros((len(names), MAX_KEYS, 2), dtype=np.float32)
    mask = np.zeros((len(names), MAX_KEYS), dtype=bool)
    for i, name in enumerate(names):
        points = list(layouts[name].values())
        centres[i, : len(points)] = points
        # L'apostrophe n'est jamais une touche à atteindre.
        mask[i, : len(points)] = [letter.isalpha() for letter in layouts[name]]
    np.savez(DATA / output, traces=np.stack(traces), targets=np.stack(targets), layouts=np.array(ids, dtype=np.int8),
             centres=centres, mask=mask, names=np.array(names))


def main():
    layouts = load_layouts()
    excluded, validation = held_out_sessions()
    build(["train.jsonl", "swipe5.jsonl"], "train.npz", layouts, excluded | validation)
    build(["swipe5.jsonl"], "other.npz", layouts, excluded, OTHER_LANGUAGES)
    build(["dev.jsonl"], "dev.npz", layouts, excluded)


if __name__ == "__main__":
    main()
