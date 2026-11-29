package com.cmf.scroll;

/** Pure camera scoring fixtures; Android traversal/click limits remain device/instrumented. */
public final class CameraScoringTest {
    private static int checks;
    private static final CameraScoring.Bounds WINDOW = new CameraScoring.Bounds(0, 0, 1080, 2340);
    private static final CameraScoring.Learned EMPTY = new CameraScoring.Learned("", "", "", 0, 0);

    public static void main(String[] args) {
        selfClickableShutterIsActionable();
        labelledChildCanUseReasonableClickableParent();
        oversizedAndHiddenCandidatesAreRejected();
        exactLearnedEvidenceHasExplicitPriority();
        tokenOnlyCandidateWorksButGenericClassDoesNot();
        negativeControlsDoNotOutrankValidCandidate();
        backCameraIsNotNavigationBack();
        contextualBackIdsAreNotNavigationBack();
        highConfidenceNegativesAreHardFilters();
        sameParentDedupKeepsExactLearnedEvidence();
        refreshedHiddenSemanticEvidenceIsRejected();
        descriptionPhraseAndTokenDoNotStack();
        deterministicTiesPreferSelfThenDepthThenTraversalOrder();
        normalizedAndLegacyCoordinateMath();
        activeWindowBoundsProvenance();
        System.out.println("CameraScoringTest: " + checks + " checks passed");
    }

    private static void selfClickableShutterIsActionable() {
        CameraScoring.Evidence evidence = evidence("", "Take photo", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 2, 1);
        CameraScoring.Score score = CameraScoring.score(evidence, "shutter", EMPTY, WINDOW, 3f);
        check(score.actionable, "self-clickable labelled shutter is actionable");
        check(score.points >= CameraScoring.MIN_ACTIONABLE_SCORE, "score clears threshold");
        check(!score.negative, "valid shutter has no negative evidence");
    }

    private static void labelledChildCanUseReasonableClickableParent() {
        CameraScoring.Evidence evidence = evidence("", "Shutter", "TextView", "",
                false, true, true, smallBounds(), parentBounds(), 3, 1);
        CameraScoring.Score score = CameraScoring.score(evidence, "shutter", EMPTY, WINDOW, 3f);
        check(score.actionable, "labelled non-clickable child can use clickable parent");
        check(score.points >= 55, "parent evidence plus label clears threshold");
    }

    private static void oversizedAndHiddenCandidatesAreRejected() {
        CameraScoring.Evidence oversized = evidence("", "Shutter", "TextView", "",
                false, true, true, smallBounds(), WINDOW, 2, 1);
        CameraScoring.Score oversizedScore = CameraScoring.score(
                oversized, "shutter", EMPTY, WINDOW, 3f);
        check(!oversizedScore.actionable, "full-screen parent is rejected");
        equal("oversized_parent", oversizedScore.source, "oversized parent reason");

        CameraScoring.Learned learned = new CameraScoring.Learned("id/shutter", "", "", 0, 0);
        CameraScoring.Evidence hidden = evidence("id/shutter", "", "TextView", "",
                false, true, false, smallBounds(), parentBounds(), 1, 1);
        CameraScoring.Score hiddenScore = CameraScoring.score(hidden, "shutter", learned, WINDOW, 3f);
        check(!hiddenScore.actionable, "hidden exact learned node is still rejected");
    }

