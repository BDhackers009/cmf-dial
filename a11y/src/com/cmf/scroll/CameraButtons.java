package com.cmf.scroll;

import android.graphics.Rect;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Resolves learned or exposed camera controls without vendor-specific branching. */
final class CameraButtons {
    private static final String TAG = "CMFScroll";
    private static final int MAX_NODES = 1500;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_CANDIDATES = 128;
    private static final int MAX_CLICK_ATTEMPTS = 6;

    private CameraButtons() {}

    enum Status { SUCCEEDED, NOT_FOUND, WRONG_PACKAGE, NO_ROOT }
    enum Source { NODE, LEARNED_NORMALIZED, LEARNED_ABSOLUTE, BUILT_IN, NONE }

    static final class Resolution {
        final Status status;
        final Source source;
        final String packageName;
        final GestureQueue.Priority priority;

        Resolution(Status status, Source source, String packageName,
                   GestureQueue.Priority priority) {
            this.status = status;
            this.source = source;
            this.packageName = packageName == null ? "" : packageName;
            this.priority = priority;
        }

        static Resolution success(Source source, String pkg, GestureQueue.Priority priority) {
            return new Resolution(Status.SUCCEEDED, source, pkg, priority);
        }

        static Resolution unresolved(Status status, String pkg, GestureQueue.Priority priority) {
            return new Resolution(status, Source.NONE, pkg, priority);
        }
    }

    static Resolution resolve(ScrollService service, ScopeConfig config,
                              String pkg, String role, GestureQueue.Request request) {
        AccessibilityNodeInfo root = null;
        List<Candidate> candidates = new ArrayList<Candidate>();
        GestureQueue.Priority priority = request == null
                ? GestureQueue.Priority.NORMAL : request.priority;
        try {
            root = service.getRootInActiveWindow();
            boolean hasRoot = root != null;
            if (hasRoot) {
                CharSequence rootPackage = root.getPackageName();
                if ((pkg == null || pkg.length() == 0) && rootPackage != null) {
                    pkg = rootPackage.toString();
                }
                if (pkg == null || pkg.length() == 0) {
                    return Resolution.unresolved(Status.NOT_FOUND, "", priority);
                }
                if (rootPackage != null && rootPackage.length() > 0
                        && !pkg.equals(rootPackage.toString())) {
                    Log.d(TAG, "camera " + role + " unresolved: active package="
                            + rootPackage + " expected=" + pkg);
                    return Resolution.unresolved(Status.WRONG_PACKAGE, pkg, priority);
                }
            } else if (pkg == null || pkg.length() == 0) {
                return Resolution.unresolved(Status.NO_ROOT, "", priority);
            }

            String nodeRole = "flip_camera".equals(role) ? "flip" : role;
            JSONObject learnedNode = config == null ? null : config.node(pkg, nodeRole);
            CameraScoring.Learned learned = learnedNode == null
                    ? new CameraScoring.Learned("", "", "", 0, 0)
                    : new CameraScoring.Learned(
                            learnedNode.optString("viewId", ""),
                            learnedNode.optString("desc", ""),
                            learnedNode.optString("cls", ""),
                            learnedNode.optInt("x", 0), learnedNode.optInt("y", 0));

            if (!hasRoot) {
                Resolution coordinate = coordinateFallback(service, config, learnedNode,
                        pkg, role, request, priority);
                if (coordinate != null) return coordinate;
                Log.d(TAG, "camera " + role + " unresolved: no active root");
                return Resolution.unresolved(Status.NO_ROOT, pkg, priority);
            }

            float density = density(service);
            Rect rootBounds = new Rect();
            root.getBoundsInScreen(rootBounds);
            CameraScoring.Bounds window = valid(rootBounds)
                    ? new CameraScoring.Bounds(rootBounds.left, rootBounds.top,
                            rootBounds.right, rootBounds.bottom) : null;

            // One bounded walk copies semantic evidence and retains cloned action handles.
            collect(root, 0, new Counter(), candidates, learned, role,
                    window, density, pkg);
            Collections.sort(candidates, new Comparator<Candidate>() {
                @Override public int compare(Candidate a, Candidate b) {
                    return CameraScoring.compare(a.evidence, a.score, b.evidence, b.score);
                }
            });

            int attempts = 0;
            Set<String> refreshedTargets = new HashSet<String>();
            RefreshedWindow refreshedWindow = new RefreshedWindow();
            for (Candidate candidate : candidates) {
                if (attempts >= MAX_CLICK_ATTEMPTS) break;
                if (!refreshRoot(root, pkg, refreshedWindow)) {
                    return Resolution.unresolved(Status.NOT_FOUND, pkg, priority);
                }
                if (!refreshAndValidate(candidate, pkg, refreshedWindow.bounds, learned, role,
                        density, refreshedTargets)) continue;
                attempts++;
                try {
                    if (candidate.actionNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        Log.d(TAG, "camera " + role + " resolved by " + candidate.score.source
                                + " score=" + candidate.score.points + " attempts=" + attempts);
                        return Resolution.success(Source.NODE, pkg, priority);
                    }
                } catch (Throwable ignored) {
                }
            }

            Resolution coordinate = coordinateFallback(service, config, learnedNode,
                    pkg, role, request, priority);
            if (coordinate != null) return coordinate;
            Log.d(TAG, "camera " + role + " unresolved pkg=" + pkg + " attempts=" + attempts);
            return Resolution.unresolved(Status.NOT_FOUND, pkg, priority);
        } catch (Throwable t) {
            Log.d(TAG, "camera " + role + " resolver error " + t);
            return Resolution.unresolved(root == null ? Status.NO_ROOT : Status.NOT_FOUND,
                    pkg, priority);
        } finally {
            for (Candidate candidate : candidates) recycleCandidate(candidate);
            recycle(root);
        }
    }

