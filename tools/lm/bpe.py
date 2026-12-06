"""BPE par mot (déterministe), volontairement simple pour être rejouable en Kotlin.

Un mot est une suite de caractères dont le dernier porte la marque de fin `_`.
Identifiants : 0 = début de phrase, 1 = inconnu, 2 = nombre, puis caractères et fusions.
"""

import heapq
from collections import Counter, defaultdict

START, UNKNOWN, NUMBER = 0, 1, 2
SPECIALS = ["<s>", "<unk>", "<num>"]
END = "_"


def symbols(word):
    return list(word[:-1]) + [word[-1] + END]


def train(counts, size):
    """Retourne (vocabulaire, fusions) à partir des comptes de mots."""
    words = [(symbols(w), c) for w, c in sorted(counts.items()) if w != "<num>"]
    alphabet = Counter()
    for syms, count in words:
        for s in syms:
            alphabet[s] += count
    vocab = SPECIALS + sorted(s for s, c in alphabet.items() if c >= 100)
    pairs = Counter()
    where = defaultdict(set)
    for i, (syms, count) in enumerate(words):
        for pair in zip(syms, syms[1:]):
            pairs[pair] += count
            where[pair].add(i)
    merges = []
    heap = [(-c, p) for p, c in pairs.items()]
    heapq.heapify(heap)
    while len(vocab) < size and heap:
        negative, best = heapq.heappop(heap)
        if pairs[best] != -negative:
            if pairs[best] > 0:
                heapq.heappush(heap, (-pairs[best], best))
            continue
        merged = best[0] + best[1]
        merges.append(best)
        vocab.append(merged)
        changed = set()
        for i in sorted(where.pop(best, ())):
            syms, count = words[i]
            for pair in zip(syms, syms[1:]):
                pairs[pair] -= count
            syms = merge(syms, best, merged)
            words[i] = (syms, count)
            for pair in zip(syms, syms[1:]):
                pairs[pair] += count
                where[pair].add(i)
                changed.add(pair)
        pairs[best] = 0
        for pair in sorted(changed):
            heapq.heappush(heap, (-pairs[pair], pair))
    return vocab, merges


def merge(syms, pair, merged):
    out, i = [], 0
    while i < len(syms):
        if i + 1 < len(syms) and syms[i] == pair[0] and syms[i + 1] == pair[1]:
            out.append(merged)
            i += 2
        else:
            out.append(syms[i])
            i += 1
    return out


class Encoder:
    def __init__(self, vocab, merges):
        self.ids = {s: i for i, s in enumerate(vocab)}
        self.ranks = {tuple(p): i for i, p in enumerate(merges)}
        self.cache = {}

    def encode(self, word):
        if word == "<num>":
            return [NUMBER]
        found = self.cache.get(word)
        if found is None:
            syms = symbols(word)
            while len(syms) > 1:
                ranked = [(self.ranks.get(p, 1 << 30), i) for i, p in enumerate(zip(syms, syms[1:]))]
                rank, i = min(ranked)
                if rank == 1 << 30:
                    break
                syms[i : i + 2] = [syms[i] + syms[i + 1]]
            found = [self.ids.get(s, UNKNOWN) for s in syms]
            if len(self.cache) < 500_000:
                self.cache[word] = found
        return found
