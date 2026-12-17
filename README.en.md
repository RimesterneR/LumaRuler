<div align="center">
  <img src="docs/icon.svg" alt="LumaRuler" width="96" height="96" />
  <h1>光尺 · LumaRuler</h1>
  <p>A reflective ambient light meter in your pocket (Android, plain Java, zero dependencies, zero network)</p>
  <p>
    <img alt="License MIT" src="https://img.shields.io/badge/license-MIT-blue.svg" />
    <img alt="Platform Android" src="https://img.shields.io/badge/platform-Android-3DDC84.svg" />
    <img alt="minSdk 26" src="https://img.shields.io/badge/minSdk-26-green.svg" />
    <img alt="No network" src="https://img.shields.io/badge/network-none-inactive.svg" />
  </p>
  <p><a href="README.md">简体中文</a> · English · <a href="CHANGELOG.md">Changelog</a> · <a href="CONTRIBUTING.md">Contributing</a></p>
</div>

---

> This file is a short English overview. The full documentation (UI walkthrough,
> metering maths, on-device acceptance checklist) lives in
> [`README.md`](README.md) — the product is written for Chinese-speaking
> photographers first.

**LumaRuler** (光尺, "light ruler") is a landscape-oriented ambient light meter for Android.
It opens the rear camera preview, and on demand takes **one whole-frame average reading**,
freezes scene EV100, then converts it into an aperture + shutter pair for the ISO you chose
and highlights that pair on two vertical 1/3-stop rulers. Tap the viewfinder to lock the
exposure triangle.

It **does not take photos, store images, access the network, contain analytics or ads, and
does not control the phone's own ISO / aperture / shutter**. The phone is only the metering
probe; the numbers are for you to dial into your camera.

## Why it is different

- **No Gradle, no AndroidX, no third-party libraries.** 9 Java files, a `res/` folder with
  three value files, and a PowerShell build script that runs `aapt2 → javac → d8 → zipalign →
  apksigner`. Read the whole app in one sitting.
- **The viewfinder is the lens's real field of view.** The preview is aspect-fit from
  `SENSOR_ORIENTATION` plus the screen rotation matrix, so a landscape frame is never a
  squashed portrait frame. Letterboxing is honest black, never stretch.
- **EV is derived, not guessed.** The reading comes from the phone's actual exposure
  metadata (`SENSOR_EXPOSURE_TIME`, `SENSOR_SENSITIVITY`, `LENS_APERTURE`) corrected by the
  linearised mean scene luminance against 18% grey — so it does not drift to the same value
  day and night the way a "how bright does this look" heuristic does.
- **Every panel is configurable without leaving the frame** — sidebar content and width,
  two independent font scales, ruler density, panel background alpha, tap-on-viewport action.
- **Private by construction.** `CAMERA` is the only permission in the manifest; there is no
  `INTERNET` permission to audit.

## Highlights of 1.6.0

- Sidebars now reach both screen edges on any aspect ratio in landscape.
- Adjustable ruler density (2–6 stops): more visible third-stops per column, or taller rows.
- 1/3-stop nudge keys doubled in size and relocated under the aperture/shutter pair.
- Bolder 23sp aperture and shutter readouts that never clip on small screens.
- Rebranded to 光尺 / LumaRuler, new minimal stop-ruler launcher icon, MIT licence,
  `com.lumaruler.app` application ID, release-signed builds.

Full history: [CHANGELOG.md](CHANGELOG.md).

## Install

Download `LumaRuler-1.6.0.apk` from [Releases](../../releases), or build it yourself:

```powershell
copy local.properties.example local.properties   # point it at your SDK / JDK
.\build.cmd                                      # tests → compile → dex → align → sign
```

Requires Windows, JDK 17 and an Android SDK. Without a signing entry in `local.properties`
the build produces a clearly-labelled debug-signed APK, so a fresh clone always compiles.

| | |
|---|---|
| Application ID | `com.lumaruler.app` |
| Version | 1.6.0 (versionCode 8) |
| minSdk | 26 (Android 8.0) |
| targetSdk | 35 |
| Permissions | `CAMERA` only |
| Licence | [MIT](LICENSE) © 2026 The LumaRuler Authors |

## Contributing

Bug fixes and features are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). When reporting
a metering discrepancy, include device model, Android version, steps, and the reference
meter reading if you have one. Please do not attach screenshots that contain personal data.