    private static Resolution coordinateFallback(ScrollService service, ScopeConfig config,
                                                  JSONObject learnedNode, String pkg, String role,
                                                  GestureQueue.Request request,
                                                  GestureQueue.Priority priority) {
        if (request != null && request.packageName.isEmpty()) {
            request = new GestureQueue.Request.Builder(request.kind, request.source,
                    request.action, pkg, request.sequence, request.enqueueMs,
                    request.emittedMs).build();
        }
        if (learnedNode != null) {
            if (ScopeConfig.validNormalizedNode(learnedNode)) {
                float relX = (float) learnedNode.optDouble("relX", Double.NaN);
                float relY = (float) learnedNode.optDouble("relY", Double.NaN);
                if (service.queueCameraTap(request, GestureQueue.Kind.NORMALIZED_TAP,
                        relX, relY, 0, 0)) {
                    return Resolution.success(Source.LEARNED_NORMALIZED, pkg, priority);
                }
            }
            int x = learnedNode.optInt("x", 0);
            int y = learnedNode.optInt("y", 0);
            if ((x != 0 || y != 0) && service.queueCameraTap(request,
                    GestureQueue.Kind.ABSOLUTE_TAP, Float.NaN, Float.NaN, x, y)) {
                return Resolution.success(Source.LEARNED_ABSOLUTE, pkg, priority);
            }
        }
        if (CameraScoring.BUILT_IN_SHUTTER_ENABLED && "shutter".equals(role)
                && config != null && config.camera(pkg)) {
            CameraScoring.Bounds bounds = service.activeCameraBounds();
            CameraScoring.Point point = CameraScoring.builtInShutterPoint(bounds);
            if (point != null && service.queueCameraTap(request,
                    GestureQueue.Kind.NORMALIZED_TAP, CameraScoring.CAMERA_SHUTTER_REL_X,
                    CameraScoring.CAMERA_SHUTTER_REL_Y, 0, 0)) {
                return Resolution.success(Source.BUILT_IN, pkg, priority);
            }
        }
        return null;
    }

