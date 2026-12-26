# momotune — e-paper tuning for the momoBOOK

[繁體中文](README.md)

An Android app and an adb script for the 7-inch **colour** momoBOOK e-reader (ME0701-C-N, RK3566, Android 11). The firmware already has per-app e-paper settings but no way to reach them; momotune exposes them and adds a few extras. The app interface and most of the documentation are in Traditional Chinese.

This is an unofficial project, not affiliated with momo or Moaan. Modding your reader may void the warranty or brick it. Use at your own risk.

## Do I need root?

It depends on the feature:

| Feature | Requirement |
|---|---|
| Per-app refresh mode (GC16 "clear" / DU "quick"), DPI, full-refresh interval | None |
| Per-app presets for refresh settings (0.6.0, experimental) | None |
| Device-wide monochrome mode (0.6.0, experimental) | None |
| One-off full refresh | None |
| Wi-Fi book transfer, manual library due-date reminders (0.6.0) | None |
| Health page, settings export/import (0.6.0) | None; root-only items are shown as unknown or skipped |
| Global refresh mode, automatic front light | One-time adb grant of `WRITE_SECURE_SETTINGS`; automatic light also needs a reboot |
| Side panel and automatic full refresh after app switch or wake (0.6.0, experimental) | Accessibility service |
| System-wide colour contrast, faster page turns, volume-key page turning | Root |
| Screen-off gestures (experimental, unreliable) | Root |
| Standby dashboard or book cover, reading log | Root and the script in [`ha/`](ha/README.md); Home Assistant is optional from 0.6.0 |
| Home Assistant card, alerts and messages | Root, the `ha/` script and Home Assistant. Not a safety alarm: nothing updates while the reader is asleep |

"None" means the feature ran as a non-root user **on a reader that had already been modded**. It has not been tested on an untouched stock reader. Several independent modding guides report that stock firmware blocks APK installation, including `adb install` ([example](https://github.com/bjo4/momobook-open-system-skill/blob/main/skills/momobook-open-system/references/services-jar-patch.md)), so the app may not install there.

## Tested devices

| Device | Firmware | Status |
|---|---|---|
| Colour ME0701-C-N | V05 | Features up to 0.5.2 tested on one rooted unit |
| Colour | V06 | Not tested by this project. [YCH81/momobook-autokit](https://github.com/YCH81/momobook-autokit/blob/main/AI-RUNBOOK.md) documents a run with momotune 0.5.2 on a rooted unit, using faster page turns, contrast 80, automatic light and the standby cover |
| Monochrome ME0701-B-N | any | Not tested |

## Install

```sh
adb install -r momotune-*.apk
# optional: global refresh mode and automatic light
adb shell pm grant tw.momotune android.permission.WRITE_SECURE_SETTINGS
```

Or use the script without installing anything:

```sh
adb push momotune.sh /data/local/tmp/
adb shell sh /data/local/tmp/momotune.sh help
adb shell sh /data/local/tmp/momotune.sh app org.koreader.launcher ghost 10
adb shell sh /data/local/tmp/momotune.sh reset
```

An app must have been opened at least once before it has a settings row. `ghost N` counts panel updates, not pages, so a full refresh usually comes before the Nth page.

Build from source with JDK 17 and Android SDK 35: `cd android && ./gradlew assembleDebug`. Desktop tests: `bash tests/run.sh`.

## Network use

The app has no ads, analytics or updater and does not connect out on its own. Wi-Fi transfer starts a local web server on port 8080 when you turn it on and stops after 30 idle minutes. It uses plain HTTP with a six-digit code, so use it only on a network you trust. The optional `ha/` root script connects to the Home Assistant server you configure and, for standby covers stored as URLs, to the bookstore's image server.

## Findings that may help other Moaan / RK3566 e-readers

Measured on one colour unit running V05. Details, in Chinese, are in [docs/FINDINGS.md](docs/FINDINGS.md).

- The colour hardware composer overrides `sys.eink.mode`. Only GC16 (7) and DU (14) were reachable for normal updates.
- Mode 21 is Rockchip's `EPD_FORCE_FULL`, a forced full refresh using GC16. It is not a colour waveform.
- `persist.vendor.fullmode_cnt = 0` turns automatic full refresh off.
- `persist.sys.mogu.refresh_type = 4` stops the panel from updating. Do not use it. Never write `pmic_vcom`.
- From reading the code (not checked on the panel): the per-app contrast and bleach columns are never applied, and the stock "清晰模式" option in the refresh-mode dialog writes `refresh_type = 4`, so avoid it.
- Per-app DPI is held in memory and lost on reboot. The 0.6.0 app reapplies it; the script does not.
- Raising the minimum clocks to 1104 MHz (CPU) and 600 MHz (GPU), both still at the lowest voltage step, cut touch-to-refresh time in KOReader from 383 ms to 263 ms. The battery cost has not been measured.
- Two enabled HOME apps can put `system_server` into a restart loop.

## Using it with moobook-888-launcher

[moobook-888-launcher](https://github.com/tbdavid2019/moobook-888-launcher) has overlapping features. Both can be installed, but enable the standby image, volume-key page turning, faster page turns, gestures and Wi-Fi transfer in only one of them: they share the same files, key map or port.

## Uninstall

Use "restore" in the app first. Uninstalling the app does not undo its settings or remove its scripts in `/data/adb/service.d/`.

## License

Apache-2.0
