"""Turns phrases and recordings into what the glasses would hear, and into the numbers that the network sees.

python mix.py clips <train|test> <how many> <out>    phrases, each somewhere in 2.7 s of other sound
python mix.py talk <train|test> <hours> <out>        people who talk without the wake word, and what is around them
python mix.py raw <source> <out> [n]                 recordings as they are, or only every n-th
"""
import ctypes
import os
import sys
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

from train import HERE, WORK, at, compiled

RATE, HOP, CLIP = 16000, 160, 270
WORKERS = int(os.environ.get("WORKERS", max(2, (os.cpu_count() or 4) // 2)))
# How often each source is heard. The glasses are for people who speak Serbian, among everything else.
SPEECH = {
    "train": dict(sr_train=0.26, hr_train=0.14, bs_train=0.1, en_train=0.08, libri_train=0.22, others_train=0.08),
    "test": dict(sr_test=0.6, libri_test=0.28),
}
NOISE = dict(noise=0.55, music=0.45)
VOICES = 0.12  # what the synthetic voices say besides the wake word


def native():
    code = HERE.parent / "lib" / "hearing" / "src"
    return compiled("bands", [HERE / "bands.cpp", code / "hearing.cpp", code / "hearing.h"], f"-I{code}")


def bands(sound):
    sound = np.ascontiguousarray(sound, np.int16)
    out = np.empty((len(sound) // HOP, 40), np.uint8)
    native().bands(at(sound), len(out), at(out))
    return out


class Sounds:
    """Recordings from several files. A file is picked by its share, then one of its recordings.

    <name>.npy has the sound, which stays on the disk and is there only once for all processes. <name>.npz has the rest.
    """

    def __init__(self, files, keep=lambda facts, count: np.arange(count)):
        self.files, share = [], []
        for path, part in files.items():
            if not path.exists():
                continue
            sound, facts = np.load(path, mmap_mode="r"), dict(np.load(path.with_suffix(".npz")))
            start = facts["start"]
            chosen = keep(facts, len(start) - 1)
            if len(chosen):
                self.files.append([sound[start[i] : start[i + 1]] for i in chosen])
                share.append(part)
        self.share = np.cumsum(share) / np.sum(share)

    def pick(self, rng):
        file = self.files[np.searchsorted(self.share, rng.random(), "right")]
        return file[rng.integers(len(file))]

    def piece(self, rng, length):
        """A random stretch, repeated when it is too short."""
        sound = self.pick(rng)
        if len(sound) < length:
            sound = np.tile(sound, length // len(sound) + 1)
        start = rng.integers(len(sound) - length + 1)
        return sound[start : start + length].astype(np.float32) / 32768


def rms(x):
    return float(np.sqrt(np.mean(x * x)) + 1e-9)


def made_up_noise(rng, length):
    kind = rng.integers(4)
    spectrum = np.fft.rfft(rng.standard_normal(length).astype(np.float32))
    hz = np.maximum(np.fft.rfftfreq(length, 1 / RATE), 20)
    if kind == 0:  # white to brown
        shape = hz ** -rng.uniform(0, 1)
    elif kind == 1:  # wind over the microphone
        shape = 1 / (1 + (hz / rng.uniform(60, 400)) ** 2)
    elif kind == 2:  # a hum and a hiss
        shape = 0.02 + sum(np.exp(-(((hz - 50 * n) / 3) ** 2)) for n in range(1, 8))
    else:  # one band
        shape = np.exp(-(((np.log(hz) - np.log(rng.uniform(150, 4000))) / rng.uniform(0.2, 1)) ** 2))
    out = np.fft.irfft(spectrum * shape, length).astype(np.float32)
    if kind == 1 or rng.random() < 0.3:  # gusts
        points = max(3, length // RATE * 3)
        out *= np.interp(np.arange(length), np.linspace(0, length, points), rng.uniform(0.05, 1, points) ** 2).astype(np.float32)
    return out / rms(out)


class Studio:
    def __init__(self, kind):
        folder, voices = WORK / "sounds", sorted((WORK / "clips" / kind).glob("*.npy"))
        files = {folder / f"{n}.npy": share for n, share in SPEECH[kind].items()} | {v: VOICES / len(voices) for v in voices}
        self.speech = Sounds(files, lambda facts, count: np.flatnonzero(facts["label"] == -1) if "label" in facts else np.arange(count))
        # Every tenth noise and room is kept for the tests.
        part = lambda facts, count: np.flatnonzero((np.arange(count) % 10 == 0) == (kind == "test"))
        self.noise = Sounds({folder / f"{n}.npy": share for n, share in NOISE.items()}, part)
        self.rooms = Sounds({folder / "rooms.npy": 1}, part)

    def background(self, rng, length):
        kind = rng.random()
        if kind < 0.5:
            out = self.noise.piece(rng, length)
        elif kind < 0.7:  # other people
            out = sum(self.speech.piece(rng, length) * rng.uniform(0.2, 1) for _ in range(rng.integers(1, 6)))
        else:
            return made_up_noise(rng, length)
        return out / rms(out)

    def through_the_air(self, rng, sound):
        """The room, and the microphone in its case."""
        size = 1 << int(np.ceil(np.log2(len(sound) + 8000)))
        hz = np.fft.rfftfreq(size, 1 / RATE)
        points = np.log([60, 150, 400, 1000, 2500, 5000, 8000])
        change = 10 ** (np.interp(np.log(np.maximum(hz, 60)), points, rng.normal(0, rng.uniform(0, 5), len(points))) / 20)
        if rng.random() < 0.5:
            if rng.random() < 0.7:
                room = self.rooms.pick(rng)[:8000].astype(np.float32)
            else:
                room = rng.standard_normal(6400).astype(np.float32) * 10 ** (-3 * np.arange(6400) / RATE / rng.uniform(0.1, 0.6)).astype(np.float32) * 0.3
                room[0] = 3
            peak = int(np.abs(room).argmax())
            room = room[peak:] / room[peak]
            room[40:] *= rng.uniform(0.1, 1)  # the mouth is close to the glasses
            change = change * np.fft.rfft(room, size)
        return np.fft.irfft(np.fft.rfft(sound, size) * change, size)[: len(sound)].astype(np.float32)

    def record(self, rng, speech, loudness):
        """What the microphone gives: the speech, what is around it, its own noise and its limits."""
        length = len(speech)
        out = speech / loudness if loudness > 0 else np.zeros_like(speech)
        if rng.random() < 0.85:
            out = out + self.background(rng, length) * 10 ** (-rng.uniform(-2, 30) / 20)
        out = out * 10 ** (rng.uniform(-42, -8) / 20) + rng.standard_normal(length).astype(np.float32) * 10 ** (rng.uniform(-80, -55) / 20)
        return bands((np.clip(out, -1, 1) * 32767).astype(np.int16))

    def clip(self, rng, phrase):
        """A phrase with something or nothing around it, and the hop in which it ends."""
        phrase = phrase.astype(np.float32) / 32768
        phrase = np.interp(np.arange(0, len(phrase) - 1, rng.uniform(0.87, 1.15)), np.arange(len(phrase)), phrase).astype(np.float32)
        end = int(rng.uniform(1.6, 2.25) * RATE)
        phrase = phrase[-end + 800 :]
        start, level = end - len(phrase), rms(phrase)
        out = np.zeros(CLIP * HOP, np.float32)
        out[start:end] = phrase
        for before in (True, False):  # people talk before it, and go on right after it
            if rng.random() > (0.35 if before else 0.55):
                continue
            gap = int(rng.uniform(0.02, 0.5) * RATE)
            space = start - gap if before else len(out) - end - gap
            if space < 1600:
                continue
            other = self.speech.pick(rng)
            other = (other[-space:] if before else other[:space]).astype(np.float32) / 32768
            other *= level / rms(other) * 10 ** (rng.uniform(-8, 4) / 20)
            to = start - gap - len(other) if before else end + gap
            out[to : to + len(other)] = other
        return self.record(rng, self.through_the_air(rng, out), level), end // HOP

    def talk(self, rng, hops):
        """People talking, with pauses, or only what is around them."""
        out, now, quiet = np.zeros(hops * HOP, np.float32), 0, rng.random() < 0.12
        while now < len(out) and not quiet:
            piece = self.speech.pick(rng)[: len(out) - now].astype(np.float32) / 32768
            out[now : now + len(piece)] = piece / rms(piece) * 10 ** (rng.uniform(-6, 3) / 20)
            now += len(piece) + int(rng.exponential(0.5) * RATE)
        return self.record(rng, self.through_the_air(rng, out), 0 if quiet else 1.0)


def studio(kind, kept={}):
    if kind not in kept:
        kept[kind] = Studio(kind)
    return kept[kind]


def clips_job(job):
    kind, phrases, seed = job
    rng, made = np.random.default_rng(seed), []
    for path, start, stop in phrases:
        made.append(studio(kind).clip(rng, np.load(path, mmap_mode="r")[start:stop]))
    return np.stack([m[0] for m in made]), np.array([m[1] for m in made], np.int16)


def talk_job(job):
    kind, count, seed = job
    rng = np.random.default_rng(seed)
    return np.concatenate([studio(kind).talk(rng, 2000) for _ in range(count)])


def raw_job(job):
    sound, seed = job
    hiss = np.random.default_rng(seed).standard_normal(len(sound)).astype(np.float32) * 10
    return bands(np.clip(sound * 0.3 + hiss, -32767, 32767).astype(np.int16))


def understood(voice, kind):
    """The voices whose wake word a speech recognizer understands."""
    good = ("en_", "bg_", "cs_", "pl_PL-darkman", "pl_PL-mc") + (("sr_", "ru_") if kind == "test" else ())
    return voice.startswith(good) and voice not in ("en_US-mike-medium+accent", "en_US-joe-medium+accent")


def clips(kind, count, name):
    rng, facts = np.random.default_rng(5), {0: [], 1: []}
    for path in sorted((WORK / "clips" / kind).glob("*.npz")):
        voice = path.stem
        if "mls" in voice:  # these drag short phrases out until nobody understands them
            continue
        data = dict(np.load(path))
        seconds = np.diff(data["start"]) / RATE
        for i, label in enumerate(data["label"]):
            text = str(data["text"][i])
            if label == 1 and (not understood(voice, kind) or voice.startswith("en_") and text.startswith("Hej")):
                continue
            if label >= 0 and 0.35 < seconds[i] < (1.45 if label else 2.2):
                facts[int(label)].append((str(path.with_suffix(".npy")), int(data["start"][i]), int(data["start"][i + 1]), int(label), text, voice))
    chosen = []
    for label, share in ((1, 0.6), (0, 0.4)):
        rows, wanted = facts[label], int(count * share)
        if kind == "test":
            chosen += rows * max(1, round(wanted / len(rows)))
            continue
        # Every voice counts by the root of its size, so that the big ones do not drown the others.
        names, which, size = np.unique([r[5] for r in rows], return_inverse=True, return_counts=True)
        weight = size[which] ** -0.5
        chosen += [rows[i] for i in rng.choice(len(rows), wanted, p=weight / weight.sum())]
    rng.shuffle(chosen)
    jobs = [(kind, [c[:3] for c in chosen[i : i + 250]], 1000 + i) for i in range(0, len(chosen), 250)]
    with ProcessPoolExecutor(WORKERS) as pool:
        done = list(pool.map(clips_job, jobs))
    label, text, voice = zip(*(c[3:] for c in chosen))
    np.savez(WORK / "mixed" / f"{name}.npz", x=np.concatenate([d[0] for d in done]), end=np.concatenate([d[1] for d in done]), label=np.int8(label), text=text, voice=voice)
    print(name, len(chosen), "clips")


def stretch(name, jobs, work):
    with ProcessPoolExecutor(WORKERS) as pool:
        done = np.concatenate(list(pool.map(work, jobs)))
    np.save(WORK / "mixed" / f"{name}.npy", done)
    print(name, round(len(done) / 360000, 1), "hours")


if __name__ == "__main__":
    if os.name == "nt":
        ctypes.windll.kernel32.SetPriorityClass(ctypes.c_void_p(-1), 0x40)  # leaves the computer usable
    native()
    (WORK / "mixed").mkdir(exist_ok=True)
    what, a, b, *rest = sys.argv[1:]
    if what == "clips":
        clips(a, int(b), rest[0])
    elif what == "talk":
        stretch(rest[0], [(a, 10, 50000 + i) for i in range(round(float(b) * 18))], talk_job)
    else:
        sound, start = np.load(WORK / "sounds" / f"{a}.npy", mmap_mode="r"), np.load(WORK / "sounds" / f"{a}.npz")["start"]
        whole = np.concatenate([sound[start[i] : start[i + 1]] for i in range(0, len(start) - 1, int(rest[0]) if rest else 1)])
        stretch(b, [(whole[i : i + 600 * RATE], i) for i in range(0, len(whole), 600 * RATE)], raw_job)
