"""Lets many synthetic voices say the wake word, words that sound like it, and ordinary sentences.

python voices.py train|test [part of a name]    downloads the voices, and writes what they say to work/clips

Labels: 1 = the wake word, 0 = something similar, -1 = an ordinary sentence
"""
import csv
import hashlib
import io
import json
import os
import random
import sys
import urllib.request
import zlib
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import numpy as np

from train import WORK

RATE = 16000
PIPER = "https://huggingface.co/rhasspy/piper-voices/resolve/b35e8d70c72a6e090b48d2886a80bce91d8a9593"
FLEURS = "https://huggingface.co/datasets/google/fleurs/resolve/70bb2e84b976b7e960aa89f1c648e09c59f894dd/data"
VOICES = {
    # Only with a license that allows any use: CC0, CC BY, Apache 2.0, the one of CMU, or public domain.
    "train": """en_US-libritts_r en_GB-vctk en_US-arctic en_GB-aru en_GB-cori en_US-bryce en_US-joe en_US-kristin en_US-mike en_US-sam bg_BG-dimitar
        cs_CZ-jirka cs_CZ-kasandra pl_PL-darkman pl_PL-gosia pl_PL-mc_speech es_ES-sharvard hu_HU-anna it_IT-paola ro_RO-mihai ru_RU-denis ru_RU-dmitri
        sk_SK-lili sl_SI-artur""".split(),
    # These only serve to test the result, so nothing of them gets into the model.
    "test": "en_US-ryan en_GB-alan en_GB-semaine ru_RU-irina ru_RU-ruslan sr_RS-serbski_institut".split(),
}

WAKE_EN = ["Hey Vision.", "Hey, Vision!", "Hey, Vision.", "Hey Vision!", "Hey Vision?", "Hey Vision,", "hey vision", "Hey... Vision."]
# How people from here say it.
WAKE_SR = ["Hej vižn.", "Hej, vižn!", "Hej vižin.", "Hej vižon!", "Hej, vižen.", "Hej, vižan!", "Hej vižn,", "Hej, vižin!", "Hej vižen?"]
# The same for English voices, in the sounds that they know: like "lesion" with a v.
WAKE_ACCENT = ["hˈeɪ vˈiːʒən.", "hˈeɪ, vˈiːʒən!", "hˈeɪ vˈiːʒən", "hˈeɪ vˈiːʒɪn.", "hˈeɪ, vˈiːʒɪn!", "hˈeɪ vˈɪʒɪn.", "hˈɛ vˈiːʒən.", "hˈeɪ vˈiːʒən?", "hˈɛ, vˈɪʒən!"]
NEAR_EN = """Television. | Hey, television! | Division. | The division. | Revision. | Supervision. | Provision. | Vision. | Vision? | My vision. | Night vision. | A vision. |
The vision of it. | Computer vision. | They envision it. | Hey. | Hey! | Hey, hey! | Hey you! | Hey Vincent! | Hey Victor! | Hey Vivian! | Hey Vince! | Hey Vicky! | Hey, visit us. |
Hey, visitors! | Hey, mission! | Hey, listen! | Hey, Christian! | Hey Siri. | Hey Google. | Hey Jarvis. | Hey mister! | Hey, this is it. | Hey, is it? | Hey, decision! | Hey, precision. |
Heavy. | Heavy version. | Hey, version two. | Hey, that's it. | Hey, video! | Hey, village. | Hey, very nice. | Hey, vegan. | Hey, wait a minute. | Hey, physician! | Hey, fishing? |
Okay, Vincent. | Okay. | Every version. | Previous one. | Hey, it is on. | Hey, we did it. | Hey, religion. | Hey, pigeon! | Hey, prison. | Having visions. | Hey, Vivienne. | Hey, winter. |
Hey, waiter! | Hey, William! | Hey, women. | Hey, Wilson! | Collision. | Hey, Eleven. | Hey Vera! | Hey, vacation! | Hey, victim. | Hey, a mission. | The heavy one."""
NEAR_SR = """Hej, Višnja! | Hej, Višnjo! | Višnja. | Hej, višnje. | Vizija. | Hej, vizija. | Televizija. | Divizija. | Revizija. | Hej, vidi! | Hej, vidi ovo. | Ej, vidi. | Hej, vidiš? |
Hej, više nije. | Hej, Viktore! | Hej, vi tamo! | Hej, viza. | Hej! | Ej! | Hej, ti! | Hej, visina. | Hej, viski. | Hej, visi. | Hej, vižla. | Hej, Vanja! | Hej, važi. | Važi. | Hej, vežbaj. |
Hej, vozi! | Evo vize. | Hej, Viki! | Hej, vino. | Ne vidim. | Dođi, vidi. | Daj, vidi. | Hej, bližnji. | Hej, ližem. | Hej, stižem. | Hej, kižl. | Hej, idemo. | Hej, izvini. | Hej, vićem. |
Hej, Milane! | Hej, Luka! | Hej, Nikola! | Hej, sviđa mi se. | Hej, Vidane! | Hej, video sam. | Hej, vikend. | Hej, vična. | Televizor. | Uviđam. | Previše. | Hej, virus. | Hej, život."""


