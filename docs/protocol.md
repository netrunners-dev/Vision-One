# Vision One BLE protocol, version 1

The phone is the BLE central. The glasses are the peripheral and advertise as `Vision One`.
All AI, networking and state live on the phone. The glasses draw what they are told to draw and keep their own clock.

All integers are little-endian. All text is UTF-8.

## GATT layout

| | UUID | Properties |
|---|---|---|
| Service | `7a1e0001-5b0c-4f7e-9d3a-56495349304e` | |
| RX, phone to glasses | `7a1e0002-5b0c-4f7e-9d3a-56495349304e` | write, encrypted |
| TX, glasses to phone | `7a1e0003-5b0c-4f7e-9d3a-56495349304e` | notify |
| SOUND, glasses to phone | `7a1e0004-5b0c-4f7e-9d3a-56495349304e` | notify |
| UPDATE, phone to glasses | `7a1e0005-5b0c-4f7e-9d3a-56495349304e` | write without response, encrypted |

- The phone requests an MTU of 247. Everything also works at the default MTU of 23, only slower.
- Pairing uses LE Secure Connections with a six-digit code shown on the glasses. The bond is stored, so this happens once.
- The glasses only send after a paired phone has written HELLO, so an unpaired one never learns anything.
- The phone writes to RX with response. That gives ordering, delivery and flow control without extra protocol.
- Messages go over RX and TX. SOUND and UPDATE carry packets of their own, described below.

## Frames

One ATT write or notification carries one frame. A message is split over as many frames as it needs.

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | Flags: bit 0 = first frame, bit 1 = last frame. Other bits are zero. |
| 1 | 1 | Sequence number. Adds one per frame, wraps at 255, and is separate for each direction. |
| 2 | n | A slice of the message |

A receiver drops the message it is assembling when:

- the sequence number is not the previous one plus one,
- a first frame arrives before the previous message ended (the new message is kept),
- the message grows past 1024 bytes.

It then ignores frames until the next first frame. Both sides reset their sequence state on every new connection, and the first frame after that may carry any sequence number.

## Messages

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | Type |
| 1 | n | Body |

The length of a message is known from its last frame. Receivers ignore unknown types and ignore extra bytes at the end of a known body, so new fields can be added at the end without a version change.

`str8` is a one-byte length followed by that many bytes of text. `text` is text that runs to the end of the message. Senders cut text on a character boundary, never inside a UTF-8 sequence.

### Phone to glasses

| Type | Name | Body |
|---|---|---|
| `0x01` | HELLO | `u8` protocol version |
| `0x02` | TIME | `u32` Unix time in UTC seconds, `i16` offset from UTC in minutes, `u8` 1 for a 24-hour clock |
| `0x03` | MODE | `u8` mode |
| `0x04` | DISPLAY | `u8` brightness 0 to 100, `u8` screen-off delay in seconds (0 = never), `u8` flags: bit 0 = mirror, bit 1 = rotate 180°, bit 2 = texts in Serbian |
| `0x05` | MICROPHONE | `u8` flags: bit 0 = send sound, bit 1 = listen for the wake word; `u8` wake word, counted from 0 in the order of INFO |
| `0x06` | MOTION | `u8` what the motion sensor is for: bit 0 = double tap, bit 1 = looking up, bit 2 = answers with the head, bit 3 = taking the glasses off |
| `0x07` | LEARN_LOOK | `u8` 1 = learn how the wearer looks up, 0 = stop |
| `0x10` | CAPTION | `u16` line id, `u8` flags: bit 0 = final, bit 1 = translated; `text` |
| `0x11` | ASSISTANT | `u8` state; `text` |
| `0x12` | NOTIFICATION | `u8` seconds to show, `str8` app, `str8` title, `text` body |
| `0x13` | MUSIC | `u8` 1 when playing, `u16` position in seconds, `u16` duration in seconds, `str8` artist, `text` title |
| `0x14` | TIMER | `u32` seconds left (0 = stop), `text` label |
| `0x15` | QUESTION | `u8` seconds to answer (0 = the question is over), `text` |
| `0x16` | STEPS_TODAY | `u32` steps, shown on the clock (0 = none) |
| `0x17` | NAVIGATION | `u8` flags: bit 0 = under way (without it the navigation is over), bit 1 = the turn is close; `u8` percent of the way to the turn; `u8` side of the arrow in blocks (0 = none), its blocks; `str8` distance to the turn, `str8` the rest of the trip, one part on each line; `text` street |
| `0x20` | UPDATE | `u32` size of a new program in bytes (0 = stop) |

Modes: `0` clock, `1` captions, `2` assistant, `3` music.

CAPTION replaces the text of the line with the same id, so a partial result can be corrected while someone is speaking. A new id starts a new line.

ASSISTANT states: `0` listening, `1` thinking, `2` answer text to append, `3` answer complete, `4` error. State `1` clears the previous answer. Long answers scroll by themselves because the glasses have no buttons.

NOTIFICATION is shown over the current mode and then the glasses return to it. TIMER also runs in every mode.

QUESTION is shown over everything else, until it is answered with a GESTURE or its time is over. The answer then stays for a moment.

