# CMF Dial — engineering notes

This is the long version of how CMF Dial works and why it looks the way it does. It records the
problems that showed up on a real Galaxy A34, the measurements that explained them, and the fixes
that survived. The [README](../README.md) is the short, user-facing version.

Test device: Samsung Galaxy A34 5G (`SM-A346E`), Android 15 / SDK 35, KernelSU, LSPosed 2.2.1.
Buds: CMF Buds Pro 2 (`B187`), firmware `1.0.1.74`, with the smart-dial case.

---

## 1. What the dial actually is

The case dial is not a keyboard, a GATT device or a vendor HID. It is an AVRCP absolute-volume
controller.

We proved this with an HCI snoop (`/data/log/bt/btsnoop_hci.log`, `tshark`). One continuous rotation
produced:

| Protocol | New frames |
|---|---:|
| AVRCP / AVCTP | 69 |
| GATT / ATT | 0 |
| RFCOMM / SPP | 0 |
| SDP | 0 |

One detent produces exactly one AVRCP absolute-volume report. There is no side channel to read, so
every gesture has to be derived from that single number.

Two consequences shaped the whole design:

1. **Absolute volume is state, not an event.** Two detents in quick succession can be reported as one
   new value, and two different actions can produce the same value.
2. **The buds stop reporting at the ends.** At 0 or 150 the dial keeps turning but no new AVRCP
   report arrives until something moves the buds' volume away from the endpoint.

At the Java hook point the value is Samsung's **system volume, 0–150** (fine volume), not the AVRCP
0–127. `AvrcpVolumeManager.notifyVolumeChanged(device, volume, safe)` receives the system-scale value.

---

## 2. How Samsung applies the dial

The relevant path on this firmware:

```text
AVRCP report
  -> AvrcpVolumeManager.notifyVolumeChanged(device, systemVolume, safe)
     -> mVolumeMap.put(...)
     -> handler message 1 (MSG_SET_MEDIA_VOLUME_TO_AUDIO)
        -> AudioManager.setStreamVolume(STREAM_MUSIC, volume, flags)
           flags = 0x100040 / 0x100041
                  = FLAG_SHOW_UI | FLAG_BLUETOOTH_ABS_VOLUME
  -> system_server: AudioService.setStreamVolumeWithAttribution(...)
```

The same `FLAG_SHOW_UI` bit is what makes the volume slider appear, which is why suppressing "the
volume change" and "the volume panel" are the same problem.

Blocking only the Bluetooth-side Java calls was not enough: Samsung's final application goes through
`system_server` with the flags above, so the system process is where the change has to be stopped.

---

## 3. The hook layers

| Layer | Process | What it does | Why it exists |
|---|---|---|---|
| `AvrcpVolumeManager.notifyVolumeChanged` | `com.android.bluetooth` | Swallows the report and derives rotation events | Stops the change at the source and provides the detent stream |
| `AudioManager.setStreamVolume` | `com.android.bluetooth` | Blocks calls carrying `FLAG_BLUETOOTH_ABS_VOLUME` for 900 ms after a detent | Catches asynchronous applications that do not pass through the hook above |
| `IAudioService.setA2dpDeviceVolume` | `com.android.bluetooth` | Same block | Samsung's A2DP proxy path |
| `AvrcpVolumeManagerHandler.handleMessage` | `com.android.bluetooth` | Blocks handler message 1 (`MSG_SET_MEDIA_VOLUME_TO_AUDIO`) | The handler applies the volume directly |
| `AudioService.setA2dpDeviceVolume` | `system_server` | Blocks `STREAM_MUSIC` while `cmf.scroll.focus=1` | Belt-and-braces for the system path |
| `AudioService.setStreamVolumeWithAttribution` | `system_server` | Blocks `STREAM_MUSIC` + `0x40` while focused | **The effective block** for flags `0x100040`/`0x100041` |
| `sendMediaKeyEvent`, `MediaSessionManager.dispatchMediaKeyEvent`, `AudioManager.dispatchMediaKeyEvent` | `com.android.bluetooth` | Swallows/quarantines transport keys | Prevents a press from resuming a media app |

The system hook is gated on **`cmf.scroll.focus`**, not `cmf.scroll.enabled`. `enabled` is read
unreliably inside `system_server`; `focus` is published by the daemon specifically for this gate.

---

## 4. Problems and how each was solved

### 4.1 The dial changed the volume

First version: hook `notifyVolumeChanged`, swallow it, and emit a gesture. The volume stayed put, but
the dial's own absolute volume kept moving, so the buds' gain drifted. The first fix was to write the
phone's pinned volume back to the buds after every detent (`sendVolumeChanged`). That kept the gain
constant — and created the next three problems.

### 4.2 The volume slider appeared

Blocking the Bluetooth-side calls was not sufficient: the panel still appeared because
`system_server` applied the change with `FLAG_SHOW_UI`. We added a hook in the System Framework scope
on `AudioService.setStreamVolumeWithAttribution`, matching `STREAM_MUSIC` and the
`FLAG_BLUETOOTH_ABS_VOLUME` bit. This is also why the `system` scope and a **reboot** are required:
system hooks only load at boot.

