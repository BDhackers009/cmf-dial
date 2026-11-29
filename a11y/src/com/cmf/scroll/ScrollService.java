package com.cmf.scroll;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

public class ScrollService extends AccessibilityService {
    private static final String TAG = "CMFScroll";
    private static final String TRIGGER_PERMISSION = "com.cmf.scroll.permission.TRIGGER";

    private BroadcastReceiver receiver;
    private volatile boolean propEnabled = false;
    private volatile boolean polling = false;
    private Thread poller;
    private ScopeConfig scopeConfig;
    private DaemonLink daemonLink;
    private final Handler learnHandler = new Handler();
    private final Handler gestureHandler = new Handler();
    private final GestureQueue gestureQueue = new GestureQueue();
    private final ZoomPolicy zoomPolicy = new ZoomPolicy();
    private Runnable settleWake;
    private long settleWakeGeneration;
    private Runnable watchdogWake;
    private long watchdogWakeGeneration;
    private volatile String publishedPackage = "";
    private String profilePackage = "";
    private SwipeProfiles.Profile cachedProfile = SwipeProfiles.Profile.FEED;
    private boolean profileClassified;
    private long profileExpiresMs;
    private boolean profileScanScheduled;
    private Runnable profileScanWake;
    private String learnPkg;
    private String learnRole;
    private Runnable learnTimeout;

