package com.cmf.scroll;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

// Apps screen: one row per scoped app, four assignable controls, remove + add.
public class AppsActivity extends Activity {
    private static final String TAG = "CMFScrollUI";
    private static final int INK      = 0xFF08080A;
    private static final int HAIRLINE = 0xFF303036;
    private static final int BONE     = 0xFFF5F3EC;
    private static final int DIM      = 0xFFB8B8C2;
    private static final int MUTED    = 0xFF9696A0;
    private static final int ORANGE   = 0xFFFF5A00;

    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;

    private ScopeConfig config;
    private LinearLayout list;
    private TextView anyAppState;
    private Typeface condensed;
    private Typeface mono;
    private String expandedPkg;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new ScopeConfig(this);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        mono = Typeface.create("monospace", Typeface.NORMAL);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(INK);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);
        root.setPadding(48, 72, 48, 72);

        TextView title = new TextView(this);
        title.setText("APPS");
        title.setTextSize(34f);
        title.setTextColor(BONE);
        title.setTypeface(condensed);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("com.cmf.scroll");
        sub.setTextSize(11f);
        sub.setTextColor(MUTED);
        sub.setTypeface(mono);
        sub.setPadding(0, 8, 0, 0);
        root.addView(sub);

        root.addView(hairline(2, 24, 24));

        root.addView(anyAppRow());

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, WC);
        list.setLayoutParams(lp);
        root.addView(list);

        TextView add = new TextView(this);
        add.setText("+ ADD APP");
        add.setTextSize(16f);
        add.setTextColor(ORANGE);
        add.setTypeface(mono);
        add.setPadding(0, 44, 0, 32);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(AppsActivity.this, AppPickerActivity.class));
            }
        });
        root.addView(add);

        scroll.addView(root);
        setContentView(scroll);
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        config.reload();
        rebuild();
    }

    private void rebuild() {
        list.removeAllViews();
        updateAnyAppState();
        List<String> pkgs = config.packages();
        if (pkgs.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("NO APPS");
            empty.setTextSize(20f);
            empty.setTextColor(DIM);
            empty.setTypeface(condensed);
            empty.setPadding(0, 8, 0, 8);
            list.addView(empty);
            return;
        }
        for (String pkg : pkgs) {
            list.addView(appSection(pkg));
        }
    }

    private View appSection(final String pkg) {
        final String label = config.label(pkg);
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MP, WC);
        slp.setMargins(0, 0, 0, 36);
        section.setLayoutParams(slp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(0, 8, 0, 8);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(22f);
        name.setTextColor(BONE);
        name.setTypeface(condensed);
        head.addView(name);

        TextView pkgtv = new TextView(this);
        pkgtv.setText(pkg);
        pkgtv.setTextSize(10f);
        pkgtv.setTextColor(MUTED);
        pkgtv.setTypeface(mono);
        pkgtv.setPadding(0, 2, 0, 4);
        head.addView(pkgtv);

        TextView summary = new TextView(this);
        summary.setText("ROT " + config.action(pkg, ScopeConfig.FIELDS[0]) + "/"
                + config.action(pkg, ScopeConfig.FIELDS[1]) + " \u00b7 PRESS "
                + config.action(pkg, ScopeConfig.FIELDS[2]) + " \u00b7 DBL "
                + config.action(pkg, ScopeConfig.FIELDS[3]));
        summary.setTextSize(11f);
        summary.setTextColor(DIM);
        summary.setTypeface(mono);
        head.addView(summary);
        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                expandedPkg = pkg.equals(expandedPkg) ? null : pkg;
                rebuild();
            }
        });
        section.addView(head);

        if (pkg.equals(expandedPkg)) {
            String[] labels = { "ROTATE RIGHT", "ROTATE LEFT", "PRESS", "DOUBLE" };
            boolean cam = config.camera(pkg);
            for (int i = 0; i < ScopeConfig.FIELDS.length; i++) {
                section.addView(controlRow(pkg, labels[i], ScopeConfig.FIELDS[i], cam));
            }
            if (cam) section.addView(learnControls(pkg));

            TextView remove = new TextView(this);
            remove.setText("REMOVE");
            remove.setTextSize(11f);
            remove.setTextColor(MUTED);
            remove.setTypeface(mono);
            remove.setPadding(0, 10, 0, 8);
            remove.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmRemove(pkg, label); }
            });
            section.addView(remove);
        }

        section.addView(hairline(1, 20, 0));
        return section;
    }

    private View anyAppRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, 0, 0, 28);

        LinearLayout heading = new LinearLayout(this);
        heading.setOrientation(LinearLayout.HORIZONTAL);

        TextView label = new TextView(this);
        label.setText("ALL APPS");
        label.setTextSize(12f);
        label.setTextColor(BONE);
        label.setTypeface(mono);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, WC, 1f));
        heading.addView(label);

        anyAppState = new TextView(this);
        anyAppState.setTextSize(12f);
        anyAppState.setTypeface(mono);
        heading.addView(anyAppState);
        row.addView(heading);

        TextView detail = new TextView(this);
        detail.setText("every app except system screens");
        detail.setTextSize(10f);
        detail.setTextColor(MUTED);
        detail.setTypeface(mono);
        detail.setPadding(0, 4, 0, 0);
        row.addView(detail);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = config.setAnyApp(!config.anyApp());
                if (!ok) {
                    Log.e(TAG, "save failed for anyApp, reverting to stored value");
                    config.reload();
                }
                updateAnyAppState();
            }
        });
        updateAnyAppState();
        return row;
    }

    private void updateAnyAppState() {
        boolean enabled = config.anyApp();
        anyAppState.setText(enabled ? "ON" : "OFF");
        anyAppState.setTextColor(enabled ? ORANGE : DIM);
    }

    private View learnControls(final String pkg) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MP, WC);
        rlp.setMargins(0, 6, 0, 8);
        row.setLayoutParams(rlp);
        row.addView(learnButton(pkg, "shutter", "LEARN SHUTTER"));
        row.addView(learnButton(pkg, "flip", "LEARN FLIP"));
        return row;
    }

    private View learnButton(final String pkg, final String role, String title) {
        TextView button = new TextView(this);
        button.setText(title + "  [" + (config.learned(pkg, role) ? "LEARNED" : "AUTO") + "]");
        button.setTextSize(9f);
        button.setTextColor(config.learned(pkg, role) ? ORANGE : DIM);
        button.setTypeface(mono);
        button.setBackgroundColor(HAIRLINE);
        button.setPadding(8, 14, 8, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WC, 1f);
        lp.setMargins(0, 0, 8, 0);
        button.setLayoutParams(lp);
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent learn = new Intent("com.cmf.scroll.LEARN");
                learn.setPackage("com.cmf.scroll");
                learn.putExtra("pkg", pkg);
                learn.putExtra("role", role);
                sendBroadcast(learn);
                Log.d(TAG, "learn request pkg=" + pkg + " role=" + role);
            }
        });
        return button;
    }

    private View controlRow(final String pkg, final String title,
                            final String field, final boolean cam) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MP, WC);
        rlp.setMargins(0, 0, 0, 14);
        row.setLayoutParams(rlp);
        row.setPadding(0, 12, 0, 12);

        TextView key = new TextView(this);
        key.setText(title);
        key.setTextSize(11f);
        key.setTextColor(MUTED);
        key.setTypeface(mono);
        key.setLayoutParams(new LinearLayout.LayoutParams(0, WC, 1f));
        row.addView(key);

        final String value = config.action(pkg, field);
        TextView val = new TextView(this);
        val.setText(value);
        val.setTextSize(13f);
        val.setTextColor("none".equals(value) ? DIM : ORANGE);
        val.setTypeface(mono);
        row.addView(val);

        TextView chev = new TextView(this);
        chev.setText("\u203A");
        chev.setTextSize(16f);
        chev.setTextColor(MUTED);
        chev.setTypeface(mono);
        chev.setPadding(24, 0, 0, 0);
        row.addView(chev);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openActionDialog(pkg, title, field, cam); }
        });
        return row;
    }

    private void openActionDialog(final String pkg, String title,
                                  final String field, boolean cam) {
        Intent picker = new Intent(this, ActionPickerActivity.class);
        picker.putExtra("pkg", pkg);
        picker.putExtra("field", field);
        picker.putExtra("title", title);
        picker.putExtra("cam", cam);
        startActivity(picker);
    }

    private void confirmRemove(final String pkg, String label) {
        new AlertDialog.Builder(this)
            .setTitle("REMOVE " + label + "?")
            .setItems(new String[] { "REMOVE", "CANCEL" },
                new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            if (!config.remove(pkg)) {
                                Log.e(TAG, "remove save failed, reverting to stored value");
                                config.reload();
                            } else if (pkg.equals(expandedPkg)) {
                                expandedPkg = null;
                            }
                            rebuild();
                        }
                        d.dismiss();
                    }
                })
            .show();
    }

    private View hairline(int heightPx, int topMargin, int bottomMargin) {
        View v = new View(this);
        v.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, heightPx);
        lp.setMargins(0, topMargin, 0, bottomMargin);
        v.setLayoutParams(lp);
        return v;
    }
}
