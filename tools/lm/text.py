"""Nettoyage du wikitexte et découpage en mots, aligné sur `nextglyph.tools.wordlists.Tokenizer`."""

import re

from languages import LANGUAGES

WORD = re.compile(r"[^\W\d_]+(?:['-][^\W\d_]+)*|\d+|[.!?…]+")
LINK = re.compile(r"\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)\]\]")
NAMESPACED_LINK = re.compile(r"\[\[\s*(?:Fichier|File|Image|Archivo|Catégorie|Categoría|Category|Utilisateur|Utilisatrice|Usuario|Usuaria|User[^:\]|]*|Discussion[^:\]|]*|Discusión[^:\]|]*|Talk|Spécial|Special|Especial|[a-z]{2,3})\s*:[^\[\]]*(?:\[\[[^\[\]]*\]\][^\[\]]*)*\]\]", re.I)
REMOVE = [
    re.compile(r"<!--.*?-->", re.S),
    re.compile(r"<(ref|math|source|syntaxhighlight|gallery|timeline|code|pre|score)\b[^>]*?(?:/>|>.*?</\1>)", re.S | re.I),
    re.compile(r"\{\|.*?\|\}", re.S),
]
TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")


def tokens(sentence, language=LANGUAGES["fr"]):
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
            if head not in language.elisions:
                break
            out.append(head + "'")
            word = tail
        out.append(word)
    return out


def sentences(text, language=LANGUAGES["fr"]):
    for line in text.split("\n"):
        for sentence in re.split(r"(?<=[.!?…])\s+", line):
            words = tokens(sentence, language)
            if 3 <= len(words) <= 60:
                yield words


def clean(wikitext, talk, language=LANGUAGES["fr"]):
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
        if not line or line.startswith(("=", "|", "!", "{", "}", "#REDIRECT", "#redirect", "#REDIRECCIÓN", "#redirección")):
            continue
        if talk:
            line = language.signature_date.split(line)[0]
        line = line.lstrip("*#:; ")
        # Une ligne de prose : assez longue et terminée par une ponctuation (écarte listes et légendes).
        if len(line) >= 20 and (talk or line.rstrip(" )»\"").endswith((".", "!", "?", "…", ":"))):
            kept.append(line)
    return "\n".join(kept)