    @Override
    protected void onServiceConnected() {
        if (receiver != null) {
            if (daemonLink != null) daemonLink.heartbeat(System.currentTimeMillis());
            publishForegroundPackage(null);
            return;
        }

        scopeConfig = new ScopeConfig(this);
        daemonLink = new DaemonLink(this);
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                if ("com.cmf.scroll.LEARN".equals(a)) {
                    startLearn(i.getStringExtra("pkg"), i.getStringExtra("role"));
                    return;
                }
                if (!propEnabled) return;
                if ("com.cmf.scroll.UP".equals(a)) swipe(true);
                else if ("com.cmf.scroll.DOWN".equals(a)) swipe(false);
                else if ("com.cmf.scroll.ACTION".equals(a)) handleAction(i);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction("com.cmf.scroll.UP");
        f.addAction("com.cmf.scroll.DOWN");
        f.addAction("com.cmf.scroll.ACTION");
        f.addAction("com.cmf.scroll.LEARN");
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, TRIGGER_PERMISSION, null, Context.RECEIVER_EXPORTED);
        } else {
            // API 30-32 have no receiver flags; the four-argument overload is equivalent.
            registerReceiver(receiver, f, TRIGGER_PERMISSION, null);
        }

        polling = true;
        poller = new Thread(new Runnable() {
            @Override public void run() {
                while (polling) {
                    propEnabled = readProp();
                    if (daemonLink != null) daemonLink.heartbeat(System.currentTimeMillis());
                    try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
                }
            }
        });
        poller.setDaemon(true);
        poller.start();
        if (daemonLink != null) daemonLink.heartbeat(System.currentTimeMillis());
        publishForegroundPackage(null);
    }

    private void publishForegroundPackage(CharSequence eventPackage) {
        if (daemonLink == null) return;
        String rootPackage = "";
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null) {
                CharSequence pkg = root.getPackageName();
                if (pkg != null) rootPackage = pkg.toString();
            }
        } catch (Throwable t) {
            Log.d(TAG, "foreground root unavailable " + t);
        } finally {
            recycle(root);
        }
        String windowPackage = foregroundPackageFromWindows();
        String packageName = ForegroundPackagePolicy.choose(rootPackage, windowPackage);
        if (packageName.length() == 0 && eventPackage != null) {
            packageName = ForegroundPackagePolicy.choose("", eventPackage.toString());
        }
        if (!GestureQueue.validPackage(packageName)) {
            Log.d(TAG, "handoff event=ignore root=" + rootPackage
                    + " event=" + (eventPackage == null ? "" : eventPackage.toString()));
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean changed = !packageName.equals(publishedPackage);
        publishedPackage = packageName;
        if (changed) {
            gestureQueue.onPackageChanged(packageName, now);
            resetProfile(packageName);
        }
        daemonLink.publishFocus(packageName, now);
        Log.d(TAG, "handoff event=publish pkg=" + packageName + " changed=" + changed
                + " elapsedMs=" + now);
    }

    private String foregroundPackageFromWindows() {
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return "";
            String best = "";
            int bestScore = -1;
            for (AccessibilityWindowInfo window : windows) {
                if (window == null) continue;
                try {
                    if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo root = window.getRoot();
                    if (root == null) continue;
                    try {
                        CharSequence pkg = root.getPackageName();
                        if (pkg == null) continue;
                        String name = pkg.toString();
                        if (ForegroundPackagePolicy.isTransient(name)) continue;
                        int score = (window.isActive() ? 10 : 0) + (window.isFocused() ? 5 : 0);
                        if (score > bestScore) {
                            bestScore = score;
                            best = name;
                        }
                    } finally {
                        recycle(root);
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { window.recycle(); } catch (Throwable ignored) {}
                }
            }
            return best;
        } catch (Throwable t) {
            Log.d(TAG, "foreground window list unavailable " + t);
            return "";
        }
    }

    private boolean readProp() {
        Process p = null;
        java.io.BufferedReader r = null;
        try {
            p = new ProcessBuilder("/system/bin/getprop", "cmf.scroll.enabled")
                    .redirectErrorStream(true).start();
            r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            boolean finished = p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            String line = finished ? r.readLine() : null;
            return finished && line != null && "1".equals(line.trim());
        } catch (Throwable t) {
            return false;
        } finally {
            closeQuietly(r);
            closeProcess(p);
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        try { if (c != null) c.close(); } catch (Throwable ignored) {}
    }

    private static void closeProcess(Process p) {
        if (p == null) return;
        closeQuietly(p.getInputStream());
        closeQuietly(p.getErrorStream());
        closeQuietly(p.getOutputStream());
        p.destroy();
    }

    private static final long TAP_MS = 60;

    private static final class WindowSnapshot {
        final Rect bounds = new Rect();
        String packageName = "";
        boolean rootAvailable;
        boolean activeBounds;
        boolean tallVerticalScrollable;
    }

    private WindowSnapshot captureWindowSnapshot() {
        return captureWindowSnapshot(false);
    }

    private WindowSnapshot captureWindowSnapshot(boolean scanVerticalEvidence) {
        WindowSnapshot snapshot = new WindowSnapshot();
        CameraScoring.Bounds rootBounds = null;
        CameraScoring.Bounds windowBounds = null;
        CameraScoring.Bounds displayBounds = null;
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
            if (root != null) {
                snapshot.rootAvailable = true;
                CharSequence pkg = root.getPackageName();
                if (pkg != null) snapshot.packageName = pkg.toString();
                Rect bounds = new Rect();
                root.getBoundsInScreen(bounds);
                if (validBounds(bounds)) {
                    rootBounds = cameraBounds(bounds);
                    if (scanVerticalEvidence) {
                        snapshot.tallVerticalScrollable = hasTallVerticalScrollable(
                                root, 0, bounds, new ProfileScanCounter());
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "active window snapshot unavailable " + t);
        } finally {
            recycle(root);
        }
        if (rootBounds == null) {
            try {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null && !windows.isEmpty() && windows.get(0) != null) {
                    Rect bounds = new Rect();
                    windows.get(0).getBoundsInScreen(bounds);
                    if (validBounds(bounds)) windowBounds = cameraBounds(bounds);
                }
            } catch (Throwable t) {
                Log.d(TAG, "window bounds unavailable " + t);
            }
        }
        if (rootBounds == null && windowBounds == null) {
            try {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) {
                    displayBounds = new CameraScoring.Bounds(
                            0, 0, dm.widthPixels, dm.heightPixels);
                }
            } catch (Throwable t) {
                Log.d(TAG, "display bounds unavailable " + t);
            }
        }
        CameraScoring.BoundsSnapshot selected = CameraScoring.selectBounds(
                rootBounds, windowBounds, displayBounds);
        snapshot.activeBounds = selected.activeWindow();
        if (selected.bounds != null) {
            snapshot.bounds.set(selected.bounds.left, selected.bounds.top,
                    selected.bounds.right, selected.bounds.bottom);
        }
        return snapshot;
    }

    private static boolean validBounds(Rect bounds) {
        return bounds != null && bounds.right > bounds.left && bounds.bottom > bounds.top;
    }

    private static CameraScoring.Bounds cameraBounds(Rect bounds) {
        return new CameraScoring.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom);
    }

    private Rect gestureBounds() {
        WindowSnapshot snapshot = captureWindowSnapshot();
        return snapshot.activeBounds ? new Rect(snapshot.bounds) : null;
    }

    private static final class ProfileScanCounter {
        int visited;
    }

    private static boolean hasTallVerticalScrollable(AccessibilityNodeInfo node, int depth,
                                                     Rect window, ProfileScanCounter counter) {
        if (node == null || depth > SwipeProfiles.MAX_DEPTH
                || counter.visited >= SwipeProfiles.MAX_NODES) return false;
        counter.visited++;
        try {
            if (node.isVisibleToUser() && node.isScrollable()
                    && exposesVerticalScroll(node)) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                int height = bounds.bottom - bounds.top;
                int windowHeight = window.bottom - window.top;
                if (height > 0 && windowHeight > 0
                        && height >= (int) (windowHeight * SwipeProfiles.MIN_SCROLLABLE_HEIGHT)) {
                    return true;
                }
            }
            int count = node.getChildCount();
            for (int i = 0; i < count && counter.visited < SwipeProfiles.MAX_NODES; i++) {
                AccessibilityNodeInfo child = null;
                try {
                    child = node.getChild(i);
                    if (hasTallVerticalScrollable(child, depth + 1, window, counter)) return true;
                } catch (Throwable ignored) {
                } finally {
                    recycle(child);
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean exposesVerticalScroll(AccessibilityNodeInfo node) {
        try {
            List<AccessibilityAction> actions = node.getActionList();
            if (actions == null) return false;
            for (AccessibilityAction action : actions) {
                if (action != null && (action.getId() == AccessibilityNodeInfo.ACTION_SCROLL_UP
                        || action.getId() == AccessibilityNodeInfo.ACTION_SCROLL_DOWN)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private SwipeProfiles.Profile profileForDispatch(String packageName, long now) {
        if (packageName == null || packageName.isEmpty()) return SwipeProfiles.Profile.FEED;
        if (!packageName.equals(profilePackage)) resetProfile(packageName);
        if (SwipeProfiles.knownFeed(packageName)) {
            cachedProfile = SwipeProfiles.Profile.FEED;
            profileClassified = true;
            profileExpiresMs = now + SwipeProfiles.PROFILE_CACHE_MS;
            return cachedProfile;
        }
        if (profileClassified && now < profileExpiresMs) return cachedProfile;
        // R5: without a measured first-action p95 gate, preserve feed geometry on the first
        // unknown-package dispatch and classify only afterward.
        return SwipeProfiles.Profile.FEED;
    }

    private void resetProfile(String packageName) {
        if (profileScanWake != null) gestureHandler.removeCallbacks(profileScanWake);
        profileScanWake = null;
        profileScanScheduled = false;
        profilePackage = packageName == null ? "" : packageName;
        cachedProfile = SwipeProfiles.Profile.FEED;
        profileClassified = false;
        profileExpiresMs = 0;
        zoomPolicy.reset();
    }

    private void scheduleProfileClassification(final String packageName) {
        if (packageName == null || packageName.isEmpty()
                || SwipeProfiles.knownFeed(packageName) || profileScanScheduled) return;
        profileScanScheduled = true;
        profileScanWake = new Runnable() {
            @Override public void run() {
                profileScanWake = null;
                profileScanScheduled = false;
                if (!packageName.equals(profilePackage)) return;
                WindowSnapshot snapshot = captureWindowSnapshot(true);
                String actual = snapshot.packageName.isEmpty() ? packageName : snapshot.packageName;
                if (!packageName.equals(actual)) {
                    resetProfile(actual);
                    return;
                }
                cachedProfile = SwipeProfiles.classify(packageName,
                        snapshot.tallVerticalScrollable);
                profileClassified = true;
                profileExpiresMs = SystemClock.elapsedRealtime() + SwipeProfiles.PROFILE_CACHE_MS;
                Log.d(TAG, "profile event=classified pkg=" + packageName
                        + " profile=" + cachedProfile + " first_dispatch_deferred=true");
            }
        };
        gestureHandler.postDelayed(profileScanWake, 0);
    }

    private GestureQueue.Signal enqueueSemantic(GestureQueue.Kind kind,
            GestureQueue.Source source, String action, String pkg, long sequence,
            long emittedMs, float relX, float relY, int x, int y) {
        long now = SystemClock.elapsedRealtime();
        if ((pkg == null || pkg.length() == 0) && !publishedPackage.isEmpty()) {
            pkg = publishedPackage;
        }
        GestureQueue.Request.Builder builder = new GestureQueue.Request.Builder(
                kind, source, action, pkg, sequence, now, emittedMs);
        if (kind == GestureQueue.Kind.NORMALIZED_TAP) builder.normalizedTap(relX, relY);
        if (kind == GestureQueue.Kind.ABSOLUTE_TAP) builder.absoluteTap(x, y);
        GestureQueue.Signal signal = gestureQueue.enqueue(builder.build(), now);
        Log.d(TAG, "queue event=enqueue kind=" + kind + " source=" + source
                + " seq=" + sequence + " reason=" + signal.reason);
        applyQueueSignal(signal);
        return signal;
    }

    private void swipe(boolean up) {
        enqueueSemantic(up ? GestureQueue.Kind.SWIPE_UP : GestureQueue.Kind.SWIPE_DOWN,
                GestureQueue.Source.LEGACY, up ? "swipe_up" : "swipe_down",
                "", 0, SystemClock.elapsedRealtime(), Float.NaN, Float.NaN, 0, 0);
    }

    private void applyQueueSignal(GestureQueue.Signal signal) {
        if (signal == null) return;
        if (signal.type == GestureQueue.SignalType.DISPATCH) {
            dispatchSemantic(signal.request, signal.generation);
        } else if (signal.type == GestureQueue.SignalType.WAIT) {
            scheduleSettle(signal);
        } else {
            Log.d(TAG, "queue event=signal generation=" + signal.generation
                    + " reason=" + signal.reason);
        }
    }

    private void scheduleSettle(final GestureQueue.Signal signal) {
        if (settleWake != null) gestureHandler.removeCallbacks(settleWake);
        settleWakeGeneration = signal.generation;
        settleWake = new Runnable() {
            @Override public void run() {
                if (settleWakeGeneration != signal.generation) return;
                settleWake = null;
                applyQueueSignal(gestureQueue.tickSettle(signal.generation,
                        SystemClock.elapsedRealtime()));
            }
        };
        gestureHandler.postDelayed(settleWake, signal.delayMs);
    }

    private void scheduleWatchdog(final long generation) {
        if (watchdogWake != null) gestureHandler.removeCallbacks(watchdogWake);
        watchdogWakeGeneration = generation;
        watchdogWake = new Runnable() {
            @Override public void run() {
                if (watchdogWakeGeneration != generation) return;
                watchdogWake = null;
                long sequence = gestureQueue.activeRequestSequence();
                GestureQueue.Signal signal = gestureQueue.watchdog(generation,
                        SystemClock.elapsedRealtime());
                Log.d(TAG, "queue event=watchdog seq=" + sequence + " generation=" + generation
                        + " reason=" + signal.reason);
                applyQueueSignal(signal);
            }
        };
        gestureHandler.postDelayed(watchdogWake, GestureQueue.WATCHDOG_MS);
    }

    private void dispatchSemantic(GestureQueue.Request request, final long generation) {
        WindowSnapshot snapshot = captureWindowSnapshot();
        if (!validBounds(snapshot.bounds)) {
            Log.d(TAG, "queue event=drop seq=" + request.sequence + " reason=invalid_bounds");
            applyQueueSignal(gestureQueue.finish(generation,
                    SystemClock.elapsedRealtime(), GestureQueue.Finish.FAILED));
            return;
        }
        String snapshotPackage = ForegroundPackagePolicy.isTransient(snapshot.packageName)
                ? publishedPackage : snapshot.packageName;
        if (!request.packageName.isEmpty()) {
            // The root daemon already resolved the foreground package, applied scope, and
            // validated it before broadcasting. Accessibility window snapshots can be stale on
            // Samsung (observed: Reddit retained while Instagram was focused), so they must not
            // veto an authoritative daemon package.
            Log.d(TAG, "queue event=package_source seq=" + request.sequence + " source=daemon");
        }

        if ((request.kind == GestureQueue.Kind.NORMALIZED_TAP
                || request.kind == GestureQueue.Kind.ABSOLUTE_TAP)
                && !snapshot.activeBounds) {
            Log.d(TAG, "queue event=drop seq=" + request.sequence + " reason=no_active_window");
            applyQueueSignal(gestureQueue.finish(generation,
                    SystemClock.elapsedRealtime(), GestureQueue.Finish.FAILED));
            return;
        }

        ZoomPolicy.State zoomState = null;
        try {
            Rect b = snapshot.bounds;
            int w = b.right - b.left;
            int h = b.bottom - b.top;
            GestureDescription gesture;
            String dispatchPackage = request.packageName.isEmpty()
                    ? snapshotPackage : request.packageName;
            if (!dispatchPackage.isEmpty() && !dispatchPackage.equals(profilePackage)) {
                resetProfile(dispatchPackage);
            }
            SwipeProfiles.Profile dispatchedProfile = null;
            long settleGap = GestureQueue.DEFAULT_SETTLE_MS;
            if (request.kind == GestureQueue.Kind.SWIPE_UP
                    || request.kind == GestureQueue.Kind.SWIPE_DOWN) {
                boolean up = request.kind == GestureQueue.Kind.SWIPE_UP;
                dispatchedProfile = profileForDispatch(dispatchPackage,
                        SystemClock.elapsedRealtime());
                SwipeProfiles.Geometry geometry = SwipeProfiles.geometry(dispatchedProfile, up,
                        new SwipeProfiles.Bounds(b.left, b.top, b.right, b.bottom));
                if (geometry == null) throw new IllegalStateException("invalid swipe bounds");
                Path path = new Path();
                path.moveTo(geometry.start.x, geometry.start.y);
                path.lineTo(geometry.end.x, geometry.end.y);
                gesture = new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(
                                path, 0, geometry.durationMs))
                        .build();
                settleGap = geometry.settleGapMs;
            } else if (request.kind == GestureQueue.Kind.TAP
                    || request.kind == GestureQueue.Kind.DOUBLE_TAP) {
                int x = b.left + (int) (w * 0.5f);
                // Preserve the verified Reels point: below creator/play controls and above captions.
                int y = b.top + (int) (h * 0.55f);
                Path first = new Path();
                first.moveTo(clampX(x, b), clampY(y, b));
                GestureDescription.Builder builder = new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(first, 0, TAP_MS));
                if (request.kind == GestureQueue.Kind.DOUBLE_TAP) {
                    Path second = new Path();
                    second.moveTo(clampX(x, b), clampY(y, b));
                    builder.addStroke(new GestureDescription.StrokeDescription(second, 120, TAP_MS));
                }
                gesture = builder.build();
            } else if (request.kind == GestureQueue.Kind.NORMALIZED_TAP) {
                int x = clampX(b.left + Math.round(request.relX * w), b);
                int y = clampY(b.top + Math.round(request.relY * h), b);
                gesture = tapGesture(x, y, TAP_MS);
                settleGap = 0;
            } else if (request.kind == GestureQueue.Kind.ABSOLUTE_TAP) {
                if (request.x < b.left || request.x >= b.right
                        || request.y < b.top || request.y >= b.bottom) {
                    Log.d(TAG, "queue event=drop seq=" + request.sequence
                            + " reason=absolute_tap_out_of_bounds");
                    applyQueueSignal(gestureQueue.finish(generation,
                            SystemClock.elapsedRealtime(), GestureQueue.Finish.FAILED));
                    return;
                }
                gesture = tapGesture(request.x, request.y, TAP_MS);
                settleGap = 0;
            } else {
                boolean zoomIn = request.kind == GestureQueue.Kind.PINCH_IN;
                zoomState = zoomPolicy.captureState();
                ZoomPolicy.Plan plan = zoomPolicy.plan(zoomIn, request.enqueueMs,
                        displayDensity(), new ZoomPolicy.Bounds(b.left, b.top, b.right, b.bottom));
                if (plan == null) throw new IllegalStateException("invalid zoom plan");
                Path left = new Path();
                left.moveTo(plan.leftStart.x, plan.leftStart.y);
                left.lineTo(plan.leftEnd.x, plan.leftEnd.y);
                Path right = new Path();
                right.moveTo(plan.rightStart.x, plan.rightStart.y);
                right.lineTo(plan.rightEnd.x, plan.rightEnd.y);
                gesture = new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(left, 0, plan.durationMs))
                        .addStroke(new GestureDescription.StrokeDescription(right, 0, plan.durationMs))
                        .build();
                settleGap = plan.settleGapMs;
                Log.d(TAG, "zoom event=dispatch seq=" + request.sequence
                        + " travel=" + plan.travel + " factor=" + plan.factor);
            }

            gestureQueue.setSettleGap(generation, settleGap);
            if (settleWake != null) gestureHandler.removeCallbacks(settleWake);
            settleWake = null;
            settleWakeGeneration = 0;
            scheduleWatchdog(generation);
            Log.d(TAG, "queue event=dispatch seq=" + request.sequence
                    + " generation=" + generation + " kind=" + request.kind);
            boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription d) {
                    finishSemantic(generation, GestureQueue.Finish.COMPLETED);
                }
                @Override public void onCancelled(GestureDescription d) {
                    finishSemantic(generation, GestureQueue.Finish.CANCELLED);
                }
            }, null);
            Log.d(TAG, "queue event=dispatch_result seq=" + request.sequence
                    + " generation=" + generation + " accepted=" + accepted);
            if (accepted) zoomState = null;
            if (accepted && dispatchedProfile != null) {
                scheduleProfileClassification(dispatchPackage);
            }
            if (!accepted) {
                if (zoomState != null) zoomPolicy.restoreState(zoomState);
                finishSemantic(generation, GestureQueue.Finish.FAILED);
            }
        } catch (Throwable t) {
            if (zoomState != null) zoomPolicy.restoreState(zoomState);
            Log.d(TAG, "queue event=dispatch_error seq=" + request.sequence + " error=" + t);
            finishSemantic(generation, GestureQueue.Finish.FAILED);
        }
    }

    private void finishSemantic(long generation, GestureQueue.Finish finish) {
        if (watchdogWakeGeneration == generation && watchdogWake != null) {
            gestureHandler.removeCallbacks(watchdogWake);
            watchdogWake = null;
        }
        long sequence = gestureQueue.activeGeneration() == generation
                ? gestureQueue.activeRequestSequence() : -1;
        GestureQueue.Signal signal = gestureQueue.finish(generation,
                SystemClock.elapsedRealtime(), finish);
        Log.d(TAG, "queue event=finish seq=" + sequence + " generation=" + generation
                + " finish=" + finish + " reason=" + signal.reason);
        applyQueueSignal(signal);
    }

    private static GestureDescription tapGesture(int x, int y, long duration) {
        Path path = new Path();
        path.moveTo(x, y);
        return new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                .build();
    }

    private float displayDensity() {
        try {
            float density = getResources().getDisplayMetrics().density;
            return density > 0f ? density : 1f;
        } catch (Throwable t) {
            return 1f;
        }
    }

    private static int clampX(int value, Rect bounds) {
        return Math.max(bounds.left, Math.min(bounds.right - 1, value));
    }

    private static int clampY(int value, Rect bounds) {
        return Math.max(bounds.top, Math.min(bounds.bottom - 1, value));
    }

    private static void recycle(AccessibilityNodeInfo node) {
        try { if (node != null) node.recycle(); } catch (Throwable ignored) {}
    }

    boolean tapAt(int x, int y) {
        WindowSnapshot snapshot = captureWindowSnapshot();
        if (!snapshot.activeBounds || !validBounds(snapshot.bounds)
                || x < snapshot.bounds.left || x >= snapshot.bounds.right
                || y < snapshot.bounds.top || y >= snapshot.bounds.bottom) {
            Log.d(TAG, "tap rejected: absolute point outside active bounds");
            return false;
        }
        String pkg = snapshot.packageName.isEmpty() ? publishedPackage : snapshot.packageName;
        GestureQueue.Signal signal = enqueueSemantic(GestureQueue.Kind.ABSOLUTE_TAP,
                GestureQueue.Source.CAMERA, "camera_tap", pkg, 0,
                SystemClock.elapsedRealtime(), Float.NaN, Float.NaN, x, y);
        return signal.accepted;
    }

    CameraScoring.Bounds activeCameraBounds() {
        WindowSnapshot snapshot = captureWindowSnapshot();
        return snapshot.activeBounds && validBounds(snapshot.bounds)
                ? new CameraScoring.Bounds(snapshot.bounds.left, snapshot.bounds.top,
                        snapshot.bounds.right, snapshot.bounds.bottom) : null;
    }

    boolean queueCameraTap(GestureQueue.Request original, GestureQueue.Kind kind,
                           float relX, float relY, int x, int y) {
        if (original == null) return false;
        GestureQueue.Signal signal = enqueueSemantic(kind, original.source, original.action,
                original.packageName, original.sequence, original.emittedMs,
                relX, relY, x, y);
        return signal.accepted;
    }

    private void handleAction(Intent i) {
        String action = i.getStringExtra("action");
        if (action == null) {
            Log.d(TAG, "action missing, ignoring");
            return;
        }
        // Accessibility window events can be missed when the service connects during an app
        // transition. Refresh the real active window on every action so the handoff cannot stay
        // empty or stale even when no later TYPE_WINDOW_STATE_CHANGED arrives.
        publishForegroundPackage(null);
        Log.d(TAG, "action " + action);
        if ("swipe_up".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.SWIPE_UP);
        } else if ("swipe_down".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.SWIPE_DOWN);
        } else if ("tap_center".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.TAP);
        } else if ("double_tap_center".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.DOUBLE_TAP);
        } else if ("zoom_in".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.PINCH_IN);
        } else if ("zoom_out".equals(action)) {
            handleGestureAction(i, action, GestureQueue.Kind.PINCH_OUT);
        } else if ("play_pause".equals(action)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        } else if ("next_track".equals(action)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        } else if ("prev_track".equals(action)) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        } else if ("back".equals(action)) {
            globalAction(GLOBAL_ACTION_BACK);
        } else if ("home".equals(action)) {
            globalAction(GLOBAL_ACTION_HOME);
        } else if ("recents".equals(action)) {
            globalAction(GLOBAL_ACTION_RECENTS);
        } else if ("lock_screen".equals(action)) {
            globalAction(GLOBAL_ACTION_LOCK_SCREEN);
        } else if ("flashlight".equals(action)) {
            toggleTorch();
        } else if ("open_app".equals(action)) {
            openApp(i.getStringExtra("pkg"));
        } else if ("shutter".equals(action) || "flip_camera".equals(action)) {
            handleCameraAction(i, action);
        } else if ("none".equals(action)) {
            Log.d(TAG, "action=none ignoring");
        } else {
            Log.d(TAG, "action unknown ignoring action=" + action);
        }
    }

    private static final class ActionMetadata {
        final String packageName;
        final long sequence;
        final GestureQueue.Source source;
        final long enqueueMs;
        final long emittedMs;

        ActionMetadata(String packageName, long sequence, GestureQueue.Source source,
                       long enqueueMs, long emittedMs) {
            this.packageName = packageName;
            this.sequence = sequence;
            this.source = source;
            this.enqueueMs = enqueueMs;
            this.emittedMs = emittedMs;
        }
    }

    private ActionMetadata parseActionMetadata(Intent intent) {
        String pkg = intent.getStringExtra("pkg");
        long sequence = intent.getLongExtra("seq", 0);
        if (pkg != null && !pkg.isEmpty() && !GestureQueue.validPackage(pkg)) {
            Log.d(TAG, "queue event=drop seq=" + sequence + " reason=invalid_package");
            return null;
        }
        long now = SystemClock.elapsedRealtime();
        String gesture = intent.getStringExtra("gesture");
        GestureQueue.Metadata metadata = GestureQueue.classifyMetadata(gesture, sequence,
                intent.hasExtra("gesture"), intent.hasExtra("seq"), intent.hasExtra("emittedMs"));
        if (metadata == null) {
            Log.d(TAG, "queue event=drop seq=" + sequence + " reason=invalid_metadata");
            return null;
        }
        sequence = metadata.sequence;
        long emittedMs = now;
        if (metadata.source != GestureQueue.Source.LEGACY) {
            emittedMs = intent.getLongExtra("emittedMs", 0);
            if (emittedMs <= 0 || emittedMs > now) {
                Log.d(TAG, "queue event=drop seq=" + sequence + " reason=invalid_emitted_time");
                return null;
            }
        }
        return new ActionMetadata(pkg == null ? "" : pkg, sequence, metadata.source,
                now, emittedMs);
    }

    private void handleGestureAction(Intent intent, String action, GestureQueue.Kind kind) {
        ActionMetadata metadata = parseActionMetadata(intent);
        if (metadata == null) return;
        enqueueSemantic(kind, metadata.source, action, metadata.packageName,
                metadata.sequence, metadata.emittedMs, Float.NaN, Float.NaN, 0, 0);
    }

    private void handleCameraAction(Intent intent, String action) {
        ActionMetadata metadata = parseActionMetadata(intent);
        if (metadata == null) return;
        String pkg = metadata.packageName;
        if (pkg.isEmpty() && !publishedPackage.isEmpty()) pkg = publishedPackage;
        GestureQueue.Request original = new GestureQueue.Request.Builder(
                GestureQueue.Kind.TAP, metadata.source, action, pkg, metadata.sequence,
                metadata.enqueueMs, metadata.emittedMs).build();
        String invalid = GestureQueue.validate(original, SystemClock.elapsedRealtime());
        if (invalid != null) {
            Log.d(TAG, "camera event=drop seq=" + metadata.sequence + " reason=" + invalid);
            return;
        }
        CameraButtons.Resolution resolution = CameraButtons.resolve(
                this, scopeConfig, pkg, action, original);
        if (resolution.status == CameraButtons.Status.SUCCEEDED) {
            Log.d(TAG, "camera event=resolved seq=" + metadata.sequence + " action=" + action
                    + " source=" + resolution.source + " priority=" + resolution.priority);
            return;
        }

        Log.d(TAG, "camera event=unresolved seq=" + metadata.sequence + " action=" + action
                + " status=" + resolution.status + " root_fallback=deferred");
    }

    private void mediaKey(int code) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                Log.d(TAG, "no AudioManager");
                return;
            }
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            Log.d(TAG, "media key code=" + code);
        } catch (Throwable t) {
            Log.d(TAG, "media key error " + t);
        }
    }

    private void globalAction(int action) {
        try {
            boolean r = performGlobalAction(action);
            Log.d(TAG, "global action " + action + " result=" + r);
        } catch (Throwable t) {
            Log.d(TAG, "global action error " + t);
        }
    }

    private boolean torchOn = false;
    private String torchCameraId = null;

    private void toggleTorch() {
        boolean next = !torchOn;
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                Log.d(TAG, "no CameraManager");
                return;
            }
            String id = torchCameraId;
            if (id == null) id = findTorchCamera(cm);
            if (id == null) {
                Log.d(TAG, "no torch camera");
                return;
            }
            torchCameraId = id;
            cm.setTorchMode(id, next);
            torchOn = next;
            Log.d(TAG, "torch " + (next ? "on" : "off") + " id=" + id);
        } catch (Throwable t) {
            Log.d(TAG, "torch error " + t);
        }
    }

    private String findTorchCamera(CameraManager cm) {
        String[] ids = cm.getCameraIdList();
        for (String id : ids) {
            try {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
                Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) return id;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void setTorchOff() {
        if (torchCameraId == null) return;
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            if (cm != null) cm.setTorchMode(torchCameraId, false);
            Log.d(TAG, "torch off on destroy");
        } catch (Throwable t) {
            Log.d(TAG, "torch off error " + t);
        }
        torchOn = false;
    }

    private void openApp(String pkg) {
        if (pkg == null || pkg.length() == 0) {
            Log.d(TAG, "open_app missing pkg, ignoring");
            return;
        }
        try {
            PackageManager pm = getPackageManager();
            Intent launch = pm == null ? null : pm.getLaunchIntentForPackage(pkg);
            if (launch == null) {
                Log.d(TAG, "open_app no launch intent pkg=" + pkg);
                return;
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launch);
            Log.d(TAG, "open_app pkg=" + pkg);
        } catch (Throwable t) {
            Log.d(TAG, "open_app error " + t);
        }
    }

    private void startLearn(String pkg, String role) {
        if (pkg == null || pkg.length() == 0
                || (!"shutter".equals(role) && !"flip".equals(role))) {
            Log.d(TAG, "learn request invalid pkg=" + pkg + " role=" + role);
            return;
        }
        stopLearnTimeout();
        learnPkg = pkg;
        learnRole = role;
        learnTimeout = new Runnable() {
            @Override public void run() {
                if (learnPkg != null) {
                    Log.d(TAG, "learn timed out pkg=" + learnPkg + " role=" + learnRole);
                    clearLearn();
                }
            }
        };
        learnHandler.postDelayed(learnTimeout, 60000);
        Log.d(TAG, "learn waiting pkg=" + pkg + " role=" + role + " timeout=60s");
    }

    private void stopLearnTimeout() {
        if (learnTimeout != null) {
            learnHandler.removeCallbacks(learnTimeout);
            learnTimeout = null;
        }
    }

    private void clearLearn() {
        stopLearnTimeout();
        learnPkg = null;
        learnRole = null;
    }

    @Override protected void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            publishForegroundPackage(event.getPackageName());
            return;
        }
        if (event.getEventType() != AccessibilityEvent.TYPE_VIEW_CLICKED
                || learnPkg == null || scopeConfig == null) return;
        CharSequence eventPackage = event.getPackageName();
        if (eventPackage == null || !learnPkg.equals(eventPackage.toString())) return;

        AccessibilityNodeInfo source = null;
        try {
            source = event.getSource();
            if (source == null) return;
            String viewId = source.getViewIdResourceName();
            CharSequence desc = source.getContentDescription();
            CharSequence cls = source.getClassName();
            Rect bounds = new Rect();
            source.getBoundsInScreen(bounds);
            int x = (bounds.left + bounds.right) / 2;
            int y = (bounds.top + bounds.bottom) / 2;
            String role = learnRole;
            String pkg = learnPkg;
            Rect active = gestureBounds();
            double relX = Double.NaN;
            double relY = Double.NaN;
            if (validBounds(active)) {
                relX = (x - active.left) / (double) (active.right - active.left);
                relY = (y - active.top) / (double) (active.bottom - active.top);
            }
            boolean saved = scopeConfig.saveLearnedNode(pkg, role, viewId,
                    desc == null ? "" : desc.toString(),
                    cls == null ? "" : cls.toString(), x, y, relX, relY);
            Log.d(TAG, "learn captured pkg=" + pkg + " role=" + role
                    + " viewId=" + viewId + " desc=" + desc + " cls=" + cls
                    + " center=" + x + "," + y + " saved=" + saved);
            clearLearn();
        } catch (Throwable t) {
            Log.d(TAG, "learn capture error " + t);
        } finally {
            try { if (source != null) source.recycle(); } catch (Throwable ignored) {}
        }
    }

    @Override protected void onInterrupt() {}

    @Override public void onDestroy() {
        clearLearn();
        if (daemonLink != null) daemonLink.seal();
        polling = false;
        if (poller != null) {
            poller.interrupt();
            boolean interrupted = false;
            while (poller.isAlive()) {
                try { poller.join(); } catch (InterruptedException ignored) { interrupted = true; }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
        gestureQueue.close();
        if (settleWake != null) gestureHandler.removeCallbacks(settleWake);
        if (watchdogWake != null) gestureHandler.removeCallbacks(watchdogWake);
        if (profileScanWake != null) gestureHandler.removeCallbacks(profileScanWake);
        settleWake = null;
        watchdogWake = null;
        profileScanWake = null;
        profileScanScheduled = false;
        setTorchOff();
        try {
            if (receiver != null) unregisterReceiver(receiver);
        } catch (Throwable ignored) {
        }
        receiver = null;
        if (daemonLink != null) daemonLink.close();
        super.onDestroy();
    }
}
