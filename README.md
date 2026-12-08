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
* See a log of Sinric Pro triggers and tests, with the exact errors
* See how each permission in the app is used
* Hide the day of the next alarm in the widget
* Trigger a Sinric Pro switch before an alarm, to run a Google Home automation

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

# Sinric Pro trigger

A set time before an alarm, the app turns your Sinric Pro switch on for 10 seconds, then off. Google Home sees it and runs your automation. Works with the phone locked, also after a reboot before the first unlock.

1. [Sinric Pro](https://sinric.pro) (free: 3 devices): add a device, type **Switch**.
2. Google Home app: **+ › Works with Google Home › Sinric Pro**, sign in.
3. Google Home › **Automations**: starter "*switch* turns on" → your actions.
4. App: **Settings › General › Sinric Pro**: App Key, App Secret, Device ID (portal › Credentials / Devices). **Test**.
5. Alarm › **Sinric Pro**: on + minutes before.

* The app acts as the switch (signed WebSocket event). It checks the keys on each run: wrong App Key, Device ID or App Secret → clear error.
* Already on → turned off first, so Google sees it turn on.
* Fails → notification. Tap → Logs. Works → silent.
* App Secret: never shown, logged or exported. Backup is off.
* Needs the `INTERNET` permission (both builds). Only used for this.
* After updating: every alarm starts with Sinric Pro **off**; the minutes are kept.

# Logs

* Settings > Help > Logs. Sinric Pro triggers: before the alarm and **Test**.
* ✓/✗, steps, exact error. Filter: All / Errors.
* Always on, last 200 runs (`files/sinric_runs.json`, device-protected storage).
* Tap to expand, long press to copy. **Share** as text, **Clear** (asks first; deletes for good).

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

