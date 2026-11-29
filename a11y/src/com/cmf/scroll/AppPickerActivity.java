package com.cmf.scroll;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// Searchable list of launchable apps. Camera packages are added as camera rows.
public class AppPickerActivity extends Activity {
    private static final String TAG = "CMFScrollUI";
    private static final int INK      = 0xFF08080A;
    private static final int HAIRLINE = 0xFF303036;
    private static final int BONE     = 0xFFF5F3EC;
    private static final int MUTED    = 0xFF9696A0;

    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static class AppInfo {
        final String pkg;
        final String label;
        final boolean camera;
        AppInfo(String pkg, String label, boolean camera) {
            this.pkg = pkg;
            this.label = label;
            this.camera = camera;
        }
    }

    private ScopeConfig config;
    private List<AppInfo> all;
    private List<AppInfo> shown;
    private ListView listView;
    private Typeface mono;
    private String query = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new ScopeConfig(this); // single small config read at startup; see report
        mono = Typeface.create("monospace", Typeface.NORMAL);
        all = new ArrayList<AppInfo>(); // filled on the background thread

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);
        root.setPadding(48, 72, 48, 48);

        TextView header = new TextView(this);
        header.setText("ADD APP");
        header.setTextSize(20f);
        header.setTextColor(BONE);
        header.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        root.addView(header);

        EditText search = new EditText(this);
        search.setHint("search apps");
        search.setSingleLine();
        search.setTextSize(18f);
        search.setTextColor(BONE);
        search.setBackgroundColor(0x00000000); // transparent
        search.setPadding(0, 36, 0, 18);
        search.setLayoutParams(new LinearLayout.LayoutParams(MP, WC));
        root.addView(search);

        View hr = new View(this);
        hr.setBackgroundColor(HAIRLINE);
        hr.setLayoutParams(new LinearLayout.LayoutParams(MP, 2));
        root.addView(hr);

        listView = new ListView(this);
        listView.setBackgroundColor(INK);
        listView.setLayoutParams(new LinearLayout.LayoutParams(MP, 0, 1f));
        root.addView(listView);

        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView parent, View view, int position, long id) {
                if (shown == null || position < 0 || position >= shown.size()) return;
                AppInfo info = shown.get(position);
                if (!config.addApp(info.pkg, info.label, info.camera)) {
                    Log.e(TAG, "add app failed to save pkg=" + info.pkg);
                }
                finish();
            }
        });

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString();
                applyFilter(query);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        applyFilter("");
        setContentView(root);

        // PackageManager enumeration (one call per package) is heavy: run it off the UI
        // thread and post the finished list back.
        new Thread(new Runnable() {
            @Override public void run() {
                final List<AppInfo> result = loadApps();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        all = result;
                        applyFilter(query);
                    }
                });
            }
        }, "cmf-app-scan").start();
    }

    private void applyFilter(String query) {
        final String needle = query.trim().toLowerCase();
        shown = new ArrayList<AppInfo>();
        for (AppInfo a : all) {
            if (needle.length() == 0
                    || a.label.toLowerCase().contains(needle)
                    || a.pkg.toLowerCase().contains(needle)) {
                shown.add(a);
            }
        }
        listView.setAdapter(new AppAdapter(this, shown));
    }

    private List<AppInfo> loadApps() {
        List<AppInfo> out = new ArrayList<AppInfo>();
        Set<String> existing = new HashSet<String>(config.packages());
        existing.add("com.cmf.scroll");
        try {
            PackageManager pm = getPackageManager();
            if (pm == null) return out;
            List<PackageInfo> pkgs = pm.getInstalledPackages(0);
            if (pkgs == null) return out;
            for (PackageInfo pi : pkgs) {
                if (pi == null || pi.packageName == null) continue;
                String pkg = pi.packageName;
                if (existing.contains(pkg)) continue;
                if (pm.getLaunchIntentForPackage(pkg) == null) continue; // not launchable
                String label = pkg;
                try {
                    ApplicationInfo ai = pi.applicationInfo;
                    CharSequence l = ai == null ? null : pm.getApplicationLabel(ai);
                    if (l != null && l.toString().trim().length() > 0) label = l.toString();
                } catch (Throwable ignored) {}
                out.add(new AppInfo(pkg, label, isCamera(pm, pkg)));
            }
        } catch (Throwable t) {
            Log.d(TAG, "loadApps error " + t);
        }
        Collections.sort(out, new Comparator<AppInfo>() {
            @Override public int compare(AppInfo a, AppInfo b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        return out;
    }

    private boolean isCamera(PackageManager pm, String pkg) {
        try {
            Intent still = new Intent("android.media.action.STILL_IMAGE_CAMERA").setPackage(pkg);
            if (pm.resolveActivity(still, 0) != null) return true;
            Intent capture = new Intent("android.media.action.IMAGE_CAPTURE").setPackage(pkg);
            return pm.resolveActivity(capture, 0) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private class AppAdapter extends ArrayAdapter<AppInfo> {
        private final Context ctx;
        AppAdapter(Context c, List<AppInfo> items) {
            super(c, 0, items);
            ctx = c;
        }
        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            AppInfo info = getItem(position);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor(INK);
            row.setPadding(0, 22, 0, 22);

            TextView label = new TextView(ctx);
            label.setText(info.label);
            label.setTextSize(18f);
            label.setTextColor(BONE);
            label.setLayoutParams(new LinearLayout.LayoutParams(MP, WC));
            row.addView(label);

            TextView pkgtv = new TextView(ctx);
            pkgtv.setText(info.pkg + (info.camera ? "   \u00b7 camera" : ""));
            pkgtv.setTextSize(10f);
            pkgtv.setTextColor(MUTED);
            pkgtv.setTypeface(mono);
            pkgtv.setPadding(0, 4, 0, 0);
            pkgtv.setLayoutParams(new LinearLayout.LayoutParams(MP, WC));
            row.addView(pkgtv);
            return row;
        }
    }
}
