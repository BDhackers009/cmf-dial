# CMF Dial

> Turn the CMF Buds Pro 2 smart-dial case into a scroll wheel, media remote and camera remote — without changing media volume.

**Status:** Personal project, released as-is. Tested on Samsung Galaxy A34 / Android 15.

![Android API 35](https://img.shields.io/badge/Android-API%2035-3DDC84?style=flat)
![LSPosed](https://img.shields.io/badge/Hook-LSPosed-1f6feb?style=flat)
![Java, no Kotlin](https://img.shields.io/badge/Java-no%20Kotlin-orange?style=flat)
![License: private](https://img.shields.io/badge/License-private-lightgrey?style=flat)

CMF Dial hooks Samsung's Bluetooth AVRCP absolute-volume path before the system treats a dial detent as a volume change. It turns rotation, single press and double press into configurable actions, then performs them through an Android accessibility service.

The buds' volume is re-clamped after each detent, the system volume path and volume panel are blocked, and press/double-press media keys are quarantined. No firmware is flashed.

Prebuilt APKs are attached to the repository's **Releases** page. The workflow in `.github/workflows/build.yml` builds, signs and publishes them.

## Demo

![CMF Dial demo](docs/showcase/demo/preview.gif)

*The case dial scrolls feeds, controls media and operates the camera while media volume stays pinned.*

[Watch the full demo](docs/showcase/demo/cmf-dial-github.mp4) — GitHub opens the repo-hosted MP4 rather than embedding it inline.

## Screens

| Control panel | App bindings |
|---|---|
| ![Control panel](docs/showcase/1-panel.png) | ![App bindings](docs/showcase/2-apps.png) |
| **Action picker** | **Camera actions** |
| ![Action picker](docs/showcase/3-picker.png) | ![Camera actions](docs/showcase/4-camera-actions.png) |

## Features

| Capability | What you get |
|---|---|
| Feed scrolling | Rotate the dial to move through short-form feeds and lists. |
| Media remote | Map press and double press to per-app media actions instead of letting stock media keys through. |
| Camera remote | Rotate to zoom, press for the shutter and double press to flip the camera. |
| Per-app bindings | Separate rotate-next, rotate-previous, single-press and double-press actions for each app. |
| Any-app mode | Apply a default mapping outside the configured app list. |
| Volume isolation | Suppress AVRCP volume changes and the volume panel; keep the buds pinned to the phone's current media volume. |
| Local control | Configuration and gesture execution stay on the device. |

Supported apps include **Instagram, YouTube, YouTube Music, TikTok, Facebook and Camera**. Other apps can be added manually or handled through any-app mode.

### Default mappings

| Context | Rotate | Single press | Double press |
|---|---|---|---|
| Feed apps | Scroll up / down | Play / pause on Instagram and YouTube; scroll on TikTok and YouTube Music | Double tap on Instagram and YouTube; scroll on TikTok and YouTube Music |
| Camera | Zoom in / out | Shutter | Flip front / rear |

Every mapping is editable. Available actions include scrolling, tapping, double-tapping, play/pause, previous/next track, Back, Home, Recents, lock, flashlight, opening an app, camera shutter/flip, zoom and no action.

## Requirements

- **Android 13+** (API 33); built with target API 35 and tested on Android 15.
- **Samsung Galaxy A34** is the tested device. Other phones and ROMs may need adaptation.
- **Root** through KernelSU or Magisk.
- **LSPosed** installed and active.
- **CMF Buds Pro 2** with the smart-dial charging case, connected over Bluetooth.
- The CMF Dial accessibility service enabled after installing the app.

This project depends on Samsung's Bluetooth/AVRCP implementation. It is not a generic Bluetooth dial driver.

## Install

1. **Install the app.** Use `a11y/build/cmfscroll.apk`, or download `cmfscroll.apk` from the latest release.
2. **Enable the accessibility service.** Open CMF Dial, go to Android's accessibility settings and enable **CMF Dial**.
3. **Install the hook.** Use `lsposed-module/dialhook/build/dialhook.apk`, or download `dialhook.apk` from the latest release.
4. **Enable the LSPosed module.** In LSPosed, enable **CMF Dial Hook** and select both scopes:
   - `com.android.bluetooth`
   - `system` (System Framework / `system_server`)
5. **Reboot.** A reboot is required after adding the `system` scope.
6. **Configure and test.** Reconnect the buds, open CMF Dial, choose a per-app mapping or enable any-app mode, then rotate and press the case dial.

The two APKs above are the in-repo components. An optional root daemon can route events to the app; it is not included in this repository and must be supplied separately if your setup uses it.

## Build from source

The builds use a small Java toolchain rather than Gradle:

```bash
bash a11y/build.sh
bash lsposed-module/dialhook/build.sh
```

Outputs:

```text
a11y/build/cmfscroll.apk
lsposed-module/dialhook/build/dialhook.apk
```

Required tools are `javac`, `d8`, `aapt`, `zipalign`, `apksigner` and `keytool`. Sign both APKs with the same keystore; the app build uses the hook's `debug.keystore` by default.

Both scripts accept `ANDROID_JAR` to point at an Android SDK `android.jar`. When it is unset, they use `/system/framework/framework-res.apk`, which is available on the rooted test device.

Optional signing overrides are `CMF_KEYSTORE`, `CMF_KEYSTORE_PASS` and `CMF_KEY_PASS`.

## How it works

```text
CMF Buds Pro 2 smart dial
        |
        v
Samsung Bluetooth AVRCP absolute-volume report
        |
        v
LSPosed hook: com.cmf.dialhook
  - com.android.bluetooth: detect rotation, swallow volume reports
  - system_server: block volume path/panel, quarantine media keys
        |
        v
Optional external root daemon: event routing (not in this repo)
        |
        v
CMF Dial accessibility service: com.cmf.scroll
        |
        v
Foreground app: scroll, media action or camera gesture
```

| Component | Location | Responsibility |
|---|---|---|
| App and accessibility service | [`a11y/`](a11y/) | Control panel, per-app mappings, gesture queue, camera controls and media actions. Package: `com.cmf.scroll`. |
| LSPosed hook | [`lsposed-module/`](lsposed-module/) | Intercept AVRCP absolute volume, emit rotation events, suppress volume UI/path and quarantine press/double-press media keys. Package: `com.cmf.dialhook`. |
| Optional root daemon | External | Route hook events to the app when used. Not distributed in this repository. |

The hook converts changes in the buds' reported absolute volume into rotation events instead of passing those changes to Android's volume stack. The accessibility service resolves the foreground app, selects its mapping and performs the action.

## Configuration

Open CMF Dial and select an app to edit four independent bindings:

- **Rotate next**
- **Rotate previous**
- **Single press**
- **Double press**

Use **any-app mode** when you want the default mapping to apply to apps without their own row. Camera rows additionally support shutter, camera flip and zoom actions.

Because gestures are performed through accessibility, behavior can vary with an app's current screen and accessibility tree. If an app changes its UI, recheck that app's mapping and action target.

## Known limitations

- **AVRCP absolute volume only.** Rotation is derived from Samsung's Bluetooth absolute-volume notifications, not a dedicated dial protocol.
- **Endpoints at 0/150.** The buds stop reporting at either end of their volume range. The hook re-clamps after each detent so rotation can continue in the same direction.
- **Fast input can be coalesced.** Roughly **2–5% of very fast detents** may be merged by the buds firmware and never reach Android.
- **No hold-to-2×.** The case firmware does not expose the press/release timing needed to support it.
- **One tested device.** Samsung Galaxy A34 / Android 15 is the verified environment; other ROMs and devices are not guaranteed.

## Troubleshooting

| Symptom | What to check |
|---|---|
| Volume panel appears or media volume changes | Confirm CMF Dial Hook is enabled with both `com.android.bluetooth` and `system` scopes. Reboot after changing scope, reconnect the buds and check LSPosed logs for hook failures. Disable conflicting volume modules while testing. |
| Dial does nothing in an app | Confirm the CMF Dial accessibility service is enabled. Check that the app's actions are not set to no action, or enable any-app mode. Verify the buds are connected and look for `CMFRotate` / `CMFDialHook` entries in logcat. |
| Rotation stops at one end | This is the known 0/150 reporting limit. Turn slowly and allow the hook to re-clamp after the detent. If it does not recover, verify the Bluetooth hook is loaded. |
| Press or double press triggers a stock media action | Confirm the hook is active and both LSPosed scopes are selected. Reopen the target app after rebooting and check its press bindings. |
| System hooks do not load after a module update | Reboot the device, refresh LSPosed's module path/state, then confirm CMF Dial Hook is enabled with both scopes. If it still does not load, disable/re-enable the module, reboot again and inspect LSPosed logs. |
| Camera shutter, flip or zoom fails | Confirm the app is configured as a camera row and the buds are connected. Camera accessibility trees vary; try the stock Camera app or adjust the mapping. |

## Safety

CMF Dial requires root and injects hooks into Bluetooth and `system_server`. It can affect volume and media-key behavior while active.

The provided APKs do **not** flash firmware or modify the system partition. All runtime changes are made through LSPosed and can be removed by disabling the module and rebooting. Use at your own risk, and enable the accessibility service only if you intend to grant it gesture-control access.

## Contributing and bug reports

This is a personal project with no formal support schedule. Small fixes and device-specific findings are welcome when repository access permits.

Useful bug reports include:

- Device model, Android version and ROM.
- Root solution and LSPosed version.
- Enabled LSPosed scopes.
- Foreground app and configured action.
- Exact reproduction steps and relevant LSPosed/logcat output.

Redact serial numbers, account details and other personal information from logs and screenshots.

## License

**Private.** No public reuse license is granted. Do not redistribute or reuse this code without permission.
