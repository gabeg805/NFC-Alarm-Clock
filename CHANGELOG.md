# Changelog

## [v12.7.14] : 2026-12-08

- Added: What's new popup lists 12.7.9 to 12.7.13 (English only).

## [v12.7.13] : 2026-12-08

- Fixed: Sinric Pro trigger now runs after a reboot, before the first unlock.
- Changed: Sinric Pro texts say the switch is on for 10 seconds, then off.

## [v12.7.12] : 2026-12-08

- Added: Sinric Pro trigger: pulses one Sinric Pro switch (On → 10 s → Off) X minutes before an alarm. Use it to start a Google Home automation.
- Added: Settings > Sinric Pro: App Key, App Secret, Device ID, Test.
- Changed: Logs show Sinric Pro runs and Tests.
- Changed: settings export leaves out the App Secret; re-enter it after an import.
- Changed: alarm database schema 53 (migrates on first start; Sinric off, minutes kept).
- Changed: the app now uses the Internet permission (needed for Sinric Pro).
- Removed: Google Home actions (Google's Home APIs fail while the phone is locked).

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
