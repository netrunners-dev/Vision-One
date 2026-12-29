"""Trains the network on what mix.py made, and writes it as the file that the glasses read.

python train.py learn <name> [setting=value ...]    trains, and shows how good the network is at several limits
python train.py write <name> <limit> <file>         writes the model with that limit
"""
import ctypes
import json
import os
import subprocess
import sys
import time
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
WORK = Path(os.environ.get("WAKE_WORK", HERE / "work"))
THREADS = int(os.environ.get("THREADS", max(2, (os.cpu_count() or 4) * 3 // 8)))
STRIDE = 3  # hops of 10 ms, so the network runs every 30 ms
FIRST = 5  # hops that it sees at once


def compiled(name, sources, *flags):
    """A library from C++, built again when its sources change."""
    path = WORK / (name + (".dll" if os.name == "nt" else ".so"))
    if not path.exists() or path.stat().st_mtime < max(s.stat().st_mtime for s in sources):
        path.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run([sys.executable, "-m", "ziglang", "c++", "-std=c++17", "-O3", "-march=native", "-shared", *flags, *map(str, (s for s in sources if s.suffix == ".cpp")), "-o", str(path)], check=True)
    return ctypes.CDLL(str(path))


def at(array):
    return array.ctypes.data_as(ctypes.c_void_p)


class Net:
    """All weights behind each other in one array, with a view for each layer."""

    def __init__(self, width, kernels, seed=1):
        self.width, self.kernels = width, np.array(kernels, np.int32)
        self.native = compiled(f"net{width}", [HERE / "net.cpp"], "-ffast-math", f"-DW={width}")
        rng = np.random.default_rng(seed)
        spread = lambda *shape, inputs: rng.uniform(-(inputs**-0.5), inputs**-0.5, shape)
        parts = [spread(FIRST * 40, width, inputs=FIRST * 40), np.ones(width), np.zeros(width)]
        for k in kernels:
            parts += [spread(k, width, inputs=k), spread(width, width, inputs=width), np.ones(width), np.zeros(width)]
        parts += [spread(width, inputs=width), np.zeros(1)]
        self.shapes = [p.shape for p in parts]
        self.weights = np.concatenate([p.ravel() for p in parts]).astype(np.float32)
        self.stats = np.tile(np.repeat(np.float32([0, 1]), width), len(kernels) + 1)  # the mean and the spread before each norm
        self.pulled = np.concatenate([np.full(p.size, p.ndim > 1, np.float32) for p in parts])  # towards zero, for the matrices only

    def split(self):
        ends = np.cumsum([int(np.prod(s)) for s in self.shapes])
        return [part.reshape(shape) for part, shape in zip(np.split(self.weights, ends[:-1]), self.shapes)]

    def slopes(self, clips, kind, end, hide, weight, hops, group=16):
        """clips: where each example is in memory. Gives the slopes, the statistics of this batch and the loss of each kind."""
        slope, stats, loss = np.empty_like(self.weights), np.empty_like(self.stats), np.empty(3)
        self.native.fit(at(self.weights), len(self.weights), at(self.kernels), len(self.kernels), at(clips), at(kind), at(end), at(hide),
                        len(clips), hops, group, at(np.asarray(weight, np.float32)), THREADS, at(slope), at(stats), at(loss))
        return slope, stats, loss

    def scores(self, x):
        """The scores of a long sound [hops, 40], or of many short ones [count, hops, 40]."""
        x = np.ascontiguousarray(x)
        many = x[None] if x.ndim == 2 else x
        out = np.empty((many.shape[0], many.shape[1] // STRIDE), np.float32)
        self.native.run(at(self.weights), at(self.stats), at(self.kernels), len(self.kernels), at(many), ctypes.c_longlong(many.shape[0]),
                        ctypes.c_longlong(many.shape[1]), THREADS, at(out))
        return out[0] if x.ndim == 2 else out

    def save(self, path):
        path.parent.mkdir(exist_ok=True)
        np.savez(path, weights=self.weights, stats=self.stats, width=self.width, kernels=self.kernels)

    @staticmethod
    def load(path):
        saved = np.load(path)
        net = Net(int(saved["width"]), saved["kernels"].tolist())
        net.weights, net.stats = saved["weights"], saved["stats"]
        return net

    def file(self, limit):
        """See WakeWord in firmware/lib/hearing."""
        out = np.int32([len(self.kernels), self.width, FIRST]).tobytes() + np.float32(limit).tobytes() + self.kernels.tobytes()

        def add(weights, bias, turned=False):  # [outputs, inputs], in 8 bits with one scale for each output
            nonlocal out
            scale = np.maximum(np.abs(weights).max(1), 1e-8) / 127
            small = np.round(weights / scale[:, None]).astype(np.int8)
            out += np.float32(scale).tobytes() + np.float32(bias).tobytes() + (small.T if turned else small).tobytes()
            out += bytes(-len(out) % 4)

        def with_norm(weights, gain, bias, stats):  # the norm becomes a part of the layer before it
            gain = gain / np.sqrt(stats[1] + 1e-5)
            add(weights.T * gain[:, None], bias - stats[0] * gain)

        parts, stats = [p.astype(np.float64) for p in self.split()], self.stats.reshape(-1, 2, self.width).astype(np.float64)
        with_norm(*parts[:3], stats[0])
        for i in range(len(self.kernels)):
            deep, wide, gain, bias = parts[3 + 4 * i : 7 + 4 * i]
            add(deep.T, np.zeros(self.width), turned=True)
            with_norm(wide, gain, bias, stats[i + 1])
        add(parts[-2][None], parts[-1])
        return out


def smooth(score):
    """What the glasses go by, the mean chance of the last three steps."""
    chance = 1 / (1 + np.exp(-score))
    total = np.cumsum(np.concatenate([np.zeros((*chance.shape[:-1], 3)), chance], -1), -1)
    return (total[..., 3:] - total[..., :-3]) / 3


def alarms(chance, limit):
    """How often a long sound sets it off. After each time it rests for 1.5 s."""
    count, hits = 0, np.flatnonzero(chance > limit)
    while len(hits):
        count, hits = count + 1, hits[hits >= hits[0] + 50]
    return count


class Exam:
    """Voices and recordings that the training never sees."""

    def __init__(self):
        test = np.load(WORK / "mixed" / "test.npz")
        self.x, self.end, self.label, self.voice = (test[k] for k in ("x", "end", "label", "voice"))
        self.long = {p.stem[5:]: np.load(p) for p in sorted((WORK / "mixed").glob("test_*.npy"))}

    def judge(self, net, limits):
        chance = smooth(net.scores(self.x))
        long = {n: smooth(net.scores(x)) for n, x in self.long.items()}
        step, last = np.arange(chance.shape[1]), self.end[:, None] // STRIDE
        best = np.where((step >= last - 30) & (step <= last + 20), chance, 0).max(1)  # from its start to 0.6 s after it
        yes, english = self.label == 1, np.char.startswith(self.voice, "en")
        percent = lambda who, limit: round(100 * float((best[who] > limit).mean()), 1)
        return [
            dict(limit=limit, heard=percent(yes & english, limit), accents=percent(yes & ~english, limit), similar=percent(~yes, limit))
            | {f"{n} per hour": round(alarms(c, limit) * 360000 / len(self.long[n]), 2) for n, c in long.items()}
            for limit in limits
        ]


def learn(name, **changes):
    opts = dict(steps=20000, batch=512, width=64, kernels="5,9,13,17,21", rate=4e-3, negative=2.0, similar=0.5, seed=1, clips="train", talk="talk", start="")
    opts |= {k: type(opts[k])(v) for k, v in changes.items()}
    rng, batch, mixed = np.random.default_rng(opts["seed"]), opts["batch"], WORK / "mixed"
    net = Net.load(WORK / "nets" / f"{opts['start']}.npz") if opts["start"] else Net(opts["width"], [int(k) for k in opts["kernels"].split(",")], opts["seed"])
    exam, saved = Exam(), WORK / "nets" / f"{name}.npz"

    files = [np.load(mixed / f"{n}.npz") for n in opts["clips"].split(",")]
    end, label = np.concatenate([f["end"] for f in files]).astype(np.int16), np.concatenate([f["label"] for f in files])
    clips = [f["x"] for f in files]
    hops = clips[0].shape[1]
    clip_at = np.concatenate([c.ctypes.data + np.arange(len(c), dtype=np.uint64) * hops * 40 for c in clips]).astype(np.uint64)
    yes, no = np.flatnonzero(label == 1), np.flatnonzero(label == 0)
    talk = [np.load(mixed / f"{n}.npy") for n in opts["talk"].split(",")]
    share = np.array([len(t) for t in talk]) / sum(len(t) for t in talk)
    print(f"{len(yes)} times the wake word, {len(no)} similar, {sum(len(t) for t in talk) / 360000:.0f} hours of other sound, {len(net.weights)} weights", flush=True)

    kind = np.tile(np.int8([1, 0, 2, 1, 2, 1, 0, 2]), batch // 8)  # the same mix in every group
    is_yes, is_no, is_talk = (np.flatnonzero(kind == k) for k in (1, 0, 2))
    mean, square = np.zeros_like(net.weights), np.zeros_like(net.weights)
    total, warm, every = opts["steps"], opts["steps"] // 10, max(500, opts["steps"] // 10)
    hard, losses, began = None, [], time.time()
    for step in range(1, total + 1):
        where, ends = np.empty(batch, np.uint64), np.zeros(batch, np.int16)
        pick = rng.choice(yes, len(is_yes))
        where[is_yes], ends[is_yes], where[is_no] = clip_at[pick], end[pick], clip_at[rng.choice(no, len(is_no))]
        for i, n in enumerate(is_talk):
            if hard is not None and i % 2:  # half of the time something that fooled it
                file, hop = hard[rng.integers(len(hard))]
                hop = np.clip(hop + rng.integers(-30, 30), 0, len(talk[file]) - hops)
            else:
                file = rng.choice(len(talk), p=share)
                hop = rng.integers(len(talk[file]) - hops)
            where[n] = talk[file].ctypes.data + int(hop) * 40
        # Hides a few bands, so that it does not lean on a single one.
        hide = np.stack([rng.integers(0, 40, batch), rng.integers(0, 7, batch)], 1).astype(np.uint8)
        strict = opts["negative"] * min(1, 0.2 + step / total * 1.6)
        weight = [strict * opts["similar"] / len(is_no), 1 / len(is_yes), strict / len(is_talk), 0.5 / len(is_yes)]
        slope, stats, loss = net.slopes(where, kind, ends, hide, weight, hops)
        losses.append(loss / [strict * opts["similar"], 1, strict])

        rate = opts["rate"] * ((1 - np.cos(np.pi * step / warm)) / 2 * 0.96 + 0.04 if step < warm else (1 + np.cos(np.pi * (step - warm) / (total - warm))) / 2)
        slope *= min(1, 1 / (np.linalg.norm(slope) + 1e-6))
        mean += 0.1 * (slope - mean)
        square += 0.001 * (slope * slope - square)
        net.weights -= rate * (mean / (1 - 0.9**step) / (np.sqrt(square / (1 - 0.999**step)) + 1e-8) + 0.01 * net.pulled * net.weights)
        net.stats += 0.1 * (stats - net.stats)

        if step % every == 0 or step == total:
            hard = []
            for file, sound in enumerate(talk):  # the 300 worst places of each hour
                top = np.argsort(net.scores(sound))[-len(sound) // 1200 :]
                hard += [(file, hop) for hop in np.unique(top // 20) * 20 * STRIDE - 180]
            print(f"{step:6} {time.time() - began:5.0f} s, losses", *np.round(np.mean(losses[-every:], 0), 4), *exam.judge(net, [0.9]), flush=True)
            net.save(saved)
    rows = exam.judge(net, (0.3, 0.5, 0.7, 0.8, 0.9, 0.95, 0.97, 0.98, 0.99, 0.995))
    print(*rows, sep="\n", flush=True)
    saved.with_suffix(".json").write_text(json.dumps(rows))


if __name__ == "__main__":
    if os.name == "nt":
        ctypes.windll.kernel32.SetPriorityClass(ctypes.c_void_p(-1), 0x40)  # leaves the computer usable
    if sys.argv[1] == "learn":
        learn(sys.argv[2], **dict(a.split("=") for a in sys.argv[3:]))
    else:
        model = Net.load(WORK / "nets" / f"{sys.argv[2]}.npz").file(float(sys.argv[3]))
        Path(sys.argv[4]).write_bytes(model)
        print(len(model), "bytes")
