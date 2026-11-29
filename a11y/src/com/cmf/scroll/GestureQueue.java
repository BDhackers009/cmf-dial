package com.cmf.scroll;

import java.util.ArrayList;
import java.util.List;

/**
 * Android-independent semantic gesture scheduler. Callers supply elapsed timestamps and
 * perform the actual accessibility dispatch; this class owns ordering, staleness,
 * preemption, settle timing, and generation-safe retirement.
 */
public final class GestureQueue {
    public static final long ROTATION_DUPLICATE_MS = 110;
    public static final int MAX_PENDING_ROTATIONS = 2;
    public static final int MAX_QUEUED_GESTURES = 4;
    public static final int MAX_LEGACY_QUEUED_GESTURES = 8;
    public static final long NORMAL_STALE_MS = 450;
    public static final long HIGH_STALE_MS = 1000;
    public static final long WATCHDOG_MS = 750;
    public static final long DEFAULT_SETTLE_MS = 60;
    public static final long PINCH_SETTLE_MS = 120;
    public static final int MAX_PACKAGE_BYTES = 128;

    public enum Kind {
        SWIPE_UP, SWIPE_DOWN, TAP, DOUBLE_TAP, PINCH_IN, PINCH_OUT, NORMALIZED_TAP,
        ABSOLUTE_TAP
    }

    public enum Source { ROTATE, PRESS, DOUBLE, LEGACY, CAMERA }
    public enum Priority { NORMAL, HIGH }

    public enum Finish { COMPLETED, CANCELLED, FAILED, WATCHDOG }

    public static final class Metadata {
        public final Source source;
        public final long sequence;

        Metadata(Source source, long sequence) {
            this.source = source;
            this.sequence = sequence;
        }
    }

    public static Source sourceForGesture(String gesture) {
        if ("rotate".equals(gesture)) return Source.ROTATE;
        if ("press".equals(gesture)) return Source.PRESS;
        if ("double".equals(gesture)) return Source.DOUBLE;
        return null;
    }

    /** Missing new-broadcast metadata normalizes to legacy/0/receive-time semantics. */
    public static Metadata classifyMetadata(String gesture, long sequence,
                                            boolean hasGesture, boolean hasSequence,
                                            boolean hasEmittedMs) {
        if (sequence < 0) return null;
        if (!hasGesture || !hasSequence || !hasEmittedMs || sequence == 0) {
            return new Metadata(Source.LEGACY, 0);
        }
        Source source = sourceForGesture(gesture);
        return source == null ? null : new Metadata(source, sequence);
    }

    public static final class Request {
        public final Kind kind;
        public final Source source;
        public final String action;
        public final String packageName;
        public final long sequence;
        public final long enqueueMs;
        public final long emittedMs;
        public final Priority priority;
        public final float relX;
        public final float relY;
        public final int x;
        public final int y;
        public final long settleGapMs;

        private Request(Builder b) {
            kind = b.kind;
            source = b.source;
            action = b.action;
            packageName = b.packageName;
            sequence = b.sequence;
            enqueueMs = b.enqueueMs;
            emittedMs = b.emittedMs;
            priority = source == Source.PRESS || source == Source.DOUBLE
                    ? Priority.HIGH : Priority.NORMAL;
            relX = b.relX;
            relY = b.relY;
            x = b.x;
            y = b.y;
            settleGapMs = b.settleGapMs;
        }

        public Priority priority() { return priority; }

        public static final class Builder {
            private final Kind kind;
            private final Source source;
            private final String action;
            private final String packageName;
            private final long sequence;
            private final long enqueueMs;
            private final long emittedMs;
            private float relX = Float.NaN;
            private float relY = Float.NaN;
            private int x;
            private int y;
            private long settleGapMs;

            public Builder(Kind kind, Source source, String action, String packageName,
                           long sequence, long enqueueMs, long emittedMs) {
                this.kind = kind;
                settleGapMs = defaultSettle(kind);
                this.source = source;
                this.action = action;
                this.packageName = packageName == null ? "" : packageName;
                this.sequence = sequence;
                this.enqueueMs = enqueueMs;
                this.emittedMs = emittedMs;
            }

            public Builder normalizedTap(float x, float y) {
                relX = x;
                relY = y;
                return this;
            }

