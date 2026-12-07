# Changelog

## [v12.7.11] : 2026-12-07

- Added: Google Home actions when the alarm goes off (not after a snooze), besides before it.
- Added: Logs (Settings > Help > Logs): every Google Home run and Test, ✓/✗ per device, steps, exact error. Last 200 runs. Share, Clear.
- Changed: Google Home result notification: one line per device (what was done, or Failed). Tap → Logs.

## [v12.7.9] : 2026-12-04

- Added: Google Home actions before an alarm (Google Play build): power, mode, temperature (°C/°F), fan speed, Test.
- Added: widget option to hide the day of the next alarm.
- Changed: new dark design: true black, soft cards, one accent color.
- Changed: output names are `NFC-Alarm-Clock-<version>-phone-<buildType>.apk` / `.aab`.
- Changed: alarm database schema 52 (migrates on first start).
- Fixed: an AC that is already on no longer stops the other Google Home actions.
- Fixed: black button text in the Google Home dialogs.
