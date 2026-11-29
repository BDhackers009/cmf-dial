package com.cmf.scroll;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

// Reads and writes /data/data/com.cmf.scroll/files/scope.json (source of truth for the UI)
// and a derived scope.tsv (read by the daemon, task 3). The app is the single writer of both.
public class ScopeConfig {
    private static final String TAG = "CMFScrollUI";
    private static final String FILE = "scope.json";
    private static final String TSV = "scope.tsv";

    public static final String[] FIELDS = { "rotateNext", "rotatePrev", "press", "double" };

    private static final String[] BASE_ACTIONS = {
        "swipe_up", "swipe_down", "tap_center", "double_tap_center", "zoom_in", "zoom_out",
        "play_pause", "next_track", "prev_track",
        "back", "home", "recents", "lock_screen", "flashlight", "open_app", "none"
    };
    private static final String[] CAMERA_ACTIONS = { "shutter", "flip_camera" };

    // All disk writes are serialized here, off any lifecycle/UI thread.
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(
        new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "cmf-scope-io");
                t.setDaemon(true);
                return t;
            }
        });

    private final File file;
    private final File tmp;
    private final File tsvFile;
    private final File tsvTmp;
    private JSONObject root;

    public ScopeConfig(Context ctx) {
        file = new File(ctx.getFilesDir(), FILE);
        tmp = new File(ctx.getFilesDir(), FILE + ".tmp");
        tsvFile = new File(ctx.getFilesDir(), TSV);
        tsvTmp = new File(ctx.getFilesDir(), TSV + ".tmp");
        reload();
    }

    // Single small file read at startup (kept synchronous; see report). Strict validation,
    // then in-memory normalisation. The derived files are persisted on the IO thread so no
    // lifecycle callback performs a disk write on the UI thread.
    public synchronized void reload() {
        JSONObject parsed = readInstance();
        if (parsed == null) {
            Log.d(TAG, "scope invalid/unreadable, seeding defaults");
            parsed = seed();
        } else {
            normalize(parsed);
        }
        root = parsed;
        IO.execute(new Runnable() {
            @Override public void run() { saveCurrent(); }
        });
    }

    private synchronized void saveCurrent() {
        if (!write(root)) {
            Log.d(TAG, "scope background save failed");
        }
    }

    // ---- brief-required accessors -------------------------------------

    // Read helpers are synchronized so the current root is safely published to the UI
    // thread while reload()/background saves may replace or write it on the IO thread.
    public synchronized JSONObject apps() {
        try {
            return root.getJSONObject("apps");
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    public synchronized JSONObject get(String pkg) {
        try {
            return apps().optJSONObject(pkg);
        } catch (Throwable t) {
            return null;
        }
    }

    public synchronized boolean put(String pkg, JSONObject entry) {
        try {
            apps().put(pkg, entry);
            return persist();
        } catch (Throwable t) {
            Log.d(TAG, "put error " + t);
            return false;
        }
    }

    public synchronized boolean put(String pkg, Map<String, Object> map) {
        try {
            JSONObject entry = new JSONObject();
            for (Map.Entry<String, Object> me : map.entrySet()) {
                entry.put(me.getKey(), me.getValue());
            }
            return put(pkg, entry);
        } catch (Throwable t) {
            Log.d(TAG, "put(map) error " + t);
            return false;
        }
    }

    public synchronized boolean remove(String pkg) {
        try {
            apps().remove(pkg);
            return persist();
        } catch (Throwable t) {
            Log.d(TAG, "remove error " + t);
            return false;
        }
    }

    public synchronized boolean anyApp() {
        return root.optBoolean("anyApp", false);
    }

    public synchronized boolean setAnyApp(boolean value) {
        return setRoot("anyApp", value);
    }

    // ---- read helpers used by the UI ----------------------------------

    public synchronized List<String> packages() {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray names = root.getJSONObject("apps").names();
            if (names == null) return out;
            for (int i = 0; i < names.length(); i++) {
                String pkg = names.optString(i);
                if (pkg != null && pkg.length() > 0) out.add(pkg);
            }
        } catch (Throwable t) {
            Log.d(TAG, "packages error " + t);
        }
        return out;
    }

    public synchronized int appCount() {
        return packages().size();
    }

    public synchronized String label(String pkg) {
        JSONObject e = get(pkg);
        return e == null ? pkg : e.optString("label", pkg);
    }

    public synchronized boolean camera(String pkg) {
        JSONObject e = get(pkg);
        return e != null && e.optBoolean("camera", false);
    }

    public synchronized JSONObject node(String pkg, String role) {
        JSONObject e = get(pkg);
        JSONObject nodes = e == null ? null : e.optJSONObject("nodes");
        return nodes == null ? null : nodes.optJSONObject(role);
    }

    public synchronized boolean learned(String pkg, String role) {
        JSONObject n = node(pkg, role);
        return n != null && (nonEmpty(n.optString("viewId", ""))
                || nonEmpty(n.optString("desc", ""))
                || nonEmpty(n.optString("cls", ""))
                || n.optInt("x", 0) != 0 || n.optInt("y", 0) != 0
                || validNormalizedNode(n));
    }

    public static boolean validNormalizedNode(JSONObject node) {
        if (node == null || !node.has("relX") || !node.has("relY")) return false;
        Object rawX = node.opt("relX");
        Object rawY = node.opt("relY");
        if (!(rawX instanceof Number) || !(rawY instanceof Number)) return false;
        double x = node.optDouble("relX", Double.NaN);
        double y = node.optDouble("relY", Double.NaN);
        return Double.isFinite(x) && Double.isFinite(y)
                && x >= 0 && x <= 1 && y >= 0 && y <= 1;
    }

    public synchronized boolean saveLearnedNode(String pkg, String role, String viewId,
                                                 String desc, String cls, int x, int y) {
        return saveLearnedNode(pkg, role, viewId, desc, cls, x, y,
                Double.NaN, Double.NaN);
    }

    public synchronized boolean saveLearnedNode(String pkg, String role, String viewId,
                                                 String desc, String cls, int x, int y,
                                                 double relX, double relY) {
        if (!"shutter".equals(role) && !"flip".equals(role)) return false;
        try {
            // The service and AppsActivity hold separate in-memory snapshots. Refresh before
            // editing so a Learn tap cannot overwrite a newer UI change to another app.
            JSONObject latest = readInstance();
            if (latest != null) {
                normalize(latest);
                root = latest;
            }
            JSONObject e = get(pkg);
            if (e == null) return false;
            JSONObject nodes = e.optJSONObject("nodes");
            if (nodes == null) {
                nodes = new JSONObject();
                e.put("nodes", nodes);
            }
            JSONObject n = new JSONObject();
            n.put("viewId", viewId == null ? "" : viewId);
            n.put("desc", desc == null ? "" : desc);
            n.put("cls", cls == null ? "" : cls);
            n.put("x", x);
            n.put("y", y);
            if (Double.isFinite(relX) && Double.isFinite(relY)
                    && relX >= 0 && relX <= 1 && relY >= 0 && relY <= 1) {
                n.put("relX", relX);
                n.put("relY", relY);
            }
            nodes.put(role, n);
            return persist();
        } catch (Throwable t) {
            Log.d(TAG, "saveLearnedNode error " + t);
            return false;
        }
    }

    public synchronized String action(String pkg, String field) {
        JSONObject e = get(pkg);
        return e == null ? "none" : e.optString(field, "none");
    }

    public synchronized String openTarget(String pkg) {
        JSONObject e = get(pkg);
        return e == null ? "" : e.optString("openTarget", "");
    }

    public synchronized boolean setAction(String pkg, String field, String value) {
        return setField(pkg, field, value);
    }

    public synchronized boolean setField(String pkg, String key, Object value) {
        try {
            JSONObject e = get(pkg);
            if (e == null) return false;
            e.put(key, value);
            return persist();
        } catch (Throwable t) {
            Log.d(TAG, "setField error " + t);
            return false;
        }
    }

    public synchronized boolean setOpenTarget(String pkg, String target) {
        return setField(pkg, "openTarget", target);
    }

    public synchronized boolean addApp(String pkg, String label, boolean camera) {
        try {
            JSONObject e = new JSONObject();
            e.put("label", label);
            e.put("camera", camera);
            e.put("nodes", new JSONObject());   // full schema, even for non-camera rows
            e.put("openTarget", "");
            if (camera) {
                e.put("rotateNext", "zoom_in");
                e.put("rotatePrev", "zoom_out");
                e.put("press", "shutter");
                e.put("double", "flip_camera");
            } else {
                JSONObject d = root.optJSONObject("defaults");
                e.put("rotateNext", d == null ? "swipe_up" : d.optString("rotateNext", "swipe_up"));
                e.put("rotatePrev", d == null ? "swipe_down" : d.optString("rotatePrev", "swipe_down"));
                e.put("press", d == null ? "swipe_up" : d.optString("press", "swipe_up"));
                e.put("double", d == null ? "swipe_down" : d.optString("double", "swipe_down"));
            }
            apps().put(pkg, e);
            boolean ok = persist();
            Log.d(TAG, "addApp pkg=" + pkg + " camera=" + camera + " saved=" + ok);
            return ok;
        } catch (Throwable t) {
            Log.d(TAG, "addApp error " + t);
            return false;
        }
    }

    public synchronized String toJson() {
        return root.toString();
    }

    public static String[] actions(boolean camera) {
        if (!camera) return BASE_ACTIONS;
        String[] out = new String[BASE_ACTIONS.length + CAMERA_ACTIONS.length];
        for (int i = 0; i < BASE_ACTIONS.length; i++) out[i] = BASE_ACTIONS[i];
        for (int i = 0; i < CAMERA_ACTIONS.length; i++) {
            out[BASE_ACTIONS.length + i] = CAMERA_ACTIONS[i];
        }
        return out;
    }

    // ---- internals -----------------------------------------------------

    private synchronized boolean setRoot(String key, Object value) {
        try {
            root.put(key, value);
            return persist();
        } catch (Throwable t) {
            Log.d(TAG, "setRoot error " + t);
            return false;
        }
    }

    private synchronized boolean persist() {
        return write(root);
    }

    // Strict schema validation. Unknown extra fields are ignored; missing nodes/openTarget
    // are NOT rejection reasons (they are filled by normalize()).
    private static boolean valid(JSONObject o) {
        try {
            Object ver = o.opt("version");
            // Require a real integer 1: rejects 1.5 / 1.0 (Double), "1" (String) and
            // anything else non-integral. org.json parses 1 as Integer, 1.5 as Double.
            if (!(ver instanceof Integer) || ((Integer) ver).intValue() != 1) return false;
            if (!(o.opt("anyApp") instanceof Boolean)) return false;
            Object def = o.opt("defaults");
            if (!(def instanceof JSONObject)) return false;
            JSONObject d = (JSONObject) def;
            for (int i = 0; i < FIELDS.length; i++) {
                if (!(d.opt(FIELDS[i]) instanceof String)) return false;
            }
            Object ap = o.opt("apps");
            if (!(ap instanceof JSONObject)) return false;
            JSONObject apps = (JSONObject) ap;
            JSONArray names = apps.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String pkg = names.optString(i);
                    Object en = apps.opt(pkg);
                    if (!(en instanceof JSONObject)) return false;
                    JSONObject e = (JSONObject) en;
                    if (!(e.opt("label") instanceof String)) return false;
                    if (!(e.opt("camera") instanceof Boolean)) return false;
                    for (int j = 0; j < FIELDS.length; j++) {
                        if (!(e.opt(FIELDS[j]) instanceof String)) return false;
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // Migrate in place: every app entry must carry nodes and openTarget. Existing values
    // (including camera nodes and the user's edits) are preserved.
    private static void normalize(JSONObject o) {
        try {
            JSONObject apps = (JSONObject) o.opt("apps");
            JSONArray names = apps.names();
            if (names == null) return;
            for (int i = 0; i < names.length(); i++) {
                JSONObject e = apps.optJSONObject(names.optString(i));
                if (e == null) continue;
                if (!(e.opt("nodes") instanceof JSONObject)) {
                    e.put("nodes", new JSONObject());
                }
                if (!(e.opt("openTarget") instanceof String)) {
                    e.put("openTarget", "");
                }
                if ("pinch_in".equals(e.optString("rotateNext", ""))) {
                    e.put("rotateNext", "zoom_in");
                } else if ("pinch_out".equals(e.optString("rotateNext", ""))) {
                    e.put("rotateNext", "zoom_out");
                }
                if ("pinch_in".equals(e.optString("rotatePrev", ""))) {
                    e.put("rotatePrev", "zoom_in");
                } else if ("pinch_out".equals(e.optString("rotatePrev", ""))) {
                    e.put("rotatePrev", "zoom_out");
                }
                if ("pinch_in".equals(e.optString("press", ""))) {
                    e.put("press", "zoom_in");
                } else if ("pinch_out".equals(e.optString("press", ""))) {
                    e.put("press", "zoom_out");
                }
                if ("pinch_in".equals(e.optString("double", ""))) {
                    e.put("double", "zoom_in");
                } else if ("pinch_out".equals(e.optString("double", ""))) {
                    e.put("double", "zoom_out");
                }
                if (e.optBoolean("camera", false)) {
                    if ("none".equals(e.optString("rotateNext", ""))) {
                        e.put("rotateNext", "zoom_in");
                    }
                    if ("none".equals(e.optString("rotatePrev", ""))) {
                        e.put("rotatePrev", "zoom_out");
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "normalize error " + t);
        }
    }

    private JSONObject readInstance() {
        try {
            if (!file.exists()) return null;
            byte[] data = readAll(file);
            if (data == null || data.length == 0) return null;
            JSONObject o = new JSONObject(new String(data, "UTF-8"));
            if (!valid(o)) {
                Log.d(TAG, "scope failed validation, falling back to defaults");
                return null;
            }
            return o;
        } catch (Throwable t) {
            Log.d(TAG, "scope read error " + t);
            return null;
        }
    }

    private static byte[] readAll(File f) {
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            closeQuietly(in);
        }
    }

    // Atomic full save. Writes JSON (.tmp + rename), verifies the bytes on disk, then
    // regenerates scope.tsv. Any failure stops the pipeline and returns false; callers
    // must surface that. Only the derived TSV follows a verified JSON write.
    private synchronized boolean write(JSONObject o) {
        FileOutputStream out = null;
        try {
            byte[] data = o.toString().getBytes("UTF-8");
            out = new FileOutputStream(tmp);
            out.write(data);
            out.flush();
            out.close();
            out = null;
            if (!tmp.renameTo(file)) {
                Log.d(TAG, "scope rename failed, save aborted");
                return false;
            }
            byte[] back = readAll(file);
            if (back == null || !java.util.Arrays.equals(data, back)) {
                Log.d(TAG, "scope verify failed, save aborted");
                return false;
            }
            // confirm the persisted bytes are valid JSON before deriving the TSV
            new JSONObject(new String(back, "UTF-8"));
            return writeTsv(o);
        } catch (Throwable t) {
            Log.d(TAG, "scope write error " + t + ", save aborted");
            return false;
        } finally {
            closeQuietly(out);
        }
    }

    // Derived scope.tsv for the daemon. Format (task 3 controller ruling):
    //   line 1: anyApp<TAB>0|1
    //   then:   package<TAB>rotateNext<TAB>rotatePrev<TAB>press<TAB>double<TAB>camera(0|1)
    // Atomic + verified; returns false on any failure.
    private synchronized boolean writeTsv(JSONObject o) {
        FileOutputStream out = null;
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("anyApp\t").append(o.optBoolean("anyApp", false) ? "1" : "0").append('\n');
            JSONObject apps = o.getJSONObject("apps");
            JSONArray names = apps.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String pkg = names.optString(i);
                    JSONObject e = apps.optJSONObject(pkg);
                    if (e == null) continue;
                    sb.append(pkg).append('\t');
                    sb.append(e.optString("rotateNext", "none")).append('\t');
                    sb.append(e.optString("rotatePrev", "none")).append('\t');
                    sb.append(e.optString("press", "none")).append('\t');
                    sb.append(e.optString("double", "none")).append('\t');
                    sb.append(e.optBoolean("camera", false) ? "1" : "0").append('\n');
                }
            }
            byte[] data = sb.toString().getBytes("UTF-8");
            out = new FileOutputStream(tsvTmp);
            out.write(data);
            out.flush();
            out.close();
            out = null;
            if (!tsvTmp.renameTo(tsvFile)) {
                Log.d(TAG, "scope.tsv rename failed");
                return false;
            }
            byte[] back = readAll(tsvFile);
            if (back == null || !java.util.Arrays.equals(data, back)) {
                Log.d(TAG, "scope.tsv verify failed");
                return false;
            }
            return true;
        } catch (Throwable t) {
            Log.d(TAG, "scope.tsv write error " + t);
            return false;
        } finally {
            closeQuietly(out);
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        try { if (c != null) c.close(); } catch (Throwable ignored) {}
    }

    // ---- first-run seed (spec section 1) -------------------------------

    private static JSONObject seed() {
        try {
            JSONObject r = new JSONObject();
            r.put("version", 1);
            r.put("anyApp", false);

            JSONObject d = new JSONObject();
            d.put("rotateNext", "swipe_up");
            d.put("rotatePrev", "swipe_down");
            d.put("press", "swipe_up");
            d.put("double", "swipe_down");
            r.put("defaults", d);

            JSONObject apps = new JSONObject();
            apps.put("com.instagram.android", social("Instagram"));
            apps.put("com.google.android.youtube", social("YouTube"));
            apps.put("com.google.android.apps.youtube.music", social("YouTube Music"));
            apps.put("com.zhiliaoapp.musically", social("TikTok"));
            apps.put("com.sec.android.app.camera", camera());
            r.put("apps", apps);
            return r;
        } catch (Throwable t) {
            Log.d(TAG, "seed error " + t);
            return new JSONObject();
        }
    }

    private static JSONObject social(String label) {
        JSONObject e = new JSONObject();
        e.put("label", label);
        e.put("camera", false);
        e.put("rotateNext", "swipe_up");
        e.put("rotatePrev", "swipe_down");
        e.put("press", "swipe_up");
        e.put("double", "swipe_down");
        e.put("nodes", new JSONObject());
        e.put("openTarget", "");
        return e;
    }

    private static JSONObject camera() {
        JSONObject e = new JSONObject();
        e.put("label", "Camera");
        e.put("camera", true);
        e.put("rotateNext", "zoom_in");
        e.put("rotatePrev", "zoom_out");
        e.put("press", "shutter");
        e.put("double", "flip_camera");
        JSONObject nodes = new JSONObject();
        nodes.put("shutter", emptyNode());
        nodes.put("flip", emptyNode());
        e.put("nodes", nodes);
        e.put("openTarget", "");
        return e;
    }

    private static JSONObject emptyNode() {
        JSONObject n = new JSONObject();
        n.put("viewId", "");
        n.put("desc", "");
        n.put("cls", "");
        n.put("x", 0);
        n.put("y", 0);
        return n;
    }

    private static boolean nonEmpty(String value) {
        return value != null && value.length() > 0;
    }
}
