# NFC Alarm Clock

Customizable and feature-rich alarm clock app that allows you to:

* Customize the colors of your alarms
* Customize what is shown in the alarm screen
* Swipe to copy/delete an alarm
* Play your own music to wake up
* Use an NFC tag/card to dismiss an alarm
* Gradually increase the volume when an alarm goes off
* Restrict the volume when an alarm goes off
* Use text-to-speech to say the time and/or the name of the alarm when it goes off
* Dismiss the alarm early so that you don't have to wait for it to go off
* Set reminders for an alarm
* See (simple) statistics on your alarm usage
* See a log of Google Home runs and tests, with the exact errors
* See how each permission in the app is used
* Hide the day of the next alarm in the widget
* Control Google Home devices before an alarm (Google Play build)

[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png"
    alt="Get it on F-Droid"
    height="80">](https://f-droid.org/packages/com.nfcalarmclock/)
[<img src="https://play.google.com/intl/en_us/badges/images/generic/en-play-badge.png"
     alt="Get it on Google Play"
     height="80">](https://play.google.com/store/apps/details?id=com.nfcalarmclock)
[<img src="https://gitlab.com/IzzyOnDroid/repo/-/raw/master/assets/IzzyOnDroid.png"
    alt="Get it at IzzyOnDroid"
    height="80">](https://apt.izzysoft.de/packages/com.nfcalarmclock)

Or download the latest APK from the [Releases Section](https://github.com/gabeg805/NFC-Alarm-Clock/releases/latest).

# Google Home (Google Play build)

* Needs the [Google Home APIs SDK](https://developers.home.google.com/apis/android/sdk) (not in Git).
* Unzip its Maven repo into `app/libs/google-home/`. Without it, Google Home is hidden.
* Needs a Google Cloud OAuth client for `com.nfcalarmclock` + your signing SHA-1.
* Needs Android 10+ and Google Play services 26.43.32+.
* Adds the `INTERNET` permission to the Google Play build only.
* Per device: power, mode, temperature (°C/°F), fan speed.
* Two device lists per alarm: a set time before it, and when it goes off (not after a snooze).
* One notification per run: a line per device with what was done, or `Failed`. Tap → Logs.

# Logs

* Settings > Help > Logs. Google Home runs only: before/at alarm and **Test**.
* ✓/✗ per device, steps, exact error. Filter: All / Errors.
* Always on, last 200 runs (`files/google_home_runs.json`, device-protected storage).
* Tap to expand, long press to copy. **Share** as text, **Clear** (asks first; deletes for good).
* **Test** runs the actions now: all devices (Google Home dialog) or one device (device editor).
* Also in the default alarm (Settings > General). New alarms copy its devices.

# Design

* Dark only. Surfaces, darkest first: `black` (page), `gray_dark` (cards), `gray` (sheets, dialogs), `gray_light` (inputs, rows).
* One accent: the theme color (default `orange`).
* Corners: inputs 14dp, cards 20dp, sheets and dialogs 28dp, buttons pill.
* Tokens: `res/values/colors.xml`, `dimens.xml`, `styles.xml` (`Shape.*`).

# License

    Copyright (C) 2026  Gabriel Gonzalez

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.

