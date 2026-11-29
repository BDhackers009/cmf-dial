package com.cmf.scroll;

/** Pure profile/classification/geometry checks with fixed bounds and no sleeps. */
public final class SwipeProfilesTest {
    private static int checks;

    public static void main(String[] args) {
        seededPackagesAlwaysUseFeed();
        unknownPackageRequiresTallVerticalEvidence();
        feedGeometryIsByteForByteCompatible();
        listGeometryIsCenteredAndSlower();
        boundsOffsetsArePreserved();
        landscapeGeometryUsesActiveHeight();
        invalidAndTinyBoundsAreSafe();
        System.out.println("SwipeProfilesTest: " + checks + " checks passed");
    }

    private static void seededPackagesAlwaysUseFeed() {
        String[] feeds = {
                "com.instagram.android", "com.google.android.youtube",
                "com.google.android.apps.youtube.music", "com.zhiliaoapp.musically",
                "com.ss.android.ugc.trill"
        };
        for (String pkg : feeds) {
            equal(SwipeProfiles.Profile.FEED, SwipeProfiles.classify(pkg, false),
                    pkg + " defaults to feed");
            equal(SwipeProfiles.Profile.FEED, SwipeProfiles.classify(pkg, true),
                    pkg + " cannot be reclassified as a list");
        }
    }

    private static void unknownPackageRequiresTallVerticalEvidence() {
        equal(SwipeProfiles.Profile.LIST, SwipeProfiles.classify("com.example.reader", true),
                "unknown tall vertical scroller selects list");
        equal(SwipeProfiles.Profile.FEED, SwipeProfiles.classify("com.example.reader", false),
                "unknown package without evidence retains feed");
        equal(SwipeProfiles.Profile.FEED, SwipeProfiles.classify("", true),
                "missing package fails closed to existing feed geometry");
    }

    private static void feedGeometryIsByteForByteCompatible() {
        SwipeProfiles.Bounds bounds = new SwipeProfiles.Bounds(0, 0, 1080, 2340);
        SwipeProfiles.Geometry up = SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, true, bounds);
        point(648, 1638, up.start, "feed up start");
        point(680, 819, up.end, "feed up end");
        equal(160, up.durationMs, "feed duration hardened");
        equal(100, up.settleGapMs, "feed settle gap hardened");
        inside(up, bounds, "feed up");

        SwipeProfiles.Geometry down = SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, false, bounds);
        point(648, 702, down.start, "feed down start");
        point(680, 1521, down.end, "feed down end");
        equal(160, down.durationMs, "feed down duration hardened");
        inside(down, bounds, "feed down");
    }

    private static void listGeometryIsCenteredAndSlower() {
        SwipeProfiles.Bounds bounds = new SwipeProfiles.Bounds(0, 0, 1080, 2340);
        SwipeProfiles.Geometry up = SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, true, bounds);
        point(540, 1591, up.start, "list up start");
        point(572, 1076, up.end, "list up end");
        equal(260, up.durationMs, "list duration");
        equal(100, up.settleGapMs, "list settle gap");
        inside(up, bounds, "list up");

        SwipeProfiles.Geometry down = SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, false, bounds);
        point(540, 889, down.start, "list down start");
        point(572, 1404, down.end, "list down end");
        inside(down, bounds, "list down");
    }

    private static void boundsOffsetsArePreserved() {
        SwipeProfiles.Bounds bounds = new SwipeProfiles.Bounds(37, 41, 1117, 2381);
        SwipeProfiles.Geometry up = SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, true, bounds);
        point(685, 1679, up.start, "offset feed up start");
        point(717, 860, up.end, "offset feed up end");
        inside(up, bounds, "offset feed");
        SwipeProfiles.Geometry list = SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, false, bounds);
        point(577, 930, list.start, "offset list down start");
        point(609, 1445, list.end, "offset list down end");
        inside(list, bounds, "offset list");
    }

    private static void landscapeGeometryUsesActiveHeight() {
        SwipeProfiles.Bounds bounds = new SwipeProfiles.Bounds(0, 0, 2340, 1080);
        SwipeProfiles.Geometry feed = SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, true, bounds);
        point(1404, 756, feed.start, "landscape feed start");
        point(1474, 378, feed.end, "landscape feed end");
        SwipeProfiles.Geometry list = SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, true, bounds);
        point(1170, 734, list.start, "landscape list start");
        point(1240, 496, list.end, "landscape list end");
        inside(feed, bounds, "landscape feed");
        inside(list, bounds, "landscape list");
    }

    private static void invalidAndTinyBoundsAreSafe() {
        equal(null, SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, true, null),
                "null bounds reject geometry");
        equal(null, SwipeProfiles.geometry(SwipeProfiles.Profile.FEED, true,
                new SwipeProfiles.Bounds(0, 0, 0, 100)), "zero width rejects geometry");
        equal(null, SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, false,
                new SwipeProfiles.Bounds(10, 10, 5, 5)), "inverted bounds reject geometry");
        equal(null, SwipeProfiles.geometry(null, true,
                new SwipeProfiles.Bounds(0, 0, 100, 100)), "null profile rejects geometry");
        SwipeProfiles.Bounds tiny = new SwipeProfiles.Bounds(4, 7, 5, 8);
        SwipeProfiles.Geometry geometry = SwipeProfiles.geometry(SwipeProfiles.Profile.LIST, true, tiny);
        point(4, 7, geometry.start, "one-pixel start clamps to top-left");
        point(4, 7, geometry.end, "one-pixel end clamps to bottom-right-1");
        inside(geometry, tiny, "one-pixel bounds");
    }

    private static void inside(SwipeProfiles.Geometry geometry, SwipeProfiles.Bounds bounds,
                               String label) {
        check(geometry.start.x >= bounds.left && geometry.start.x < bounds.right
                && geometry.start.y >= bounds.top && geometry.start.y < bounds.bottom,
                label + " start stays inside half-open bounds");
        check(geometry.end.x >= bounds.left && geometry.end.x < bounds.right
                && geometry.end.y >= bounds.top && geometry.end.y < bounds.bottom,
                label + " end stays inside half-open bounds");
    }

    private static void point(int x, int y, SwipeProfiles.Point point, String label) {
        equal(x, point.x, label + " x");
        equal(y, point.y, label + " y");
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