            public Builder absoluteTap(int x, int y) {
                this.x = x;
                this.y = y;
                return this;
            }

            public Builder settleGap(long gap) {
                settleGapMs = gap;
                return this;
            }

            public Request build() { return new Request(this); }

            private static long defaultSettle(Kind kind) {
                return kind == Kind.PINCH_IN || kind == Kind.PINCH_OUT
                        ? PINCH_SETTLE_MS : DEFAULT_SETTLE_MS;
            }
        }
    }

    public enum SignalType { DISPATCH, WAIT, NONE }

    /** A dispatch ticket, a timed settle wakeup, or a quiet/no-op result. */
    public static final class Signal {
        public final SignalType type;
        public final Request request;
        public final long generation;
        public final long delayMs;
        public final String reason;
        public final boolean accepted;

        private Signal(SignalType type, Request request, long generation,
                       long delayMs, String reason, boolean accepted) {
            this.type = type;
            this.request = request;
            this.generation = generation;
            this.delayMs = delayMs;
            this.reason = reason;
            this.accepted = accepted;
        }

        static Signal dispatch(Active active, String reason) {
            return new Signal(SignalType.DISPATCH, active.request, active.generation, 0, reason, true);
        }

        static Signal wait(long generation, long delayMs) {
            return new Signal(SignalType.WAIT, null, generation, Math.max(0, delayMs), "settle", true);
        }

        static Signal accepted(String reason) {
            return new Signal(SignalType.NONE, null, 0, 0, reason, true);
        }

        public static Signal none(String reason) {
            return new Signal(SignalType.NONE, null, 0, 0, reason, false);
        }
    }

    private static final class Active {
        final Request request;
        final long generation;
        long settleGapMs;

        Active(Request request, long generation) {
            this.request = request;
            this.generation = generation;
            settleGapMs = request.settleGapMs;
        }
    }

    private final Object lock = new Object();
    private final List<Request> pending = new ArrayList<Request>();
    private Active active;
    private long nextGeneration = 1;
    private long nextSettleGeneration = 1;
    private long settleGeneration;
    private long settleUntil;
    private String currentPackage = "";
    private boolean closed;

    /** Enqueues a request and returns an immediate dispatch ticket when one is eligible. */
    public Signal enqueue(Request.Builder builder, long now) {
        return enqueue(builder == null ? null : builder.build(), now);
    }

    public Signal enqueue(Request request, long now) {
        synchronized (lock) {
            if (closed) return Signal.none("closed");
            String invalid = validate(request, now);
            if (invalid != null) return Signal.none(invalid);

            if (!request.packageName.isEmpty()
                    && !request.packageName.equals(currentPackage)) {
                changePackageLocked(request.packageName);
            }

            if (request.source == Source.ROTATE && isRotation(request)) {
                int duplicate = findDuplicateRotationLocked(request);
                if (duplicate >= 0) {
                    pending.set(duplicate, request);
                    return maybeDispatchLocked(now, "rotation_coalesced");
                }
            }

            String reason = request.source == Source.LEGACY ? "legacy_fifo" : "enqueued";
            if (request.priority == Priority.HIGH) {
                int removed = removeLowerPriorityLocked();
                if (removed > 0) reason = "high_priority_preempt";
                int cap = MAX_QUEUED_GESTURES;
                if (pending.size() >= cap) {
                    boolean allHigh = true;
                    for (Request item : pending) {
                        if (item.priority != Priority.HIGH) { allHigh = false; break; }
                    }
                    if (allHigh) return Signal.none("high_priority_queue_full");
                }
            } else if (request.source == Source.LEGACY) {
                // Compatibility exception: legacy UP/DOWN/ACTION requests retain FIFO and
                // the old eight-item tail-drop bound instead of rotation coalescing.
                if (pending.size() >= MAX_LEGACY_QUEUED_GESTURES) {
                    pending.remove(pending.size() - 1);
                    reason = "legacy_tail_drop";
                }
            } else {
                if (isRotation(request)) {
                    int rotations = countRotationsLocked();
                    if (rotations >= MAX_PENDING_ROTATIONS) {
                        int replace = findOldestRotationLocked(request, true);
                        if (replace < 0) replace = findOldestRotationLocked(request, false);
                        if (replace >= 0) {
                            pending.remove(replace);
                            reason = "rotation_backlog_replace";
                        }
                    }
                }
                if (pending.size() >= MAX_QUEUED_GESTURES) {
                    while (pending.size() >= MAX_QUEUED_GESTURES) {
                        pending.remove(pending.size() - 1);
                    }
                    reason = "queue_tail_drop";
                }
            }
            pending.add(request);
            return maybeDispatchLocked(now, reason);
        }
    }

