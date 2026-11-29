package com.cmf.scroll;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final String TAG = "CMFScrollUI";
    private PowerButtonView power;
    private ScopeConfig config;
    private volatile boolean busy = false;
    private volatile int generation = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new ScopeConfig(this); // seeds scope.json on first run
        power = new PowerButtonView(this, new PowerButtonView.Listener() {
            @Override public void onToggle(boolean on) {
                if (!busy) applyState(on);
            }
            @Override public void onOpenApps() { openApps(); }
            @Override public void onMediaOutput() { fireMediaOutput(); }
        });
        setContentView(power);
        power.setAppCount(config.appCount());
        power.setAnyApp(config.anyApp());
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        config.reload();
        power.setAppCount(config.appCount());
        power.setAnyApp(config.anyApp());
        refreshStatus();
    }

    private void openApps() {
        try {
            startActivity(new Intent(this, AppsActivity.class));
            Log.d(TAG, "open apps");
        } catch (Throwable t) {
            Log.d(TAG, "open apps error " + t);
        }
    }

    private void fireMediaOutput() {
        Intent i = new Intent("com.android.systemui.action.OPEN_MEDIA_OUTPUT");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            PackageManager pm = getPackageManager();
            ResolveInfo ri = pm == null ? null : pm.resolveActivity(i, 0);
            Log.d(TAG, "media output resolves=" + (ri != null));
            startActivity(i);
            Log.d(TAG, "media output launched");
        } catch (Throwable t) {
            Log.d(TAG, "media output unavailable " + t);
        }
    }

    private File flagFile() {
        return new File(getFilesDir(), "enabled");
    }

    private boolean readDesired() {
        FileInputStream in = null;
        try {
            File f = flagFile();
            if (!f.exists()) return false;
            in = new FileInputStream(f);
            return in.read() == '1';
        } catch (Throwable t) {
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
    }

    private void writeDesired(boolean on) {
        FileOutputStream out = null;
        File tmp = new File(getFilesDir(), "enabled.tmp");
        try {
            out = new FileOutputStream(tmp);
            out.write(on ? '1' : '0');
            out.flush();
            out.close();
            out = null;
            tmp.renameTo(flagFile());
        } catch (Throwable ignored) {
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }
    }

    private boolean readProp() {
        return "1".equals(readStringProp("cmf.scroll.enabled"));
    }

    private String readStringProp(String key) {
        Process p = null;
        BufferedReader r = null;
        try {
            p = new ProcessBuilder("/system/bin/getprop", key)
                    .redirectErrorStream(true).start();
            r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line = r.readLine();
            boolean finished = p.waitFor(5, TimeUnit.SECONDS);
            if (!finished || line == null) return "";
            return line.trim();
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            closeProcess(p);
        }
    }

    private static void closeProcess(Process p) {
        if (p == null) return;
        try { p.getInputStream().close(); } catch (Throwable ignored) {}
        try { p.getErrorStream().close(); } catch (Throwable ignored) {}
        try { p.getOutputStream().close(); } catch (Throwable ignored) {}
        p.destroy();
    }

    private void refreshStatus() {
        final int gen = generation;
        final boolean desired = readDesired();
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean prop = readProp();
                final String buds = readStringProp("cmf.dial.buds");
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (gen != generation) return;
                        power.setAppCount(config.appCount());
                        power.setAnyApp(config.anyApp());
                        power.setBudsState(buds);
                        if (busy) return;
                        power.setOn(desired);
                        if (desired && !prop) {
                            power.setSubtitle("ENABLE ACCESSIBILITY SERVICE");
                        } else if (!desired && prop) {
                            power.setSubtitle("DAEMON STOPPING");
                        } else {
                            power.setSubtitle("");
                        }
                    }
                });
            }
        }).start();
    }

    private void applyState(final boolean on) {
        generation++;
        busy = true;
        writeDesired(on);
        power.setOn(on);
        power.setSubtitle("");
        new Thread(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 8; i++) {
                    try { Thread.sleep(300); } catch (InterruptedException e) { break; }
                    if (readProp() == on) break;
                }
                final boolean prop = readProp();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        busy = false;
                        power.setOn(on);
                        if (prop == on) {
                            power.setSubtitle("");
                        } else {
                            power.setSubtitle(on
                                ? "ENABLE ACCESSIBILITY SERVICE"
                                : "WAITING FOR DAEMON");
                        }
                    }
                });
            }
        }).start();
    }
}