def lines(text):
    return [part.strip() for part in text.replace("\n", " ").split("|")]


def fetch(address, path, md5=None):
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        data = urllib.request.urlopen(address, timeout=60).read()
        if md5 and hashlib.md5(data).hexdigest() != md5:
            raise SystemExit(f"{address} is not the expected file")
        path.write_bytes(data)
    return path


def voice_file(name):
    listed = json.loads(fetch(f"{PIPER}/voices.json", WORK / "voices" / "voices.json").read_text(encoding="utf-8"))[f"{name}-medium"]["files"]
    found = [fetch(f"{PIPER}/{file}", WORK / "voices" / Path(file).name, facts["md5_digest"]) for file, facts in listed.items() if ".onnx" in file]
    return min(found, key=lambda p: len(p.name))


def sentences(language):
    """Short pieces of the texts of FLEURS. They are quick to say and more varied than whole sentences."""
    folder = {"sr": "sr_rs", "en-us": "en_us"}[language]
    text = fetch(f"{FLEURS}/{folder}/train.tsv", WORK / "downloads" / f"{folder}.tsv").read_text(encoding="utf-8")
    rows = [row[2].split() for row in csv.reader(io.StringIO(text), delimiter="\t", quoting=csv.QUOTE_NONE) if len(row) > 4]
    return [(" ".join(words[i : i + 5]), language) for words in rows for i in range(0, len(words) - 2, 5)]


def trim(sound):
    """Cuts the silence around the words."""
    step = 160
    blocks = len(sound) // step
    if blocks < 10:
        return None
    level = np.sqrt((sound[: blocks * step].reshape(-1, step).astype(np.float32) ** 2).mean(1))
    loud = np.flatnonzero(level > level.max() * 0.02)
    return sound[loud[0] * step : (loud[-1] + 1) * step]


def limited(path):
    """The voice, but no sound of a word may take longer than half a second. Now and then a voice draws one out forever."""
    import onnx
    from onnx import TensorProto, helper

    model = onnx.load(path)
    nodes = [n for n in model.graph.node if n.op_type == "Ceil"]
    assert len(nodes) == 1, len(nodes)
    out = nodes[0].output[0]
    nodes[0].output[0] = "unlimited"
    model.graph.initializer.append(helper.make_tensor("longest", TensorProto.FLOAT, [], [40.0]))
    at = list(model.graph.node).index(nodes[0])
    model.graph.node.insert(at + 1, helper.make_node("Clip", ["unlimited", "", "longest"], [out]))
    return model.SerializeToString()


