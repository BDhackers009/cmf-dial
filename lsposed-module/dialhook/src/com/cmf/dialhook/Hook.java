package com.cmf.dialhook;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

public class Hook implements IXposedHookLoadPackage {

    private static java.lang.reflect.Method propGet;
    private static boolean propInit = false;
    private static long lastCheck = 0;
    private static boolean lastValue = false;
    private static long addrLastCheck = 0;
    private static String addrLastValue = "";
    private static boolean addrLogged = false;
    private static volatile long suppressAbsVolumeUntilNs = 0L;
    private static volatile long suppressMediaUntilNs = 0L;
    private static final long RECENT_EVENT_NS = 900_000_000L;

    private static synchronized String addrFilter() {
        long now = System.nanoTime() / 1000000L;
        if (now - addrLastCheck >= 5000) {
            addrLastCheck = now;
            if (!propInit) {
                propInit = true;
                try {
                    Class<?> sp = Class.forName("android.os.SystemProperties");
                    propGet = sp.getMethod("get", String.class);
                } catch (Throwable t) {
                    XposedBridge.log("CMFDialHook: SystemProperties unavailable: " + t);
                }
            }
            if (propGet != null) {
                try {
                    Object v = propGet.invoke(null, "cmf.dial.addr");
                    String value = v == null ? "" : String.valueOf(v).trim();
                    addrLastValue = value;
                } catch (Throwable ignored) {
                    addrLastValue = "";
                }
            } else {
                addrLastValue = "";
            }
        }
        if (!addrLogged) {
            addrLogged = true;
            XposedBridge.log("CMFDialHook: addr filter="
                    + (addrLastValue.length() == 0 ? "any" : addrLastValue));
        }
        return addrLastValue;
    }

    private static String property(String key) {
        try {
            return android.os.SystemProperties.get(key, "");
        } catch (Throwable t) {
            if (!propInit) {
                propInit = true;
                try {
                    Class<?> sp = Class.forName("android.os.SystemProperties");
                    propGet = sp.getMethod("get", String.class);
                } catch (Throwable ignored) {}
            }
            if (propGet == null) return "";
            try {
                Object v = propGet.invoke(null, key);
                return v == null ? "" : String.valueOf(v);
            } catch (Throwable ignored) {
                return "";
            }
        }
    }

    private static synchronized boolean enabled() {
        long now = System.nanoTime() / 1000000L;
        if (now - lastCheck < 500) return lastValue;
        lastCheck = now;
        lastValue = "1".equals(property("cmf.scroll.enabled"));
        return lastValue;
    }



    private static long focusLastCheck = 0;
    private static boolean focusLastValue = false;

    private static synchronized boolean focus() {
        long now = System.nanoTime() / 1000000L;
        if (now - focusLastCheck < 300) return focusLastValue;
        focusLastCheck = now;
        focusLastValue = "1".equals(property("cmf.scroll.focus"));
        return focusLastValue;
    }

    private static int phoneVolume(Object manager) {
        try {
            return (Integer) manager.getClass().getMethod("getStreamVolume").invoke(manager);
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: volume read failed: " + t);
            return -1;
        }
    }

    private static boolean sendVolume(Object manager, Object device, int phoneVol) {
        try {
            Class<?> vm = manager.getClass();
            int avrcp = (Integer) vm.getMethod("systemToAvrcpVolume", int.class)
                    .invoke(null, phoneVol);
            Object ni = vm.getField("mNativeInterface").get(manager);
            Class<?> bd = device.getClass();
            ni.getClass().getMethod("sendVolumeChanged", bd, int.class)
                    .invoke(ni, device, avrcp);
            return true;
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: resync failed: " + t);
            return false;
        }
    }

    /**
     * AVRCP absolute-volume detector.
     *
     * The buds report their dial position as an absolute volume, one report per detent,
     * and they stop reporting once the dial sits at 0 or 150. Each accepted detent is
     * therefore clamped back to the phone's pinned volume, which keeps the buds off the
     * endpoints and keeps their gain (and the detent beep) constant. The clamp is delayed
     * briefly so it cannot land between two quick detents and cancel one of them, and the
     * buds' acknowledgement of the clamp is ignored by value.
     */
    static final class Rotation {
        static final long DETENT_GATE_MS = 90;
        static final long ENDPOINT_REPEAT_MS = 700;
        static final long EMIT_SPACING_MS = 130;
        static final long CLAMP_DELAY_MS = 220;
        static final long CLAMP_ECHO_MS = 100;
        static final int ENDPOINT_HIGH = 143;
        static final int ENDPOINT_LOW = 7;
        static final int HARD_CLAMP_HIGH = 130;
        static final int HARD_CLAMP_LOW = 20;
        static final int STEP_UNITS = 10;
        static final int MAX_STEPS = 2;

