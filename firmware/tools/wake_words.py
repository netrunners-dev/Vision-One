"""Puts the wake words of an environment into its firmware.

Runs before the build of every environment with `custom_wake_words`. The models come from Espressif's repository at one
commit, are checked, and stay in .pio for the next build. Their license allows them on Espressif chips only.
"""
import hashlib
import struct
import urllib.request
from pathlib import Path

Import("env")  # noqa: F821, given by PlatformIO

SOURCE = "https://raw.githubusercontent.com/espressif/esp-sr/376985dc51ba8f801f524df898f760f5a315ddb3/model/wakenet_model"
# SHA-256 of the three files after each other. The repository has about a hundred more words.
MODELS = {
    "wn9_jarvis_tts": "3095c8cc8d48bd205d06bbe70760c39bd6a364dd720e6f1906ef2d89e1defcc7",
    "wn9_computer_tts": "2c585656d603bf6b3e757f21d3821d39142f15ba86d7e2c40f23fcbe2399759f",
    "wn9_hiesp": "ca1ed139aa57344f88b8bb4293e02dc86b22120d597eb5b9c3b7a9409335d607",
}
FILES = ("wn9_index", "wn9_data", "_MODEL_INFO_")


def load(word, folder):
    files = {}
    for name in FILES:
        path = folder / word / name
        if not path.exists():
            print(f"Downloading {word}/{name}")
            path.parent.mkdir(parents=True, exist_ok=True)
            with urllib.request.urlopen(f"{SOURCE}/{word}/{name}", timeout=60) as answer:
                path.write_bytes(answer.read())
        files[name] = path.read_bytes()
    found = hashlib.sha256(b"".join(files.values())).hexdigest()
    if found != MODELS[word]:
        for name in FILES:
            (folder / word / name).unlink()
        raise SystemExit(f"{word} is not the expected model: {found}")
    return files


def pack(models):
    """The format of esp-sr: a table of all files with their names, offsets and sizes, and then the files."""
    table = struct.pack("<I", len(models))
    data = b""
    start = 4 + sum(36 + 40 * len(files) for files in models.values())
    for word, files in models.items():
        table += struct.pack("<32sI", word.encode(), len(files))
        for name, content in files.items():
            table += struct.pack("<32sII", name.encode(), start + len(data), len(content))
            data += content
    return table + data


words = env.GetProjectOption("custom_wake_words").split()  # noqa: F821
folder = Path(env.subst("$PROJECT_WORKSPACE_DIR")) / "wake_words"  # noqa: F821
packed = pack({word: load(word, folder) for word in words})
# The name follows the content, so that other words also build the program again.
target = folder / f"{hashlib.sha256(packed).hexdigest()[:16]}.bin"
if not target.exists():
    target.write_bytes(packed)
own = Path(env.subst("$PROJECT_DIR")) / "models" / "hey_vision.bin"  # noqa: F821
env.Append(CPPDEFINES=[("VO_WAKE_WORDS", env.StringifyMacro(target.as_posix())), ("VO_HEY_VISION", env.StringifyMacro(own.as_posix()))])  # noqa: F821
