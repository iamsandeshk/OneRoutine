# OneRoutine

Easy phone automation for Android, with a One UI 9 look. Pick when something should happen (**If**), what your phone
does (**Then**), and OneRoutine puts your settings back when it ends. No account, no server.

## What it can do

| If | |
|---|---|
| Time | Set time, time period, days of the week, during a calendar event |
| Place | At a place, on a named Wi-Fi network, NFC tag tapped |
| Battery | Below or above a level, charging, wireless charging, power saving |
| Connections | A chosen Bluetooth device, Bluetooth on, headphones, Wi-Fi, mobile data, internet, roaming, airplane mode |
| Phone | Screen on, unlocked, face down, dark mode, sound mode, low storage, restarted |
| Apps and calls | App open, notification from an app, music playing, ringing or on a call |

| Then | |
|---|---|
| Sound | Do Not Disturb, sound mode, media, ringtone, notification and alarm volume |
| Display | Brightness, adaptive brightness, auto-rotate, screen timeout, keep screen on |
| Apps | Open an app, run an app shortcut, open a web page, navigate, control music |
| Reminders | Reminder, task list, read aloud, vibrate, start a timer |
| Phone | Flashlight, ask to change Wi-Fi/mobile data or Bluetooth |
| Advanced (ADB) | Power saving, night light, greyscale |

Conditions can be combined with *all* or *any*, and most can be reversed ("not charging"). Routines can also have closing
actions, a once-a-day limit and a waiting time, and can be started from the app, a widget, the quick panel or a Home screen shortcut. View them as a list or a grid, and search by name, condition or action.

**Rules** are for apps: pick one or more, and the settings to use while any of them is open. Your own settings come back when you
open something else. A rule can also have a daily time limit, after which the app is closed for the rest of the day.

Leaving a routine or rule without saving keeps it as a draft for 48 hours.

## Limits set by Android

- Rules need "Usage access" to see which app is open, and notice a change within about two seconds. Daily limits need "Appear on top"
  to close an app. Without it you get a notification.
- Apps can't switch Wi-Fi, mobile data or Bluetooth. OneRoutine opens the system panel instead.
- Opening apps in the background needs "Appear on top". Without it you get a notification to tap.
- Wi-Fi names and places need location access all the time.
- An ongoing notification shows while routines are on. Android needs it to let OneRoutine watch for conditions.
- Advanced actions need `adb shell pm grant app.oneroutine android.permission.WRITE_SECURE_SETTINGS`, and may do nothing on some phones.

## Build

Needs JDK 25 and Android SDK 37. The One UI components come from [sesl-androidx](https://github.com/tribalfs/sesl-androidx)
and [sesl-material-components-android](https://github.com/tribalfs/sesl-material-components-android) on GitHub Packages, which needs a
[token](https://github.com/settings/tokens/new) with `read:packages`. Put it in `~/.gradle/gradle.properties`, never in this repository:

```properties
ghUsername=your-github-name
ghAccessToken=your-token
```

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
```

Every pull request also builds an APK, attached to the workflow run as `OneRoutine-debug`.

## Code

- `core` decides what runs and what gets put back. Plain Kotlin with no Android, covered by `CoreTest`.
- `device` reads and changes the phone. `Hub` is the only way in; `Monitor` watches for changes.
- `ui` is the screens, built from SESL widgets. The bottom tab is SESL 9's floating main tab.
- Text uses Samsung's system font (One UI Sans) on Samsung phones. It isn't licensed for bundling, so other phones use their own system font.

Some icons are from [Lucide](https://lucide.dev) under the ISC licence, included in the app at `assets/licenses/lucide.txt`.
