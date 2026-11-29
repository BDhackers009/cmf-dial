package com.cmf.scroll;

/** Deterministic tests for transient accessibility-window filtering. */
public final class ForegroundPackagePolicyTest {
    private static int checks;

    public static void main(String[] args) {
        realRootWins();
        transientRootUsesRealEvent();
        transientRootWithoutRealEventIsIgnored();
        imeDoesNotReplaceApp();
        launcherDoesNotReplaceApp();
        cameraRemainsUsable();
        commonTransientPackagesAreRejected();
        System.out.println("ForegroundPackagePolicyTest: " + checks + " checks passed");
    }

    private static void realRootWins() {
        equal("com.instagram.android", ForegroundPackagePolicy.choose(
                "com.instagram.android", "com.android.systemui"), "real app root wins");
    }

    private static void transientRootUsesRealEvent() {
        equal("com.instagram.android", ForegroundPackagePolicy.choose(
                "com.android.systemui", "com.instagram.android"), "volume overlay uses event app");
        equal("com.sec.android.app.camera", ForegroundPackagePolicy.choose(
                "com.samsung.android.honeyboard", "com.sec.android.app.camera"),
                "IME uses event app");
    }

    private static void transientRootWithoutRealEventIsIgnored() {
        equal("", ForegroundPackagePolicy.choose("com.android.systemui", null),
                "system overlay alone is ignored");
        equal("", ForegroundPackagePolicy.choose("com.sec.android.app.launcher",
                "com.sec.android.app.launcher"), "launcher alone is ignored");
    }

    private static void imeDoesNotReplaceApp() {
        check(ForegroundPackagePolicy.isTransient("com.samsung.android.honeyboard"),
                "Samsung IME is transient");
        check(ForegroundPackagePolicy.isTransient("com.google.android.inputmethod.latin"),
                "AOSP IME is transient");
        check(ForegroundPackagePolicy.isTransient("com.example.inputmethod.demo"),
                "other input methods are transient");
    }

    private static void launcherDoesNotReplaceApp() {
        check(ForegroundPackagePolicy.isTransient("com.sec.android.app.launcher"),
                "Samsung launcher is transient for handoff");
        check(ForegroundPackagePolicy.isTransient("com.google.android.apps.nexuslauncher"),
                "Pixel launcher is transient for handoff");
    }

    private static void cameraRemainsUsable() {
        check(!ForegroundPackagePolicy.isTransient("com.sec.android.app.camera"),
                "camera is a real app");
        equal("com.sec.android.app.camera", ForegroundPackagePolicy.choose(
                "com.sec.android.app.camera", null), "camera root is retained");
    }

    private static void commonTransientPackagesAreRejected() {
        check(ForegroundPackagePolicy.isTransient("com.android.keyguard"), "keyguard is transient");
        check(ForegroundPackagePolicy.isTransient("com.android.permissioncontroller"),
                "permission controller is transient");
        check(ForegroundPackagePolicy.isTransient(null), "null is not a usable package");
        check(ForegroundPackagePolicy.isTransient(""), "empty is not a usable package");
    }

    private static void equal(String expected, String actual, String message) {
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
