# Ringpile HC

> A fork of [Ringpile](https://github.com/twomasc/ringpile) that adds **writing to Android's Health Connect**: sleep with its
> stages, heart rate, HRV, resting heart rate, blood oxygen, breathing rate, steps, distance and active calories. Turn it on
> under Settings → Health Connect. It installs beside Ringpile as an app of its own, and is not made or supported by
> Ringpile's author. The Health Connect part was written by an AI as well.


**Your Oura Ring on Android, without an account or a subscription.**

Your ring, your phone, and nobody in between. The app pairs with the ring, syncs over
Bluetooth, and keeps everything on the phone. No account, no subscription, no server, and no
internet permission.

<p align="center">
  <img src="docs/screenshots/android/home.png" width="19%" alt="The front page: the last day's pulse and the energy left, from midnight to midnight" />
  <img src="docs/screenshots/android/night.png" width="19%" alt="A night: sleep stages over pulse, HRV, blood oxygen, skin temperature and movement" />
  <img src="docs/screenshots/android/hrv.png" width="19%" alt="Nightly HRV over 30 days, with the weekly average and the usual range" />
  <img src="docs/screenshots/android/breathing.png" width="19%" alt="The breathing exercise, with the pulse drawn over the breath" />
  <img src="docs/screenshots/android/how.png" width="19%" alt="How Energy is worked out, step by step, and what it cannot tell you" />
</p>

<p align="center"><sub>Android · made-up demo data, nobody's real nights</sub></p>

This is a fork of [Open Health](https://github.com/Th0rgal/open_health) by Thomas Marchand, who did
the hard part: the ring's Bluetooth protocol, the decoders, the algorithms, the iOS app, the web
dashboard and the first Android app. The original README is further down. This fork works on the
Android app and on the shared core it needs, not on the iOS app or the dashboard.

It starts from Open Health as it was on 2026-12-09, with the Bluetooth and decoding core
([open_oura](https://github.com/Th0rgal/open_oura)) of 2026-12-08, and has gone its own way since 2026-12-23.

## Written by AI, and you should know it

**Nearly all the code this fork adds was written by an AI**, Anthropic's Claude, in Claude Code. So were
its tests, and this README. A person decides what gets built, uses the app with their own ring, and
says what is wrong with it. They have not read every line.

What that means for you:

- **It is young and little tested.** One person, one Ring 4, one phone. A Ring 3 has been paired, synced and
  asked for its pulse, and not yet worn for a night. The rest is tested on a pretend ring ([fake-ring](apps/android/fake-ring/README.md)).
- **Pairing takes a factory reset of the ring.** That erases what is still only on the ring, and the
  official app stops working with it until you reset it again.
- **It is not a medical device.** Sleep stages are an estimate from pulse, HRV and movement. Do not
  make decisions about your health from it.
- **Read the code before you trust it**, as you should with any app that holds your health data.

## What this fork adds

- **Pairing that can fail and be tried again.** The ring is bonded in Android before it gets its key, and the
  key is on the phone before the ring sees it.
- **Sync by itself**, with the app closed and the screen off, when the ring comes near.
- **Your pulse now.** One button, and the ring sends every heartbeat live for a minute.
- **A breathing exercise.** Calm, even, box or your own seconds for in, hold, out and hold. Follow the circle and see your
  pulse ride on your breath. Pulse and HRV are measured for a minute before and a minute after, and kept so you can compare sessions.
- **A day, down to the last ten minutes.** Pulse, HRV, skin temperature and blood oxygen on a timeline you can drag and pinch.
- **A front page about the last day.** Last night's own measurements, and no verdict on you before there is a week of nights to compare with.
- **HRV over time.** The average of the whole night, every night: the weekly line, your usual range, this week
  against the last, 30 days against the 30 before and against a year ago, by month and by weekday.
- **Backup to one file** in Google Drive or wherever you keep files, with a password if you want one.
- **Every night on its own clock**, so a trip across time zones does not move old nights.
- **A quiet morning message** and a low-battery warning, if you turn them on.
- **Readiness each morning**, 0 to 100, from your HRV, lowest pulse, temperature, sleep, sleep debt and yesterday's activity
  against your own last 30 nights. It is this app's own recipe, not Oura's score, and it shows what it is made of.
- **It says how it works things out.** Every score and chart leads to a page in plain words: what the number is, how it is made
  step by step, what it cannot tell you, and which paper a limit comes from. It also says which numbers are measured, which are estimates and
  which are this app's own judgement. A test holds the figures on those pages to the ones in the code.
- **Every guess can be put right, and what was missed can be added.** Lying still in front of a film looks like sleep to a ring. Say that you were awake, or when
  you really woke; that a walk was a ride, lasted longer, or was no exercise at all. A nap or a run the ring did not notice can be put in. Every number follows, you can take it back,
  and the guess is kept beside your answer so the app can be tuned on it.
- **Energy through the day**, 0 to 100. It starts at the morning's readiness and falls as you are awake, move, or sit still with
  a raised pulse; rest and naps give some back. Midnight to midnight, with what each quarter of an hour was:
  moving, still with a raised or a calm pulse, or asleep. It stops at the ring's newest reading. The amounts are
  this app's own judgement, not a measurement.
- **Steps and spells on the move.** An estimate of your steps, and every stretch of ten minutes or more at a brisk walk or
  harder. The ring does not say how many steps you took or what you were doing, so the app does not claim to know.
- **More than one ring on a phone.** The app knows its own and leaves the others alone.
- **The ring's battery**: its level over time, how long is left, how fast it runs down and charges, and every charge it has told about.
- **Which ring you have**: model, colour and size, as the ring itself tells it.
- **Celsius or Fahrenheit**, following the phone's own setting.
- **Sleep stages your way**: lines with awake at the top, or bars that grow with the depth. Choose in Settings, and every night is drawn so.
- **Light or dark**, whatever the phone is set to, with outlines and text checked against the WCAG contrast limits, and made to be read with large text.
- **It behaves like an Android app.** Back closes what is open before it leaves a page, pages stand as you left them, pulling
  down syncs, and a notification opens what it is about.

## Get it

The newest version is an APK among the files of the latest [Android APK run](https://github.com/yuntianlong2002/ringpile/actions/workflows/android-apk.yml), for phones with
Android 9 or newer and a 64-bit ARM processor (nearly all of them). Android asks you to allow installing from your browser, since it does not
come from a store. New versions come when there is something worth having, not on every change.

Sleep stages come from the ring where it reports them; otherwise they are estimated, and marked so.

## Build it yourself

You need a Mac with the Android SDK and NDK, JDK 21 and Rust:

```sh
cd apps/android
./build-mac.sh                      # the Rust core
./gradlew :app:assembleLiteDebug    # the app
./gradlew :app:assembleLiteBeta     # the same beside it, as "Ringpile beta", with its own data and its own ring
```

More in [apps/android](apps/android/README.md).

## Who is behind it

[r-p-h.app](https://r-p-h.app), a one-person software company. If you like software your AI assistant can
work in too, try our MCP-first tools: [Taskpile](https://taskpile.app) for tasks,
[Jotpile](https://jotpile.app) for notes and [Encore Lingo](https://encorelingo.com) for learning to speak a
language.

Not affiliated with, or endorsed by, Ōura Health. "Oura" is their trademark, used here only to say which
ring the app works with. MIT licensed, like the original. See [LICENSE](LICENSE).

---

# The original README: Open Health

Your health data, on your own devices.

A native iOS app and local web dashboard for Oura: sleep, activity, heart rate,
HRV and long-term trends. Built with SwiftUI and Rust, with direct Bluetooth sync
and on-device analysis.

<p align="center">
  <img src="docs/screenshots/overview.png" width="32%" alt="Daily overview with sleep, activity and vital trends" />
  <img src="docs/screenshots/sleep.png" width="32%" alt="Sleep report with sleep stages and overnight signals" />
  <img src="docs/screenshots/activity.png" width="32%" alt="Activity report with movement, steps and workouts" />
</p>

<p align="center"><sub>iOS · Overview, sleep and activity · Real data from a Ring 5, July 2026</sub></p>

The web dashboard also brings together local blood reports and DNA analysis.
Ring communication and portable algorithms are powered by
[open_oura](https://github.com/Th0rgal/open_oura).

## Get started

**iOS** — [Build with Xcode](apps/ios/TESTFLIGHT.md) or [Xcode Cloud](apps/ios/XCODE_CLOUD.md).

**Web** — Run locally, then open [localhost:8090](http://127.0.0.1:8090):

```sh
cargo run --release -p oura-cli -- dashboard
```

[Dashboard guide](dashboard/README.md) · [Algorithms](docs/algorithms/README.md) · [Architecture](docs/clients-web-and-ios.md) · [macOS setup](docs/macos-setup.md)

MIT licensed. See [LICENSE](LICENSE).
