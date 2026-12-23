# Pocket HL2

Android control app for the Hermes Lite 2, with a receive-only Android Auto display. Written from scratch
in Java; inspired by Thetis but not a port of it. License: GPL-3.0-or-later (see COPYING).

## Install
Copy the APK to the phone, open it, and allow installs from that source. Android 8 or newer; Ethernet
tethering needs Android 11 or newer.

## Connect by cable
1. Plug the USB Ethernet adapter into the phone and cable it to the radio.
2. Settings > Hotspot and tethering > Ethernet tethering: on. (Only selectable while the adapter is plugged in.)
3. Power the radio on *after* step 2. It asks for an address at power-up and gives up after 15 seconds.
4. In the app, tap Find radio.

A direct cable has no DHCP server, and Android does not use an Ethernet link without an address. Ethernet
tethering makes the phone the DHCP server. If a phone lacks that option, put a small travel router in between.

## First transmit
Use a dummy load. Transmit is off until you switch it on in Setup > Transmit. Start at low power with Tune.

## Android Auto
1. The adapter uses the USB port, so use *wireless* Android Auto. An adapter with USB-C power input keeps the phone charged.
2. Android Auto settings: tap Version ten times, then menu > Developer settings > Unknown sources: on.
3. Open Pocket HL2 on the phone once and connect, then pick it on the car display.

| Car control | Does |
|---|---|
| Play / pause | Unmute / mute, and connect if needed |
| Next / previous | Seek to the next signal |
| Minus / plus | Step the frequency |
| NR | Noise reduction on / off |
| Saved, Bands | Tune from a list |
| Voice | "Play 40 meters on Pocket HL2", "Play 14.285 on Pocket HL2" |

**Microphone.** Setup > In the car lets you choose the phone's microphone or the car's. The car's is reached over
Bluetooth hands-free (Android 12 or newer), so the car must also be paired for calls. The link takes a second or two to open:
press the talk switch, wait for the beep, then speak. "Test microphone" records four seconds and plays them back
without transmitting. Android Auto's own microphone interface is limited to Car App Library apps, which cannot be sideloaded.

There is no transmit control in the car. The phone locks too, until someone holds the unlock bar for 3 seconds.

## Transmit safeguards
US ham band limits including the 2026 60 m rules (not license-class sub-bands), time-out timer, high-SWR cut-off,
PA off and relay locked in receive whenever transmitting is not allowed, transmit dropped on a phone call, on leaving
the app, on losing the radio, and on connecting to a car. The HL2's own watchdog stops it if the phone disappears.

## Not included
PureSignal, second receiver, diversity, audio routing to other apps (for FT8 and similar), CAT/TCI/MIDI, recording,
screen-reader support.

## Changes in 1.1
- Fixed choppy audio: the demo's signal generator used a whole processor core, and the audio reserve was too small for Android Auto.
- The reserve is larger in the car and grows by itself. Radio connection shows an "audio gaps" count.
- Added the choice of phone or car microphone, and a microphone test.

## Build
Open this folder in Android Studio, or run `tools/build.sh` (see its header). The Gradle files have not been tested.
`tools/debug.keystore` signs your builds so updates install over each other. It is for personal use, not for publishing.

## Tests
`tests/CoreTest` (signal processing, protocol, transmit safety), `tests/SeekTest`, `tests/AudioTest` (dropouts), and `tests/UiTest` (the real screen
code on a desktop) run against `core/Sim`, a simulated Hermes Lite 2. They run on a desktop JDK; `UiTest` also expects
Roboto fonts at the path in `tests/shim`.

## Source layout
`core/` radio engine, no Android dependencies · `ui/` screen · `app.pockethl2` Android service, audio, networking, car.

## References
Hermes-Lite2 wiki and gateware (softerhardware/Hermes-Lite2), piHPSDR (dl1ycf), WDSP (TAPR/OpenHPSDR-wdsp).
