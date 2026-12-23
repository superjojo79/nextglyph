"""Simule des tracés de mots français (et anglais sur d'autres dispositions) à partir des vrais gestes d'entraînement.

Usage : python simulate.py <fr.tsv> [nombre] ; fr.tsv est la liste de mots de :tools:buildWordLists. Lit data/train.npz,
écrit data/synthetic.npz.

Un mot tiré au sort reçoit le geste d'un vrai tracé qui a le même nombre de touches et des trajets proches : l'écart du
doigt au chemin idéal est repris tel quel, touche par touche. Aucun tracé français réel, ni aucune phrase du jeu, ne sert.
"""

import sys
from pathlib import Path

import numpy as np
import torch

from prepare import DATA, MAX_LABELS, POINTS, labels, load_layouts

SEED = 20261224
COUNT = 900_000
CANDIDATES = 256  # vrais tracés comparés pour chaque mot
FARTHEST = 1.5  # un geste qui passe plus loin que cela d'une de ses touches n'est pas repris
BATCH = 4096
ELISIONS = ("l", "d", "c", "j", "n", "s", "m", "t", "qu")
ELISION_INITIALS = "aeiouyhéèêàâîïôùœ"
ELIDED = 0.25  # part des mots à initiale admise précédés d'une élision
# (langue, disposition, part). L'anglais hors QWERTY évite de lier une langue à une disposition.
MIX = (("fr", "azerty", 0.45), ("fr", "qwerty", 0.15), ("fr", "qwertz", 0.08), ("fr", "dvorak", 0.07),
       ("en", "azerty", 0.15), ("en", "dvorak", 0.05), ("en", "qwertz", 0.05))


def french_words(path):
    """Mots et poids : la racine de la fréquence, pour que les mots rares soient vus sans noyer les mots courants."""
    words, weights = [], []
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        word, frequency = line.split("\t")[:2]
        words.append(word)
        weights.append(float(frequency) ** 0.5)
    return words, np.array(weights)


def english_words(train, layouts):
    """Mots d'entraînement anglais, relus depuis les touches QWERTY."""
    names = list(train["names"])
    letters = "".join(layouts["qwerty"])
    rows = train["targets"][train["layouts"] == names.index("qwerty")]
    unique, counts = np.unique(rows, axis=0, return_counts=True)
    return ["".join(letters[i] for i in row if i >= 0) for row in unique], counts.astype(float) ** 0.5


def draw(words, weights, count, elide, rng):
    picked = [words[i] for i in rng.choice(len(words), size=count, p=weights / weights.sum())]
    if not elide:
        return picked
    return [str(rng.choice(ELISIONS)) + w if w[0].lower() in ELISION_INITIALS and rng.random() < ELIDED else w for w in picked]


def align(traces, keys):
    """Point où chaque touche est atteinte : indices croissants, premier et dernier fixés, distance totale minimale."""
    distance = torch.cdist(keys, traces).square()  # [lot, touches, points]
    count, points = distance.shape[1:]
    best = torch.full_like(distance[:, 0], torch.inf)
    best[:, 0] = distance[:, 0, 0]
    back = []
    for k in range(1, count):
        value, index = torch.cummin(best, dim=1)
        shifted = torch.cat([torch.full_like(value[:, :1], torch.inf), value[:, :-1]], dim=1)
        back.append(torch.cat([torch.zeros_like(index[:, :1]), index[:, :-1]], dim=1))
        best = shifted + distance[:, k]
    hits = [torch.full((len(traces),), points - 1, device=traces.device)]
    for previous in reversed(back):
        hits.append(previous.gather(1, hits[-1][:, None])[:, 0])
    return torch.stack(hits[::-1], dim=1)


def ideal(keys, hits, points=POINTS):
    """Position idéale à chaque point : de touche en touche, à vitesse constante entre deux touches."""
    t = torch.arange(points, device=keys.device).expand(len(keys), -1).contiguous()
    segment = (torch.searchsorted(hits, t, right=True) - 1).clamp(0, hits.shape[1] - 2)
    start, end = hits.gather(1, segment), hits.gather(1, segment + 1)
    part = ((t - start) / (end - start).clamp_min(1))[..., None]
    index = segment[..., None].expand(-1, -1, 2)
    return keys.gather(1, index) * (1 - part) + keys.gather(1, index + 1) * part


