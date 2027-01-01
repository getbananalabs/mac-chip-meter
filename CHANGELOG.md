# Changelog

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
