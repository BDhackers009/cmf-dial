# CMF Dial

> Turn the CMF Buds Pro 2 smart-dial case into a scroll wheel, media remote and camera remote — without changing media volume.

**Status:** Personal project, released as-is. Tested on Samsung Galaxy A34 / Android 15.

![Android API 35](https://img.shields.io/badge/Android-API%2035-3DDC84?style=flat)
![LSPosed](https://img.shields.io/badge/Hook-LSPosed-1f6feb?style=flat)
![Java, no Kotlin](https://img.shields.io/badge/Java-no%20Kotlin-orange?style=flat)
![License: source-available](https://img.shields.io/badge/License-source--available-lightgrey?style=flat)

CMF Dial hooks Samsung's Bluetooth AVRCP absolute-volume path before the system treats a dial detent as a volume change. It turns rotation, single press and double press into configurable actions, then performs them through an Android accessibility service.

The buds' volume is re-clamped after each detent, the system volume path and volume panel are blocked, and press/double-press media keys are quarantined. No firmware is flashed.

Prebuilt APKs and the daemon module are attached to the repository's **Releases** page. The workflow in `.github/workflows/build.yml` builds, signs and publishes all of them.

**In-depth details:** the reverse-engineering, the system volume-path work, the missed-detent investigation and the hold-to-2× probe are written up in **[docs/engineering-notes.md](docs/engineering-notes.md)**.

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

- **Android 11+** (API 30); built with target API 35 and verified on Android 15. The app installs on Android 11–12, but the Bluetooth hook and daemon behaviour there is best-effort until tested.
- **Samsung Galaxy A34** is the tested device. Other phones and ROMs may need adaptation.
- **Root** through KernelSU or Magisk.
- **LSPosed** installed and active.
- **CMF Buds Pro 2** with the smart-dial charging case, connected over Bluetooth.
- The CMF Dial accessibility service enabled after installing the app.

This project depends on Samsung's Bluetooth/AVRCP implementation. It is not a generic Bluetooth dial driver.

## Install (step by step)

> **Before you start:** this only works on a phone that is already rooted and has **LSPosed** running. Without LSPosed the hook cannot load, and the dial will keep changing the volume exactly as it does today.

**You need**

- An Android 11+ phone with root (KernelSU or Magisk) and LSPosed active.
- The CMF Buds Pro 2 with the smart-dial case, paired to the phone.
- All three downloads from the [latest release](https://github.com/BDhackers009/cmf-dial/releases/latest): `cmfscroll.apk`, `dialhook.apk` and `cmf-dial-daemon.zip`.

### 1. Install the app

Download **`cmfscroll.apk`** and open it. If Android asks, allow your browser or file manager to install unknown apps. Open **CMF Dial** once after it installs.

### 2. Turn on the accessibility service

Go to **Settings → Accessibility → Downloaded apps** (Samsung: **Installed apps**) **→ CMF Dial → On**, and accept the Android warning.

This is what lets the app swipe, tap and press the shutter on your behalf. Without it the dial will move but nothing will happen.

### 3. Install the hook

Download **`dialhook.apk`** from the same release and install it. It has **no launcher icon** — it only appears inside LSPosed. That is normal.

### 4. Install the daemon module

Download **`cmf-dial-daemon.zip`**. This is the root bridge: it reads the hook's events, works out
which app is in front and sends the gesture to the accessibility service.

- **Magisk**: Modules → **Install from storage** → pick the zip.
- **KernelSU**: Modules → **Install** → pick the zip.

Do not unzip it. It adds no icon; it appears in the module list as **CMF Dial Daemon**.

### 5. Enable the hook in LSPosed

Open **LSPosed → Modules → CMF Dial Hook**, turn it on, then open its **scope** (the app list) and tick:

- **`com.android.bluetooth`** (Bluetooth)
- **`system`** (System Framework / `system_server`)

Save the scope.

### 6. Reboot

The `system` scope is only loaded at boot. **A reboot is required** after enabling it; without the reboot the volume panel can still appear.

### 7. Connect the buds and switch it on

Connect the buds, open **CMF Dial** and turn the switch on. The panel should show **BUDS CONNECTED**. If it still says *offline*, close and reopen the app — the panel only refreshes on resume.

### 8. Choose what each gesture does

Tap an app row to set its four bindings: **rotate next**, **rotate previous**, **single press**, **double press**. Camera rows also get **shutter**, **flip** and **zoom**. Turn on **any-app mode** if you want the default mapping everywhere else.

### 9. Try it

Open Instagram reels, turn the dial one notch, and check that the feed moves and no volume slider appears. Then try a single press and a double press.

### Updating

1. Install the newer app and hook APKs over the old ones.
2. Install the newer `cmf-dial-daemon.zip` in Magisk/KernelSU over the old module.
3. Open LSPosed and confirm **CMF Dial Hook** still points at the installed version; if it shows a stale entry, disable and re-enable the module.
4. If the update changed the system-side hook, **reboot**.
5. If you reinstalled the app and the dial stopped working, re-enable the **CMF Dial** accessibility service.

### If it does not work the first time

| What you see | Do this |
|---|---|
| Dial does nothing | Accessibility service is off, or the app is toggled off. Re-enable both and reopen the target app. |
| Volume slider still appears | The `system` scope is missing or you have not rebooted since enabling it. |
| Hook is not in LSPosed | The module APK was installed but LSPosed has not refreshed. Reboot, then check again. |
| Panel says BUDS OFFLINE | The daemon has not refreshed the panel. Close and reopen CMF Dial, and confirm the buds are connected. |
| Nothing works and `/data/adb/cmf_media.log` is missing | The daemon module is not installed or did not start. Install the zip in Magisk/KernelSU and reboot; check the module list for **CMF Dial Daemon**. |
| Daemon log shows `another instance is running` | A previous daemon still holds `/data/adb/cmf_media.pid`. Reboot, or kill the old process and let the module restart it. |

All three components are built from this repository: the app under `a11y/`, the hook under `lsposed-module/`, and the daemon module under `daemon/`. If you want the full story of how the dial path was reverse-engineered and fixed, read [the engineering notes](docs/engineering-notes.md).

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
Root daemon: cmf_media (Magisk/KernelSU module)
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
| Root daemon | [`daemon/`](daemon/) | Reads the hook's logcat events, resolves the foreground app, publishes `cmf.scroll.focus` and broadcasts the action to the app. Package: `cmf_media` Magisk/KernelSU module. |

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
- **One verified device.** Samsung Galaxy A34 / Android 15. Android 11–12 now installs and may work, but the hook's volume scale and Samsung's older Bluetooth classes are untested; other ROMs are not guaranteed.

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

**Source-available.** The repository is public so the app can be installed and inspected, but no reuse or redistribution license is granted. Ask before reusing the code.
