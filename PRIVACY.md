# Privacy

BetterCam does not collect anything.

- **Internet only for updates.** Once a day the app asks GitHub for the number of the newest release. The request contains no information about you or your photos; like every website, GitHub sees your IP address. An update is downloaded only when you tap it. You can switch the daily check off in Settings, under Updates.
- Builds without an update source do not hold Android's `INTERNET` permission at all.
- **No account, no ads, no analytics.**
- **Photos and videos** are saved to `DCIM/BetterCam` on your device. They leave it only when you share them.
- **Location** is never requested, and never written into photos.
- **QR codes, portrait detection and all editing** run on the device.

| Permission | Why |
| --- | --- |
| Camera | Taking photos and videos |
| Microphone | Sound in videos. Optional: refuse it and videos are silent |
| Storage (Android 8 and 9 only) | Saving to and reading from the shared photo folder |
| Vibration | Touch feedback |
| Internet | Looking for and downloading updates |
| Install packages | Handing a downloaded update to Android, which asks you before it installs |

Edited photos keep the camera data (exposure, lens, date) of the original. Photos you open from another app keep the metadata they came with, which can include a location.