    /** Changes the known foreground package, flushing queued work but not an active stroke. */
    public Signal onPackageChanged(String packageName, long now) {
        synchronized (lock) {
            if (closed || packageName == null || !validPackage(packageName)) {
                return Signal.none("invalid_package");
            }
            changePackageLocked(packageName);
            if (active != null) return Signal.none("active");
            return maybeDispatchLocked(now, "package_changed");
        }
    }

    /** Sets the dispatched profile's post-completion gap before starting the gesture. */
    public boolean setSettleGap(long generation, long gapMs) {
        synchronized (lock) {
            if (active == null || active.generation != generation) return false;
            active.settleGapMs = Math.max(0, Math.min(1000, gapMs));
            return true;
        }
    }

    /** Retires a callback generation exactly once. Late callbacks are harmless. */
    public Signal finish(long generation, long now, Finish finish) {
        synchronized (lock) {
            if (active == null || active.generation != generation) {
                return Signal.none("late_callback");
            }
            Active retired = active;
            active = null;
            long gap = finish == Finish.FAILED ? 0 : retired.settleGapMs;
            if (!retired.request.packageName.isEmpty()
                    && !retired.request.packageName.equals(currentPackage)) gap = 0;
            settleUntil = gap > 0 ? now + gap : 0;
            settleGeneration = gap > 0 ? nextSettleGeneration++ : 0;
            return maybeDispatchLocked(now, "finish_" + finish.name().toLowerCase());
        }
    }

    /** Recovers a lost callback without allowing an old generation to retire new work. */
    public Signal watchdog(long generation, long now) {
        synchronized (lock) {
            if (active == null || active.generation != generation) {
                return Signal.none("late_watchdog");
            }
            Active retired = active;
            active = null;
            long gap = retired.request.packageName.isEmpty()
                    || retired.request.packageName.equals(currentPackage)
                    ? retired.settleGapMs : 0;
            settleUntil = gap > 0 ? now + gap : 0;
            settleGeneration = gap > 0 ? nextSettleGeneration++ : 0;
            return maybeDispatchLocked(now, "watchdog");
        }
    }

    /** Runs a scheduled settle only if its generation is still current. */
    public Signal tickSettle(long generation, long now) {
        synchronized (lock) {
            if (closed || active != null || settleGeneration != generation) {
                return Signal.none("stale_settle");
            }
            if (now < settleUntil) return waitLocked(now);
            settleGeneration = 0;
            settleUntil = 0;
            return maybeDispatchLocked(now, "settle_elapsed");
        }
    }

    /** Manual/fake-clock tick used by host tests and non-Handler embedders. */
    public Signal tick(long now) {
        synchronized (lock) {
            if (closed || active != null) return Signal.none("active");
            if (settleUntil > now) return waitLocked(now);
            settleUntil = 0;
            settleGeneration = 0;
            return maybeDispatchLocked(now, "tick");
        }
    }

    /** Flushes queued work and logically retires the active generation on shutdown. */
    public void close() {
        synchronized (lock) {
            closed = true;
            pending.clear();
            active = null;
            settleUntil = 0;
            settleGeneration = 0;
        }
    }

    public int pendingCount() { synchronized (lock) { return pending.size(); } }
    public boolean hasActive() { synchronized (lock) { return active != null; } }
    public long activeGeneration() { synchronized (lock) { return active == null ? 0 : active.generation; } }
    public long activeRequestSequence() {
        synchronized (lock) { return active == null ? 0 : active.request.sequence; }
    }
    public Kind activeRequestKind() {
        synchronized (lock) { return active == null ? null : active.request.kind; }
    }
    public String currentPackage() { synchronized (lock) { return currentPackage; } }

    /** Package-private monitor hook lets the host test prove accessors share the mutation lock. */
    Object mutationMonitorForTesting() { return lock; }

