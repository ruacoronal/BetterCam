# BetterCam

A camera for Android that puts its effort into software: it merges frames for cleaner light, shows every look live, gives you full manual control, and has a complete editor. No account, no ads, no tracking.

[Türkçe](README.tr.md) · [Privacy](PRIVACY.md) · [Contributing](CONTRIBUTING.md)

<p>
  <img src="docs/portrait.png" width="19%" alt="Portrait mode">
  <img src="docs/pro.png" width="19%" alt="Pro mode">
  <img src="docs/quick.png" width="19%" alt="Quick settings">
  <img src="docs/photo-editor.png" width="19%" alt="Photo editor">
  <img src="docs/video-editor.png" width="19%" alt="Video editor">
</p>

## What it does

**Capture**
- Photo, Portrait, Night, Pro, Video and Time-lapse
- HDR and Night align several frames, reject what moved, and tone-map the merged result
- Bursts while you hold the shutter, timer, volume-button shutter, QR codes, screen flash for selfies
- 4:3, 16:9, 1:1 and 65:24; JPEG, Ultra HDR and RAW where the device has them

**Pro controls**
- ISO, shutter, focus, white balance in Kelvin with tint, and exposure compensation
- Pin only ISO or only the shutter, and BetterCam meters the other one
- Histogram, zebra, focus peaking, false colour, level, four grids

**Looks**
- 38 looks in six groups, instant film with paper frames among them, live in the viewfinder for photo and video, with adjustable strength
- A tone and warmth pad on top of any look
- Import and export `.cube` LUTs, or save your own edit as a look

**Photo editor**
- Auto enhance, light, colour, detail and effects
- RGB curves, an 8-colour mixer, three-way colour grading
- Crop, straighten, perspective, portrait blur after the shot
- Undo and redo, hold to compare. The original is never changed

**Video editor**
- Trim, looks, speed, mute

**Everywhere**
- Android 8.0 and later, on phones, foldables, tablets and Chromebooks
- 10 languages, following the phone or chosen in the app; right-to-left layouts, TalkBack labels
- Updates itself from this repository's releases, after your tap

BetterCam shows only what your camera supports. On a phone without manual sensor access, for example, the ISO dial is greyed out and only shows the measured value.

## Install

Download the APK from the Releases page. `universal` runs on every device; the others are smaller builds for one processor type (`arm64-v8a` fits nearly all phones since 2017).

## Build

You need JDK 21 and the Android SDK (platform 37.1).

```
./gradlew :app:assembleDebug
```

The APKs are in `app/build/outputs/apk/debug`.

### Release builds

Create a key once and keep it safe: updates must be signed with the same one.

```
keytool -genkeypair -v -keystore release.jks -alias bettercam -keyalg RSA -keysize 4096 -validity 10000
```

Then create `keystore.properties` next to `settings.gradle.kts`. Git ignores both files.

```
storeFile=release.jks
storePassword=...
keyAlias=bettercam
keyPassword=...
```

```
./gradlew :app:assembleRelease
```

Without that file the release build is signed with the debug key. It installs, but it is not fit for publishing.

### Updates

The app looks for updates in the releases of one GitHub repository. GitHub Actions fills in the name by itself. For builds on your own machine, set it in `gradle.properties`:

```
bettercam.updateRepo=owner/name
```

Leave it empty and the app is built without the updater and without the internet permission. Do that for Google Play, which does not allow apps to update themselves.

To publish an update:

1. Add the key to the repository's Actions secrets, once: `KEYSTORE_BASE64` (the output of `base64 -w0 release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
2. Raise `bettercam.version` in `gradle.properties`.
3. Push a tag with the same number, for example `v1.0.1`.

The [release workflow](.github/workflows/release.yml) builds, signs and publishes the APKs. Before installing, the app checks the file's SHA-256 checksum, package name, version and signing key. The repository has to be public. If the key is lost, no installed app can be updated any more.

## How it works

| Part | Job |
| --- | --- |
| `:imaging` | Colour science, LUTs, frame merging and the edit engine. Plain Kotlin, tested on the JVM |
| `:app` `gl/` | Draws camera frames through the current look, to the screen and the video encoder |
| `:app` `camera/` | CameraX session, manual control, metering, motion sensors |
| `:app` `photo/` | Turns captured frames into the saved photo |
| `:app` `ui/` | Jetpack Compose interface |

Every look and colour edit becomes one 33³ table. The viewfinder, the video encoder and the photo renderer all read that same table, which is why the photo matches the preview.

Edits are saved as ordinary JPEG. Editing an Ultra HDR photo gives a standard copy; the original keeps its HDR data.

Night and HDR work on ordinary JPEG frames instead of a vendor's extension, so they behave the same on every phone. On a flagship, the built-in camera can still win: it has access to raw sensor data and tuning that no other app gets.

## Licence

[MIT](LICENSE). Portrait detection uses Google's ML Kit, which is free to use but not open source ([terms](https://developers.google.com/ml-kit/terms)). BetterCam is not affiliated with Apple or Google.
