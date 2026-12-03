# AA Debug

**Find out why wireless Android Auto won't connect in your car.**

AA Debug is a small Android app that records what your car's Wi-Fi and Bluetooth do every
time you start the car, flags the moment something goes wrong, and turns each drive into a
one-page report you can print or send to a dealer or manufacturer.

It was built to chase down a real fault in a 2025 GMC Sierra, where the car's Wi-Fi sometimes
comes up without its security information and the phone refuses to join. **[Read what it
found →](docs/findings.md)**

![Build](https://github.com/robkleinpeter/AADebug/actions/workflows/build.yml/badge.svg)

<p>
  <img src="docs/screenshots/main.png" width="380" alt="Main screen with five recordings (SIMULATED data)">
  &nbsp;
  <img src="docs/screenshots/recording-failed.png" width="380" alt="A failed start: the car's 5 GHz Wi-Fi had no security element until the head unit restarted (SIMULATED data)">
</p>

*All screenshots use SIMULATED recordings. [More below](#screenshots).*

## No internet access

**AA Debug has no internet permission at all.** Android won't let it open any network
connection, so nothing is ever uploaded, tracked or sent anywhere. Recordings stay on your
phone. The only way one leaves is when **you** tap Share or Print, which hands the file to an
app you pick (email, Drive, a printer).

This is checked on every build: the GitHub build fails if the app ever asks for internet
access. You can confirm it yourself on the phone under Settings > Apps > AA Debug >
Permissions.

## Is this for you?

It's for you if:
- your phone connects to the car over Bluetooth, but wireless Android Auto doesn't start, or
  only starts sometimes;
- restarting the car or its infotainment sometimes fixes it;
- you want proof of what's happening, not guesses.

It needs Android 13 or newer. It's been used with a Samsung Galaxy phone; other Android
phones should work the same way.

## What it does

- **Starts by itself** when your phone connects to the car's Bluetooth, and stops a minute
  after the car turns off. A notification shows while it records.
- **Watches the car's Wi-Fi**: every few seconds it reads exactly what the car's Wi-Fi network
  advertises (including its security settings) and logs it whenever it changes.
- **Follows your phone**: when it joins the car's Wi-Fi, when Android Auto takes over audio,
  Bluetooth changes, and signal strength and traffic while Android Auto runs.
- **Alerts you** when the car's Wi-Fi comes up in the broken "WEP / no security" state, so you
  know to restart the infotainment right away.
- **Mark it as it happens**: *Android Auto failed* or *Audio cut* from the notification, and
  *Stop* / *Mark audio cut* on the widget and the app's main screen while recording. Each tap
  turns the button green and vibrates (if your phone's vibration is on), so you know it
  registered without looking twice.
- **Reports**: each drive becomes a one-page trip report with a timeline, what the car's Wi-Fi
  advertised and why it matters. A case summary covers all your drives. Personal details
  (network names, addresses, VIN, times of day) are hidden by default.
- **Event log**: every event of a recording, in order, in plain English, with each Wi-Fi
  beacon decoded element by element. It's the raw data made readable (not a report), and you
  can share it as a single HTML file that opens in any browser.
- **Home-screen widget** with your last drive and the week's totals. Light and dark mode follow
  your phone.

## What it can and can't tell you

**It names these automatically** (alert, verdict or a red label):
- the car's 5 GHz Wi-Fi advertising broken or missing security: no security element ("WEP"),
  open, old WPA, or a malformed element;
- the phone never joining the car's Wi-Fi;
- the phone joining the car's Wi-Fi but Android Auto never taking over, which points past Wi-Fi
  at Android Auto or the head unit's software;
- Android Auto connecting only after a restart, or after the fault cleared on its own.

**It records these, but leaves the reading to you** (they're in the timeline and the report):
- Wi-Fi join failures, step by step, such as a rejected password or a failed handshake;
- Bluetooth connects, drops and audio-profile changes at any point in a drive;
- the car's Wi-Fi changing channel or band, or disappearing mid-drive;
- signal strength, link speed and traffic every second while Android Auto runs, lined up with
  your *Audio cut* marks;
- phone-side settings that interfere: scan throttling, battery saver, doze.

**It can't see:**
- **Inside Android Auto.** Once the phone is on the car's Wi-Fi, Android Auto's own connection
  is invisible to other apps. A crash or protocol failure shows only as "joined, but no Android
  Auto".
- **Inside the head unit.** Only what it broadcasts over Wi-Fi and Bluetooth.
- **Wired Android Auto**, and the **6 GHz** Wi-Fi band.

In practice it splits a problem into "the car's Wi-Fi", "the phone joining", "Bluetooth" or
"Android Auto itself", which tells you who needs to fix it.

## Screenshots

<p>
  <img src="docs/screenshots/main-dark.png" width="380" alt="Main screen in dark mode (SIMULATED data)">
  &nbsp;
  <img src="docs/screenshots/widget.png" width="380" alt="Home-screen widget: last drive and the week's totals (SIMULATED data)">
</p>

A printed trip report (SIMULATED drive). Each drive gets one; a case summary covers them all:

<img src="docs/screenshots/report.png" width="780" alt="Printed trip report for a failed start (SIMULATED data)">

## Install

What changed in each version: [CHANGELOG.md](CHANGELOG.md).

1. On your phone, open the [latest release](https://github.com/robkleinpeter/AADebug/releases/latest)
   and download `AADebug-<version>.apk`.
2. Open the file. Android will ask you to allow installs from your browser or file manager:
   allow it for this install. Google Play Protect may warn about an app it hasn't scanned
   before; choose to install anyway (or check the download first, below).
3. Updates install over the top and keep your recordings.

AA Debug isn't on the Play Store.

### Check the download (optional)

Each release lists a SHA-256 checksum. Releases published since the repository went public also
carry a GitHub build attestation, proving the APK was built by this repository's GitHub Actions
from the published source:

```
gh attestation verify AADebug-<version>.apk --repo robkleinpeter/AADebug
```

## Set up (about 2 minutes)

Open the app and follow the **to do** list at the top:

1. **Permissions:** nearby devices (to see the car's Bluetooth), location set to *Allow all the
   time* (Android only shows Wi-Fi details to apps with location access; nothing leaves the
   phone), and notifications.
2. **Battery: Unrestricted**, so Android doesn't block the automatic start. On Samsung, also
   add AA Debug to *Never sleeping apps*.
3. **Car Bluetooth:** pick your car from your paired devices.
4. **Car Wi-Fi name:** pick the car's Wi-Fi network (connect Android Auto once, or type its
   exact name).
5. **Wi-Fi scan throttling off** (recommended): Settings > Developer options > *Wi-Fi scan
   throttling*. Android otherwise limits apps to 4 scans per 2 minutes, which hides short
   events. The app checks this for you.

Optional, under **Car & report details**:
- **Test condition:** if you're comparing a car setting (for example GM's *Quick Start-up*), name
  it and set ON or OFF to match the car. Every recording is labeled with it, and the case summary
  compares the two.
- Vehicle, head-unit software version and VIN for the reports. The VIN is hidden on reports
  unless you choose to show it.

## Using it

Just drive. Recording starts and stops on its own.

- If Android Auto doesn't start, tap **AA failed** on the notification, then restart the
  infotainment (see below). The recording keeps going and captures the recovery.
- If audio drops out, tap **Audio cut** on the notification or **Mark audio cut** on the widget
  right away.
- If you get the **"Car Wi-Fi is in the bad state"** alert, restart the infotainment.

Open a recording to see what happened, tap **Print / PDF** for the trip report, or open its
**Event log** to see every event. **Share all**
exports every recording as a zip, for example to send to someone helping you.

### Restarting the infotainment

| Car | How to restart the infotainment |
|---|---|
| Many GM vehicles (GMC, Chevrolet, Cadillac, Buick with Google built-in) | Hold the steering-wheel **End Call** button for about 10 seconds |
| Anything else | Turn the car fully off (open and close the driver's door so it really powers down), wait a minute, start it again |

Know the method for your car? Add it with a [car report](https://github.com/robkleinpeter/AADebug/issues/new?template=report-your-car.yml).

### Reading a result

| Shown as | Means |
|---|---|
| **Android Auto connected** | Worked normally. |
| **Android Auto failed at start; connected only after a head-unit restart** | Didn't connect until the car or infotainment was restarted. Counts as a failure. |
| **Android Auto connected after the car Wi-Fi recovered on its own** | The fault showed but cleared without a restart. |
| **Android Auto did not connect** | Never connected during the recording. |
| **WEP / no RSN** (red) | The car's 5 GHz Wi-Fi was advertising itself without its security information. Android won't join it. This is the car's fault, not the phone's. |
| **WPA2** (green) | The car's Wi-Fi looked normal. |
| **SIMULATED** | Generated test data, not a real drive. |

## Seen it in your car?

Please file a **[car report](https://github.com/robkleinpeter/AADebug/issues/new?template=report-your-car.yml)**, whether AA Debug
found the same fault or something different. Reports from many owners, with vehicle and
head-unit versions, are what get a manufacturer to act. Don't attach recordings or anything with
your network names, addresses or VIN; the report form asks only for what's needed.

## Build from source

You need JDK 17 and the Android SDK (platform 36). Then:

```
./gradlew testDebugUnitTest assembleDebug
```

The debug APK lands in `app/build/outputs/apk/debug/`. Tests run on simulated recordings
(`SimDrives`) on a normal JVM; no phone is needed. Trip reports from the tests are saved to
`app/build/report-preview/` so you can open them in a browser.

Releases are built and signed only by GitHub Actions (`.github/workflows/build.yml`): pushing
a tag `vX.Y.Z` that matches `versionName` builds, checks, signs and publishes it.

How it works, briefly:
- `RecorderService`: the foreground service that records (scans, Bluetooth, Wi-Fi state).
- `BeaconParser`: decodes the Wi-Fi beacon's security (RSN/WPA) elements and labels them.
- `Summarizer`: turns a recording into the outcome and wording shown everywhere.
- `Report`: builds the printable trip report and case summary (HTML, printed through Android).

Recordings are JSON Lines, one event per line, in the app's own storage
(`Android/data/com.aadebug.recorder/files/sessions/`).

## Disclaimer

AA Debug is an independent project. It isn't affiliated with, endorsed by or connected to
Google, General Motors, Samsung or any car maker. Android Auto is a trademark of Google LLC;
other names are trademarks of their owners. Use it at your own risk; it only observes, it
doesn't change anything in your car or phone settings.

## License

[MIT](LICENSE)