    public static String validate(Request r, long now) {
        if (r == null) return "null_request";
        if (r.kind == null || r.source == null || r.action == null || r.action.isEmpty()) {
            return "invalid_request";
        }
        if (r.sequence < 0 || r.enqueueMs < 0 || r.emittedMs < 0) return "invalid_time";
        if (r.emittedMs > r.enqueueMs || r.emittedMs > now) return "future_emitted";
        if (r.sequence > 0 && r.emittedMs == 0) return "implausible_emitted";
        if (!r.packageName.isEmpty() && !validPackage(r.packageName)) return "invalid_package";
        long age = now - r.emittedMs;
        long stale = r.priority == Priority.HIGH ? HIGH_STALE_MS : NORMAL_STALE_MS;
        if (age > stale) return "stale";
        if (r.kind == Kind.NORMALIZED_TAP
                && (!Float.isFinite(r.relX) || !Float.isFinite(r.relY)
                    || r.relX < 0f || r.relX > 1f || r.relY < 0f || r.relY > 1f)) {
            return "invalid_normalized_tap";
        }
        return null;
    }

    public static boolean validPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.length() > MAX_PACKAGE_BYTES) return false;
        for (int i = 0; i < pkg.length(); i++) {
            char c = pkg.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_')) return false;
        }
        return true;
    }

    private void changePackageLocked(String packageName) {
        if (packageName.equals(currentPackage)) return;
        currentPackage = packageName;
        pending.clear();
        settleUntil = 0;
        settleGeneration = 0;
        if (active != null && (active.request.packageName.isEmpty()
                || !active.request.packageName.equals(packageName))) {
            active.settleGapMs = 0;
        }
    }

    private Signal maybeDispatchLocked(long now, String reason) {
        pruneStaleLocked(now);
        if (active != null) return Signal.accepted(reason);
        Request next = takeNextLocked();
        if (next == null) {
            if (settleUntil > now) return waitLocked(now);
            settleUntil = 0;
            settleGeneration = 0;
            return Signal.none("idle");
        }
        if (next.priority == Priority.HIGH) {
            settleUntil = 0;
            settleGeneration = 0;
        } else if (settleUntil > now) {
            pending.add(0, next);
            return waitLocked(now);
        }
        settleUntil = 0;
        settleGeneration = 0;
        active = new Active(next, nextGeneration++);
        return Signal.dispatch(active, reason);
    }

    private Signal waitLocked(long now) {
        return Signal.wait(settleGeneration, settleUntil - now);
    }

    private Request takeNextLocked() {
        int best = -1;
        for (int i = 0; i < pending.size(); i++) {
            Request candidate = pending.get(i);
            if (best < 0 || candidate.priority == Priority.HIGH
                    && pending.get(best).priority != Priority.HIGH) best = i;
        }
        return best < 0 ? null : pending.remove(best);
    }

    private void pruneStaleLocked(long now) {
        for (int i = pending.size() - 1; i >= 0; i--) {
            Request item = pending.get(i);
            long limit = item.priority == Priority.HIGH ? HIGH_STALE_MS : NORMAL_STALE_MS;
            if (now - item.emittedMs > limit) pending.remove(i);
        }
    }

    private int findDuplicateRotationLocked(Request request) {
        for (int i = pending.size() - 1; i >= 0; i--) {
            Request item = pending.get(i);
            if (isRotation(item) && item.kind == request.kind
                    && item.packageName.equals(request.packageName)
                    && request.enqueueMs - item.enqueueMs <= ROTATION_DUPLICATE_MS) return i;
        }
        return -1;
    }

    private int countRotationsLocked() {
        int count = 0;
        for (Request item : pending) if (isRotation(item)) count++;
        return count;
    }

    private int findOldestRotationLocked(Request request, boolean sameDirection) {
        for (int i = 0; i < pending.size(); i++) {
            Request item = pending.get(i);
            if (isRotation(item) && (!sameDirection || item.kind == request.kind)) return i;
        }
        return -1;
    }

    private int removeLowerPriorityLocked() {
        int removed = 0;
        for (int i = pending.size() - 1; i >= 0; i--) {
            if (pending.get(i).priority != Priority.HIGH) {
                pending.remove(i);
                removed++;
            }
        }
        return removed;
    }

    private static boolean isRotation(Request request) {
        return request.source == Source.ROTATE
                && (request.kind == Kind.SWIPE_UP || request.kind == Kind.SWIPE_DOWN);
    }
}
