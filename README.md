![Mac Chip Meter on an old Android phone](docs/hero.png)

# Mac Chip Meter

Give an old Android phone a second life as a live view into your Mac. Every CPU core gets its own small level meter on a map of the chip, next to memory, GPU load, disks, network speed, the busiest apps, temperature, power and fan speed. The light behind the glass grows stronger as your Mac works harder.

- **Runs over the USB cable.** No Wi-Fi, no account, no cloud. The data only travels between your Mac and the phone.
- **Made for slow phones.** A native app of 27 kB, typeface included, that draws straight to the screen. It was built on a phone with 512 MB of memory.
- **Real readings only.** macOS reports one load for the whole GPU, so the panel shows it over time instead of inventing numbers for each core.
- **Dims with the room.** The phone follows the brightness of your Mac's display, so it adapts to the light even without a light sensor of its own.
- **Yours to arrange.** Turn parts on and off in one file; the phone follows within a second or two.

![The panel updating live](docs/panel.gif)

The pictures on this page show sample data.

## What you need

- A Mac with Apple silicon
- A phone with Android 8.0 or newer and a USB data cable
- Node.js 18 or newer, `adb`, a JDK (11 or newer) and the Android SDK

With [Homebrew](https://brew.sh):

```sh
xcode-select --install
brew install node openjdk@17 android-platform-tools android-commandlinetools
sdkmanager "build-tools;34.0.0" "platforms;android-34"
```

## Install

1. On the phone, open **Settings > About phone** and tap **Build number** seven times. Then turn on **USB debugging** in **Developer options**.
2. Connect the phone to the Mac and accept the prompt on its screen.
3. Run the installer from this folder:

```sh
./install.sh
```

It builds everything from source, installs the app and starts the agent each time you log in. Add `--home` to make the panel the phone's home screen, so it appears as soon as the phone starts.

To remove it, run `./uninstall.sh`.

## Choose what you see

The installer creates `config.json`. Edit it at any time.

| Option | Values | Shows |
|---|---|---|
| `gpu` | `hidden`, `number`, `strip`, `large` | GPU load as a number, or also over the last minute |
| `cpuHistory` | `true`, `false` | CPU load over the last minute |
| `apps` | `true`, `false` | Busiest apps and how many cores they use. Next to the disk activity there is room for the busiest one only, in the top line |
| `disks` | `hidden`, `list`, `dots`, `activity` | Free space on your disks and how busy they are |
| `diskLimit` | `1`, `2`, `3` | How many disks to show: the startup disk first, then the largest external volumes |
| `temperature` | `true`, `false` | The hottest spot on the chip |
| `power` | `true`, `false` | Power of the whole Mac as its own sensor reports it, without the losses of the power supply |
| `fans` | `true`, `false` | Average fan speed |
| `network` | `true`, `false` | Download and upload speed |
| `memoryPressure` | `true`, `false` | A warning when macOS runs short of memory, in place of the fan speed |
| `brightness` | `display`, `phone` | The screen of the phone follows the display of the Mac, or keeps the setting of the phone |

| `"gpu": "hidden"` | `"gpu": "number"` |
|---|---|
| ![GPU hidden](docs/gpu-hidden.png) | ![GPU as a number](docs/gpu-number.png) |

| `"gpu": "strip"` | `"gpu": "large"` |
|---|---|
| ![GPU as a strip](docs/gpu-strip.png) | ![GPU as a chart](docs/gpu-large.png) |

### Disks

The `activity` style shows free space and a curve of the last minute: reads rise in blue, writes fall in gold. Every disk has its own scale, so slow drives stay readable. It takes the place of the list of apps.

| `"disks": "activity", "diskLimit": 1` | `"disks": "activity", "diskLimit": 2` |
|---|---|
| ![Activity of one disk](docs/disks-activity.png) | ![Activity of two disks](docs/disks-activity-two.png) |
| One disk gets large numbers, which suits small phones. | More disks fit on bigger screens. |

Two more styles leave room for the apps:

| `"disks": "list"` | `"disks": "dots"` |
|---|---|
| ![Disks as a list](docs/disks-list.png) | ![Disks as dots](docs/disks-dots.png) |
| Free space at a glance, above the busiest apps if there is room. | Every disk is a field of dots that fills up with its data and brightens while the disk works. |

Disks are hidden until you turn them on. The pictures of these two styles use a `diskLimit` of 2. When a disk is more than 90% full, its free space turns gold. With three disks and the GPU on, `activity` has no room for the curves and shows free space only.

Volumes in the same APFS container share their free space, so do not add their numbers up.

### Brightness

Many old phones have no light sensor. A MacBook, an iMac or a Studio Display has one, and macOS adjusts the display to the light in the room. The phone next to it follows: it changes smoothly, and dims to its lowest level when the display goes to sleep.

Turn on **Automatically adjust brightness** in **System Settings > Displays** on the Mac. If macOS cannot read the brightness of your display, as with many external monitors, the phone keeps its own setting.

### The USB question

Some phones ask what to use USB for each time the cable is connected. The panel needs none of the choices, so it hides the question and returns to the front by itself. `install.sh` allows the app to draw over other apps for this; without that permission, the question shows for a moment.

### Banana Labs Connected

An optional extra: a short tone of our own that the phone plays when the cable is connected. It is not part of the app, which stays as small as it can be. [Download it](sound/banana-labs-connected.m4a) to listen, or add it to the phone:

```sh
./install.sh --sound
```

This also turns off the charging sound of Android, so the two do not play over each other. The volume follows the notifications of the phone. To go back:

```sh
adb shell rm /sdcard/Android/data/com.bananalabs.macchipmeter/files/connected.m4a
adb shell settings put global charging_sounds_enabled 1
```

Any AAC file under that name works, so you can use a sound of your own.

### Chips

The map follows your chip. Ultra chips show both dies, and the number next to each kind of core counts the whole chip. Other chips show one die:

![A chip with a single die](docs/single-die.png)

## How it fits in 27 kB

- No libraries and no Gradle. One view draws everything, and the glass is calculated on the phone instead of being stored as pictures.
- The typeface is cut down from 54 kB to 8 kB. It keeps the exact shapes, but only for the characters and weights the panel draws; names in other alphabets use the font of the phone. [`android/tools/font.py`](android/tools/font.py) does the cutting.
- R8 removes unused code and shortens the names, and the package is compressed once more with Zopfli.
- The package has no resource table, and [`android/tools/Sign.java`](android/tools/Sign.java) signs it without the 6 kB of padding that the standard tool adds.

## How it works

| Part | Role |
|---|---|
| `agent/server.js` | Samples the Mac once a second and serves the result on `127.0.0.1:8765`. No dependencies, no root. |
| `agent/disks.js` | Reads free space every ten seconds and disk speeds every second. APFS volumes are measured separately; other formats show the speed of the whole drive. |
| `agent/network.js` | Reads the byte counters of the network interfaces. |
| `agent/sensors.c` | Reads temperature, fan speed, power and the brightness of the display. |
| `android/` | The phone app. `adb reverse` connects it to the agent through the cable and reconnects after unplugging. |

macOS has no public interface for the sensors, so `sensors.c` relies on private ones. They can change with a system update or be missing on some models. The panel then hides those values and everything else keeps working.

## Tested phones

| | Alcatel U3 (4034L) |
|---|---|
| System | Android 8.1 Go edition, 32-bit |
| Chip | MediaTek MT6580M, four Cortex-A7 cores at 1.3 GHz |
| Graphics | Mali-400 MP |
| Memory | 512 MB, of which Android can use 453 MB |
| Screen | 4 inches, 800 × 480 |
| Connection | USB 2.0 |
| Result | Runs smoothly: a typical frame takes about 25 ms to draw, and the animation allows 50 ms |

If the panel runs on this phone, most phones with Android 8.0 or newer should have power to spare. The layout adapts to wider screens, but we have not tried one yet.

On the Mac side, it was tested with an M5 Ultra. The single-die layout has only been checked with sample data so far.

### Add your phone

We would love to grow this list. If you try another phone or Mac, [open an issue](https://github.com/getbananalabs/mac-chip-meter/issues/new) or send a pull request with:

- the phone model, Android version and screen resolution
- your Mac's chip
- what worked, what did not, and a photo if you have one

Reports of problems help just as much as success stories.

## Speed up the phone

Preinstalled apps can take most of the memory on an old phone. If the phone is only a panel now, turn off what you do not need. For example:

```sh
adb shell pm disable-user --user 0 com.google.android.youtube
adb shell pm enable com.google.android.youtube   # turns it back on
```

Look packages up in the [Universal Android Debloater list](https://github.com/Universal-Debloater-Alliance/universal-android-debloater-next-generation) first, because disabling a system package can stop the phone from starting.

### Messages about Google Play services

With Google Play services turned off, apps that rely on them keep asking you to turn them back on. On our phone these were the Gboard keyboard, once an hour, and the Phone app. If nobody types on the phone or calls from it, turn both off, along with the banners that drop down over the panel:

```sh
adb shell pm disable-user --user 0 com.google.android.inputmethod.latin
adb shell pm disable-user --user 0 com.google.android.dialer
adb shell settings put global heads_up_notifications_enabled 0
```

The phone then has no on-screen keyboard and cannot make calls, not even emergency calls. If it is locked with a password, remove the lock first. To go back:

```sh
adb shell pm enable com.google.android.inputmethod.latin
adb shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
adb shell pm enable com.google.android.dialer
adb shell settings put global heads_up_notifications_enabled 1
```

## License

[MIT](LICENSE). The Geist typeface is licensed under the [SIL Open Font License 1.1](android/tools/Geist-OFL.txt). The sound Banana Labs Connected has [its own license](sound/LICENSE.txt): it may be shared as part of Mac Chip Meter, but not used elsewhere.

Mac is a trademark of Apple Inc. This project is not affiliated with Apple.