NAVIGATION takes the place of the clock while it is under way. A turn that is close is shown over the other modes too, and keeps the screen on.
The arrow is a square picture with one bit for each block, row by row from the top left, the first one in the highest bit of a byte. Rows follow each other without a gap, and the last byte is filled up with zeros. So the glasses can show any turn, and do not have to know what it is called.

### Glasses to phone

| Type | Name | Body |
|---|---|---|
| `0x81` | INFO | `u8` protocol version, `u8` board, `u8` width, `u8` height, `u16` capabilities, `str8` firmware version, `u32` build, `str8` wake words, one on each line |
| `0x82` | STATUS | `u8` battery percent (255 = unknown), `u16` battery millivolts (0 = unknown) |
| `0x83` | WAKE | |
| `0x84` | UPDATE_STATUS | `u8` state: `0` receiving, `1` done, `2` failed; `u32` offset up to which the program has arrived |
| `0x85` | GESTURE | `u8`: `0` double tap, `1` nod, `2` shake of the head |
| `0x86` | STEPS | `u16` random number of this start, `u32` steps since then |
| `0x87` | WORN | `u8` 0 when the glasses are taken off |
| `0x88` | LOOK | `u8`: `0` they do not know how the wearer looks up, `1` they learn how it is to look straight ahead, `2` they learn how it is to look up, `3` they know it, `4` learning failed |

INFO answers HELLO. STATUS follows INFO, and is sent again when the percentage changes. Glasses with a motion sensor also send LOOK, WORN and STEPS then.

Boards: `1` ESP32-C3 SuperMini, `2` Seeed Studio 0.96" display with a XIAO ESP32-S3 Plus.

Capabilities: bit 0 = battery level, bit 1 = backlight control, bit 2 = microphone, bit 3 = motion sensor, bit 4 = updates over Bluetooth. The app hides what the glasses do not have.

The build differs between any two programs, also when they have the same version. It is the start of `app_elf_sha256`, which is at offset `0xB0` of the program's file. The version stands in the file after the text `vision-one-firmware `.

## Motion

The sensor finds double taps and counts steps by itself. The glasses work out the rest, and only do what MOTION allows.

- **Double tap**: turns the screen on when it is off, or puts away a message. Otherwise the phone gets a GESTURE and shows its next screen.
- **Looking up** turns the screen on, or keeps it on. It never turns it off, that is up to the delay in DISPLAY.
  It does not matter how the sensor sits in the case, because the glasses learn it: after LEARN_LOOK they ask the wearer to look straight ahead and then up,
  tell the phone about every step with LOOK, and keep the result when they are off.
- **Nodding and shaking the head** only count while there is a QUESTION. The phone gets a GESTURE.
- **Taking the glasses off**: after 20 seconds without the smallest movement, the screen and the microphone turn off. They come back when somebody picks the glasses up. WORN tells the phone.
- **Steps**: the glasses send STEPS at most every 10 seconds. The phone adds them up for each day and answers with STEPS_TODAY.
  The random number changes when the glasses start again and count from zero.

## Sound

The microphone is off until MICROPHONE says what it is for. While it only listens for the wake word, the sound stays on the glasses.

When they hear the word, the glasses show that they are listening, send WAKE and start to send sound right away. The phone takes over with a MICROPHONE message that asks for sound, and ends it with one that does not. Without an answer from the phone the glasses stop after 8 seconds.

A SOUND packet holds a `u8` sequence number, the `i16` last sample before it, the `u8` step index and then 16 kHz mono sound as IMA ADPCM with 4 bits for each sample, the first one in the low half of a byte. Every packet can be read without the ones before it. The sequence number adds one per packet and wraps at 255, so the phone can put silence in the place of lost packets. A packet has up to 480 samples (30 ms), or as many as fit.

## New programs

1. The phone sends UPDATE with the size. The glasses answer with UPDATE_STATUS, state `0` and offset 0, or `2` when they cannot take it.
2. The phone writes packets to UPDATE: a `u32` offset and the bytes that belong there. It stays at most 12 KB ahead of the last offset that it was told.
3. The glasses write them next to the running program and send UPDATE_STATUS about every 4 KB. They ignore packets that do not continue what they have. After 3 seconds without a status the phone starts again from the last offset.
4. With the last byte the glasses check the program. They answer with state `1` and start it, or with `2` and keep the old one.

A new program has to receive HELLO from a paired phone once. If the glasses start again before that, they go back to the program before it. A disconnection stops an update.

## Connection

1. The phone connects, raises the MTU, subscribes to TX and SOUND, and sends HELLO.
2. The glasses answer with INFO and STATUS.
3. If the protocol versions differ, the app says which side needs an update and sends nothing else.
4. The phone sends TIME, DISPLAY, MICROPHONE, MOTION and MODE, then the content of the current mode.

When the link drops, the glasses return to the clock, keep counting time and advertise again. The phone reconnects on its own.

## Test vectors

`docs/protocol-vectors.txt` holds encoded messages and frame sequences, `docs/sound-vectors.txt` samples and their SOUND packets. The firmware and the app both run their tests against these files, so the two implementations cannot drift apart.