    private static void exactLearnedEvidenceHasExplicitPriority() {
        CameraScoring.Evidence exact = evidence("id/exact", "", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 4, 9);
        CameraScoring.Evidence token = evidence("id/shutter", "", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        CameraScoring.Learned learned = new CameraScoring.Learned("id/exact", "", "", 0, 0);
        CameraScoring.Score exactScore = CameraScoring.score(exact, "shutter", learned, WINDOW, 3f);
        CameraScoring.Score tokenScore = CameraScoring.score(token, "shutter", learned, WINDOW, 3f);
        equal(0, exactScore.tier, "exact learned ID is precedence tier zero");
        check(exactScore.actionable && tokenScore.actionable, "both candidates are actionable");
        check(CameraScoring.compare(exact, exactScore, token, tokenScore) < 0,
                "exact learned evidence outranks token-only evidence");
    }

    private static void tokenOnlyCandidateWorksButGenericClassDoesNot() {
        CameraScoring.Evidence token = evidence("pkg:id/shutter", "", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        check(CameraScoring.score(token, "shutter", EMPTY, WINDOW, 3f).actionable,
                "role token in view ID is actionable");
        CameraScoring.Evidence generic = evidence("pkg:id/button_17", "", "android.widget.Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        check(!CameraScoring.score(generic, "shutter", EMPTY, WINDOW, 3f).actionable,
                "generic class and clickability alone do not clear threshold");
    }

    private static void negativeControlsDoNotOutrankValidCandidate() {
        CameraScoring.Evidence valid = evidence("pkg:id/shutter", "", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        String[] negatives = { "Delete", "Gallery", "Flash", "Timer", "Settings", "More", "Share",
                "Switch to video", "Video mode" };
        CameraScoring.Score validScore = CameraScoring.score(valid, "shutter", EMPTY, WINDOW, 3f);
        for (int i = 0; i < negatives.length; i++) {
            CameraScoring.Evidence negative = evidence("pkg:id/control", negatives[i], "Button", "",
                    true, false, true, smallBounds(), smallBounds(), 1, i + 2);
            CameraScoring.Score score = CameraScoring.score(negative, "shutter", EMPTY, WINDOW, 3f);
            check(!score.actionable && score.negative, negatives[i] + " is rejected");
            check(CameraScoring.compare(valid, validScore, negative, score) < 0,
                    negatives[i] + " cannot outrank valid shutter");
        }
    }

    private static void backCameraIsNotNavigationBack() {
        CameraScoring.Evidence flip = evidence("pkg:id/switch_camera", "Back camera", "Button", "",
                true, false, true, rightBounds(), rightBounds(), 1, 1);
        CameraScoring.Score score = CameraScoring.score(flip, "flip_camera", EMPTY, WINDOW, 3f);
        check(score.actionable && !score.negative, "back camera remains a valid flip phrase");
        CameraScoring.Evidence back = evidence("pkg:id/back", "Back", "Button", "",
                true, false, true, rightBounds(), rightBounds(), 1, 2);
        CameraScoring.Score backScore = CameraScoring.score(back, "flip_camera", EMPTY, WINDOW, 3f);
        check(backScore.negative && !backScore.actionable, "bare back is navigation-negative");
    }

    private static void contextualBackIdsAreNotNavigationBack() {
        CameraScoring.Evidence switchBack = evidence("pkg:id/switch_back", "Back camera", "Button", "",
                true, false, true, rightBounds(), rightBounds(), 1, 1);
        CameraScoring.Score switchScore = CameraScoring.score(
                switchBack, "flip_camera", EMPTY, WINDOW, 3f);
        check(switchScore.actionable && !switchScore.negative,
                "switch_back is a contextual flip ID, not navigation-back");
        CameraScoring.Evidence cameraBack = evidence("pkg:id/camera_back", "Back camera", "Button", "",
                true, false, true, rightBounds(), rightBounds(), 1, 2);
        CameraScoring.Score cameraScore = CameraScoring.score(
                cameraBack, "flip_camera", EMPTY, WINDOW, 3f);
        check(cameraScore.actionable && !cameraScore.negative,
                "camera_back is a contextual camera ID, not navigation-back");
    }

    private static void highConfidenceNegativesAreHardFilters() {
        CameraScoring.Evidence valid = evidence("pkg:id/shutter", "", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        CameraScoring.Score validScore = CameraScoring.score(valid, "shutter", EMPTY, WINDOW, 3f);
        CameraScoring.Evidence negative = evidence("", "Delete photo", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 2);
        CameraScoring.Learned learnedDesc = new CameraScoring.Learned("", "Delete photo", "", 0, 0);
        CameraScoring.Score descScore = CameraScoring.score(
                negative, "shutter", learnedDesc, WINDOW, 3f);
        check(descScore.negative && !descScore.actionable,
                "exact learned description cannot override a high-confidence negative");
        check(CameraScoring.compare(valid, validScore, negative, descScore) < 0,
                "negative exact-learned candidate cannot outrank valid shutter");

        CameraScoring.Evidence negativeId = evidence("pkg:id/delete", "Delete photo", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 3);
        CameraScoring.Learned learnedId = new CameraScoring.Learned("pkg:id/delete", "", "", 0, 0);
        CameraScoring.Score idScore = CameraScoring.score(
                negativeId, "shutter", learnedId, WINDOW, 3f);
        check(idScore.negative && !idScore.actionable,
                "exact learned ID cannot override a high-confidence negative");
    }

    private static void sameParentDedupKeepsExactLearnedEvidence() {
        CameraScoring.Evidence generic = evidence("", "Shutter", "TextView", "",
                false, true, true, smallBounds(), parentBounds(), 2, 1);
        CameraScoring.Evidence exact = evidence("id/exact_shutter", "", "TextView", "",
                false, true, true, smallBounds(), parentBounds(), 3, 2);
        CameraScoring.Learned learned = new CameraScoring.Learned("id/exact_shutter", "", "", 0, 0);
        CameraScoring.Score genericScore = CameraScoring.score(
                generic, "shutter", EMPTY, WINDOW, 3f);
        CameraScoring.Score exactScore = CameraScoring.score(
                exact, "shutter", learned, WINDOW, 3f);
        check(CameraScoring.isBetter(exact, exactScore, generic, genericScore),
                "same-parent duplicate keeps tier-0 learned candidate instead of first generic child");
    }

    private static void refreshedHiddenSemanticEvidenceIsRejected() {
        CameraScoring.Learned learned = new CameraScoring.Learned("id/exact_shutter", "", "", 0, 0);
        CameraScoring.Evidence visible = evidence("id/exact_shutter", "Shutter", "TextView", "",
                false, true, true, smallBounds(), parentBounds(), 2, 1);
        CameraScoring.Evidence hiddenAfterRefresh = evidence("id/exact_shutter", "Shutter", "TextView", "",
                false, true, false, smallBounds(), parentBounds(), 2, 1);
        check(CameraScoring.score(visible, "shutter", learned, WINDOW, 3f).actionable,
                "visible semantic child initially authorizes parent");
        check(!CameraScoring.score(hiddenAfterRefresh, "shutter", learned, WINDOW, 3f).actionable,
                "recopied hidden semantic child no longer authorizes parent");
    }

    private static void descriptionPhraseAndTokenDoNotStack() {
        CameraScoring.Evidence phrase = evidence("", "Take photo", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        CameraScoring.Evidence phraseAndToken = evidence("", "Take photo shutter", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 2);
        CameraScoring.Score a = CameraScoring.score(phrase, "shutter", EMPTY, WINDOW, 3f);
        CameraScoring.Score b = CameraScoring.score(phraseAndToken, "shutter", EMPTY, WINDOW, 3f);
        equal(a.points, b.points, "description uses max phrase/token score, not their sum");
    }

    private static void deterministicTiesPreferSelfThenDepthThenTraversalOrder() {
        CameraScoring.Evidence parent = evidence("", "Shutter", "Button", "",
                false, true, true, smallBounds(), smallBounds(), 1, 1);
        CameraScoring.Evidence self = evidence("", "Shutter", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 2, 2);
        CameraScoring.Score tie = new CameraScoring.Score(2, 80, false, "tie", true);
        check(CameraScoring.compare(self, tie, parent, tie) < 0,
                "self-clickable wins before depth on equal evidence");
        CameraScoring.Evidence shallow = evidence("", "Shutter", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 9);
        check(CameraScoring.compare(shallow, tie, self, tie) < 0, "shallower depth wins next");
        CameraScoring.Evidence first = evidence("", "Shutter", "Button", "",
                true, false, true, smallBounds(), smallBounds(), 1, 1);
        check(CameraScoring.compare(first, tie, shallow, tie) < 0,
                "traversal order is the final deterministic tie-breaker");
    }

    private static void normalizedAndLegacyCoordinateMath() {
        CameraScoring.Bounds portrait = new CameraScoring.Bounds(0, 0, 1080, 2340);
        CameraScoring.Point shutter = CameraScoring.normalizedPoint(
                portrait, CameraScoring.CAMERA_SHUTTER_REL_X, CameraScoring.CAMERA_SHUTTER_REL_Y);
        equal(540, shutter.x, "portrait shutter x");
        equal(2036, shutter.y, "0.87 uses explicit rounding, not truncation");
        CameraScoring.Point edge = CameraScoring.normalizedPoint(portrait, 1f, 1f);
        equal(1079, edge.x, "normalized right boundary clamps to right-1");
        equal(2339, edge.y, "normalized bottom boundary clamps to bottom-1");
        CameraScoring.Point origin = CameraScoring.normalizedPoint(portrait, 0f, 0f);
        equal(0, origin.x, "normalized origin x");
        equal(0, origin.y, "normalized origin y");

        CameraScoring.Bounds landscape = new CameraScoring.Bounds(37, 41, 2377, 1121);
        CameraScoring.Point scaled = CameraScoring.normalizedPoint(landscape, 0.25f, 0.75f);
        equal(622, scaled.x, "landscape/offset normalized x scales to active width");
        equal(851, scaled.y, "landscape/offset normalized y scales to active height");
        check(scaled.x >= landscape.left && scaled.x < landscape.right
                && scaled.y >= landscape.top && scaled.y < landscape.bottom,
                "scaled normalized point remains inside offset bounds");

        equal(null, CameraScoring.normalizedPoint(portrait, Float.NaN, 0.5f),
                "NaN fraction rejects");
        equal(null, CameraScoring.normalizedPoint(portrait, Float.POSITIVE_INFINITY, 0.5f),
                "infinite fraction rejects");
        equal(null, CameraScoring.normalizedPoint(portrait, -0.001f, 0.5f),
                "negative fraction rejects");
        equal(null, CameraScoring.normalizedPoint(portrait, 1.001f, 0.5f),
                "fraction over one rejects");
        equal(null, CameraScoring.normalizedPoint(
                new CameraScoring.Bounds(0, 0, 0, 100), 0.5f, 0.5f), "invalid bounds reject");

        CameraScoring.Point absolute = CameraScoring.absolutePoint(portrait, 539, 2035);
        equal(539, absolute.x, "legacy absolute x preserved");
        equal(2035, absolute.y, "legacy absolute y preserved");
        equal(null, CameraScoring.absolutePoint(portrait, 1080, 2035),
                "legacy absolute right edge rejects");
        equal(null, CameraScoring.absolutePoint(portrait, 540, 2340),
                "legacy absolute bottom edge rejects");
        equal(null, CameraScoring.absolutePoint(portrait, -1, 0),
                "legacy negative absolute coordinate rejects");
        equal(null, CameraScoring.builtInShutterPoint(portrait),
                "built-in shutter remains disabled before device calibration");
    }

    private static void activeWindowBoundsProvenance() {
        CameraScoring.Bounds root = new CameraScoring.Bounds(10, 20, 1000, 2000);
        CameraScoring.Bounds window = new CameraScoring.Bounds(30, 40, 900, 1800);
        CameraScoring.Bounds display = new CameraScoring.Bounds(0, 0, 1080, 2340);
        CameraScoring.BoundsSnapshot selected = CameraScoring.selectBounds(root, window, display);
        equal(CameraScoring.BoundsSource.ROOT, selected.source, "root active bounds win");
        check(selected.activeWindow(), "root bounds authorize coordinate replay");
        selected = CameraScoring.selectBounds(null, window, display);
        equal(CameraScoring.BoundsSource.WINDOW, selected.source, "actual window bounds are next");
        check(selected.activeWindow(), "window bounds authorize coordinate replay");
        selected = CameraScoring.selectBounds(null, null, display);
        equal(CameraScoring.BoundsSource.DISPLAY, selected.source, "display fallback is tracked");
        check(!selected.activeWindow(), "display metrics cannot authorize Learn or coordinate replay");
        selected = CameraScoring.selectBounds(null, null, null);
        equal(CameraScoring.BoundsSource.NONE, selected.source, "missing bounds stay missing");
        check(!selected.activeWindow(), "missing bounds fail closed");
    }

    private static CameraScoring.Evidence evidence(String id, String desc, String cls, String text,
            boolean self, boolean parent, boolean visible, CameraScoring.Bounds node,
            CameraScoring.Bounds action, int depth, int order) {
        return new CameraScoring.Evidence(id, desc, cls, text, self, parent, visible,
                node, action, depth, order);
    }

    private static CameraScoring.Bounds smallBounds() {
        return new CameraScoring.Bounds(450, 1950, 630, 2100);
    }

    private static CameraScoring.Bounds parentBounds() {
        return new CameraScoring.Bounds(400, 1900, 680, 2150);
    }

    private static CameraScoring.Bounds rightBounds() {
        return new CameraScoring.Bounds(930, 1050, 1030, 1150);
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