        private volatile int lastVolume = -1;
        private String lastAddr;
        private final java.util.ArrayDeque<Integer> pending =
                new java.util.ArrayDeque<Integer>();
        private long lastEventMs;
        private long lastEmitMs;
        private long echoUntil;
        private int echoTarget = -1;
        private volatile long clampAt;
        private volatile boolean clampPending;
        private Thread emitter;
        private volatile Object manager;
        private volatile Object device;
        private boolean handledFeatureActive;

        synchronized void handle(XC_MethodHook.MethodHookParam p) {
            try {
                if (p.args == null || p.args.length < 2) return;
                Object dev = p.args[0];
                String addr = null;
                if (dev != null) {
                    try {
                        addr = (String) dev.getClass().getMethod("getAddress").invoke(dev);
                    } catch (Throwable ignored) {}
                }
                String filter = addrFilter();
                if (addr == null
                        || (filter.length() > 0 && !filter.equalsIgnoreCase(addr))) return;
                if (!(p.args[1] instanceof Integer)) return;
                int vol = (Integer) p.args[1];
                long now = System.nanoTime() / 1000000L;

                boolean isEnabled = enabled();
                boolean isFocused = isEnabled && focus();
                if (!isEnabled || !isFocused) {
                    // Outside the feature the dial must behave like a normal volume dial.
                    lastAddr = addr;
                    lastVolume = vol;
                    lastEventMs = now;
                    handledFeatureActive = false;
                    echoUntil = 0;
                    echoTarget = -1;
                    clampPending = false;
                    clampAt = 0;
                    manager = p.thisObject;
                    device = dev;
                    synchronized (pending) {
                        pending.clear();
                    }
                    return;
                }

                if (!handledFeatureActive) {
                    handledFeatureActive = true;
                    lastEventMs = now;
                }
                if (!addr.equalsIgnoreCase(lastAddr)) {
                    // AvrcpVolumeManager serves every connected device. Never carry a delta
                    // baseline or queued step from one address to another.
                    clampToPhone();
                    lastAddr = addr;
                    lastVolume = vol;
                    lastEventMs = now;
                    echoUntil = 0;
                    echoTarget = -1;
                    clampPending = false;
                    clampAt = 0;
                    manager = p.thisObject;
                    device = dev;
                    synchronized (pending) {
                        pending.clear();
                    }
                    p.setResult(null);
                    return;
                }

                if (now < echoUntil && vol == echoTarget) {
                    p.setResult(null);
                    return;
                }

                int previous = lastVolume;
                int steps = 0;
                String why;
                if (previous < 0) {
                    why = "baseline";
                } else if (vol != previous) {
                    steps = Math.round((vol - previous) / (float) STEP_UNITS);
                    if (steps > MAX_STEPS) steps = MAX_STEPS;
                    if (steps < -MAX_STEPS) steps = -MAX_STEPS;
                    if (steps == 0) steps = vol > previous ? 1 : -1;
                    why = (steps > 0 ? "up+" : "down") + Math.abs(steps);
                } else if (now - lastEventMs >= ENDPOINT_REPEAT_MS && vol >= ENDPOINT_HIGH) {
                    steps = 1;
                    why = "endpoint_up";
                } else if (now - lastEventMs >= ENDPOINT_REPEAT_MS && vol <= ENDPOINT_LOW) {
                    steps = -1;
                    why = "endpoint_down";
                } else {
                    why = "duplicate";
                }
                lastVolume = vol;
                manager = p.thisObject;
                device = dev;

                if (steps == 0) {
                    p.setResult(null);
                    return;
                }
                if (now - lastEventMs < DETENT_GATE_MS) {
                    p.setResult(null);
                    return;
                }
                lastEventMs = now;
                clampPending = true;
                clampAt = now + ((vol >= HARD_CLAMP_HIGH || vol <= HARD_CLAMP_LOW)
                        ? 0 : CLAMP_DELAY_MS);
                suppressAbsVolumeUntilNs = System.nanoTime() + RECENT_EVENT_NS;
                for (int i = 0; i < Math.abs(steps); i++) {
                    emitStep(steps > 0 ? 1 : -1);
                }
                p.setResult(null);
                logEvent("detent " + (steps > 0 ? "NEXT" : "PREV")
                        + " vol=" + vol + " prev=" + previous + " " + why);
            } catch (Throwable t) {
                XposedBridge.log("CMFDialHook: rotate hook error: " + t);
            }
        }