    private static void collect(AccessibilityNodeInfo node, int depth, Counter counter,
                                List<Candidate> candidates,
                                CameraScoring.Learned learned, String role,
                                CameraScoring.Bounds window, float density, String expectedPackage) {
        if (node == null || depth > MAX_DEPTH || counter.visited >= MAX_NODES) return;
        counter.visited++;
        try {
            Candidate candidate = candidateForNode(node, depth, counter.visited, learned, role,
                    window, density, expectedPackage);
            if (candidate != null) addCandidate(candidate, candidates);

            int count = node.getChildCount();
            for (int i = 0; i < count && counter.visited < MAX_NODES; i++) {
                AccessibilityNodeInfo child = null;
                try {
                    child = node.getChild(i);
                    collect(child, depth + 1, counter, candidates, learned, role,
                            window, density, expectedPackage);
                } catch (Throwable ignored) {
                } finally {
                    recycle(child);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Candidate candidateForNode(AccessibilityNodeInfo node, int depth, int order,
                                               CameraScoring.Learned learned, String role,
                                               CameraScoring.Bounds window, float density,
                                               String expectedPackage) {
        Rect nodeBounds = new Rect();
        node.getBoundsInScreen(nodeBounds);
        if (!valid(nodeBounds) || !node.isVisibleToUser()) return null;
        if (node.isClickable()) {
            return makeCandidate(node, node, depth, order, true, false, nodeBounds,
                    nodeBounds, learned, role, window, density, expectedPackage);
        }
        if (window == null) return null;

        AccessibilityNodeInfo parent = node.getParent();
        try {
            for (int hop = 1; hop <= CameraScoring.MAX_PARENT_HOPS && parent != null; hop++) {
                AccessibilityNodeInfo next = null;
                try {
                    if (parent.isClickable()) {
                        Rect parentBounds = new Rect();
                        parent.getBoundsInScreen(parentBounds);
                        if (valid(parentBounds) && parent.isVisibleToUser()) {
                            return makeCandidate(node, parent, depth, order, false, true,
                                    nodeBounds, parentBounds, learned, role, window, density,
                                    expectedPackage);
                        }
                        return null;
                    }
                    next = parent.getParent();
                } finally {
                    recycle(parent);
                    parent = next;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            recycle(parent);
        }
        return null;
    }

    private static Candidate makeCandidate(AccessibilityNodeInfo semanticNode,
                                           AccessibilityNodeInfo actionNode, int depth, int order,
                                           boolean selfClickable, boolean parentClickable,
                                           Rect nodeBounds, Rect actionBounds,
                                           CameraScoring.Learned learned, String role,
                                           CameraScoring.Bounds window, float density,
                                           String expectedPackage) {
        AccessibilityNodeInfo actionClone = null;
        AccessibilityNodeInfo semanticClone = null;
        try {
            CameraScoring.Evidence evidence = new CameraScoring.Evidence(
                    semanticNode.getViewIdResourceName(), text(semanticNode.getContentDescription()),
                    text(semanticNode.getClassName()), text(semanticNode.getText()),
                    selfClickable, parentClickable, semanticNode.isVisibleToUser()
                            && actionNode.isVisibleToUser(),
                    bounds(nodeBounds), bounds(actionBounds), depth, order);
            CameraScoring.Score score = CameraScoring.score(
                    evidence, role, learned, window, density);
            if (!score.actionable) return null;
            CharSequence actionPackage = actionNode.getPackageName();
            if (actionPackage != null && actionPackage.length() > 0
                    && !actionPackage.toString().equals(expectedPackage)) return null;
            CharSequence semanticPackage = semanticNode.getPackageName();
            if (semanticPackage != null && semanticPackage.length() > 0
                    && !semanticPackage.toString().equals(expectedPackage)) return null;
            actionClone = AccessibilityNodeInfo.obtain(actionNode);
            semanticClone = AccessibilityNodeInfo.obtain(semanticNode);
            if (actionClone == null || semanticClone == null) {
                recycle(actionClone);
                recycle(semanticClone);
                return null;
            }
            return new Candidate(evidence, score, actionClone, semanticClone,
                    actionKey(actionNode, actionBounds));
        } catch (Throwable t) {
            recycle(actionClone);
            recycle(semanticClone);
            return null;
        }
    }

    private static void addCandidate(Candidate candidate, List<Candidate> candidates) {
        int duplicate = -1;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).actionKey.equals(candidate.actionKey)) {
                duplicate = i;
                break;
            }
        }
        if (duplicate >= 0) {
            Candidate incumbent = candidates.get(duplicate);
            if (CameraScoring.isBetter(candidate.evidence, candidate.score,
                    incumbent.evidence, incumbent.score)) {
                recycleCandidate(incumbent);
                candidates.set(duplicate, candidate);
            } else {
                recycleCandidate(candidate);
            }
            return;
        }
        if (candidates.size() < MAX_CANDIDATES) {
            candidates.add(candidate);
            return;
        }
        int worst = worstCandidate(candidates);
        if (worst >= 0 && CameraScoring.compare(candidate.evidence, candidate.score,
                candidates.get(worst).evidence, candidates.get(worst).score) < 0) {
            recycleCandidate(candidates.get(worst));
            candidates.set(worst, candidate);
        } else {
            recycleCandidate(candidate);
        }
    }

    private static int worstCandidate(List<Candidate> candidates) {
        int worst = -1;
        for (int i = 0; i < candidates.size(); i++) {
            if (worst < 0 || CameraScoring.compare(candidates.get(i).evidence,
                    candidates.get(i).score, candidates.get(worst).evidence,
                    candidates.get(worst).score) > 0) worst = i;
        }
        return worst;
    }

    private static final class RefreshedWindow {
        CameraScoring.Bounds bounds;
    }

    private static boolean refreshRoot(AccessibilityNodeInfo root, String expectedPackage,
                                       RefreshedWindow out) {
        try {
            if (!root.refresh()) return false;
            CharSequence rootPackage = root.getPackageName();
            if (rootPackage != null && rootPackage.length() > 0
                    && !rootPackage.toString().equals(expectedPackage)) return false;
            Rect rootBounds = new Rect();
            root.getBoundsInScreen(rootBounds);
            if (!valid(rootBounds)) return false;
            out.bounds = bounds(rootBounds);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean refreshAndValidate(Candidate candidate, String expectedPackage,
                                               CameraScoring.Bounds window,
                                               CameraScoring.Learned learned, String role,
                                               float density, Set<String> refreshedTargets) {
        AccessibilityNodeInfo actionNode = candidate.actionNode;
        AccessibilityNodeInfo semanticNode = candidate.semanticNode;
        try {
            if (!semanticNode.refresh() || !semanticNode.isVisibleToUser()) return false;
            CharSequence semanticPackage = semanticNode.getPackageName();
            if (semanticPackage != null && semanticPackage.length() > 0
                    && !semanticPackage.toString().equals(expectedPackage)) return false;
            Rect semanticBounds = new Rect();
            semanticNode.getBoundsInScreen(semanticBounds);
            if (!valid(semanticBounds)) return false;
            if (candidate.evidence.selfClickable && !semanticNode.isClickable()) return false;

            if (!actionNode.refresh() || !actionNode.isClickable() || !actionNode.isVisibleToUser()) {
                return false;
            }
            CharSequence actionPackage = actionNode.getPackageName();
            if (actionPackage != null && actionPackage.length() > 0
                    && !actionPackage.toString().equals(expectedPackage)) return false;
            Rect actionBounds = new Rect();
            actionNode.getBoundsInScreen(actionBounds);
            if (!valid(actionBounds)) return false;
            String key = actionKey(actionNode, actionBounds);
            if (!refreshedTargets.add(key)) return false;

            CameraScoring.Evidence old = candidate.evidence;
            CameraScoring.Evidence refreshed = new CameraScoring.Evidence(
                    semanticNode.getViewIdResourceName(), text(semanticNode.getContentDescription()),
                    text(semanticNode.getClassName()), text(semanticNode.getText()),
                    old.selfClickable && semanticNode.isClickable(),
                    old.parentClickable && actionNode.isClickable(),
                    semanticNode.isVisibleToUser() && actionNode.isVisibleToUser(),
                    bounds(semanticBounds), bounds(actionBounds), old.depth, old.order);
            CameraScoring.Score rescored = CameraScoring.score(
                    refreshed, role, learned, window, density);
            if (!rescored.actionable) return false;
            candidate.evidence = refreshed;
            candidate.score = rescored;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String actionKey(AccessibilityNodeInfo node, Rect bounds) {
        String id = node.getViewIdResourceName();
        String identity = id == null || id.length() == 0 ? "bounds" : id;
        return identity + "@" + bounds.left + "," + bounds.top + ","
                + bounds.right + "," + bounds.bottom;
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString();
    }

    private static CameraScoring.Bounds bounds(Rect rect) {
        return new CameraScoring.Bounds(rect.left, rect.top, rect.right, rect.bottom);
    }

    private static boolean valid(Rect rect) {
        return rect != null && rect.right > rect.left && rect.bottom > rect.top;
    }

    private static float density(ScrollService service) {
        try {
            float value = service.getResources().getDisplayMetrics().density;
            return value > 0f ? value : 1f;
        } catch (Throwable t) {
            return 1f;
        }
    }

    private static final class Candidate {
        CameraScoring.Evidence evidence;
        CameraScoring.Score score;
        final AccessibilityNodeInfo actionNode;
        final AccessibilityNodeInfo semanticNode;
        final String actionKey;

        Candidate(CameraScoring.Evidence evidence, CameraScoring.Score score,
                  AccessibilityNodeInfo actionNode, AccessibilityNodeInfo semanticNode,
                  String actionKey) {
            this.evidence = evidence;
            this.score = score;
            this.actionNode = actionNode;
            this.semanticNode = semanticNode;
            this.actionKey = actionKey;
        }
    }

    private static final class Counter {
        int visited;
    }

    private static void recycleCandidate(Candidate candidate) {
        if (candidate == null) return;
        recycle(candidate.actionNode);
        recycle(candidate.semanticNode);
    }

    private static void recycle(AccessibilityNodeInfo node) {
        try {
            if (node != null) node.recycle();
        } catch (Throwable ignored) {
        }
    }
}
