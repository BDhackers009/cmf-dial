package com.cmf.scroll;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Single synchronized writer for the compatible service_active heartbeat channel.
 * Root camera-key fallback is deferred; this writer emits heartbeat/handoff data only.
 */
public final class DaemonLink {
    private static final String TAG = "CMFScroll";
    private static final int MAX_STATE_BYTES = 512;

    private final File file;
    private boolean closed;
    private boolean active;
    private long heartbeatEpochMs;
    private String focusPackage = "-";
    private long focusElapsedMs;

    public DaemonLink(Context context) {
        file = new File(context.getFilesDir(), "service_active");
    }

    /** Refreshes only the heartbeat; the last focus timestamp remains unchanged. */
    public synchronized void heartbeat(long epochMs) {
        if (closed || epochMs <= 0) return;
        active = true;
        heartbeatEpochMs = epochMs;
        writeActiveState();
    }

    /** Publishes a foreground change using the elapsed-realtime clock domain. */
    public synchronized void publishFocus(String packageName, long elapsedMs) {
        if (closed || !GestureQueue.validPackage(packageName) || elapsedMs < 0) return;
        if (!packageName.equals(focusPackage)) {
            focusPackage = packageName;
            focusElapsedMs = elapsedMs;
        }
        writeActiveState();
    }

    /** Prevents any late heartbeat from winning while service shutdown joins workers. */
    public synchronized void seal() {
        closed = true;
    }

    /** Writes the final inactive record after the caller has stopped/joined its poller. */
    public synchronized void close() {
        closed = true;
        active = false;
        writeBytes("0 0");
    }

    private void writeActiveState() {
        if (!active) return;
        String line = "1 " + heartbeatEpochMs + " " + focusPackage + " "
                + focusElapsedMs + "\n";
        writeBytes(line);
    }

    private void writeBytes(String value) {
        FileOutputStream out = null;
        try {
            byte[] data = value.getBytes("US-ASCII");
            if (data.length > MAX_STATE_BYTES) {
                Log.d(TAG, "daemon link write rejected: state exceeds byte budget");
                return;
            }
            out = new FileOutputStream(file);
            out.write(data);
            out.flush();
        } catch (Throwable t) {
            Log.d(TAG, "daemon link write failed " + t);
        } finally {
            closeQuietly(out);
        }
    }

    private static void closeQuietly(java.io.Closeable value) {
        try { if (value != null) value.close(); } catch (Throwable ignored) {}
    }
}
