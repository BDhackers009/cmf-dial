package com.cmf.scroll;

/** Pure camera pinch travel and cadence adaptation. Time and density are injected. */
public final class ZoomPolicy {
    // Restore the verified pre-v22 pinch scale. The smaller 27px experiment was accepted by
    // Accessibility but ignored by Samsung Camera, so reliability takes priority over reduction.
    public static final float BASE_TRAVEL_FRACTION = 0.09f;
    public static final float MIN_TRAVEL_DP = 32f;
    public static final float MAX_TRAVEL_DP = 160f;
    public static final long RAPID_WINDOW_MS = 250;
    public static final float RAPID_FACTOR = 1.0f;
    public static final long RESET_MS = 1200;
    public static final float NEAR_FRACTION = 0.03f;
    public static final float MIN_NEAR_DP = 24f;
    public static final float MAX_NEAR_DP = 96f;
    public static final long DURATION_MS = 180;
    public static final long SETTLE_GAP_MS = 120;

    public static final class Bounds {
        public final int left;
        public final int top;
        public final int right;
        public final int bottom;

        public Bounds(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        public int width() { return right - left; }
        public int height() { return bottom - top; }
        public boolean valid() { return right > left && bottom > top; }
    }

    public static final class Point {
        public final int x;
        public final int y;

        Point(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    public static final class Plan {
        public final int near;
        public final int travel;
        public final float factor;
        public final Point leftStart;
        public final Point leftEnd;
        public final Point rightStart;
        public final Point rightEnd;
        public final long durationMs;
        public final long settleGapMs;

        Plan(int near, int travel, float factor, Point leftStart, Point leftEnd,
             Point rightStart, Point rightEnd) {
            this.near = near;
            this.travel = travel;
            this.factor = factor;
            this.leftStart = leftStart;
            this.leftEnd = leftEnd;
            this.rightStart = rightStart;
            this.rightEnd = rightEnd;
            durationMs = DURATION_MS;
            settleGapMs = SETTLE_GAP_MS;
        }
    }

    public static final class State {
        final int direction;
        final long lastEnqueueMs;

        State(int direction, long lastEnqueueMs) {
            this.direction = direction;
            this.lastEnqueueMs = lastEnqueueMs;
        }
    }

    private int direction;
    private long lastEnqueueMs = Long.MIN_VALUE;

    /**
     * Called only at actual pinch dispatch. Cadence is measured between request enqueue
     * times, while the rapid factor is always applied to base travel (never compounded).
     */
    public Plan plan(boolean zoomIn, long enqueueMs, float density, Bounds bounds) {
        if (bounds == null || !bounds.valid() || enqueueMs < 0
                || !Float.isFinite(density) || density <= 0f) return null;
        int minTravel = dp(MIN_TRAVEL_DP, density);
        int maxTravel = dp(MAX_TRAVEL_DP, density);
        int baseTravel = clampInclusive((int) (bounds.height() * BASE_TRAVEL_FRACTION),
                minTravel, maxTravel);
        int near = clampInclusive((int) (bounds.height() * NEAR_FRACTION),
                dp(MIN_NEAR_DP, density), dp(MAX_NEAR_DP, density));

        int nextDirection = zoomIn ? 1 : -1;
        long gap = lastEnqueueMs == Long.MIN_VALUE ? Long.MAX_VALUE : enqueueMs - lastEnqueueMs;
        boolean reset = direction == 0 || gap < 0 || gap > RESET_MS;
        boolean reversed = direction != 0 && direction != nextDirection;
        boolean rapid = !reset && !reversed && gap <= RAPID_WINDOW_MS;
        float factor = rapid ? RAPID_FACTOR : 1f;
        int travel = rapid ? clampInclusive((int) (baseTravel * RAPID_FACTOR), minTravel, maxTravel)
                : baseTravel;

        int centerX = clamp(bounds.left + bounds.width() / 2, bounds.left, bounds.right);
        int centerY = clamp(bounds.top + bounds.height() / 2, bounds.top, bounds.bottom);
        int far = near + travel;
        int start = zoomIn ? near : far;
        int end = zoomIn ? far : near;
        Plan plan = new Plan(near, travel, factor,
                new Point(clamp(centerX - start, bounds.left, bounds.right), centerY),
                new Point(clamp(centerX - end, bounds.left, bounds.right), centerY),
                new Point(clamp(centerX + start, bounds.left, bounds.right), centerY),
                new Point(clamp(centerX + end, bounds.left, bounds.right), centerY));

        // Commit adaptation only after a complete, usable plan has been built.
        direction = nextDirection;
        lastEnqueueMs = enqueueMs;
        return plan;
    }

    public State captureState() {
        return new State(direction, lastEnqueueMs);
    }

    public void restoreState(State state) {
        direction = state == null ? 0 : state.direction;
        lastEnqueueMs = state == null ? Long.MIN_VALUE : state.lastEnqueueMs;
    }

    public void reset() {
        restoreState(null);
    }

    private static int dp(float value, float density) {
        return Math.max(1, Math.round(value * density));
    }

    private static int clampInclusive(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }

    private static int clamp(int value, int low, int highExclusive) {
        return Math.max(low, Math.min(highExclusive - 1, value));
    }
}
