"""Nettoyage du wikitexte et découpage en mots, aligné sur `nextglyph.tools.wordlists.Tokenizer`."""

import re

ELISIONS = {"c", "d", "j", "l", "m", "n", "s", "t", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu"}
WORD = re.compile(r"[^\W\d_]+(?:['-][^\W\d_]+)*|\d+|[.!?…]+")
LINK = re.compile(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]")
NAMESPACED_LINK = re.compile(r"\[\[\s*(?:Fichier|File|Image|Catégorie|Category|Utilisateur|Utilisatrice|User|Discussion[^:\]|]*|Spécial|[a-z]{2,3})\s*:[^\[\]]*(?:\[\[[^\[\]]*\]\][^\[\]]*)*\]\]", re.I)
SIGNATURE_DATE = re.compile(r"\d{1,2} \w+ \d{4} à \d{1,2}:\d{2} \([A-Z]+\)")
REMOVE = [
    re.compile(r"<!--.*?-->", re.S),
    re.compile(r"<(ref|math|source|syntaxhighlight|gallery|timeline|code|pre|score)\b[^>]*?(?:/>|>.*?</\1>)", re.S | re.I),
    re.compile(r"\{\|.*?\|\}", re.S),
]
TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")


def tokens(sentence):
    """Mots en minuscules ; les élisions françaises sont séparées (`j'ai` -> `j'`, `ai`)."""
    out = []
    for match in WORD.finditer(sentence.lower().replace("’", "'")):
        word = match.group()
        if word[0].isdigit():
            out.append("<num>")
            continue
        if word[0] in ".!?…":
            continue
        while "'" in word:
            head, _, tail = word.partition("'")
            if head not in ELISIONS:
                break
            out.append(head + "'")
            word = tail
        out.append(word)
    return out


def sentences(text):
    for line in text.split("\n"):
        for sentence in re.split(r"(?<=[.!?…])\s+", line):
            words = tokens(sentence)
            if 3 <= len(words) <= 60:
                yield words


def clean(wikitext, talk):
    text = wikitext
    for pattern in REMOVE:
        text = pattern.sub(" ", text)
    for _ in range(4):
        text, count = TEMPLATE.subn(" ", text)
        if not count:
            break
    text = NAMESPACED_LINK.sub(" ", text)
    text = LINK.sub(r"\1", text)
    text = LINK.sub(r"\1", text)
    text = re.sub(r"\[https?://\S+( [^\]]*)?\]", r"\1", text)
    text = re.sub(r"https?://\S+|<[^<>]+>|'{2,}|&\w+;|~{3,}|__\w+__", " ", text)
    kept = []
    for line in text.split("\n"):
        line = line.strip()
        if not line or line.startswith(("=", "|", "!", "{", "}", "#REDIRECT", "#redirect")):
            continue
        if talk:
            line = SIGNATURE_DATE.split(line)[0]
        line = line.lstrip("*#:; ")
        # Une ligne de prose : assez longue et terminée par une ponctuation (écarte listes et légendes).
        if len(line) >= 20 and (talk or line.rstrip(" )»\"").endswith((".", "!", "?", "…", ":"))):
            kept.append(line)
    return "\n".join(kept)
