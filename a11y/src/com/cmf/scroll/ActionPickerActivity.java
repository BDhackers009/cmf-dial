package com.cmf.scroll;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

// Full-screen action picker styled to match the machined panel used by AppsActivity.
public class ActionPickerActivity extends Activity {
    private static final String TAG = "CMFScrollUI";
    private static final int INK      = 0xFF08080A;
    private static final int HAIRLINE = 0xFF303036;
    private static final int BONE     = 0xFFF5F3EC;
    private static final int MUTED    = 0xFF9696A0;
    private static final int ORANGE   = 0xFFFF5A00;

    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static final String[] SCROLL = { "swipe_up", "swipe_down" };
    private static final String[] TAP = { "tap_center", "double_tap_center" };
    private static final String[] MEDIA = { "play_pause", "next_track", "prev_track" };
    private static final String[] SYSTEM = {
        "back", "home", "recents", "lock_screen", "flashlight", "open_app"
    };
    private static final String[] CAMERA = {
        "shutter", "flip_camera", "zoom_in", "zoom_out"
    };
    private static final String[] ZOOM = { "zoom_in", "zoom_out" };
    private static final String[] NONE = { "none" };

    private static final String[] IDS = {
        "swipe_up", "swipe_down",
        "tap_center", "double_tap_center",
        "play_pause", "next_track", "prev_track",
        "back", "home", "recents", "lock_screen", "flashlight", "open_app",
        "shutter", "flip_camera", "zoom_in", "zoom_out", "none"
    };
    private static final String[] DESCRIPTIONS = {
        "next item / scroll forward",
        "previous item / scroll back",
        "tap the video: play or pause",
        "double tap the video: like",
        "single media key",
        "next track",
        "previous track",
        "navigate back",
        "go home",
        "recent apps",
        "lock the screen",
        "toggle torch",
        "open this app",
        "camera shutter",
        "front / rear camera",
        "camera zoom in",
        "camera zoom out",
        "do nothing"
    };

    private ScopeConfig config;
    private String pkg;
    private String field;
    private String current;
    private String[] allowed;
    private Typeface condensed;
    private Typeface mono;
    private TextView saveFailure;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new ScopeConfig(this);
        Intent intent = getIntent();
        pkg = intent == null ? "" : intent.getStringExtra("pkg");
        field = intent == null ? "" : intent.getStringExtra("field");
        String title = intent == null ? "" : intent.getStringExtra("title");
        boolean cam = intent != null && intent.getBooleanExtra("cam", false);
        if (pkg == null) pkg = "";
        if (field == null) field = "";
        if (title == null) title = field;
        current = config.action(pkg, field);
        allowed = ScopeConfig.actions(cam);
        condensed = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        mono = Typeface.create("monospace", Typeface.NORMAL);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(INK);
        root.setPadding(48, 48, 48, 32);

        TextView heading = new TextView(this);
        heading.setText(title + " \u203a " + config.label(pkg));
        heading.setTextSize(30f);
        heading.setTextColor(BONE);
        heading.setTypeface(condensed);
        root.addView(heading);

        TextView subheading = new TextView(this);
        subheading.setText("CHOOSE AN ACTION");
        subheading.setTextSize(11f);
        subheading.setTextColor(MUTED);
        subheading.setTypeface(mono);
        subheading.setPadding(0, 8, 0, 16);
        root.addView(subheading);

        root.addView(hairline(1));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(INK);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(MP, 0, 1f));
        LinearLayout sections = new LinearLayout(this);
        sections.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sections);
        root.addView(scroll);

        addSection(sections, "SCROLL", SCROLL);
        addSection(sections, "TAP", TAP);
        addSection(sections, "MEDIA", MEDIA);
        addSection(sections, "SYSTEM", cam ? SYSTEM : withZoom(SYSTEM));
        if (cam) addSection(sections, "CAMERA", CAMERA);
        addSection(sections, "NONE", NONE);

        saveFailure = new TextView(this);
        saveFailure.setText("");
        saveFailure.setTextSize(10f);
        saveFailure.setTextColor(ORANGE);
        saveFailure.setTypeface(mono);
        saveFailure.setPadding(0, 12, 0, 0);
        root.addView(saveFailure);

        setContentView(root);
    }

    private String[] withZoom(String[] actions) {
        String[] out = new String[actions.length + ZOOM.length];
        for (int i = 0; i < actions.length; i++) out[i] = actions[i];
        for (int i = 0; i < ZOOM.length; i++) out[actions.length + i] = ZOOM[i];
        return out;
    }

    private void addSection(LinearLayout parent, String title, String[] ids) {
        boolean hasRows = false;
        for (String id : ids) {
            if (isAllowed(id)) {
                hasRows = true;
                break;
            }
        }
        if (!hasRows) return;

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(10f);
        label.setTextColor(MUTED);
        label.setTypeface(mono);
        label.setPadding(0, 20, 0, 4);
        parent.addView(label);

        for (String id : ids) {
            if (isAllowed(id)) parent.addView(actionRow(id));
        }
    }

    private View actionRow(final String id) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        int rowPadding = Math.round(12f * getResources().getDisplayMetrics().density);
        row.setPadding(0, rowPadding, 0, rowPadding);

        TextView name = new TextView(this);
        name.setText(id);
        name.setTextSize(13f);
        name.setTextColor(id.equals(current) ? ORANGE : BONE);
        name.setTypeface(mono);
        row.addView(name);

        TextView description = new TextView(this);
        description.setText(description(id));
        description.setTextSize(10f);
        description.setTextColor(MUTED);
        description.setTypeface(mono);
        description.setPadding(0, 2, 0, 0);
        row.addView(description);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (config.setAction(pkg, field, id)) {
                    finish();
                } else {
                    Log.e(TAG, "save failed for " + field + ", reverting to stored value");
                    config.reload();
                    saveFailure.setText("SAVE FAILED \u2014 TRY AGAIN");
                }
            }
        });

        LinearLayout wrapped = new LinearLayout(this);
        wrapped.setOrientation(LinearLayout.VERTICAL);
        wrapped.addView(row);
        wrapped.addView(hairline(1));
        return wrapped;
    }

    private boolean isAllowed(String id) {
        for (String action : allowed) {
            if (id.equals(action)) return true;
        }
        return false;
    }

    private String description(String id) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) return DESCRIPTIONS[i];
        }
        return "";
    }

    private View hairline(int height) {
        View line = new View(this);
        line.setBackgroundColor(HAIRLINE);
        line.setLayoutParams(new LinearLayout.LayoutParams(MP, height));
        return line;
    }
}
