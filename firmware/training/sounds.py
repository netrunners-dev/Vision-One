"""Downloads the openly licensed recordings, checks them, and packs each source into work/sounds.

python sounds.py [name ...]    all of them take 25 GB of downloads
"""
import hashlib
import io
import sys
import tarfile
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor

import numpy as np
import soundfile

from train import WORK

FLEURS = "https://huggingface.co/datasets/google/fleurs/resolve/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data"  # CC BY 4.0
SLR = "https://openslr.elda.org/resources"
MUSAN = (f"{SLR}/17/musan.tar.gz", "0c472d4fc0c5141eca47ad1ffeb2a7df")  # CC BY 4.0
# The address, its MD5, how many seconds of each recording, and which files.
SOURCES = {
    "sr_train": (f"{FLEURS}/sr_rs/audio/train.tar.gz", "4ad9c9e8bece05bad2b4b92c30e89b57", 60, ""),
    "sr_test": (f"{FLEURS}/sr_rs/audio/test.tar.gz", "653a6a9a45efd67aa7e07c1e30afba29", 60, ""),
    "hr_train": (f"{FLEURS}/hr_hr/audio/train.tar.gz", "db70c2f3fd2035bec857c1d1c2f246c3", 60, ""),
    "bs_train": (f"{FLEURS}/bs_ba/audio/train.tar.gz", "15d028a11c4c638d19ab5c5bf469a79f", 60, ""),
    "en_train": (f"{FLEURS}/en_us/audio/train.tar.gz", "07aba6160610d8a7c5d6f8942a4f3a6e", 60, ""),
    "libri_train": (f"{SLR}/12/train-clean-100.tar.gz", "2a93770f6d5c6c964bc36631d331a522", 3, ""),  # LibriSpeech, CC BY 4.0
    "libri_test": (f"{SLR}/12/test-other.tar.gz", "fb5a50374b501bb3bac4815ee91d3135", 60, ""),
    "noise": (*MUSAN, 240, "musan/noise/"),
    "music": (*MUSAN, 100, "musan/music/"),
    "others_train": (*MUSAN, 120, "musan/speech/"),
    "rooms": (f"{SLR}/28/rirs_noises.zip", "e6f48e257286e05de56413b4779d8ffb", 2, "real_rirs"),  # Apache 2.0
}


def fetched(address, md5):
    path = WORK / "downloads" / address.split("/resources/")[-1].split("/data/")[-1].replace("/", "_")
    if path.exists():
        return path
    path.parent.mkdir(parents=True, exist_ok=True)
    part, digest = path.with_suffix(".part"), hashlib.md5()
    print("Downloading", address, flush=True)
    with urllib.request.urlopen(address, timeout=60) as answer, open(part, "wb") as out:
        while piece := answer.read(1 << 20):
            out.write(piece)
            digest.update(piece)
    if digest.hexdigest() != md5:
        raise SystemExit(f"{address} is not the expected file: {digest.hexdigest()}")
    return part.rename(path)


def files(path):
    if path.suffix == ".zip":
        with zipfile.ZipFile(path) as archive:
            for name in archive.namelist():
                yield name, lambda name=name: archive.read(name)
        return
    with tarfile.open(path, "r|gz") as archive:
        for item in archive:
            if item.isfile():
                yield item.name, lambda item=item: archive.extractfile(item).read()


def pack(name):
    address, md5, seconds, which = SOURCES[name]

    def decode(data):
        sound = soundfile.read(io.BytesIO(data), frames=seconds * 16000, dtype="float32", always_2d=True)[0][:, 0]
        peak = np.abs(sound).max(initial=0)
        return (sound * (0.7 / peak) * 32767).astype(np.int16) if peak > 1e-4 and len(sound) > 3200 else None

    sounds, waiting = [], []
    with ThreadPoolExecutor(8) as pool:
        for file, read in files(fetched(address, md5)):
            if which in file and file.endswith((".wav", ".flac")) and not ("rirs" in which and "noise_" in file.lower()):
                waiting.append(pool.submit(decode, read()))
            if len(waiting) > 200:
                sounds, waiting = sounds + [w.result() for w in waiting], []
        sounds = [s for s in sounds + [w.result() for w in waiting] if s is not None]
    (WORK / "sounds").mkdir(exist_ok=True)
    np.save(WORK / "sounds" / f"{name}.npy", np.concatenate(sounds))
    np.savez(WORK / "sounds" / f"{name}.npz", start=np.cumsum([0] + [len(s) for s in sounds]))
    print(name, len(sounds), "recordings", round(sum(map(len, sounds)) / 57.6e6, 2), "hours", flush=True)


if __name__ == "__main__":
    for name in sys.argv[1:] or SOURCES:
        if not (WORK / "sounds" / f"{name}.npz").exists():
            pack(name)