def speak(job):
    voice_file, tasks, seed = job
    import onnxruntime
    import soxr
    from piper_tts import PiperVoice, SynthesisConfig
    from piper_tts.config import PiperConfig
    from piper_tts.phonemize_espeak import EspeakPhonemizer

    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = options.inter_op_num_threads = 1
    config = PiperConfig.from_dict(json.loads(Path(voice_file + ".json").read_text(encoding="utf-8")))
    voice = PiperVoice(session=onnxruntime.InferenceSession(limited(voice_file), options, providers=["CPUExecutionProvider"]), config=config)
    espeak = EspeakPhonemizer()
    rng = random.Random(seed)
    sounds, meta = [], []
    for text, language, speaker, label in tasks:
        try:
            parts = [list(text)] if language == "sounds" else espeak.phonemize(language, text)
            ids = voice.phonemes_to_ids([p for part in parts for p in part])
            made = voice.phoneme_ids_to_audio(
                ids,
                SynthesisConfig(speaker_id=speaker, length_scale=rng.uniform(0.75, 1.35), noise_scale=rng.uniform(0.4, 0.95), noise_w_scale=rng.uniform(0.4, 0.95)),
            )
            made = made[0] if isinstance(made, tuple) else made
        except Exception as e:  # took too long, or is a voice without one of the sounds
            print("  left out:", Path(voice_file).stem, text[:40], type(e).__name__, flush=True)
            continue
        sound = trim(np.clip(soxr.resample(np.asarray(made, np.float32).squeeze(), config.sample_rate, RATE) * 30000, -32767, 32767).astype(np.int16))
        if sound is None or not 0.25 < len(sound) / RATE < 8:
            continue
        sounds.append(sound)
        meta.append((text, label, speaker or 0))
    return sounds, meta


def plan(path, kind):
    """What a voice says, as two lists. Voices with many speakers say more."""
    config = json.loads(Path(f"{path}.json").read_text(encoding="utf-8"))
    name, speakers = path.stem, config["num_speakers"]
    who = list(range(speakers)) if speakers > 1 else [None]
    if name.startswith("en_US-arctic"):  # only the seven speakers under a free license
        who = [config["speaker_id_map"][s] for s in ("awb", "bdl", "clb", "jmk", "ksp", "rms", "slt")]
    rng, own = random.Random(zlib.crc32(name.encode())), config["espeak"]["voice"]
    english, slavic = own.startswith("en"), own.split("-")[0] in ("sl", "cs", "sk", "pl", "bg", "ru", "sr", "hu", "ro")
    here = own if own == "sr" else "sr"
    times = 40 if kind == "test" and speakers > 1 else 60 if kind == "test" else {904: 8, 109: 30}.get(speakers, 60 if speakers > 1 else 160)
    talk = sentences("sr") + ([] if slavic else sentences("en-us"))
    tasks = []
    for speaker in who:
        for _ in range(times):
            # English voices mostly say it the English way, the others mostly the way it is said here.
            local = rng.random() < (0.2 if english else 0.8 if slavic else 0.4)
            tasks.append((rng.choice(WAKE_SR), here, speaker, 1) if local else (rng.choice(WAKE_EN), rng.choice(["en-us", "en-us", "en-gb-x-rp"]), speaker, 1))
            local = rng.random() < (0.3 if english else 0.8 if slavic else 0.5)
            tasks.append((rng.choice(lines(NEAR_SR)), here, speaker, 0) if local else (rng.choice(lines(NEAR_EN)), "en-us", speaker, 0))
            if rng.random() < 0.4:
                tasks.append((*rng.choice(talk), speaker, -1))
    times = {904: 4, 109: 12}.get(speakers, 30 if speakers > 1 else 60)
    accent = [(rng.choice(WAKE_ACCENT), "sounds", speaker, 1) for speaker in who for _ in range(times)] if english and kind == "train" else []
    return {name: tasks, f"{name}+accent": accent}


def main(kind, only=""):
    out = WORK / "clips" / kind
    out.mkdir(parents=True, exist_ok=True)
    with ProcessPoolExecutor(int(os.environ.get("WORKERS", max(2, (os.cpu_count() or 4) // 2)))) as pool:
        for voice in VOICES[kind]:
            if only not in voice or (out / f"{voice}-medium.npz").exists():
                continue
            path = voice_file(voice)
            for name, tasks in plan(path, kind).items():
                if not tasks:
                    continue
                done = list(pool.map(speak, [(str(path), tasks[i : i + 200], i) for i in range(0, len(tasks), 200)]))
                sounds, facts = [s for part in done for s in part[0]], [m for part in done for m in part[1]]
                text, label, speaker = zip(*facts)
                np.save(out / f"{name}.npy", np.concatenate(sounds))
                np.savez(out / f"{name}.npz", start=np.cumsum([0] + [len(s) for s in sounds]), text=text, label=np.int8(label), speaker=speaker)
                print(name, len(sounds), "phrases", round(sum(map(len, sounds)) / RATE / 60), "minutes", flush=True)


if __name__ == "__main__":
    main(*sys.argv[1:])
