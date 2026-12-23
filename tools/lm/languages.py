"""Réglages propres à chaque langue de l'entraînement.

Le français garde ses dossiers et ses réglages d'origine (`data/`) ; les autres langues vont dans `data/<langue>/`.
"""

import argparse
import re
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).parent


@dataclass(frozen=True)
class Language:
    code: str
    wiki: str
    max_files: int  # parties du dump téléchargées, réparties sur tout le dump
    elisions: frozenset  # préfixes séparés du mot élidé (§5.8) ; français seul
    signature_date: re.Pattern  # horodatage qui termine une signature de discussion
    sentence: str  # phrase témoin : le moteur Kotlin doit retrouver sa log-probabilité

    @property
    def data(self):
        return ROOT / "data" if self.code == "fr" else ROOT / "data" / self.code


LANGUAGES = {
    "fr": Language(
        "fr", "frwiki", 15,
        frozenset({"c", "d", "j", "l", "m", "n", "s", "t", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu"}),
        re.compile(r"\d{1,2} \w+ \d{4} à \d{1,2}:\d{2} \([A-Z]+\)"),
        "je voudrais un verre d' eau s'il vous plaît",
    ),
    "en": Language(
        "en", "enwiki", 15, frozenset(),
        re.compile(r"\d{1,2}:\d{2}, \d{1,2} \w+ \d{4} \([A-Z]+\)"),
        "i would like a glass of water please",
    ),
    "es": Language(
        "es", "eswiki", 15, frozenset(),
        re.compile(r"\d{1,2}:\d{2} \d{1,2} \w{3,}\.? \d{4} \([A-Z]+\)"),
        "me gustaría un vaso de agua por favor",
    ),
}


def parse(parser=None):
    """Lit `--lang` (français par défaut) et retourne (langue, autres arguments)."""
    parser = parser or argparse.ArgumentParser()
    parser.add_argument("--lang", choices=sorted(LANGUAGES), default="fr")
    arguments = parser.parse_args()
    return LANGUAGES[arguments.lang], arguments
