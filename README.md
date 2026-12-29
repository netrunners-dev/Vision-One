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
- **Hands-free**: say "Hey, Vision" and ask, while the phone stays in the pocket
- **Phone commands**: alarms, reminders, calls, messages, music and apps, for example "Remind me tomorrow at 9 to buy bread"
- **Navigation**: the arrow, distance and street of the next turn in Google Maps. Say "Take me to the station", or start it on the phone
- **Notifications**: messages from the phone, with a switch for every app
- **Music**: title, artist and progress from any player
- **Clock and timers**: also by voice, for example "Timer for 5 minutes"
- **Gestures**: a double tap on the glasses shows the next screen, a look up turns the screen on, and a nod or a shake of the head answers a call.
  The screen and the microphone turn off when the glasses are taken off
- **Calls from the pocket**: a call that you answer or start with the glasses goes to the loudspeaker until you take out the phone. Needs Android 14
- **Steps**: counted by the glasses, shown on the clock and in the app
- **On the phone**: a card among the notifications shows what goes on, with keys for captions, the assistant and the timer. Captions, timers and
  updates also go into the status bar of Android 16 as Live Updates, which One UI 8 shows in the Now Bar

![What the glasses show](docs/images/glasses-ui.gif)

![The app](docs/images/app.png)

![The card among the notifications](docs/images/notifications.png)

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

- [Seeed Studio 0.96" IPS Display with a XIAO ESP32-S3 Plus](https://wiki.seeedstudio.com/getting_started_0.96_inch_display_esp32s3/).
  The screen, the microphone and the motion sensor are on the board, and there is nothing to solder. Press the antenna from its package onto the small
  round socket of the XIAO, because Bluetooth hardly reaches the phone without it.
- 3.7 V lithium battery with a protection circuit and a 2-pin JST PH plug (2.0 mm). 500 mAh weighs about 10 g and is a good size

Nothing else goes into the case. The two buttons of the board and its pads stay unused.

The board charges the battery over USB, but only while its slide switch is on **ON**. On **OFF** the battery is cut off from everything.

⚠️ Batteries are sold with both polarities. The board has **+** and **-** printed next to the socket, so compare the wires with them before you plug
the battery in. The wrong way round it can destroy the board.

The smaller ESP32-C3 SuperMini also works with a separate ST7735 0.96" 80x160 SPI display, but without the wake word and the gestures.
It needs a charging module for the battery.

| Display | ESP32-C3 SuperMini |
|---|---|
| VCC | 3V3 |
| GND | GND |
| SCL | GPIO 4 |
| SDA | GPIO 6 |
| RES | GPIO 5 |
| DC | GPIO 10 |
| CS | GPIO 7 |
| BLK | GPIO 3 |

The pins are set in [`config.h`](firmware/src/config.h). GPIO 2, 8 and 9 decide how the C3 starts, so leave them free.
Its battery level needs two equal resistors, for example 220 kΩ, as a divider from the battery to a pin from GPIO 0 to 4. Set `kBatteryPin` to that pin.

⚠️ Do not connect USB to the SuperMini while the battery feeds its 5V pin. It has no protection between the two.

The case for the new board is not ready yet, and the gestures are only tested with computed movements so far.

## Build the firmware

Needs [uv](https://docs.astral.sh/uv/), or [PlatformIO](https://platformio.org/) installed another way.

```shell
cd firmware
uvx --from platformio==6.2.0 pio run -e s3 -t upload
```

For the SuperMini it is `-e c3`. "Hey, Vision" is a [model of our own](firmware/training/README.md). The build also downloads a few other wake words
from [Espressif](https://github.com/espressif/esp-sr) and checks them. They have about a hundred more, see `custom_wake_words` in [`platformio.ini`](firmware/platformio.ini).

The cable is only needed once. An app that was built after the firmware brings it along, and updates the glasses over Bluetooth.
If a new version does not start properly, the glasses go back to the one before it.

If the picture is shifted or the colors are wrong, change the panel settings in `config.h`.
Mirrored text can be fixed in the app's settings.

The protocol, the screens, the wake word and the gestures are tested on the computer:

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
3. Allow notification access for messages, music and navigation. For an app installed from a file, Android first asks for **Allow restricted settings** in the app info.
4. Start captions or ask something. The model for it is downloaded the first time, so use Wi-Fi.
5. In the settings, pick the wake word, and allow what the glasses do while the phone is in your pocket. Without that, they cannot answer calls there.
6. To turn the screen on with a look up, switch that on in the settings. The glasses ask you once to look straight ahead and then up.

For navigation, the app reads the notification of Google Maps. That also works while Android 16 shows it as a Live Update, tried with version 25.36 of the maps.
Newer versions may keep the turns to themselves then. If the glasses show none, switch off **Live updates** in the notification settings of Maps
and start the navigation again. The app says so when it notices, and opens the settings.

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
"Hey, Vision" learned from voices of [Piper](https://github.com/OHF-Voice/piper1-gpl) and recordings from [FLEURS](https://huggingface.co/datasets/google/fleurs),
[LibriSpeech](https://www.openslr.org/12/), [MUSAN](https://www.openslr.org/17/) (CC BY 4.0) and [RIRS_NOISES](https://www.openslr.org/28/) (Apache 2.0).
The other wake words are models from [ESP-SR](https://github.com/espressif/esp-sr) by Espressif, whose [license](app/src/main/assets/ESP-SR.txt) allows them on its own chips only.
