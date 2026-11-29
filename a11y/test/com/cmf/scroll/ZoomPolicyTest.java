package com.cmf.scroll;

/** Deterministic pinch policy tests using injected enqueue times and density. */
public final class ZoomPolicyTest {
    private static int checks;
    private static final ZoomPolicy.Bounds A34 =
            new ZoomPolicy.Bounds(0, 0, 1080, 2340);

    public static void main(String[] args) {
        baseTravelAndStrokeAreImmediate();
        rapidSequenceDoesNotShrinkVerifiedGesture();
        reversalAndInactivityResetToBase();
        densityClampsTravelAndNearOffset();
        boundsClampingKeepsEveryPointInside();
        invalidPlanDoesNotMutateCadence();
        backwardsEnqueueTimeResetsSafely();
        System.out.println("ZoomPolicyTest: " + checks + " checks passed");
    }

    private static void baseTravelAndStrokeAreImmediate() {
        ZoomPolicy policy = new ZoomPolicy();
        ZoomPolicy.Plan plan = policy.plan(true, 1000, 3f, A34);
        equal(210, plan.travel, "base per-finger travel is 0.09h on A34");
        equal(72, plan.near, "starting separation is at least 24dp");
        equal(1f, plan.factor, "first pinch uses base factor");
        equal(180, plan.durationMs, "pinch duration remains 180ms");
        equal(120, plan.settleGapMs, "pinch settle gap is 120ms");
        point(468, 1170, plan.leftStart, "base left start");
        point(258, 1170, plan.leftEnd, "base left end");
        point(612, 1170, plan.rightStart, "base right start");
        point(822, 1170, plan.rightEnd, "base right end");
        check(plan.leftEnd.x < plan.leftStart.x && plan.rightEnd.x > plan.rightStart.x,
                "zoom-in fingers move outward simultaneously");
    }

    private static void rapidSequenceDoesNotShrinkVerifiedGesture() {
        ZoomPolicy policy = new ZoomPolicy();
        ZoomPolicy.Plan first = policy.plan(true, 1000, 3f, A34);
        ZoomPolicy.Plan second = policy.plan(true, 1100, 3f, A34);
        ZoomPolicy.Plan third = policy.plan(true, 1200, 3f, A34);
        equal(210, first.travel, "first detent uses base");
        equal(210, second.travel, "rapid detent keeps the verified minimum gesture");
        equal(1f, second.factor, "rapid factor does not shrink camera pinch");
        equal(210, third.travel, "third rapid detent does not compound");
        equal(1f, third.factor, "rapid factor stays non-compounding");
    }

    private static void reversalAndInactivityResetToBase() {
        ZoomPolicy policy = new ZoomPolicy();
        policy.plan(true, 1000, 3f, A34);
        policy.plan(true, 1100, 3f, A34);
        ZoomPolicy.Plan reverse = policy.plan(false, 1200, 3f, A34);
        equal(210, reverse.travel, "direction reversal returns to base");
        equal(1f, reverse.factor, "reversal uses full verified travel");
        ZoomPolicy.Plan stale = policy.plan(false, 2401, 3f, A34);
        equal(210, stale.travel, "gap over 1200ms returns to base");
        ZoomPolicy.Plan normalGap = policy.plan(false, 2700, 3f, A34);
        equal(210, normalGap.travel, "same-direction gap over 250ms uses base");
        policy.reset();
        ZoomPolicy.Plan afterReset = policy.plan(false, 2701, 3f, A34);
        equal(1f, afterReset.factor, "explicit package-change reset clears cadence");
    }

    private static void densityClampsTravelAndNearOffset() {
        ZoomPolicy.Bounds small = new ZoomPolicy.Bounds(0, 0, 100, 100);
        ZoomPolicy.Plan low = new ZoomPolicy().plan(true, 1000, 1f, small);
        equal(32, low.travel, "travel clamps to 32dp minimum");
        equal(24, low.near, "near offset clamps to 24dp minimum");
        ZoomPolicy.Bounds huge = new ZoomPolicy.Bounds(0, 0, 100, 10000);
        ZoomPolicy.Plan high = new ZoomPolicy().plan(true, 1000, 1f, huge);
        equal(160, high.travel, "travel clamps to 160dp maximum");
        equal(96, high.near, "near offset clamps to 96dp maximum");
        ZoomPolicy.Bounds medium = new ZoomPolicy.Bounds(0, 0, 100, 1000);
        ZoomPolicy.Plan densityTwo = new ZoomPolicy().plan(true, 1000, 2f, medium);
        equal(90, densityTwo.travel, "density is injected into geometry");
        equal(48, densityTwo.near, "near offset respects the 24dp minimum");
    }

    private static void boundsClampingKeepsEveryPointInside() {
        ZoomPolicy.Bounds offset = new ZoomPolicy.Bounds(100, 50, 1180, 2390);
        ZoomPolicy.Plan plan = new ZoomPolicy().plan(true, 1000, 3f, offset);
        inside(plan.leftStart, offset, "offset left start");
        inside(plan.leftEnd, offset, "offset left end");
        inside(plan.rightStart, offset, "offset right start");
        inside(plan.rightEnd, offset, "offset right end");
        ZoomPolicy.Bounds tiny = new ZoomPolicy.Bounds(4, 7, 5, 8);
        ZoomPolicy.Plan onePixel = new ZoomPolicy().plan(true, 1000, 3f, tiny);
        inside(onePixel.leftStart, tiny, "one-pixel left start");
        inside(onePixel.leftEnd, tiny, "one-pixel left end");
        inside(onePixel.rightStart, tiny, "one-pixel right start");
        inside(onePixel.rightEnd, tiny, "one-pixel right end");
    }

    private static void invalidPlanDoesNotMutateCadence() {
        ZoomPolicy policy = new ZoomPolicy();
        policy.plan(true, 1000, 3f, A34);
        equal(null, policy.plan(true, 1100, 3f,
                new ZoomPolicy.Bounds(0, 0, 0, 100)), "invalid bounds reject plan");
        equal(null, policy.plan(true, 1100, Float.NaN, A34), "invalid density rejects plan");
        equal(null, policy.plan(true, -1, 3f, A34), "invalid enqueue time rejects plan");
        ZoomPolicy.Plan valid = policy.plan(true, 1200, 3f, A34);
        equal(210, valid.travel, "rejected plans do not mutate cadence state");
    }

    private static void backwardsEnqueueTimeResetsSafely() {
        ZoomPolicy policy = new ZoomPolicy();
        policy.plan(true, 2000, 3f, A34);
        ZoomPolicy.Plan backwards = policy.plan(true, 1900, 3f, A34);
        equal(210, backwards.travel, "backwards enqueue time resets safely");
        equal(1f, backwards.factor, "backwards clock does not shrink the gesture");
    }

    private static void inside(ZoomPolicy.Point point, ZoomPolicy.Bounds bounds, String label) {
        check(point.x >= bounds.left && point.x < bounds.right
                && point.y >= bounds.top && point.y < bounds.bottom,
                label + " stays inside half-open bounds");
    }

    private static void point(int x, int y, ZoomPolicy.Point point, String label) {
        equal(x, point.x, label + " x");
        equal(y, point.y, label + " y");
    }

    private static void equal(long expected, long actual, String message) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(message + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void equal(float expected, float actual, String message) {
        checks++;
        if (Float.compare(expected, actual) != 0) {
            throw new AssertionError(message + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void equal(Object expected, Object actual, String message) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + ": expected=" + expected + " actual=" + actual);
        }
    }

    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
}