        private void emitStep(int dir) {
            synchronized (pending) {
                if (pending.size() > 2) pending.removeFirst();
                pending.add(dir);
            }
            startEmitter();
        }

        private synchronized void startEmitter() {
            if (emitter != null) return;
            emitter = new Thread(new Runnable() {
                @Override public void run() { emitLoop(); }
            }, "CMFDialEmit");
            emitter.setDaemon(true);
            emitter.start();
        }

        private void emitLoop() {
            boolean wasFocused = true;
            while (true) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    return;
                }
                if (!focus() || !enabled()) {
                    synchronized (Rotation.this) {
                        synchronized (pending) {
                            pending.clear();
                        }
                        clampPending = false;
                        clampAt = 0;
                        handledFeatureActive = false;
                        lastEventMs = System.nanoTime() / 1000000L;
                        if (wasFocused) {
                            wasFocused = false;
                            clampToPhone();
                        }
                    }
                    continue;
                }
                if (!wasFocused) {
                    synchronized (Rotation.this) {
                        // Entering the feature: adopt the buds' current position as baseline.
                        handledFeatureActive = true;
                        lastEventMs = System.nanoTime() / 1000000L;
                        wasFocused = true;
                    }
                }
                int dir = 0;
                synchronized (pending) {
                    long now = System.nanoTime() / 1000000L;
                    if (!pending.isEmpty()) {
                        if (now - lastEmitMs < EMIT_SPACING_MS) continue;
                        lastEmitMs = now;
                        dir = pending.removeFirst();
                    }
                }
                if (dir != 0) {
                    logRotate(dir > 0 ? "NEXT" : "PREV");
                    continue;
                }
                synchronized (Rotation.this) {
                    long now = System.nanoTime() / 1000000L;
                    synchronized (pending) {
                        // A detent may have arrived after the empty-queue check. Clamp only
                        // after all already-accepted steps, never between two detents.
                        if (!pending.isEmpty() || !clampPending || now < clampAt) continue;
                        clampPending = false;
                    }
                    clampToPhone();
                }
            }
        }

        private synchronized void clampToPhone() {
            Object m = manager;
            Object d = device;
            if (m == null || d == null) return;
            int phoneVol = phoneVolume(m);
            if (phoneVol < 0) return;
            if (!sendVolume(m, d, phoneVol)) return;
            lastVolume = phoneVol;
            echoTarget = phoneVol;
            echoUntil = System.nanoTime() / 1000000L + CLAMP_ECHO_MS;
        }
    }

    private static void logRotate(String kind) {
        try {
            Class<?> logCls = Class.forName("android.util.Log");
            logCls.getMethod("d", String.class, String.class)
                    .invoke(null, "CMFRotate", kind);
        } catch (Throwable ignored) {}
    }

    /** Local logcat only: XposedBridge.log is an IPC call and must stay off the event path. */
    private static java.lang.reflect.Method logEventMethod;

    private static void logEvent(String message) {
        try {
            java.lang.reflect.Method m = logEventMethod;
            if (m == null) {
                m = Class.forName("android.util.Log").getMethod(
                        "d", String.class, String.class);
                logEventMethod = m;
            }
            m.invoke(null, "CMFDialHook", message);
        } catch (Throwable ignored) {}
    }

    private static void hookRotation(final LoadPackageParam lp) {
        try {
            addrFilter();
            Class<?> cls = Class.forName(
                    "com.android.bluetooth.avrcp.AvrcpVolumeManager", false, lp.classLoader);
            final Rotation rotation = new Rotation();
            XposedBridge.hookAllMethods(cls, "notifyVolumeChanged", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    rotation.handle(p);
                }
            });
            XposedBridge.log("CMFDialHook: hooked AvrcpVolumeManager.notifyVolumeChanged (rotation)");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: rotation hook failed: " + t);
        }
    }

    private static void hookSender(final LoadPackageParam lp, final String className) {
        try {
            Class<?> cls = Class.forName(className, false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "sendMediaKeyEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled()) return;
                        int key = -1;
                        boolean pushed = true;
                        for (Object a : p.args) {
                            if (a instanceof Integer) {
                                int v = (Integer) a;
                                if (v == 75 || v == 76) key = v;
                            } else if (a instanceof Boolean) {
                                pushed = (Boolean) a;
                            }
                        }
                        if (key != 75 && key != 76) return;
                        suppressMediaUntilNs = System.nanoTime() + RECENT_EVENT_NS;
                        // Swallow the key-up as well: a lone ACTION_UP reaches the last
                        // media session and resumes it (seen: double press started YT Music).
                        if (!pushed) { p.setResult(null); return; }
                        String kind = (key == 75) ? "NEXT" : "PREV";
                        try {
                            Class<?> logCls = Class.forName("android.util.Log");
                            logCls.getMethod("d", String.class, String.class)
                                    .invoke(null, "CMFMediaKey", kind);
                        } catch (Throwable ignored) {}
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: swallowed " + className + " " + kind);
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: media hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked " + className + ".sendMediaKeyEvent");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: failed on " + className + ": " + t);
        }
    }


    private static void hookMediaSessionManager(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName("android.media.session.MediaSessionManager", false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "dispatchMediaKeyEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled()) return;
                        int code = -1, action = -1;
                        for (Object a : p.args) {
                            if (a == null) continue;
                            if ("android.view.KeyEvent".equals(a.getClass().getName())) {
                                try {
                                    code = (Integer) a.getClass().getMethod("getKeyCode").invoke(a);
                                    action = (Integer) a.getClass().getMethod("getAction").invoke(a);
                                } catch (Throwable ignored) {}
                            }
                        }
                        boolean transport = code == 75 || code == 76 || code == 85
                                || code == 87 || code == 88 || code == 89
                                || code == 126 || code == 127;
                        if (!transport) return;
                        if (!(System.nanoTime() < suppressMediaUntilNs) && !focus()) return;
                        String kind = (code == 87) ? "NEXT" : (code == 88) ? "PREV"
                                : (code == 85 || code == 126 || code == 127) ? "PLAY"
                                : null;
                        if (kind != null && action == 0) {
                            try {
                                Class<?> logCls = Class.forName("android.util.Log");
                                logCls.getMethod("d", String.class, String.class)
                                        .invoke(null, "CMFMediaKey", kind);
                            } catch (Throwable ignored) {}
                            XposedBridge.log("CMFDialHook: MediaSessionManager " + kind);
                        }
                        p.setResult(null);
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: MSM hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked MediaSessionManager.dispatchMediaKeyEvent");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: MediaSessionManager hook failed: " + t);
        }
    }


    private static void hookAudioManager(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName("android.media.AudioManager", false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "dispatchMediaKeyEvent", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled()) return;
                        int code = -1, action = -1;
                        for (Object a : p.args) {
                            if (a == null) continue;
                            if ("android.view.KeyEvent".equals(a.getClass().getName())) {
                                try {
                                    code = (Integer) a.getClass().getMethod("getKeyCode").invoke(a);
                                    action = (Integer) a.getClass().getMethod("getAction").invoke(a);
                                } catch (Throwable ignored) {}
                            }
                        }
                        boolean recentMedia = System.nanoTime() < suppressMediaUntilNs;
                        if ((code == 85 || code == 126 || code == 127) && recentMedia) {
                            p.setResult(null);
                            XposedBridge.log("CMFDialHook: quarantined leaked PLAY/PAUSE");
                            return;
                        }
                        String kind = (code == 87) ? "NEXT" : (code == 89) ? "PREV" : null;
                        if (kind == null) return;
                        if (action == 0) {
                            try {
                                Class<?> logCls = Class.forName("android.util.Log");
                                logCls.getMethod("d", String.class, String.class)
                                        .invoke(null, "CMFMediaKey", kind);
                            } catch (Throwable ignored) {}
                            XposedBridge.log("CMFDialHook: AudioManager " + kind);
                        }
                        p.setResult(null);
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: AM hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked AudioManager.dispatchMediaKeyEvent");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: AudioManager hook failed: " + t);
        }
    }

    private static void hookAbsoluteVolumeApplication(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName("android.media.AudioManager", false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "setStreamVolume", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled() || p.args == null || p.args.length < 3) return;
                        if (!(p.args[0] instanceof Integer) || !(p.args[2] instanceof Integer)) return;
                        int stream = (Integer) p.args[0];
                        int flags = (Integer) p.args[2];
                        // STREAM_MUSIC and FLAG_BLUETOOTH_ABS_VOLUME (0x40). Samsung applies the
                        // AVRCP change asynchronously, so remember a recent detent instead of
                        // depending on focus still being true at this later call.
                        boolean recentDetent = System.nanoTime() < suppressAbsVolumeUntilNs;
                        if (stream != 3 || (flags & 0x40) == 0) return;
                        if (!recentDetent && !focus()) return;
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: suppressed Bluetooth absolute volume"
                                + (recentDetent ? " (recent detent)" : " (focused)"));
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: absolute volume hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked AudioManager.setStreamVolume absolute-volume guard");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: absolute volume guard failed: " + t);
        }
    }

    private static void hookA2dpVolumeProxy(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName("android.media.IAudioService$Stub$Proxy",
                    false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "setA2dpDeviceVolume", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled() || p.args == null || p.args.length < 4) return;
                        if (!(p.args[1] instanceof Integer) || !(p.args[3] instanceof Integer)) return;
                        int stream = (Integer) p.args[1];
                        int flags = (Integer) p.args[3];
                        if (stream != 3) return;
                        boolean recentDetent = System.nanoTime() < suppressAbsVolumeUntilNs;
                        if (!recentDetent && !focus()) return;
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: blocked IAudioService.setA2dpDeviceVolume"
                                + " flags=0x" + Integer.toHexString(flags)
                                + (recentDetent ? " recent" : " focused"));
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: A2DP volume proxy error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked IAudioService.setA2dpDeviceVolume");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: A2DP volume proxy hook failed: " + t);
        }
    }

    private static void hookVolumeHandler(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName(
                    "com.android.bluetooth.avrcp.AvrcpVolumeManager$AvrcpVolumeManagerHandler",
                    false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "handleMessage", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled() || p.args == null || p.args.length == 0) return;
                        Object msg = p.args[0];
                        if (msg == null) return;
                        java.lang.reflect.Field whatField = msg.getClass().getField("what");
                        int what = whatField.getInt(msg);
                        // Samsung MSG_VOLUME_CHANGED applies AVRCP volume to STREAM_MUSIC.
                        if (what != 1) return;
                        boolean recentDetent = System.nanoTime() < suppressAbsVolumeUntilNs;
                        if (!recentDetent && !focus()) return;
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: blocked AVRCP volume handler"
                                + (recentDetent ? " (recent detent)" : " (focused)"));
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: volume handler hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked AvrcpVolumeManagerHandler.handleMessage");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: volume handler hook failed: " + t);
        }
    }

    private static void hookSystemAudio(final LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName("com.android.server.audio.AudioService",
                    false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "setA2dpDeviceVolume", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (!enabled() || !focus() || p.args == null || p.args.length < 2) return;
                        if (!(p.args[1] instanceof Integer)) return;
                        int stream = (Integer) p.args[1];
                        if (stream != 3) return;
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: blocked AudioService.setA2dpDeviceVolume");
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: system audio hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked AudioService.setA2dpDeviceVolume (system)");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: system audio hook failed: " + t);
        }
        try {
            Class<?> cls = Class.forName("com.android.server.audio.AudioService",
                    false, lp.classLoader);
            XposedBridge.hookAllMethods(cls, "setStreamVolumeWithAttribution", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    try {
                        if (p.args == null || p.args.length < 3) return;
                        if (!(p.args[0] instanceof Integer) || !(p.args[2] instanceof Integer)) return;
                        int stream = (Integer) p.args[0];
                        int flags = (Integer) p.args[2];
                        if (stream != 3 || (flags & 0x40) == 0) return;
                        boolean focused = focus();
                        XposedBridge.log("CMFDialHook: system volume candidate flags=0x"
                                + Integer.toHexString(flags) + " focus=" + focused);
                        if (!focused) return;
                        p.setResult(null);
                        XposedBridge.log("CMFDialHook: blocked setStreamVolumeWithAttribution"
                                + " flags=0x" + Integer.toHexString(flags));
                    } catch (Throwable t) {
                        XposedBridge.log("CMFDialHook: volume attribution hook error: " + t);
                    }
                }
            });
            XposedBridge.log("CMFDialHook: hooked AudioService.setStreamVolumeWithAttribution");
        } catch (Throwable t) {
            XposedBridge.log("CMFDialHook: volume attribution hook failed: " + t);
        }
    }

    @Override
    public void handleLoadPackage(LoadPackageParam lp) throws Throwable {
        if ("android".equals(lp.packageName)) {
            hookSystemAudio(lp);
            return;
        }
        if (!"com.android.bluetooth".equals(lp.packageName)) return;

        hookSender(lp, "com.android.bluetooth.avrcp.AvrcpTargetService");
        hookSender(lp, "com.android.bluetooth.avrcp.AvrcpNativeInterface");
        hookMediaSessionManager(lp);
        hookAudioManager(lp);
        hookRotation(lp);
        hookAbsoluteVolumeApplication(lp);
        hookVolumeHandler(lp);
        hookA2dpVolumeProxy(lp);
    }
}
