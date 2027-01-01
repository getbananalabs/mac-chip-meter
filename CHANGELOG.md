# Changelog

## 1.6.1

- The app is 27 kB instead of 33 kB, with the same look and speed

## 1.6.0

- The app is 33 kB instead of 124 kB, with the same look and speed
- Banana Labs Connected is now an optional extra outside the app. `./install.sh --sound` adds it to the phone. The `sound` option of `config.json` is gone
- Names in alphabets that the built-in typeface does not cover use the font of the phone

To update, pull the latest version and run `./install.sh` again, with `--sound` to keep the tone. You can delete `"sound"` from your `config.json`.

## 1.5.0

- Banana Labs Connected: the phone plays our own tone when the cable is connected. `"sound": false` in `config.json` turns it off, and a sound of your own still takes its place
- `install.sh` turns off the charging sound of Android, so the two do not play over each other
- The sound for a connected cable always plays to its end

To update, pull the latest version and run `./install.sh` again. Your `config.json` stays as it is.

## 1.4.0

- The panel can play a sound of your own when the cable is connected. The README shows how to add it

To update, pull the latest version and run `./install.sh` again. Your `config.json` stays as it is.

## 1.3.0

- The phone follows the brightness of the Mac's display, so it adapts to the light in the room without a light sensor of its own. It dims to its lowest level when the display goes to sleep. Set `"brightness": "phone"` in `config.json` to keep the setting of the phone
- Some phones ask about the USB mode each time the cable is connected. The panel hides that question and stays in front

To update, pull the latest version and run `./install.sh` again. Your `config.json` stays as it is.

## 1.2.0

- New look: glass cards with light behind them that grows stronger with the load
- The readings moved to one line at the top, which leaves more room for the cores and the disks. The chip name and the time are gone
- Power of the whole Mac, network speed and the busiest app in the top line. `power` and `network` in `config.json` turn the first two off
- `"gpu": "number"` shows the GPU load without its history
- Memory pressure appears only when memory is running short
- Larger labels, and the number of cores next to their kind

To update, pull the latest version and run `./install.sh` again. Your `config.json` stays as it is.

## 1.1.0

- Free space and speed of the startup disk and external volumes, in three styles: `activity`, `list` and `dots`. Set `disks` in `config.json` to turn them on
- `diskLimit` chooses how many disks to show, from one to three

To update, pull the latest version and run `./install.sh` again. Your `config.json` stays as it is.

## 1.0.1

- First public version: load of every CPU core, GPU, memory, busiest apps, temperature and fan speed on an Android phone over USB
