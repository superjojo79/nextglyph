"""Entraîne l'encodeur de glissement (CTC sur les touches) et l'exporte en int8 (docs/analysis/G1b-glissement-appris.md).

Usage : python train.py [--epochs N] [--synthetic] [--output dossier]. Sorties dans data/<dossier>/ (model par défaut) :
glide.pt, glide.nggm et check.json (témoin pour Kotlin). --synthetic ajoute les tracés de simulate.py aux vrais.

L'encodeur ne connaît pas les lettres : il reçoit le tracé (64 points) et, pour chaque point, donne à chaque touche une
note calculée depuis la seule position de cette touche. Une nouvelle disposition ne demande donc pas d'entraînement.
"""

import argparse
import json
import struct
import time
from pathlib import Path

import numpy as np
import torch
from torch import nn
from torch.nn import functional as F

DATA = Path(__file__).parent / "data"
SEED = 20261223
WIDTH, HIDDEN, QUERY, KEY_HIDDEN = 128, 256, 48, 64
KERNEL, DILATIONS = 7, (1, 2, 4, 8, 1, 2)
FEATURES = 5
CENTRE, UNIT = (5.0, 1.8), 2.5  # milieu du clavier et échelle, en touches
BATCH, RATE = 512, 3e-3


def features(trace):
    """Position centrée, direction (vecteur unité vers le point suivant) et longueur du tracé (constante)."""
    centred = (trace - trace.new_tensor(CENTRE)) / UNIT
    step = trace[:, 1:] - trace[:, :-1]
    step = torch.cat([step, step[:, -1:]], dim=1)
    size = step.norm(dim=2, keepdim=True)
    direction = step / size.clamp_min(1e-6)
    length = torch.log1p(size[:, :-1].sum(dim=1, keepdim=True)).expand(-1, trace.shape[1], -1)
    return torch.cat([centred, direction, length], dim=2)


