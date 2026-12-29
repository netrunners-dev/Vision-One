# Training "Hey, Vision"

The model in [`firmware/models`](../models) is a small network of our own. It listens to 40 bands of sound every 10 ms and gives a score every 30 ms.
The glasses run it with the code in [`firmware/lib/hearing`](../lib/hearing), and the training uses the same code to prepare the sound.

It learned from synthetic voices that say the wake word, words that sound like it, and hours of speech, noise and music without it.
Everything that it learned from has an open license that allows any use:

| What | From | License |
|---|---|---|
| Voices | [Piper](https://huggingface.co/rhasspy/piper-voices), the ones listed in [`voices.py`](voices.py) | CC0, CC BY, Apache 2.0, public domain |
| Serbian, Croatian, Bosnian and English speech | [FLEURS](https://huggingface.co/datasets/google/fleurs) | CC BY 4.0 |
| English speech | [LibriSpeech](https://www.openslr.org/12/) | CC BY 4.0 |
| Noise, music and speech in other languages | [MUSAN](https://www.openslr.org/17/) | CC BY 4.0 |
| Echoes of rooms | [RIRS_NOISES](https://www.openslr.org/28/) | Apache 2.0 |

## Train it again

Needs [uv](https://docs.astral.sh/uv/), about 80 GB of disk and no graphics card. Everything goes to `work`, or to the folder in `WAKE_WORK`.

```shell
cd firmware/training
uv run sounds.py                        # downloads and packs the recordings
uv run voices.py train                  # lets the voices speak
uv run voices.py test
uv run mix.py clips train 100000 train  # adds rooms, noise and other people
uv run mix.py talk train 30 talk
uv run mix.py clips test 6000 test
uv run mix.py talk test 3 test_mixed
uv run mix.py raw sr_test test_serbian
uv run mix.py raw libri_test test_english
uv run train.py learn hey_vision steps=10000
uv run train.py write hey_vision 0.8 ../models/hey_vision.bin
```

`learn` ends with a table: for several limits, how many of the wake words it heard, and how often it was wrong in an hour. The last argument of `write` is
the limit that looks best there.

## How good it is

Measured with voices and recordings that the training never saw, mixed with noise, echoes and other people until some of it is hard to understand:

| | Limit 0.7 | **Limit 0.8** | Limit 0.9 |
|---|---|---|---|
| Heard, English voices | 76 % | 70 % | 63 % |
| Heard within two tries, English voices | 95 % | 93 % | 90 % |
| Heard, all voices | 58 % | 52 % | 45 % |
| Wrong for words that sound like it | 2.6 % | 1.6 % | 1.1 % |
| Wrong in an hour of Serbian speech | 0.5 | 0.5 | 0 |
| Wrong in an hour of English speech | 1.5 | 1.1 | 0.6 |
| Wrong in an hour of music | 5 | 3 | 2 |

The glasses use 0.8. Who is not heard says it again, and for four seconds they then settle for 60 % of the limit.

The hour of music is only half an hour, so that row is a rough guess. All of these voices are synthetic. How well it hears real people through the microphone of the glasses is not measured yet.

## Another wake word

It needs other lists at the top of `voices.py`. Real recordings help the most: put them into `work/clips/train` in the same format.
