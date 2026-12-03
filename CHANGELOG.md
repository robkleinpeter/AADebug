# Changelog

What changed in each AA Debug release. Every release is built and signed by GitHub Actions
from this repository (see [Check the download](README.md#check-the-download)). The app has no
internet access in any version.

## 0.3.3

**Easier to use while driving**
- While a recording is running, the home-screen widget shows two buttons in place of the weekly
  counts: a small **Stop** on the left and a wide **Mark audio cut** filling the rest of the
  row. The counts come back when the recording ends. The app's main screen uses the same
  layout.
- Buttons are taller and make it obvious that a tap registered:
  - they turn clearly brighter and shrink slightly while pressed;
  - once the mark is saved, the button turns green and reads "✓ Audio cut marked" for a couple
    of seconds;
  - the phone gives two short buzzes for a mark and one long buzz for Stop. This follows your
    phone's vibration settings, so silent mode and Do Not Disturb mute it.
  - There's deliberately no sound: it would play through the car speakers over Android Auto.
- The notification's Audio cut button now confirms in the notification text, with a running
  count.

**Event log**
- New **Event log** on every recording: every event in order, in plain English, with a
  timestamp and a colored category tag. The car's Wi-Fi beacons are decoded element by element,
  and a missing security element is flagged in red.
- The once-a-second link samples taken while Android Auto runs are grouped into 30-second lines.
  Routine events (check-ins, network notices, scans) can be hidden with one checkbox.
- It's the raw recording made readable, not a report. It looks deliberately different from the
  printed trip report so the two aren't confused.
- **Share** sends it as a single HTML file (no scripts) that opens in any browser. It replaces
  the old "Full timeline and beacon snapshots" section at the bottom of a recording.

## 0.3.2

- Same app as 0.3.1. First release built after the repository went public, so it carries a
  GitHub build attestation you can check with `gh attestation verify`.

## 0.3.1

- Fixed the release build, which failed while the repository was still private: GitHub doesn't
  allow attestations on private repositories.

## 0.3.0

- First public release: recording of the car's Wi-Fi beacons, the phone's Wi-Fi join and
  Bluetooth; the bad-state alert; trip reports and the case summary; the home-screen widget.
  Signed by GitHub Actions, with no internet permission.
