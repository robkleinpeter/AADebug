# What AA Debug found: a 2025 GMC Sierra and wireless Android Auto

This is the case that AA Debug was built to investigate. It's written up here so other owners
can compare their own car, and so there's one public explanation to point GM (or anyone else)
at. It's ongoing: the numbers below are updated as testing continues.

> **About the data.** Only conclusions and totals appear here. The owner's recordings,
> reports, dates, times, network names and addresses are not published. Screenshots and
> examples elsewhere in this repo use **SIMULATED** data.

*Last updated: December 3, 2026.*

## The short version

**Car:** 2025 GMC Sierra 1500 (Google built-in infotainment). **Phone:** Samsung Galaxy S25+.

- Bluetooth always connects. Wireless Android Auto often doesn't.
- With the truck's **Quick Start-up** setting ON, Android Auto failed more than half the time.
  With it OFF, it mostly worked. A second phone behaved the same, and the phone works in other
  cars.
- **Workaround:** restart the infotainment (on this truck, hold the steering-wheel **End Call**
  button). Android Auto connects right after it comes back.

**What's going wrong:** wireless Android Auto works by having the phone join a private Wi-Fi
network that the car creates. On a failed start, the truck's 5 GHz network comes up **missing
its security information**. The phone reads that as an old "WEP" network, which Android no
longer supports, so it never even tries to connect. Restarting the head unit brings the
network back as normal WPA2, and Android Auto connects within seconds.

Every failure logged so far has looked exactly like this. As far as the evidence goes, this is
a fault in the car's infotainment software, not the phone.

## GM's bulletin on this problem

GM has acknowledged the symptom in a dealer bulletin: Preliminary Information **PIT6545A**,
"Wireless Phone Projection Intermittently Fails to Connect" (September 2026). Thanks to
Reddit user u/TheDadJokeKing for sharing it.

- **Covers:** 2022–2026 Sierra and Silverado 1500; 2024–2026 Sierra and Silverado 2500/3500
  HD; 2022–2024 Tahoe, Suburban, Yukon and Yukon XL; 2022–2025 Hummer EV; 2024–2025 Corvette.
  North America, option code IOK.
- **Symptom it describes:** the phone pairs and connects over Bluetooth, but wireless
  Android Auto or Apple CarPlay intermittently fails to connect and can't be connected manually.
- **What it says:** the cause is a software anomaly. An ignition key cycle recovers the
  connection, and no parts should be replaced. Engineering is still investigating the root
  cause, and a full service bulletin is to follow.

**How it fits these findings:** the symptom and the recovery are the same as in this case.
The bulletin doesn't name a cause, and the recordings here show one: on a failed start, the
car's 5 GHz network is missing its security (RSN) element. A phone won't join a network that
looks like WEP, iPhones included, which fits the bulletin covering CarPlay as well as Android
Auto.

If you take your vehicle to a dealer for this, mention the bulletin by number.

## Does your car do this?

Install AA Debug (see the [README](../README.md)) and let it record a few starts. When
Android Auto fails, the recording will show the car's 5 GHz Wi-Fi as **"WEP / no RSN"**, and the
app alerts you while it's happening. Without the app, a Wi-Fi scanner app on the phone will
show the car's 5 GHz network as **WEP** while the 2.4 GHz one still shows WPA2.

## The evidence

![The car's 5 GHz beacon on a good start and on a failed start: identical except element 48 (RSN) is missing](img/beacon-good-vs-bad.svg)

- **5 failed starts out of 11** with Quick Start-up ON have been recorded in detail. All 5 had
  the same fault; **no failure has had any other cause**.
- On a failed start, the 5 GHz beacon is **identical** to a good one except that element 48
  (RSN) is missing. The beacon still sets the Privacy bit and still advertises 802.11ac
  (HT/VHT), which is self-contradictory under 802.11: real WEP can't be used with HT/VHT. The
  security element was **left out**, not changed. Android labels "Privacy set, no RSN or WPA
  element" as `[WEP]`.
- The fault is there from the **first sighting**, within 0–3 seconds of Bluetooth connecting.
  The access point comes up broken; it never starts good and goes bad.
- **It doesn't fix itself.** On one drive the head unit wasn't restarted: the network stayed in
  that state for all 116 sightings over the whole 7-minute drive, with no Android Auto.
- The truck's **2.4 GHz** network keeps a normal WPA2 element throughout.
- The phone **never attempts to join** while the fault is showing: no association, no handshake.
  It's a bystander.
- **After a restart**, WPA2 comes back every time, the phone joins 3–4 seconds after Bluetooth
  reconnects, and Android Auto is up about 2 seconds later.

![Timeline of a typical failed start and the restart that fixes it](img/failure-timeline.svg)

### Things that turned out not to matter

- The country element and the 5 GHz channel change from start to start, including on good
  starts.
- The head unit rewrites its HT/VHT "operation" fields every few seconds. That's normal churn,
  the same on good and bad starts.

### Audio cutouts (a separate, smaller problem)

- Short audio cutouts have come only in the first ~1.5 minutes after Android Auto connects
  **following a head-unit restart**. Starts that didn't need a restart have had none so far.
- At every cutout the Wi-Fi link was healthy: strong signal (−44 to −48 dBm), steady traffic
  from phone to car, no Bluetooth changes. So it doesn't look like the Wi-Fi link. More likely
  the head unit is still settling after its restart.

## Head unit software

Model `gminfo37`, Android 12 (Android Automotive), security patch 2025-06-05, build
`full_gminfo37_gb-user 12 W231E-Y181.3.2-SIHM22B-499.3 231 release-keys`.

If your GM vehicle has a different build and does (or doesn't) show this fault, that's very
useful to know: please file a
[car report](https://github.com/robkleinpeter/AADebug/issues/new?template=report-your-car.yml).

## Open questions

- **For GM:** is the missing RSN element the "software anomaly" in bulletin PIT6545A? And was
  the access point actually running without security, or only leaving the RSN
  element out of its beacons? Either way, a current Android phone won't join it.
- **Does it depend on how long the car sat?** Mixed so far, and the sample is small. Starts after
  the truck sat 15 hours or more have all worked, and so did two quick restarts after 1–2
  minutes. Every failure came after the truck had been off somewhere between 3 minutes and 11
  hours. If that holds, it would fit Quick Start-up resuming the head unit from a standby state
  instead of starting it fresh. It would also mean the bulletin's key cycle might not always
  clear the fault with Quick Start-up ON, while a full infotainment restart has cleared it every
  time so far.
- **Is any of it on the phone side?** A test is running with Android's Wi-Fi scan throttling
  on and off, and with the app not scanning at all, to rule that out.

## Disclaimer

AA Debug is an independent project. It isn't affiliated with, endorsed by or connected to
Google, General Motors or Samsung. Android Auto is a trademark of Google LLC; GMC and Sierra
are trademarks of General Motors.
