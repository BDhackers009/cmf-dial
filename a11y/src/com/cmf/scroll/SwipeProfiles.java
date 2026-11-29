package com.cmf.scroll;

/** Android-independent feed/list classification and active-window stroke geometry. */
public final class SwipeProfiles {
    public static final long PROFILE_CACHE_MS = 1500;
    public static final int MAX_NODES = 64;
    public static final int MAX_DEPTH = 8;
    public static final float MIN_SCROLLABLE_HEIGHT = 0.35f;

    public enum Profile { FEED, LIST }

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

    public static final class Geometry {
        public final Point start;
        public final Point end;
        public final long durationMs;
        public final long settleGapMs;

        Geometry(Point start, Point end, long durationMs, long settleGapMs) {
            this.start = start;
            this.end = end;
            this.durationMs = durationMs;
            this.settleGapMs = settleGapMs;
        }
    }

    private SwipeProfiles() {}

    public static boolean knownFeed(String packageName) {
        return "com.instagram.android".equals(packageName)
                || "com.google.android.youtube".equals(packageName)
                || "com.google.android.apps.youtube.music".equals(packageName)
                || "com.zhiliaoapp.musically".equals(packageName)
                || "com.ss.android.ugc.trill".equals(packageName);
    }

    public static Profile classify(String packageName, boolean tallVisibleVerticalScrollable) {
        if (packageName == null || packageName.isEmpty() || knownFeed(packageName)) {
            return Profile.FEED;
        }
        return tallVisibleVerticalScrollable ? Profile.LIST : Profile.FEED;
    }

    public static Geometry geometry(Profile profile, boolean up, Bounds bounds) {
        if (profile == null || bounds == null || !bounds.valid()) return null;
        if (profile == Profile.FEED) {
            int x0 = x(bounds, 0.60f);
            int x1 = x(bounds, 0.63f);
            int y0 = y(bounds, up ? 0.70f : 0.30f);
            int y1 = y(bounds, up ? 0.35f : 0.65f);
            return new Geometry(new Point(x0, y0), new Point(x1, y1), 160, 100);
        }
        int x0 = x(bounds, 0.50f);
        int x1 = x(bounds, 0.53f);
        int y0 = y(bounds, up ? 0.68f : 0.38f);
        int y1 = y(bounds, up ? 0.46f : 0.60f);
        return new Geometry(new Point(x0, y0), new Point(x1, y1), 260, 100);
    }

    private static int x(Bounds bounds, float fraction) {
        return clamp(bounds.left + (int) (bounds.width() * fraction), bounds.left, bounds.right);
    }

    private static int y(Bounds bounds, float fraction) {
        return clamp(bounds.top + (int) (bounds.height() * fraction), bounds.top, bounds.bottom);
    }

    private static int clamp(int value, int low, int highExclusive) {
        return Math.max(low, Math.min(highExclusive - 1, value));
    }
}