def resample(paths):
    """Pas constant le long du tracé, comme prepare.resample, par lot."""
    steps = (paths[:, 1:] - paths[:, :-1]).norm(dim=2)
    lengths = torch.cat([torch.zeros_like(steps[:, :1]), steps.cumsum(dim=1)], dim=1)
    wanted = torch.linspace(0, 1, paths.shape[1], device=paths.device) * lengths[:, -1:]
    right = torch.searchsorted(lengths.contiguous(), wanted.contiguous()).clamp(1, paths.shape[1] - 1)
    low, high = lengths.gather(1, right - 1), lengths.gather(1, right)
    part = ((wanted - low) / (high - low).clamp_min(1e-9)).clamp(0, 1)[..., None]
    index = right[..., None].expand(-1, -1, 2)
    return paths.gather(1, index - 1) * (1 - part) + paths.gather(1, index) * part


class Donors:
    """Vrais tracés QWERTY rangés par nombre de touches, avec leurs miroirs."""

    def __init__(self, train, device):
        self.device = device
        rows = train["layouts"] == list(train["names"]).index("qwerty")
        targets = torch.from_numpy(train["targets"][rows]).long()
        traces = torch.from_numpy(train["traces"][rows].astype(np.float32))
        centres = torch.from_numpy(train["centres"][list(train["names"]).index("qwerty")])
        counts = (targets >= 0).sum(dim=1)
        self.groups = {}
        for count in range(2, MAX_LABELS + 1):
            member = counts == count
            if member.sum() >= 50:
                self.groups[count] = self.prepare(traces[member], centres[targets[member][:, :count]])

    def prepare(self, traces, keys):
        parts = []
        for trace, key in zip(traces.split(20_000), keys.split(20_000)):
            trace, key = trace.to(self.device), key.to(self.device)
            hits = align(trace, key)
            reached = trace.gather(1, hits[..., None].expand(-1, -1, 2))
            kept = (reached - key).norm(dim=2).amax(dim=1) <= FARTHEST
            parts.append((key[kept], hits[kept], (trace - ideal(key, hits))[kept]))
        return tuple(torch.cat(column) for column in zip(*parts))

    def swipe(self, keys):
        """Un tracé par mot de [keys] (lot, touches, 2), avec le geste réel dont les trajets ressemblent le plus."""
        donor_keys, donor_hits, residuals = self.groups[keys.shape[1]]
        pick = torch.randint(len(donor_keys), (len(keys), CANDIDATES), device=self.device)
        mirror = torch.where(torch.rand(len(keys), CANDIDATES, 2, device=self.device) < 0.5, -1.0, 1.0)
        wanted = keys[:, 1:] - keys[:, :-1]
        found = (donor_keys[:, 1:] - donor_keys[:, :-1])[pick] * mirror[:, :, None]
        best = (found - wanted[:, None]).square().sum(dim=(2, 3)).argmin(dim=1, keepdim=True)
        chosen = pick.gather(1, best)[:, 0]
        sign = mirror.gather(1, best[..., None].expand(-1, -1, 2))
        return resample(ideal(keys, donor_hits[chosen]) + residuals[chosen] * sign)


def main():
    count = int(sys.argv[2]) if len(sys.argv) > 2 else COUNT
    rng = np.random.default_rng(SEED)
    torch.manual_seed(SEED)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    layouts = load_layouts()
    with np.load(DATA / "train.npz") as data:
        train = {name: data[name] for name in data.files}
    names = list(train["names"])
    sources = {"fr": french_words(sys.argv[1]), "en": english_words(train, layouts)}
    donors = Donors(train, device)
    print(f"{sum(len(g[0]) for g in donors.groups.values())} gestes réels, jusqu'à {max(donors.groups)} touches", flush=True)
    traces, targets, ids = [], [], []
    for language, layout, share in MIX:
        centres = torch.from_numpy(train["centres"][names.index(layout)])
        groups = {}
        for word in draw(*sources[language], round(count * share), language == "fr", rng):
            keys = labels(word, layouts[layout])
            if keys is not None and len(keys) in donors.groups:
                groups.setdefault(len(keys), []).append(keys)
        for size, rows in groups.items():
            for part in torch.tensor(rows).split(BATCH):
                traces.append(donors.swipe(centres[part].to(device)).cpu().numpy().astype(np.float16))
                targets.append(np.pad(part.numpy(), ((0, 0), (0, MAX_LABELS - size)), constant_values=-1).astype(np.int8))
                ids.append(np.full(len(part), names.index(layout), dtype=np.int8))
        print(f"{language} sur {layout} : {sum(map(len, groups.values()))} tracés", flush=True)
    np.savez(DATA / "synthetic.npz", traces=np.concatenate(traces), targets=np.concatenate(targets), layouts=np.concatenate(ids),
             centres=train["centres"], mask=train["mask"], names=train["names"])


if __name__ == "__main__":
    main()
