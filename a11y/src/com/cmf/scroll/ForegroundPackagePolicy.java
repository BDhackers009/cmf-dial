package com.cmf.scroll;

/** Pure foreground-package policy for accessibility window events. */
public final class ForegroundPackagePolicy {
    private ForegroundPackagePolicy() {}

    /** System overlays and IMEs must not replace the real foreground app. */
    public static boolean isTransient(String packageName) {
        if (packageName == null || packageName.length() == 0) return true;
        String p = packageName;
        return p.equals("com.android.systemui")
                || p.equals("com.android.keyguard")
                || p.equals("com.android.permissioncontroller")
                || p.equals("com.google.android.permissioncontroller")
                || p.equals("com.sec.android.app.launcher")
                || p.equals("com.google.android.apps.nexuslauncher")
                || p.equals("com.samsung.android.honeyboard")
                || p.equals("com.google.android.inputmethod.latin")
                || p.contains("inputmethod");
    }

    /**
     * Prefer a real application root. If the root is a transient overlay, accept a real
     * application package from the event. Return empty when neither is usable.
     */
    public static String choose(String rootPackage, String eventPackage) {
        if (!isTransient(rootPackage)) return rootPackage;
        if (!isTransient(eventPackage)) return eventPackage;
        return "";
    }
}