The gate is `focus`, because `enabled` can read stale or empty inside `system_server`. The daemon
publishes `cmf.scroll.focus=1` only while a configured scrolling app is in front.

### 4.3 A single press started YouTube

The press path leaked transport keys. A lone `ACTION_UP` can reach the last media session and resume
it, so we swallow both key-down and key-up for `NEXT`/`PREV`, and quarantine
`PLAY/PAUSE/NEXT/PREVIOUS` for a short window after a dial press. The keycode that had been missed
was `88` (previous); it is included in the quarantine set.

### 4.4 Detents were missed and arrived seconds late

This was the hardest problem, and the first few fixes made it worse. The symptom, measured with 20
slow detents: 5–6 did nothing, and the rest arrived noticeably late.

The write-back from 4.1 was the cause. Every detent did this:

1. Buds reports `68%` (`vol=102` in system units).
2. Hook emits a gesture and writes the phone volume (`90`) back to the buds.
3. The buds acknowledges the write, then reports its own dial position again.
4. Because the hook had reset its baseline to the phone volume, that follow-up report looked like a
   **new** detent — and triggered another write-back.

The HCI log showed the resulting loop: `Changed`/`Interim` volume reports roughly one second apart
even when the dial was still, with the phone's `SetAbsoluteVolume` in between. That loop produced
phantom scrolls seconds later and, crucially, the write-back also **cancelled a detent that was still
in flight** — the "two detents for one scroll" symptom.

The fixes, in order:

- **Idle clamp (1.2 s).** Clamp only after the dial goes quiet. Better, but user cadence was ~1.4 s,
  so it still fired between detents.
- **Value-keyed echo filter.** Ignore reports equal to the clamp target or the previous value. This
  swallowed **real** detents whenever the next detent happened to produce the pre-clamp value
  (`vol=93` after a clamp from 93), which was most of the remaining loss.
- **No clamp at all.** Accuracy improved, but the dial reached 0/150 and stopped reporting, and the
  buds' gain (the detent beep and loudness) drifted audibly.
- **Final design.** Clamp after **every** accepted detent, but delay the clamp by **220 ms** after the
  last detent so it cannot race a turn; clamp immediately when the dial is ≥130 or ≤20. Ignore only a
  report equal to the clamp target for 100 ms. Treat each change in the reported value as one detent
  (up to two steps per report), and space emitted gestures by 130 ms so the app's rotation coalescing
  does not merge them.

Results on device after the final design:

| Test | Reported detents | Dispatched | Notes |
|---|---:|---:|---|
| 20 up + 21 down | 41 | 40 | ~2.4% lost upstream in the buds |
| 10 up + 10 down | 20 | 20 | 0 stale/cancelled |
| Mixed long run | 71 | 71 | constant gain, no panel |

### 4.5 Rotation stopped after about ten detents

With clamping removed, rotation died after roughly 9–10 detents and only came back after opening the
notification shade / Media output panel. The HCI log showed a clean ramp (`0 → 9 → 18 → … → 150`) and
then **silence at 150**: the buds simply stops reporting at the endpoint. Opening Media output moved
the buds' volume, which is why it recovered.

This is why the clamp exists at all: keeping the dial away from 0/150 is not cosmetic, it is what
keeps rotation alive.

### 4.6 `cmf.scroll.enabled` flickered to 0

The daemon writes `cmf.scroll.enabled` from the app's flag file plus a fresh accessibility heartbeat.
A single unreadable heartbeat poll used to force the property to 0; for that poll the hook stopped
swallowing reports and dropped every detent. The daemon now requires **four consecutive** stale polls
before failing closed, so a transient read race no longer causes a dead second.

### 4.7 Instagram and Reels ignored rapid swipes

Even when every event arrived, Reels ignored roughly a quarter of fast strokes. The feed gesture was
made longer and slower: 35% of the screen, 160 ms, 100 ms settle, and taps were raised to 60 ms. The
queue keeps at most two pending rotations and coalesces same-direction rotations inside 110 ms, by
design, so gestures do not pile up.

### 4.8 Hold-to-2× — investigated, not shipped

The goal was: hold the dial, video plays at 2×, release and it returns to 1×. We tested whether the
firmware exposes a hold.

In Nothing X the dial's **Press and hold** action offers only:

- Noise control
- Voice assistant
- Low lag mode on/off
- No action

None is a media key, but that alone would not matter if the button still sent press/release events.
The HCI capture says it does not:

| Action | AVRCP traffic |
|---|---|
| Tap | `FORWARD (Pushed)` then `FORWARD (Released)` **11 ms** later |
| 1 s hold | the same pair, **30 ms** apart |
| 3 s hold | **nothing** — and `startVoiceRecognitionByHeadset` + `ACTION_VOICE_COMMAND` at the same moment |

Once the hold threshold is crossed the firmware consumes the press and fires its own action. There is
no long press/release pair to time, so a true hold gesture cannot be built from this case with the
current firmware.

### 4.9 System hooks and module updates

