<h1 align="center">Vision One</h1>

<p align="center">
<img src="https://i.imgur.com/wsfT3lK.png" width="150"/>
<br/>
<b>A gadget that turns any pair of glasses into smart ones</b>
<br/>
🌐 <a href="https://vision-one.netrunners.work/">vision-one.netrunners.work</a>
</p>

Vision One clips onto the glasses you already wear and shows a small see-through screen in front of one eye.
The phone does the thinking. Speech, translation and answers run on the phone itself, without a cloud account.

> This branch is version 2, still in development. Version 1 (Arduino Pro Micro and Flutter) is in [legacy](legacy/README.md)
> and in the [releases](https://github.com/netrunners-dev/Vision-One/releases).

## What it does

- **Captions**: shows what people around you say, with translation between English and Serbian
- **Assistant**: answers questions by voice or text, understands follow-up questions
- **Notifications**: messages from the phone, with a switch for every app
- **Music**: title, artist and progress from any player
- **Clock and timers**: also by voice, for example "timer for 5 minutes"

![What the glasses show](docs/images/glasses-ui.gif)

![The app](docs/images/app.png)

The glasses at the top of the app show exactly what the real ones show. They run the same drawing code, so the app can also be tried without glasses.
The app speaks English and Serbian and follows the language of the phone.

## Repository

| Folder | Contents |
|---|---|
| [`app`](app) | Android app in Kotlin |
| [`firmware`](firmware) | Firmware for the ESP32 |
| [`docs`](docs) | [Bluetooth protocol](docs/protocol.md) and hardware drawings |
| [`legacy`](legacy) | Version 1 |

## Hardware

- ESP32-C3 SuperMini
- ST7735 0.96" 80x160 SPI display
- 3.7 V lithium battery with a charging module

| Display | ESP32-C3 |
|---|---|
| VCC | 3V3 |
| GND | GND |
| SCL | GPIO 4 |
| SDA | GPIO 6 |
| RES | GPIO 5 |
| DC | GPIO 10 |
| CS | GPIO 7 |
| BLK | GPIO 3 |

GPIO 2, 8 and 9 decide how the C3 starts, so leave them free. The pins are set in [`config.h`](firmware/src/config.h).

The battery level needs two equal resistors, for example 220 kΩ, as a divider from the battery to a pin from GPIO 0 to 4.
Set `kBatteryPin` to that pin.

⚠️ Do not connect USB while the battery feeds the 5V pin. The SuperMini has no protection between the two.

The case for the new board is not ready yet.

## Build the firmware

Needs [uv](https://docs.astral.sh/uv/), or [PlatformIO](https://platformio.org/) installed another way.

```shell
cd firmware
uvx --from platformio==6.2.0 pio run -e c3 -t upload
```

If the picture is shifted or the colors are wrong, change the panel settings in `config.h`.
Mirrored text can be fixed in the app's settings.

The protocol and the screens are tested on the computer:

```shell
bash firmware/test/host/run.sh
```

## Build the app

Needs Android Studio with SDK 36.1 and NDK 29.0.14206865.

```shell
cd app
bash tools/fetch-qvac.sh
./gradlew installDebug
```

The first command downloads the [QVAC SDK](https://github.com/tetherto/qvac) from its release and checks it.
The app needs Android 12 and a 64-bit Arm phone for the AI features. On the emulator, debug builds use stand-ins with fixed answers.

Run the tests with `./gradlew testDebugUnitTest`.

## First use

1. Turn on the glasses and tap **Connect** in the app.
2. Enter the code that the glasses show. This is only needed once.
3. Allow notification access for messages and music. For an app installed from a file, Android first asks for **Allow restricted settings** in the app info.
4. Start captions or ask something. The model for it is downloaded the first time, so use Wi-Fi.

## AI

The app only talks to the [`AiEngine`](app/src/main/kotlin/dev/netrunners/visionone/ai/AiEngine.kt) interface. The engine behind it is QVAC:

| Task | Model | Download |
|---|---|---|
| Speech | Whisper Small or Base | 264 MB or 82 MB |
| Translation | Bergamot | 49 MB |
| Assistant | Qwen3.5 2B or Qwen3 1.7B | 1281 MB or 1057 MB |

Models of this size know little Serbian. A Serbian conversation is therefore translated to English for the assistant, and the answer back.

## Credits

- **Designer and firmware**: [nikolchaa](https://github.com/nikolchaa) ([LinkedIn](https://www.linkedin.com/in/nikolchaa/))
- **Mobile application**: [lukaarakic](https://github.com/lukaarakic) ([LinkedIn](https://www.linkedin.com/in/lukaarakic/))

Questions and ideas are welcome at [contact@netrunners.work](mailto:contact@netrunners.work).

Titles and the clock use Vision Pixel, which is [Pixel Countdown](https://www.pixelsagas.com/?download=pixel-countdown) by Neale Davidson
with the letters č, ć, š, ž and đ [added](app/tools/make_font.py). Text on the glasses uses Roboto Condensed.
Both are under the [SIL Open Font License](firmware/assets/fonts/OFL.txt).
