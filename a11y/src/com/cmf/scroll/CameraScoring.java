package com.cmf.scroll;

import java.util.Locale;

/** Pure, deterministic camera-control evidence scoring. No Android handles or clocks. */
public final class CameraScoring {
    public static final int MIN_ACTIONABLE_SCORE = 55;
    public static final int MAX_PARENT_HOPS = 3;
    public static final float MAX_PARENT_AREA = 0.60f;
    public static final float LEARNED_PROXIMITY_DP = 24f;
    public static final float CAMERA_SHUTTER_REL_X = 0.50f;
    public static final float CAMERA_SHUTTER_REL_Y = 0.87f;
    // R3: disabled until the user checkpoint verifies exactly one new DCIM photo.
    public static final boolean BUILT_IN_SHUTTER_ENABLED = false;

    private CameraScoring() {}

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
        public int centerX() { return (left + right) / 2; }
        public int centerY() { return (top + bottom) / 2; }
        public boolean contains(int x, int y) {
            return valid() && x >= left && x < right && y >= top && y < bottom;
        }
    }

    public enum BoundsSource { ROOT, WINDOW, DISPLAY, NONE }

    public static final class BoundsSnapshot {
        public final Bounds bounds;
        public final BoundsSource source;

        BoundsSnapshot(Bounds bounds, BoundsSource source) {
            this.bounds = bounds;
            this.source = source;
        }

        public boolean activeWindow() {
            return source == BoundsSource.ROOT || source == BoundsSource.WINDOW;
        }
    }

    /** Selects bounds without losing whether they came from an actual active window. */
    public static BoundsSnapshot selectBounds(Bounds root, Bounds window, Bounds display) {
        if (root != null && root.valid()) return new BoundsSnapshot(root, BoundsSource.ROOT);
        if (window != null && window.valid()) return new BoundsSnapshot(window, BoundsSource.WINDOW);
        if (display != null && display.valid()) return new BoundsSnapshot(display, BoundsSource.DISPLAY);
        return new BoundsSnapshot(null, BoundsSource.NONE);
    }

    public static final class Learned {
        public final String viewId;
        public final String desc;
        public final String cls;
        public final int x;
        public final int y;

        public Learned(String viewId, String desc, String cls, int x, int y) {
            this.viewId = safe(viewId);
            this.desc = safe(desc);
            this.cls = safe(cls);
            this.x = x;
            this.y = y;
        }
    }

    /** Semantic evidence stays with the labelled child even when a parent is the action target. */
    public static final class Evidence {
        public final String viewId;
        public final String desc;
        public final String cls;
        public final String text;
        public final boolean selfClickable;
        public final boolean parentClickable;
        public final boolean visible;
        public final Bounds nodeBounds;
        public final Bounds actionBounds;
        public final int depth;
        public final int order;

        public Evidence(String viewId, String desc, String cls, String text,
                        boolean selfClickable, boolean parentClickable, boolean visible,
                        Bounds nodeBounds, Bounds actionBounds, int depth, int order) {
            this.viewId = safe(viewId);
            this.desc = safe(desc);
            this.cls = safe(cls);
            this.text = safe(text);
            this.selfClickable = selfClickable;
            this.parentClickable = parentClickable;
            this.visible = visible;
            this.nodeBounds = nodeBounds;
            this.actionBounds = actionBounds;
            this.depth = depth;
            this.order = order;
        }
    }

    public static final class Point {
        public final int x;
        public final int y;

        Point(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    public static final class Score {
        public final int tier;
        public final int points;
        public final boolean actionable;
        public final boolean negative;
        public final String source;

        Score(int tier, int points, boolean negative, String source, boolean actionable) {
            this.tier = tier;
            this.points = points;
            this.negative = negative;
            this.source = source;
            this.actionable = actionable;
        }
    }

    public static boolean validNormalized(float relX, float relY) {
        return Float.isFinite(relX) && Float.isFinite(relY)
                && relX >= 0f && relX <= 1f && relY >= 0f && relY <= 1f;
    }

    /** Maps normalized fractions into half-open active-window bounds with explicit rounding. */
    public static Point normalizedPoint(Bounds bounds, float relX, float relY) {
        if (bounds == null || !bounds.valid() || !validNormalized(relX, relY)) return null;
        int x = bounds.left + Math.round(relX * bounds.width());
        int y = bounds.top + Math.round(relY * bounds.height());
        return new Point(Math.max(bounds.left, Math.min(bounds.right - 1, x)),
                Math.max(bounds.top, Math.min(bounds.bottom - 1, y)));
    }

    /** Legacy absolute learned points are valid only inside the dispatch-time active window. */
    public static Point absolutePoint(Bounds bounds, int x, int y) {
        return bounds != null && bounds.valid() && bounds.contains(x, y)
                ? new Point(x, y) : null;
    }

    /** Calibration-gated and portrait-only; currently disabled by binding ruling R3. */
    public static Point builtInShutterPoint(Bounds bounds) {
        if (!BUILT_IN_SHUTTER_ENABLED || bounds == null || !bounds.valid()
                || bounds.width() >= bounds.height()) return null;
        return normalizedPoint(bounds, CAMERA_SHUTTER_REL_X, CAMERA_SHUTTER_REL_Y);
    }

    public static Score score(Evidence evidence, String role, Learned learned,
                              Bounds window, float density) {
        if (evidence == null || evidence.nodeBounds == null || evidence.actionBounds == null
                || !evidence.nodeBounds.valid() || !evidence.actionBounds.valid()
                || !evidence.visible) {
            return new Score(Integer.MAX_VALUE, 0, false, "invisible_or_invalid", false);
        }
        if (learned == null) learned = new Learned("", "", "", 0, 0);
        boolean flip = "flip_camera".equals(role) || "flip".equals(role);
        boolean exactViewId = !learned.viewId.isEmpty() && learned.viewId.equals(evidence.viewId);
        boolean exactDesc = !learned.desc.isEmpty() && learned.desc.equals(evidence.desc);
        boolean negative = hasNegativeEvidence(evidence, flip);
        if (negative) {
            return new Score(Integer.MAX_VALUE, 0, true, "negative", false);
        }
        if (evidence.parentClickable && !evidence.selfClickable && window != null
                && window.valid() && isOversizedParent(evidence.actionBounds, window)) {
            return new Score(Integer.MAX_VALUE, 0, negative, "oversized_parent", false);
        }

        int points = 0;
        int tier = 3;
        String source = "geometry";
        if (exactViewId) {
            points += 120;
            tier = 0;
            source = "learned_view_id";
        }
        if (exactDesc) {
            points += 100;
            if (tier != 0) {
                tier = 0;
                source = "learned_desc";
            }
        }

        boolean hasLearnedPoint = learned.x != 0 || learned.y != 0;
        if (!learned.cls.isEmpty() && learned.cls.equals(evidence.cls) && hasLearnedPoint
                && (evidence.nodeBounds.contains(learned.x, learned.y)
                    || evidence.actionBounds.contains(learned.x, learned.y))) {
            points += 15;
            if (tier > 1) {
                tier = 1;
                source = "learned_class_bounds";
            }
        }
        if (hasLearnedPoint && window != null && window.valid() && density > 0f) {
            double dx = evidence.actionBounds.centerX() - learned.x;
            double dy = evidence.actionBounds.centerY() - learned.y;
            double distanceDp = Math.sqrt(dx * dx + dy * dy) / density;
            if (distanceDp <= LEARNED_PROXIMITY_DP) {
                points += 20;
                if (tier > 1) {
                    tier = 1;
                    source = "learned_proximity";
                }
            }
        }

        String id = normalize(evidence.viewId);
        String desc = normalize(evidence.desc);
        String text = normalize(evidence.text);
        int semantic = 0;
        String semanticSource = "token";
        if (flip) {
            if (containsAny(id, "switch", "flip", "front", "swap", "rotate camera",
                    "switch camera", "rear camera", "back camera")) {
                semantic += 45;
                semanticSource = "view_id_token";
            }
            int descScore = descriptionScore(desc,
                    new String[] { "switch camera", "rotate camera", "rear camera", "back camera" },
                    new String[] { "switch", "flip", "front", "swap" });
            if (descScore > semantic) {
                semantic = descScore;
                semanticSource = descScore == 40 ? "desc_phrase" : "desc_token";
            }
            if (containsAny(text, "switch", "flip", "front", "swap")) semantic = Math.max(semantic, 25);
        } else {
            if (containsAny(id, "shutter", "capture", "snap", "photo button")) {
                semantic += 45;
                semanticSource = "view_id_token";
            }
            int descScore = descriptionScore(desc,
                    new String[] { "take photo", "take picture", "take a picture", "photo button" },
                    new String[] { "shutter", "capture", "snap", "record" });
            if (descScore > semantic) {
                semantic = descScore;
                semanticSource = descScore == 40 ? "desc_phrase" : "desc_token";
            }
            if (containsAny(text, "shutter", "capture", "take photo", "take picture",
                    "take a picture", "snap", "record")) semantic = Math.max(semantic, 25);
        }
        if (semantic > 0) {
            points += semantic;
            if (tier > 2) {
                tier = 2;
                source = semanticSource;
            }
        }

        points += evidence.selfClickable ? 20 : evidence.parentClickable ? 12 : 0;
        points += 10;  // visible was validated above
        points += geometryPoints(evidence.actionBounds, window, flip);
        boolean actionable = points >= MIN_ACTIONABLE_SCORE;
        return new Score(tier, points, negative, source, actionable);
    }

    /** Negative means a ranks before b; ties are resolved deterministically. */
    public static int compare(Evidence a, Score aScore, Evidence b, Score bScore) {
        int tier = Integer.compare(aScore.tier, bScore.tier);
        if (tier != 0) return tier;
        int points = Integer.compare(bScore.points, aScore.points);
        if (points != 0) return points;
        if (a.selfClickable != b.selfClickable) return a.selfClickable ? -1 : 1;
        if (a.parentClickable != b.parentClickable) return a.parentClickable ? -1 : 1;
        int depth = Integer.compare(a.depth, b.depth);
        if (depth != 0) return depth;
        return Integer.compare(a.order, b.order);
    }

    /** True when candidate should replace the incumbent for the same action identity. */
    public static boolean isBetter(Evidence candidate, Score candidateScore,
                                   Evidence incumbent, Score incumbentScore) {
        return compare(candidate, candidateScore, incumbent, incumbentScore) < 0;
    }

    public static boolean isOversizedParent(Bounds parent, Bounds window) {
        if (parent == null || window == null || !parent.valid() || !window.valid()) return false;
        long parentArea = (long) parent.width() * parent.height();
        long windowArea = (long) window.width() * window.height();
        return parentArea * 100 > windowArea * 60;
    }

    private static int geometryPoints(Bounds bounds, Bounds window, boolean flip) {
        if (bounds == null || window == null || !bounds.valid() || !window.valid()) return 0;
        float x = (bounds.centerX() - window.left) / (float) window.width();
        float y = (bounds.centerY() - window.top) / (float) window.height();
        if (flip) {
            float right = Math.max(0f, Math.min(1f, (x - 0.60f) / 0.35f));
            return Math.round(right * 8f);
        }
        float dx = x - 0.50f;
        float dy = y - 0.87f;
        float distance = (float) Math.sqrt(dx * dx + dy * dy);
        return Math.round(Math.max(0f, 1f - distance / 0.50f) * 12f);
    }

    private static int descriptionScore(String value, String[] phrases, String[] tokens) {
        int best = 0;
        for (String phrase : phrases) if (containsPhrase(value, phrase)) best = 40;
        if (best == 0) {
            for (String token : tokens) if (containsToken(value, token)) best = 25;
        }
        return best;
    }

    private static boolean hasNegativeEvidence(Evidence evidence, boolean flip) {
        String id = normalize(evidence.viewId);
        String desc = normalize(evidence.desc);
        String text = normalize(evidence.text);
        String all = id + " " + desc + " " + text;
        if (containsAny(all, "delete", "gallery", "flash", "timer", "settings", "more", "share",
                "switch to video", "video mode")) return true;
        if (isNavigationBack(evidence.viewId, desc, text)) return true;
        if (flip) {
            return containsAny(all, "photo mode", "take photo", "take picture", "shutter");
        }
        return containsToken(all, "video");
    }

    private static boolean isNavigationBack(String rawViewId, String desc, String text) {
        String id = normalize(rawViewId);
        int slash = rawViewId == null ? -1 : rawViewId.lastIndexOf('/');
        String resource = slash >= 0 ? rawViewId.substring(slash + 1) : rawViewId;
        if (desc.equals("back") || text.equals("back") || id.equals("back")
                || "back".equalsIgnoreCase(resource)) return true;
        String all = id + " " + desc + " " + text;
        return containsAny(all, "back button", "navigate back", "navigation back",
                "go back", "back navigation");
    }

    private static boolean containsAny(String normalized, String... needles) {
        for (String needle : needles) {
            if (containsPhrase(normalized, needle)) return true;
        }
        return false;
    }

    private static boolean containsToken(String normalized, String token) {
        return containsPhrase(normalized, token);
    }

    private static boolean containsPhrase(String normalized, String phrase) {
        String needle = normalize(phrase);
        if (needle.isEmpty()) return false;
        String padded = " " + normalized + " ";
        return padded.contains(" " + needle + " ");
    }

    public static String normalize(String value) {
        String lower = safe(value).toLowerCase(Locale.US);
        StringBuilder out = new StringBuilder(lower.length());
        boolean space = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
                if (space && out.length() > 0) out.append(' ');
                out.append(c);
                space = false;
            } else {
                space = true;
            }
        }
        return out.toString();
    }

    private static String safe(String value) { return value == null ? "" : value; }
}