- The `system` scope only loads at boot; every system-side change needs a reboot.
- Reinstalling the module APK changes its path on disk. LSPosed keeps the old path in
  `modules_config.db` and silently fails to load the hook. The module must be re-pointed at the new
  `pm path`, and the Bluetooth process restarted (no reboot needed for the Bluetooth scope).
- The app panel only refreshes when it resumes, so `BUDS OFFLINE` can be stale while
  `cmf.dial.buds=1`.

---

## 5. Measurements worth keeping

- Host tests: **289 Java checks** (gesture queue, swipe profiles, camera scoring, zoom policy,
  foreground policy) and **251 + 9 C++ checks** for the daemon policy, normal and sanitizer runs.
- Detent-to-scroll latency in the working build: about **150 ms** (daemon broadcast + accessibility
  stroke + settle).
- Rotation loss: **~2.4%** on a slow 41-detent run, all of it upstream in the buds/AVRCP layer.
- Volume: the phone's media volume never moved during testing; the buds' gain stayed pinned and the
  detent beep stayed constant.

---

## 6. Code map

| Path | Role |
|---|---|
| `lsposed-module/dialhook/src/com/cmf/dialhook/Hook.java` | All hooks, the AVRCP `Rotation` detector, clamp policy, quaran­tine |
| `a11y/src/com/cmf/scroll/ScrollService.java` | Accessibility service, broadcast receiver, gesture dispatch |
| `a11y/src/com/cmf/scroll/GestureQueue.java` | Ordering, staleness, priority, settle and generation safety |
| `a11y/src/com/cmf/scroll/SwipeProfiles.java` | Feed/list geometry and stroke profiles |
| `a11y/src/com/cmf/scroll/CameraButtons.java` | Camera resolver and fallback chain |
| `a11y/src/com/cmf/scroll/ZoomPolicy.java` | Pinch geometry |
| `a11y/src/com/cmf/scroll/ForegroundPackagePolicy.java` | Transient-window filtering |
| `a11y/src/com/cmf/scroll/ScopeConfig.java` | Per-app bindings on disk |
| `daemon/cmf_media_daemon_v22.cpp` | Root bridge: logcat reader, dumpsys focus, config load, broadcasts, logcat child lifecycle |
| `daemon/cmf_media_policy.h` | Pure parsing/policy helpers with host tests |
| `daemon/module.prop`, `daemon/service.sh` | Magisk/KernelSU module that starts and supervises the daemon |

### 6.1 Why the daemon is a root module, not part of the hook

The LSPosed hook runs *inside* `com.android.bluetooth` and `system_server`. It has no process of its
own and no root. It cannot enumerate windows to learn the foreground app, cannot read another
process's logcat at volume, and cannot send the app's signature-protected broadcast. Writing
`cmf.scroll.focus` from there is also subject to SELinux. So the split is:

```text
hook  -> logcat (CMFRotate / CMFMediaKey)
daemon (root) -> dumpsys focus + scope.tsv -> cmf.scroll.focus -> am broadcast
app   -> accessibility gesture
```

The daemon is packaged as a Magisk/KernelSU module because a daemon has to start at boot as root.
The zip contains `module.prop`, `service.sh`, and `bin/arm64|arm/cmf_media_daemon` plus
`libc++_shared.so`, because the binary is dynamically linked against the NDK C++ runtime. `service.sh`
picks the ABI from `uname -m`, exports `LD_LIBRARY_PATH`, rotates the log at 1 MB, restarts the
daemon if it exits, and sets `cmf.scroll.enabled=0` while it is down so a dead daemon fails closed.

CI builds both ABIs with the NDK (`aarch64-linux-android24-clang++`,
`armv7a-linux-androideabi24-clang++`) and attaches `cmf-dial-daemon.zip` to every release.

---

### 6.2 Android 11 compatibility

The only hard Android-13 dependency in the app was `registerReceiver(..., Context.RECEIVER_EXPORTED)`
(API 33). It is now guarded: API 33+ uses the flag overload, API 30–32 uses the four-argument overload.
`minSdk` moved from 33 to 30, and the receiver registration is the only runtime change.

The hook and daemon already target API 24 and contain no Android-13-only calls. What is *not* proven on
Android 11 is Samsung's older Bluetooth stack: the class/method names may differ, `mNativeInterface` /
`sendVolumeChanged` may be absent, and the system volume may not use the 0–150 fine scale. If the scale
is 0–15, the detector still emits one gesture per change but the endpoint thresholds (143/7) and the
10-unit step no longer apply. Those constants should be derived per device before claiming support.

## 7. Open work

- **Logcat is unauthenticated.** Any app with log access can forge `CMFRotate`/`CMFMediaKey` lines.
  A local socket with a permission check would close that.
- **Focus is trusted across a broadcast.** The daemon decides the package; the service trusts it.
  An app switch inside that window can misroute one gesture. A service-side handshake would fix it.
- **Hold-to-2×** needs a firmware that exposes press/release timing, or a different physical input.
- **Rotation at speed.** A very fast flick can still be coalesced by the buds before Android sees it.
  That is a firmware limit, not a queue limit.