class Block(nn.Module):
    def __init__(self, dilation):
        super().__init__()
        self.depth = nn.Conv1d(WIDTH, WIDTH, KERNEL, padding=dilation * (KERNEL // 2), dilation=dilation, groups=WIDTH, bias=False)
        self.norm = nn.BatchNorm1d(WIDTH)
        self.up = nn.Conv1d(WIDTH, HIDDEN, 1)
        self.down = nn.Conv1d(HIDDEN, WIDTH, 1)
        self.drop = nn.Dropout(0.05)

    def forward(self, x):
        return x + self.drop(self.down(F.relu(self.up(self.norm(self.depth(x))))))


class Model(nn.Module):
    def __init__(self):
        super().__init__()
        self.input = nn.Conv1d(FEATURES, WIDTH, 1)
        self.blocks = nn.ModuleList(Block(d) for d in DILATIONS)
        self.output = nn.Conv1d(WIDTH, QUERY + 2, 1)  # requête, raideur de la distance, blanc
        self.key1 = nn.Linear(2, KEY_HIDDEN)
        self.key2 = nn.Linear(KEY_HIDDEN, KEY_HIDDEN)
        self.key3 = nn.Linear(KEY_HIDDEN, QUERY)

    def forward(self, trace, centres, mask):
        """Log-probabilités [lot, points, 1 + touches] ; l'indice 0 est le blanc."""
        x = self.input(features(trace).transpose(1, 2))
        for block in self.blocks:
            x = block(x)
        out = self.output(x).transpose(1, 2).float()
        keys = (centres - centres.new_tensor(CENTRE)) / UNIT
        keys = self.key3(F.relu(self.key2(F.relu(self.key1(keys))))).float()
        distance = (trace[:, :, None] - centres[:, None]).square().sum(dim=3)
        scores = out[..., :QUERY] @ keys.transpose(1, 2) / QUERY**0.5 - F.softplus(out[..., QUERY : QUERY + 1]) * distance
        scores = scores.masked_fill(~mask[:, None], -1e4)
        return torch.cat([out[..., QUERY + 1 :], scores], dim=2).log_softmax(dim=2)


def augment(trace, centres):
    """Déforme ensemble le clavier et le tracé (miroirs, échelles, cisaillement), puis décale un peu le doigt."""
    n, device = len(trace), trace.device
    middle = trace.new_tensor(CENTRE)

    def uniform(low, high):
        return torch.rand(n, device=device) * (high - low) + low

    flip_x = torch.where(torch.rand(n, device=device) < 0.3, -1.0, 1.0)
    flip_y = torch.where(torch.rand(n, device=device) < 0.15, -1.0, 1.0)
    matrix = torch.stack([
        torch.stack([flip_x * uniform(0.9, 1.1), uniform(-0.1, 0.1)], dim=1),
        torch.stack([uniform(-0.03, 0.03), flip_y * uniform(0.8, 1.25)], dim=1),
    ], dim=1)
    trace = (trace - middle) @ matrix.transpose(1, 2) + middle
    centres = (centres - middle) @ matrix.transpose(1, 2) + middle
    offset = torch.randn(n, 1, 2, device=device) * 0.08
    return trace + offset, centres


class Split:
    def __init__(self, name, device):
        with np.load(DATA / name) as data:
            self.traces = torch.from_numpy(data["traces"]).to(device)
            self.targets = torch.from_numpy(data["targets"]).to(device)
            self.layouts = torch.from_numpy(data["layouts"]).to(device).long()
            self.centres = torch.from_numpy(data["centres"]).to(device)
            self.mask = torch.from_numpy(data["mask"]).to(device)

    def add(self, other):
        for name in ("traces", "targets", "layouts"):
            setattr(self, name, torch.cat([getattr(self, name), getattr(other, name)]))

    def __len__(self):
        return len(self.traces)

    def batch(self, index):
        layout = self.layouts[index]
        return self.traces[index].float(), self.targets[index].long() + 1, self.centres[layout], self.mask[layout]


def ctc(log_probs, targets):
    lengths = (targets > 0).sum(dim=1)
    points = torch.full_like(lengths, log_probs.shape[1])
    # Moyenne par tracé, et non par lettre : c'est la probabilité du mot entier qui sert au décodage.
    return F.ctc_loss(log_probs.transpose(0, 1), targets, points, lengths, reduction="sum", zero_infinity=True) / len(targets)


@torch.no_grad()
def validate(model, split, limit=40_000):
    """Perte et part des mots lus lettre à lettre sans erreur ni lexique."""
    model.eval()
    count, loss, exact = min(len(split), limit), 0.0, 0
    for start in range(0, count, 2048):
        index = torch.arange(start, min(start + 2048, count), device=split.traces.device)
        trace, targets, centres, mask = split.batch(index)
        log_probs = model(trace, centres, mask)
        loss += ctc(log_probs, targets).item() * len(index)
        best = log_probs.argmax(dim=2)
        keep = (best > 0) & (best != F.pad(best, (1, 0))[:, :-1])
        lengths = (targets > 0).sum(dim=1)
        order = torch.argsort((~keep).int(), dim=1, stable=True)
        read = torch.where(keep, best, 0).gather(1, order)[:, : targets.shape[1]]
        exact += ((keep.sum(dim=1) == lengths) & (read == targets).all(dim=1)).sum().item()
    model.train()
    return loss / count, exact / count


def quantized(tensor):
    matrix = tensor.detach().cpu().float().numpy()
    matrix = matrix.reshape(1, -1) if matrix.ndim == 1 else matrix.reshape(matrix.shape[0], -1)
    scales = np.maximum(np.abs(matrix).max(axis=1), 1e-8) / 127.0
    return scales.astype("<f4"), np.round(matrix / scales[:, None]).astype(np.int8)


def fold(block):
    """Convolution en profondeur avec la normalisation intégrée : (poids, biais)."""
    gain = block.norm.weight / (block.norm.running_var + block.norm.eps).sqrt()
    return block.depth.weight[:, 0] * gain[:, None], block.norm.bias - block.norm.running_mean * gain


def tensors(model):
    """Matrices (int8 par ligne) et biais (float32), dans l'ordre du fichier."""
    yield model.input.weight, model.input.bias
    for block in model.blocks:
        yield fold(block)
        yield block.up.weight, block.up.bias
        yield block.down.weight, block.down.bias
    yield model.output.weight, model.output.bias
    for layer in (model.key1, model.key2, model.key3):
        yield layer.weight, layer.bias


@torch.no_grad()
def export(model, path):
    with path.open("wb") as out:
        out.write(b"NGGM1")
        out.write(struct.pack("<iiiiii", FEATURES, WIDTH, HIDDEN, QUERY, KEY_HIDDEN, KERNEL))
        out.write(struct.pack("<i", len(DILATIONS)) + struct.pack(f"<{len(DILATIONS)}i", *DILATIONS))
        for weight, bias in tensors(model):
            scales, values = quantized(weight)
            out.write(struct.pack("<ii", *values.shape) + scales.tobytes() + values.tobytes())
            out.write(bias.detach().cpu().float().numpy().astype("<f4").tobytes())


@torch.no_grad()
def reference(model, split, path):
    """Log-probabilités d'un tracé fabriqué, avec les poids dé-quantifiés : Kotlin doit les retrouver."""
    clone = Model().eval()
    clone.load_state_dict({k: v.cpu() for k, v in model.state_dict().items()})
    for block in clone.blocks:
        weight, bias = fold(block)
        block.depth.weight.copy_(weight[:, None])
        block.norm.weight.fill_((1 + block.norm.eps) ** 0.5)
        block.norm.running_var.fill_(1)
        block.norm.running_mean.zero_()
        block.norm.bias.copy_(bias)
    for module in clone.modules():
        if isinstance(module, (nn.Conv1d, nn.Linear)):
            scales, values = quantized(module.weight)
            module.weight.copy_(torch.from_numpy(values * scales[:, None]).reshape(module.weight.shape))
    t = torch.linspace(0, 1, 64)
    trace = torch.stack([1 + 7 * t, 1.8 + 1.2 * torch.sin(6 * t)], dim=1)[None]
    layout = int(split.layouts[0])
    centres, mask = split.centres[layout].cpu()[None], split.mask[layout].cpu()[None]
    log_probs = clone(trace, centres, mask)[0]
    kept = [0] + [i + 1 for i in range(mask.shape[1]) if mask[0, i]]
    path.write_text(json.dumps({
        "centres": centres[0][mask[0]].tolist(),
        "trace": trace[0].tolist(),
        "points": [0, 20, 63],
        "logProbs": log_probs[[0, 20, 63]][:, kept].tolist(),
    }), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--epochs", type=int, default=30)
    parser.add_argument("--synthetic", action="store_true")
    parser.add_argument("--output", default="model")
    arguments = parser.parse_args()
    epochs, out = arguments.epochs, DATA / arguments.output
    out.mkdir(exist_ok=True)
    torch.manual_seed(SEED)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    train, dev = Split("train.npz", device), Split("dev.npz", device)
    other = Split("other.npz", device)
    if arguments.synthetic:
        train.add(Split("synthetic.npz", device))
    model = Model().to(device)
    average = torch.optim.swa_utils.AveragedModel(model, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(0.999), use_buffers=True)
    steps = len(train) // BATCH
    print(f"{len(train)} tracés, {len(dev)} de validation, {sum(p.numel() for p in model.parameters())} paramètres, {device}", flush=True)
    optimizer = torch.optim.AdamW(model.parameters(), lr=RATE, weight_decay=0.01)
    schedule = torch.optim.lr_scheduler.OneCycleLR(optimizer, RATE, total_steps=steps * epochs, pct_start=0.1)
    started = time.time()
    for epoch in range(epochs):
        order = torch.randperm(len(train), device=device)
        running = torch.zeros((), device=device)
        for step in range(steps):
            trace, targets, centres, mask = train.batch(order[step * BATCH : (step + 1) * BATCH])
            trace, centres = augment(trace, centres)
            with torch.autocast(device, dtype=torch.bfloat16):
                log_probs = model(trace, centres, mask)
            loss = ctc(log_probs.float(), targets)
            optimizer.zero_grad(set_to_none=True)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            schedule.step()
            average.update_parameters(model)
            running += loss.detach()
        value, exact = validate(average.module, dev)
        foreign, foreign_exact = validate(average.module, other)
        print(f"époque {epoch + 1}/{epochs} perte {running.item() / steps:.3f} validation {value:.3f} mots exacts {exact:.4f} allemand et espagnol {foreign:.3f} {foreign_exact:.4f} ({time.time() - started:.0f} s)", flush=True)
        torch.save(average.module.state_dict(), out / "glide.pt")
    average.module.eval()
    export(average.module, out / "glide.nggm")
    reference(average.module, dev, out / "check.json")
    print(f"Modèle écrit dans {out / 'glide.nggm'}", flush=True)


if __name__ == "__main__":
    main()
