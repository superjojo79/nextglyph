"""Entraîne le modèle de langage (LSTM à une couche, plongements partagés) et l'exporte en int8.

Usage : python train.py [--lang fr|en|es] [époques]. Sorties dans data/model/ (data/<langue>/model/ hors français) :
<langue>.nglm (poids int8 et vocabulaire) et check.txt.
"""

import argparse
import random
import struct
import time
from array import array
from collections import Counter
from pathlib import Path

import numpy as np
import torch
from torch import nn

import bpe
import languages
import text

ROOT = Path(__file__).parent
SEED = 20261201
VOCAB, EMBED, HIDDEN = 8000, 160, 448
BATCH, LENGTH = 384, 64
TATOEBA_REPEAT = 2  # les phrases Tatoeba d'entraînement (déjà connues du modèle n-gramme) comptent double


class Model(nn.Module):
    def __init__(self, vocab):
        super().__init__()
        self.embed = nn.Embedding(vocab, EMBED)
        self.lstm = nn.LSTM(EMBED, HIDDEN, batch_first=True)
        self.project = nn.Linear(HIDDEN, EMBED)
        self.bias = nn.Parameter(torch.zeros(vocab))
        self.drop = nn.Dropout(0.1)
        nn.init.normal_(self.embed.weight, std=EMBED**-0.5)

    def forward(self, inputs, state=None):
        hidden, state = self.lstm(self.drop(self.embed(inputs)), state)
        return self.project(self.drop(hidden)) @ self.embed.weight.T + self.bias, state


def tatoeba(language):
    """Partie entraînement de Tatoeba (`:tools:buildWordLists`) ; la partie test n'est jamais lue."""
    path = ROOT.parent / "build" / "corpus" / f"{language.code}-train.txt"
    lines = (text.tokens(line, language) for line in path.read_text(encoding="utf-8").splitlines())
    return [" ".join(words) for words in lines if words]


def corpus(language):
    lines = []
    for path in sorted(language.data.glob("train-*.txt")):
        lines += path.read_text(encoding="utf-8").splitlines()
    return lines + tatoeba(language) * TATOEBA_REPEAT


def quantize(out, tensor):
    """Matrice int8 par ligne : une échelle float32 par ligne puis les octets."""
    matrix = tensor.detach().cpu().float().numpy()
    if matrix.ndim == 1:
        matrix = matrix[None, :]
    scales = np.maximum(np.abs(matrix).max(axis=1), 1e-8) / 127.0
    out.write(struct.pack("<ii", *matrix.shape))
    out.write(scales.astype("<f4").tobytes())
    out.write(np.round(matrix / scales[:, None]).astype(np.int8).tobytes())


def export(model, vocab, merges, path):
    with path.open("wb") as out:
        out.write(b"NGLM1")
        out.write(struct.pack("<iiii", len(vocab), EMBED, HIDDEN, len(merges)))
        ids = {s: i for i, s in enumerate(vocab)}
        for symbol in vocab:
            raw = symbol.encode("utf-8")
            out.write(struct.pack("<H", len(raw)) + raw)
        for a, b in merges:
            out.write(struct.pack("<ii", ids[a], ids[b]))
        lstm = model.lstm
        for tensor in (model.embed.weight, lstm.weight_ih_l0, lstm.weight_hh_l0,
                       lstm.bias_ih_l0 + lstm.bias_hh_l0, model.project.weight, model.project.bias, model.bias):
            quantize(out, tensor)


@torch.no_grad()
def reference(model, encoder, sentence, path):
    """Log-probabilité d'une phrase avec les poids dé-quantifiés : le moteur Kotlin doit la retrouver."""
    model = model.cpu().eval()
    for name, parameter in model.named_parameters():
        if name.startswith("lstm.bias"):
            continue
        matrix = parameter if parameter.dim() == 2 else parameter[None, :]
        scale = matrix.abs().max(dim=1, keepdim=True).values.clamp_min(1e-8) / 127.0
        matrix.copy_(torch.round(matrix / scale) * scale)
    lstm = model.lstm
    bias = lstm.bias_ih_l0 + lstm.bias_hh_l0  # exporté en un seul vecteur : même quantification ici
    scale = bias.abs().max().clamp_min(1e-8) / 127.0
    lstm.bias_ih_l0.copy_(torch.round(bias / scale) * scale)
    lstm.bias_hh_l0.zero_()
    ids = [bpe.START] + [i for word in sentence.split() for i in encoder.encode(word)]
    logits, _ = model(torch.tensor([ids[:-1]]))
    log_probs = logits.log_softmax(-1)[0]
    total = sum(log_probs[t, ids[t + 1]].item() for t in range(len(ids) - 1))
    path.write_text(f"{sentence}\n{total:.6f}\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("epochs", nargs="?", type=int, default=4)
    language, arguments = languages.parse(parser)
    epochs = arguments.epochs
    out_dir = language.data / "model"
    out_dir.mkdir(parents=True, exist_ok=True)
    torch.manual_seed(SEED)
    rng = random.Random(SEED)
    started = time.time()
    lines = corpus(language)
    counts = Counter()
    for line in lines:
        counts.update(line.split())
    vocab, merges = bpe.train({w: c for w, c in counts.items() if c >= 3 and len(w) <= 30}, VOCAB)
    encoder = bpe.Encoder(vocab, merges)
    rng.shuffle(lines)
    stream = array("H")
    for line in lines:
        stream.append(bpe.START)
        for word in line.split():
            stream.extend(encoder.encode(word))
    total_words = sum(counts.values())
    del lines, counts
    data = torch.from_numpy(np.frombuffer(stream, dtype=np.uint16).copy())
    print(f"{total_words} mots, {len(data)} unités, vocabulaire {len(vocab)} ({time.time() - started:.0f} s)", flush=True)

    device = "cuda"
    model = Model(len(vocab)).to(device)
    print(f"{sum(p.numel() for p in model.parameters())} paramètres", flush=True)
    width = len(data) // BATCH
    data = data[: width * BATCH].view(BATCH, width)
    steps = (width - 1) // LENGTH
    optimizer = torch.optim.AdamW(model.parameters(), lr=4e-3, weight_decay=0.01)
    schedule = torch.optim.lr_scheduler.OneCycleLR(optimizer, 4e-3, total_steps=steps * epochs, pct_start=0.05)
    for epoch in range(epochs):
        state, running = None, 0.0
        for step in range(steps):
            piece = data[:, step * LENGTH : step * LENGTH + LENGTH + 1].to(device).long()
            with torch.autocast(device, dtype=torch.bfloat16):
                logits, state = model(piece[:, :-1], state)
                loss = nn.functional.cross_entropy(logits.flatten(0, 1), piece[:, 1:].flatten())
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            schedule.step()
            state = tuple(s.detach() for s in state)
            running += loss.item()
            if (step + 1) % 1000 == 0:
                print(f"époque {epoch + 1} pas {step + 1}/{steps} perte {running / 1000:.3f} ({time.time() - started:.0f} s)", flush=True)
                running = 0.0
        torch.save(model.state_dict(), out_dir / f"{language.code}.pt")
        export(model, vocab, merges, out_dir / f"{language.code}.nglm")
        print(f"époque {epoch + 1} terminée ({time.time() - started:.0f} s)", flush=True)
    reference(model, encoder, language.sentence, out_dir / "check.txt")


if __name__ == "__main__":
    main()
