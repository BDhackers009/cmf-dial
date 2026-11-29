package com.cmf.scroll;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Dependency-free deterministic tests; no Android runtime and no timing sleeps. */
public final class GestureQueueTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        firstRequestIsImmediate();
        rotationDuplicatesCollapseToNewest();
        rotationBacklogIsBoundedAndLatestUseful();
        highPriorityPreemptsButPreservesPressAndDouble();
        pressMappedSwipesDoNotRotationCoalesce();
        fullHighPriorityQueueDropsNewest();
        legacyRequestsRetainFifoAndTailDropCompatibility();
        packageChangeFlushesOldQueuedWork();
        staleFutureAndImplausibleTimesAreRejected();
        settleGapAndHighPriorityBypassAreGenerationSafe();
        completionCancellationFailureAndWatchdogRetireOnce();
        closeFlushesAndLateCallbacksAreHarmless();
        normalizedTapValidation();
        fullNormalQueueKeepsIncomingRequest();
        newWorkReclaimsTotalCapFromLegacyBacklog();
        incompleteMetadataNormalizesToLegacy();
        directValidationUsesCurrentTime();
        accessorsUseMutationMonitor();
        System.out.println("GestureQueueTest: " + checks + " checks passed");
    }

    private static void firstRequestIsImmediate() {
        GestureQueue q = new GestureQueue();
        GestureQueue.Signal s = q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.ROTATE, 1, "com.app", 1000), 1000);
        equal(GestureQueue.SignalType.DISPATCH, s.type, "first request dispatches");
        equal(1, s.request.sequence, "first sequence");
        equal(0, s.delayMs, "no first-action settle delay");
        check(q.hasActive(), "active generation is retained");
    }

    private static void rotationDuplicatesCollapseToNewest() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                2, "com.app", 1050), 1050);
        GestureQueue.Signal s = q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.ROTATE, 3, "com.app", 1080), 1080);
        equal("rotation_coalesced", s.reason, "coalescing is reported");
        equal(1, q.pendingCount(), "one pending duplicate remains");
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1100, GestureQueue.Finish.COMPLETED);
        equal(3, q.activeRequestSequence(), "newer duplicate replaces older request");
    }

    private static void rotationBacklogIsBoundedAndLatestUseful() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                2, "com.app", 1010), 1010);
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                3, "com.app", 1020), 1020);
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                4, "com.app", 1030), 1030);
        equal(2, q.pendingCount(), "same-direction replacement keeps cap at two");
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                5, "com.app", 1040), 1040);
        equal(2, q.pendingCount(), "opposite-direction replacement keeps cap at two");
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1050, GestureQueue.Finish.COMPLETED);
        equal(4, q.activeRequestSequence(), "oldest same-direction rotation was replaced");
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1060, GestureQueue.Finish.COMPLETED);
        equal(5, q.activeRequestSequence(), "newest opposite-direction work remains");
    }

    private static void highPriorityPreemptsButPreservesPressAndDouble() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                2, "com.app", 1010), 1010);
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.CAMERA,
                3, "com.app", 1020), 1020);
        GestureQueue.Signal press = q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.PRESS, 4, "com.app", 1030), 1030);
        equal("high_priority_preempt", press.reason, "lower-priority queue is preempted");
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.DOUBLE,
                5, "com.app", 1040), 1040);
        equal(2, q.pendingCount(), "press and double never erase each other");
        equal(1, q.activeRequestSequence(), "active stroke is not cancelled");
        q.setSettleGap(q.activeGeneration(), 100);
        GestureQueue.Signal next = q.finish(q.activeGeneration(), 1050,
                GestureQueue.Finish.COMPLETED);
        equal(GestureQueue.SignalType.DISPATCH, next.type, "high priority bypasses settle");
        equal(4, next.request.sequence, "press runs first");
        next = q.finish(next.generation, 1060, GestureQueue.Finish.COMPLETED);
        equal(5, next.request.sequence, "double runs second without coalescing");
    }

    private static void pressMappedSwipesDoNotRotationCoalesce() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.PRESS,
                3, "com.app", 1020), 1020);
        equal(2, q.pendingCount(), "press actions mapped to swipes remain distinct high-priority work");
        q.setSettleGap(q.activeGeneration(), 100);
        GestureQueue.Signal next = q.finish(q.activeGeneration(), 1030,
                GestureQueue.Finish.COMPLETED);
        equal(2, next.request.sequence, "first press-mapped swipe dispatches first");
    }

    private static void fullHighPriorityQueueDropsNewest() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.app", 1000), 1000);
        for (int i = 2; i <= 5; i++) {
            q.enqueue(request(GestureQueue.Kind.TAP, i % 2 == 0
                    ? GestureQueue.Source.PRESS : GestureQueue.Source.DOUBLE,
                    i, "com.app", 1000 + i), 1000 + i);
        }
        equal(4, q.pendingCount(), "four high-priority requests fit");
        GestureQueue.Signal dropped = q.enqueue(request(GestureQueue.Kind.TAP,
                GestureQueue.Source.PRESS, 6, "com.app", 1010), 1010);
        equal(GestureQueue.SignalType.NONE, dropped.type, "newest high-priority request drops");
        equal("high_priority_queue_full", dropped.reason, "drop reason is explicit");
        equal(4, q.pendingCount(), "earlier press/double work is preserved");
    }

    private static void legacyRequestsRetainFifoAndTailDropCompatibility() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        for (int i = 2; i <= 9; i++) {
            q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.LEGACY,
                    0, "com.app", 1000 + i), 1000 + i);
        }
        equal(8, q.pendingCount(), "legacy bound remains eight and duplicates are FIFO");
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.LEGACY,
                0, "com.app", 1010), 1010);
        equal(8, q.pendingCount(), "full legacy queue drops tail and appends incoming");
        q.setSettleGap(q.activeGeneration(), 0);
        long generation = q.activeGeneration();
        q.finish(generation, 1011, GestureQueue.Finish.COMPLETED);
        List<Long> order = new ArrayList<Long>();
        List<GestureQueue.Kind> kinds = new ArrayList<GestureQueue.Kind>();
        while (q.hasActive()) {
            order.add(q.activeRequestSequence());
            kinds.add(q.activeRequestKind());
            generation = q.activeGeneration();
            q.setSettleGap(generation, 0);
            q.finish(generation, 1012, GestureQueue.Finish.COMPLETED);
        }
        equal(8, order.size(), "all retained legacy requests dispatch");
        equal(0L, order.get(0).longValue(), "legacy sequence zero is first-class");
        equal(0L, order.get(order.size() - 1).longValue(), "incoming legacy request is retained");
        equal(GestureQueue.Kind.SWIPE_DOWN, kinds.get(kinds.size() - 1),
                "incoming legacy kind survived tail drop");
        check(order.get(0).equals(order.get(1)), "legacy duplicates were not coalesced");
    }

    private static void packageChangeFlushesOldQueuedWork() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.old", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                2, "com.old", 1010), 1010);
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                3, "com.old", 1020), 1020);
        q.onPackageChanged("com.new", 1030);
        equal(0, q.pendingCount(), "package change flushes queued old work");
        check(q.hasActive(), "active old stroke may finish");
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                4, "com.new", 1040), 1040);
        GestureQueue.Signal s = q.finish(q.activeGeneration(), 1050,
                GestureQueue.Finish.COMPLETED);
        equal(4, s.request.sequence, "new package dispatches after old active stroke");
        equal("com.new", s.request.packageName, "no stale package mapping is used");
    }

    private static void staleFutureAndImplausibleTimesAreRejected() {
        GestureQueue q = new GestureQueue();
        equal("stale", q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.ROTATE, 1, "com.app", 1000, 549), 1000).reason,
                "normal age over 450ms drops");
        equal("stale", q.enqueue(request(GestureQueue.Kind.TAP,
                GestureQueue.Source.PRESS, 2, "com.app", 2000, 999), 2000).reason,
                "high age over 1000ms drops");
        equal("future_emitted", q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.ROTATE, 3, "com.app", 1000, 1001), 1000).reason,
                "future elapsed timestamp drops");
        equal("implausible_emitted", q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.ROTATE, 4, "com.app", 1000, 0), 1000).reason,
                "nonzero sequence with zero timestamp drops");
        GestureQueue.Signal legacy = q.enqueue(request(GestureQueue.Kind.SWIPE_UP,
                GestureQueue.Source.LEGACY, 0, "com.app", 1000), 1000);
        equal(GestureQueue.SignalType.DISPATCH, legacy.type, "legacy receive-time age works");

        GestureQueue queued = new GestureQueue();
        queued.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        queued.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                2, "com.app", 1000), 1000);
        GestureQueue.Signal done = queued.finish(queued.activeGeneration(), 1451,
                GestureQueue.Finish.COMPLETED);
        equal(0, queued.pendingCount(), "stale queued work is pruned");
        check(!queued.hasActive(), "stale work never dispatches");
        equal(GestureQueue.SignalType.NONE, queued.tick(done.delayMs + 1451).type,
                "only the empty settle wakeup remains");
    }

    private static void settleGapAndHighPriorityBypassAreGenerationSafe() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.ROTATE,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                2, "com.app", 1010), 1010);
        q.setSettleGap(q.activeGeneration(), 100);
        GestureQueue.Signal waiting = q.finish(q.activeGeneration(), 1100,
                GestureQueue.Finish.COMPLETED);
        equal(GestureQueue.SignalType.WAIT, waiting.type, "normal work waits for settle");
        equal(100, waiting.delayMs, "settle delay is exact");
        GestureQueue.Signal early = q.tickSettle(waiting.generation, 1150);
        equal(GestureQueue.SignalType.WAIT, early.type, "early settle tick does not dispatch");
        equal(50, early.delayMs, "early tick reports only the remaining gap");
        GestureQueue.Signal high = q.enqueue(request(GestureQueue.Kind.TAP,
                GestureQueue.Source.PRESS, 3, "com.app", 1150), 1150);
        equal(GestureQueue.SignalType.DISPATCH, high.type, "high priority bypasses remaining gap");
        equal("stale_settle", q.tickSettle(waiting.generation, 1200).reason,
                "old settle generation cannot retire new work");
        equal(3, q.activeRequestSequence(), "high-priority generation stays active");
    }

    private static void completionCancellationFailureAndWatchdogRetireOnce() {
        GestureQueue completed = new GestureQueue();
        completed.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        completed.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        completed.setSettleGap(completed.activeGeneration(), 0);
        long old = completed.activeGeneration();
        completed.finish(old, 1020, GestureQueue.Finish.COMPLETED);
        equal(2, completed.activeRequestSequence(), "completion advances queue");
        equal("late_callback", completed.finish(old, 1030,
                GestureQueue.Finish.COMPLETED).reason, "late completion cannot retire newer work");

        GestureQueue cancelled = new GestureQueue();
        cancelled.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        cancelled.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        cancelled.setSettleGap(cancelled.activeGeneration(), 0);
        cancelled.finish(cancelled.activeGeneration(), 1020, GestureQueue.Finish.CANCELLED);
        equal(2, cancelled.activeRequestSequence(), "cancellation advances queue");

        GestureQueue failed = new GestureQueue();
        failed.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        failed.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        failed.setSettleGap(failed.activeGeneration(), 100);
        GestureQueue.Signal retry = failed.finish(failed.activeGeneration(), 1020,
                GestureQueue.Finish.FAILED);
        equal(2, retry.request.sequence, "dispatch failure retires once and advances immediately");

        GestureQueue watchdog = new GestureQueue();
        watchdog.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        watchdog.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        watchdog.setSettleGap(watchdog.activeGeneration(), 0);
        old = watchdog.activeGeneration();
        watchdog.watchdog(old, 1770);
        equal(2, watchdog.activeRequestSequence(), "watchdog recovers lost callback");
        equal("late_watchdog", watchdog.watchdog(old, 1780).reason,
                "late watchdog cannot retire newer generation");
    }

    private static void closeFlushesAndLateCallbacksAreHarmless() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                2, "com.app", 1010), 1010);
        long generation = q.activeGeneration();
        q.close();
        equal(0, q.pendingCount(), "close flushes queued work");
        check(!q.hasActive(), "close logically retires active work");
        equal("late_callback", q.finish(generation, 1020,
                GestureQueue.Finish.COMPLETED).reason, "callback after close is harmless");
        equal("closed", q.enqueue(request(GestureQueue.Kind.TAP,
                GestureQueue.Source.PRESS, 3, "com.app", 1030), 1030).reason,
                "closed queue rejects new work");
    }

    private static void normalizedTapValidation() {
        GestureQueue q = new GestureQueue();
        GestureQueue.Request valid = request(GestureQueue.Kind.NORMALIZED_TAP,
                GestureQueue.Source.CAMERA, 1, "com.app", 1000).normalizedTap(1f, 1f).build();
        equal(GestureQueue.SignalType.DISPATCH, q.enqueue(valid, 1000).type,
                "normalized boundary values are valid and clamped at dispatch");
        GestureQueue q2 = new GestureQueue();
        equal("invalid_normalized_tap", q2.enqueue(request(GestureQueue.Kind.NORMALIZED_TAP,
                GestureQueue.Source.CAMERA, 1, "com.app", 1000)
                .normalizedTap(Float.NaN, 0.5f).build(), 1000).reason,
                "non-finite normalized coordinate drops");
        equal("invalid_normalized_tap", q2.enqueue(request(GestureQueue.Kind.NORMALIZED_TAP,
                GestureQueue.Source.CAMERA, 2, "com.app", 1000)
                .normalizedTap(-0.01f, 0.5f).build(), 1000).reason,
                "out-of-range normalized coordinate drops");
    }

    private static void fullNormalQueueKeepsIncomingRequest() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        for (int i = 2; i <= 5; i++) {
            q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.CAMERA,
                    i, "com.app", 1000 + i), 1000 + i);
        }
        equal("queue_tail_drop", q.enqueue(request(GestureQueue.Kind.TAP,
                GestureQueue.Source.CAMERA, 6, "com.app", 1010), 1010).reason,
                "full normal queue drops existing tail");
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1011, GestureQueue.Finish.COMPLETED);
        equal(2, q.activeRequestSequence(), "oldest queued normal request is retained");
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1012, GestureQueue.Finish.COMPLETED);
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1013, GestureQueue.Finish.COMPLETED);
        q.setSettleGap(q.activeGeneration(), 0);
        q.finish(q.activeGeneration(), 1014, GestureQueue.Finish.COMPLETED);
        equal(6, q.activeRequestSequence(), "incoming normal request is retained");
    }

    private static void newWorkReclaimsTotalCapFromLegacyBacklog() {
        GestureQueue q = new GestureQueue();
        q.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        for (int i = 0; i < 8; i++) {
            q.enqueue(request(GestureQueue.Kind.SWIPE_UP, GestureQueue.Source.LEGACY,
                    0, "com.app", 1001 + i), 1001 + i);
        }
        q.enqueue(request(GestureQueue.Kind.SWIPE_DOWN, GestureQueue.Source.ROTATE,
                2, "com.app", 1010), 1010);
        equal(4, q.pendingCount(), "new semantic work restores the four-item total cap");
    }

    private static void incompleteMetadataNormalizesToLegacy() {
        GestureQueue.Metadata complete = GestureQueue.classifyMetadata(
                "rotate", 7, true, true, true);
        equal(GestureQueue.Source.ROTATE, complete.source, "complete metadata keeps rotate source");
        equal(7, complete.sequence, "complete metadata keeps sequence");
        complete = GestureQueue.classifyMetadata("press", 8, true, true, true);
        equal(GestureQueue.Source.PRESS, complete.source, "press source remains high priority");
        complete = GestureQueue.classifyMetadata("double", 9, true, true, true);
        equal(GestureQueue.Source.DOUBLE, complete.source, "double source remains distinct");

        GestureQueue.Metadata missingTimestamp = GestureQueue.classifyMetadata(
                "rotate", 7, true, true, false);
        equal(GestureQueue.Source.LEGACY, missingTimestamp.source,
                "missing emittedMs normalizes to legacy");
        equal(0, missingTimestamp.sequence, "missing emittedMs clears deferred-fallback sequence");
        missingTimestamp = GestureQueue.classifyMetadata("press", 7, true, false, true);
        equal(GestureQueue.Source.LEGACY, missingTimestamp.source, "missing seq normalizes to legacy");
        missingTimestamp = GestureQueue.classifyMetadata(null, 7, false, true, true);
        equal(GestureQueue.Source.LEGACY, missingTimestamp.source, "missing gesture normalizes to legacy");
        equal(null, GestureQueue.classifyMetadata("unknown", 7, true, true, true),
                "complete unknown source is rejected");
        equal(null, GestureQueue.classifyMetadata("rotate", -1, true, true, true),
                "negative sequence is rejected");
    }

    private static void directValidationUsesCurrentTime() {
        GestureQueue.Request request = request(GestureQueue.Kind.TAP,
                GestureQueue.Source.CAMERA, 7, "com.app", 1000, 600).build();
        equal("stale", GestureQueue.validate(request, 1051),
                "direct camera validation uses current age, not original enqueue age");
        equal("future_emitted", GestureQueue.validate(request, 599),
                "direct camera validation rejects future elapsed time");
    }

    private static void accessorsUseMutationMonitor() throws Exception {
        final GestureQueue queue = new GestureQueue();
        queue.enqueue(request(GestureQueue.Kind.TAP, GestureQueue.Source.PRESS,
                1, "com.app", 1000), 1000);
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final Thread reader = new Thread(new Runnable() {
            @Override public void run() {
                started.countDown();
                try {
                    queue.pendingCount();
                    queue.hasActive();
                    queue.activeGeneration();
                    queue.activeRequestSequence();
                    queue.activeRequestKind();
                    queue.currentPackage();
                } finally {
                    finished.countDown();
                }
            }
        }, "queue-accessor-check");
        synchronized (queue.mutationMonitorForTesting()) {
            reader.start();
            started.await();
            Thread.State state = reader.getState();
            for (int i = 0; i < 10000 && state != Thread.State.BLOCKED
                    && state != Thread.State.TERMINATED; i++) {
                Thread.yield();
                state = reader.getState();
            }
            equal(Thread.State.BLOCKED, state,
                    "accessor blocks on the same monitor used by queue mutations");
        }
        finished.await();
        reader.join();
        equal(1, queue.activeRequestSequence(), "accessor test leaves active request intact");
    }

    private static GestureQueue.Request.Builder request(GestureQueue.Kind kind,
            GestureQueue.Source source, long sequence, String pkg, long now) {
        return request(kind, source, sequence, pkg, now, now);
    }

    private static GestureQueue.Request.Builder request(GestureQueue.Kind kind,
            GestureQueue.Source source, long sequence, String pkg, long now, long emitted) {
        return new GestureQueue.Request.Builder(kind, source,
                kind == GestureQueue.Kind.PINCH_IN ? "zoom_in"
                        : kind == GestureQueue.Kind.PINCH_OUT ? "zoom_out" : "swipe_up",
                pkg, sequence, now, emitted);
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }

    private static void equal(long expected, long actual, String message) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(message + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + " actual=" + actual);
        }
    }
}
