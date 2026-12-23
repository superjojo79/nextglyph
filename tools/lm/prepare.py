"""Extrait du dump les phrases d'entraînement et de test (déterministe).

Usage : python prepare.py [--lang fr|en|es]. Sorties dans data/ (data/<langue>/ hors français) : train-NN.txt (un fichier par partie du dump), wiki-test-talk.txt, wiki-test-article.txt.
Une page est entièrement en test ou en entraînement (1 % des pages en test, selon son identifiant).
"""

import bz2
import hashlib
import json
import multiprocessing
import xml.etree.ElementTree as ET

import languages
import text

# Articles, discussions d'articles et d'utilisateurs, pages communautaires (dont le Bistro).
ARTICLE = "0"
TALK = {"1", "3", "4", "5"}
TOTAL_WORDS = {"article": 120_000_000, "talk": 90_000_000}


def bucket(page_id):
    return hashlib.sha256(page_id.encode()).digest()[0] % 100


def process(job):
    index, name, code, limits = job
    language = languages.LANGUAGES[code]
    DATA = language.data
    written = {"article": 0, "talk": 0}
    train = (DATA / f"train-{index:02d}.txt").open("w", encoding="utf-8", newline="\n")
    tests = {kind: (DATA / f"test-{index:02d}-{kind}.txt").open("w", encoding="utf-8", newline="\n") for kind in written}
    with bz2.open(DATA / name, "rb") as stream:
        for _, element in ET.iterparse(stream):
            if element.tag.rsplit("}", 1)[-1] != "page":
                continue
            fields = {child.tag.rsplit("}", 1)[-1]: child for child in element}
            namespace = fields["ns"].text
            page_id = fields["id"].text
            kind = "article" if namespace == ARTICLE else "talk" if namespace in TALK else None
            if kind and "redirect" not in fields and written[kind] < limits[kind]:
                body = next((c.text for c in fields["revision"] if c.tag.rsplit("}", 1)[-1] == "text"), None)
                if body:
                    test = bucket(page_id) == 0
                    out = tests[kind] if test else train
                    for words in text.sentences(text.clean(body, kind == "talk", language), language):
                        out.write(" ".join(words) + "\n")
                        if not test:
                            written[kind] += len(words)
            element.clear()
            if all(written[k] >= limits[k] for k in written):
                break
    train.close()
    for out in tests.values():
        out.close()
    print(f"{name} : {written}", flush=True)
    return written


def main():
    language, _ = languages.parse()
    names = list(json.loads((language.data / "dump.json").read_text(encoding="utf-8")))
    limits = {kind: total // len(names) for kind, total in TOTAL_WORDS.items()}
    with multiprocessing.Pool(8) as pool:
        totals = pool.map(process, [(i, name, language.code, limits) for i, name in enumerate(names)])
    print({kind: sum(t[kind] for t in totals) for kind in TOTAL_WORDS})


if __name__ == "__main__":
    main()
