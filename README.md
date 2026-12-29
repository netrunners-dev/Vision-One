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
- **Assistant**: answers questions by voice or text, and looks up facts and the weather on the internet
- **Hands-free**: say "Jarvis" to the glasses and ask, while the phone stays in the pocket
- **Phone commands**: alarms, reminders, calls, messages, music and apps, for example "Remind me tomorrow at 9 to buy bread"
- **Notifications**: messages from the phone, with a switch for every app
- **Music**: title, artist and progress from any player
- **Clock and timers**: also by voice, for example "Timer for 5 minutes"

![What the glasses show](docs/images/glasses-ui.gif)

![The app](docs/images/app.png)

The screen at the top of the app shows exactly what the glasses show. It runs the same drawing code, so the app can also be tried without glasses.
The app speaks English and Serbian and follows the language of the phone.

## Repository

| Folder | Contents |
|---|---|
| [`app`](app) | Android app in Kotlin |
| [`firmware`](firmware) | Firmware for the ESP32 |
| [`docs`](docs) | [Bluetooth protocol](docs/protocol.md) and hardware drawings |
| [`legacy`](legacy) | Version 1 |

## Hardware

- Seeed Studio XIAO ESP32S3 Sense, or a XIAO ESP32S3 with a separate microphone
- ST7735 0.96" 80x160 SPI display
- 3.7 V lithium battery. The XIAO charges it by itself.

The smaller ESP32-C3 SuperMini also works, without a microphone. It needs a charging module for the battery.

| Display | XIAO ESP32S3 | ESP32-C3 SuperMini |
|---|---|---|
| VCC | 3V3 | 3V3 |
| GND | GND | GND |
| SCL | D8 (GPIO 7) | GPIO 4 |
| SDA | D10 (GPIO 9) | GPIO 6 |
| RES | D4 (GPIO 5) | GPIO 5 |
| DC | D3 (GPIO 4) | GPIO 10 |
| CS | D2 (GPIO 3) | GPIO 7 |
| BLK | D5 (GPIO 6) | GPIO 3 |

The Sense has its microphone on the small board that comes with it. The camera on that board is not used.
A separate microphone has to be a digital one, for example the INMP441. The firmware finds it by itself:

| INMP441 | XIAO ESP32S3 |
|---|---|
| VDD | 3V3 |
| GND, L/R | GND |
| SCK | D9 (GPIO 8) |
| SD | D1 (GPIO 2) |
| WS | D7 (GPIO 44) |

The pins are set in [`config.h`](firmware/src/config.h). GPIO 2, 8 and 9 decide how the C3 starts, so leave them free there.

The battery level needs two equal resistors, for example 220 kΩ, as a divider from the battery to an analog pin: D0 (GPIO 1) on the XIAO,
or one from GPIO 0 to 4 on the C3. Set `kBatteryPin` to that pin.

⚠️ Do not connect USB to the SuperMini while the battery feeds its 5V pin. It has no protection between the two.

The case for the new board is not ready yet.

## Build the firmware

Needs [uv](https://docs.astral.sh/uv/), or [PlatformIO](https://platformio.org/) installed another way.

```shell
cd firmware
uvx --from platformio==6.2.0 pio run -e s3 -t upload
```

For the SuperMini it is `-e c3`. The build downloads the wake words from [Espressif](https://github.com/espressif/esp-sr) and checks them.
There are about a hundred more, see `custom_wake_words` in [`platformio.ini`](firmware/platformio.ini).

The cable is only needed once. An app that was built after the firmware brings it along, and updates the glasses over Bluetooth.
If a new version does not start properly, the glasses go back to the one before it.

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
The app needs Android 12 and a 64-bit Arm phone for the AI features. On the emulator, debug builds use stand-ins with fixed answers
and glasses that can be [talked to with adb](app/src/debug/kotlin/dev/netrunners/visionone/Variant.kt).

Run the tests with `./gradlew testDebugUnitTest`.

## First use

1. Turn on the glasses and tap **Connect** in the app.
2. Enter the code that the glasses show. This is only needed once.
3. Allow notification access for messages and music. For an app installed from a file, Android first asks for **Allow restricted settings** in the app info.
4. Start captions or ask something. The model for it is downloaded the first time, so use Wi-Fi.
5. In the settings, allow commands while the phone is locked, and pick the wake word.

The glasses listen for the wake word on their own chip. Until they hear it, no sound leaves them.

## AI

The app only talks to the [`AiEngine`](app/src/main/kotlin/dev/netrunners/visionone/ai/AiEngine.kt) interface. The engine behind it is QVAC:

| Task | Model | Download |
|---|---|---|
| Speech | Whisper Small or Base | 264 MB or 82 MB |
| Translation | Bergamot | 49 MB |
| Assistant | Gemma 4 E2B or Qwen3.5 2B | 3.5 GB or 1.3 GB |

Gemma gives more right answers, but takes almost 5 GB of memory while it works. The app starts with it on phones with 12 GB, and with Qwen on others.

Models of this size know little Serbian. A Serbian conversation is therefore translated to English for the assistant, and the answer back.
They also make facts up, so the model first writes search words, the app looks them up on Wikipedia, and the answer is based on what it finds.
Only the search words leave the phone, and for the weather the name of the city. With a key from [Tavily](https://www.tavily.com/) in the settings, the app searches the whole internet instead.

Alarms, calls, the weather and other commands are recognized by [rules](app/src/main/kotlin/dev/netrunners/visionone/session/Commands.kt) and not by a model, so they are quick and work the same every time.

## Credits

- **Designer and firmware**: [nikolchaa](https://github.com/nikolchaa) ([LinkedIn](https://www.linkedin.com/in/nikolchaa/))
- **Mobile application**: [lukaarakic](https://github.com/lukaarakic) ([LinkedIn](https://www.linkedin.com/in/lukaarakic/))

Questions and ideas are welcome at [contact@netrunners.work](mailto:contact@netrunners.work).

Titles and the clock use Vision Pixel, which is [Pixel Countdown](https://www.pixelsagas.com/?download=pixel-countdown) by Neale Davidson
with the letters č, ć, š, ž and đ [added](app/tools/make_font.py). All other text, in the app and on the glasses, is Roboto Condensed.
Both are under the [SIL Open Font License](app/src/main/assets/OFL.txt).

The weather comes from [Open-Meteo](https://open-meteo.com/) (CC BY 4.0) with places from [GeoNames](https://www.geonames.org/), and facts from [Wikipedia](https://en.wikipedia.org/) (CC BY-SA 4.0).
The wake words are models from [ESP-SR](https://github.com/espressif/esp-sr) by Espressif, whose [license](app/src/main/assets/ESP-SR.txt) allows them on its own chips only.
