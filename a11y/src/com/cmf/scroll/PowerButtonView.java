package com.cmf.scroll;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

public class PowerButtonView extends View {
    public interface Listener {
        void onToggle(boolean on);
        void onOpenApps();
        void onMediaOutput();
    }

    private static final int INK      = 0xFF08080A;
    private static final int PANEL    = 0xFF0E0E11;
    private static final int SLOT     = 0xFF060608;
    private static final int HAIRLINE = 0xFF303036;
    private static final int BONE     = 0xFFF5F3EC;
    private static final int DIM      = 0xFFB8B8C2;
    private static final int MUTED    = 0xFF9696A0;
    private static final int ORANGE   = 0xFFFF5A00;

    private boolean on = false;
    private boolean anyApp = false;
    private boolean pressed = false;
    private String subtitle = "";
    private int appCount = 0;
    private String budsState = "";
    private final Listener listener;

    private float knob = 0f;
    private float animFrom = 1f;
    private float animTo = 1f;
    private long animStart = 0;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mono = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint metal = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint led = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float tx, ty, tw, th, paddleH;
    private float switchLeft, switchTop, switchRight, switchBottom;

    public PowerButtonView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setFocusable(true);

        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.5f);

        mono.setTypeface(Typeface.create("monospace", Typeface.NORMAL));
        mono.setLetterSpacing(0.06f);

        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        text.setLetterSpacing(-0.025f);
        updateDescription();
    }

    public void setOn(boolean value) {
        if (value == on) { return; }
        on = value;
        animFrom = knob;
        animTo = value ? 0f : 1f;
        animStart = System.currentTimeMillis();
        updateDescription();
        invalidate();
    }

    public boolean isOn() { return on; }
    public void setSubtitle(String v) { subtitle = v == null ? "" : v; invalidate(); }

    public void setAnyApp(boolean value) {
        if (anyApp == value) return;
        anyApp = value;
        updateDescription();
        invalidate();
    }

    public void setAppCount(int n) {
        appCount = n;
        updateDescription();
        invalidate();
    }

    public void setBudsState(String v) {
        budsState = v == null ? "" : v;
        updateDescription();
        invalidate();
    }

    private String dialText() {
        if (budsState.length() == 0) return "";
        if ("1".equals(budsState)) return "DIAL   ›   BUDS CONNECTED";
        if ("0".equals(budsState)) return "DIAL   ›   BUDS OFFLINE";
        return "DIAL  " + budsState;
    }

    // Expose the panel's text to uiautomator / accessibility (drawn rows are otherwise invisible).
    private void updateDescription() {
        StringBuilder sb = new StringBuilder();
        sb.append("CMF Dial panel, ");
        sb.append(on ? "on" : "off").append(". ");
        sb.append("SCOPE \u203A ");
        if (anyApp) sb.append("ALL APPS");
        else sb.append(appCount).append(appCount == 1 ? " APP" : " APPS");
        sb.append(". ");
        sb.append("MEDIA OUTPUT \u203A. ");
        String dial = dialText();
        if (dial.length() > 0) sb.append(dial).append(". ");
        sb.append("Bindings are per app, configured in Apps.");
        setContentDescription(sb.toString());
    }

    private static float easeOut(float p) {
        float q = 1f - p;
        return 1f - q * q * q;
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float scale = Math.max(0.75f, Math.min(1.8f, Math.min(w, h) / 1080f));
        long now = System.currentTimeMillis();

        c.drawColor(INK);
        fill.setColor(PANEL);
        c.drawRect(0, 0, w, h, fill);

        // structural rule
        line.setColor(0xFF202025);
        line.setStrokeWidth(1.5f);
        c.drawLine(w * 0.62f, h * 0.15f, w * 0.62f, h * 0.90f, line);

        // crop ticks
        line.setColor(HAIRLINE);
        line.setStrokeWidth(2.5f);
        float m = 46f;
        c.drawLine(m, h * 0.075f, m + 38, h * 0.075f, line);
        c.drawLine(m, h * 0.075f, m, h * 0.075f + 38, line);
        c.drawLine(w - m, h * 0.075f, w - m - 38, h * 0.075f, line);
        c.drawLine(w - m, h * 0.075f, w - m, h * 0.075f + 38, line);

        // brand mark
        fill.setColor(BONE);
        c.drawRoundRect(new RectF(64, 96, 78, 134), 6, 6, fill);
        fill.setColor(ORANGE);
        c.drawRect(67, 102, 75, 120, fill);

        // header
        text.setColor(BONE);
        text.setTextSize(46f * scale);
        c.drawText("CMF", 96, 132, text);
        float moduleX = Math.max(216f, 96f + text.measureText("CMF") + 20f);
        mono.setColor(DIM);
        mono.setTextSize(30f * scale);
        c.drawText("DIAL MODULE", moduleX, 130, mono);

        mono.setTextSize(26f * scale);
        mono.setColor(MUTED);
        Paint.Align old = mono.getTextAlign();
        mono.setTextAlign(Paint.Align.RIGHT);
        c.drawText("BUILD 1.0", w - 64, 128, mono);
        mono.setTextAlign(old);

        line.setColor(HAIRLINE);
        line.setStrokeWidth(2f);
        c.drawLine(64, 172, w - 64, 172, line);

        // switch geometry
        tw = w * 0.16f;
        tx = w * 0.71f;
        ty = h * 0.235f;
        th = h * 0.345f;
        paddleH = th * 0.40f;
        switchLeft = tx - 46;
        switchRight = tx + tw + 46;
        switchTop = ty - 80;
        switchBottom = ty + th + 46;

        if (now < animStart + 280) {
            float p = (now - animStart) / 280f;
            knob = animFrom + (animTo - animFrom) * easeOut(p);
            postInvalidateDelayed(16);
        } else {
            knob = animTo;
        }

        // display type
        boolean lit = on;
        text.setColor(lit ? BONE : 0xFF787880);
        text.setTextSize(Math.min(w * 0.285f, h * 0.20f) * scale);
        c.drawText(lit ? "ON" : "OFF", 64, h * 0.365f, text);

        mono.setColor(lit ? ORANGE : MUTED);
        mono.setTextSize(36f * scale);
        mono.setLetterSpacing(0.04f);
        c.drawText(lit ? "CASE BUTTON LINK ACTIVE" : "CASE BUTTON LINK IDLE", 70, h * 0.410f, mono);

        mono.setColor(DIM);
        mono.setTextSize(34f * scale);
        mono.setLetterSpacing(0.02f);
        c.drawText("SCOPE   ›   " + (anyApp ? "ALL APPS"
                        : appCount + (appCount == 1 ? " APP" : " APPS")),
                70, h * 0.478f, mono);
        String dialLine = dialText();
        if (dialLine.length() > 0) {
            c.drawText(dialLine, 70, h * 0.516f, mono);
        }

        if (subtitle.length() > 0) {
            mono.setColor(ORANGE);
            mono.setTextSize(30f * scale);
            float maxW = w * 0.60f - 70f;
            float need = mono.measureText(subtitle);
            if (need > maxW && maxW > 0f) {
                mono.setTextSize(Math.max(20f * scale, 30f * scale * maxW / need));
            }
            c.drawText(subtitle, 70, h * 0.612f, mono);
        }

        // track
        RectF track = new RectF(tx, ty, tx + tw, ty + th);
        fill.setColor(PANEL);
        c.drawRoundRect(track, 38, 38, fill);
        line.setColor(HAIRLINE);
        line.setStrokeWidth(2.5f);
        c.drawRoundRect(track, 38, 38, line);

        RectF slot = new RectF(tx + 13, ty + 13, tx + tw - 13, ty + th - 13);
        fill.setColor(SLOT);
        c.drawRoundRect(slot, 26, 26, fill);

        // LED
        float ledX = tx + tw / 2f;
        float ledY = ty - 40;
        if (lit) {
            led.setShader(new RadialGradient(ledX, ledY, 54f,
                    new int[]{Color.argb(95, 255, 90, 0), Color.argb(0, 255, 90, 0)},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(ledX, ledY, 54f, led);
        }
        led.setShader(null);
        led.setColor(lit ? ORANGE : 0xFF2A1510);
        c.drawCircle(ledX, ledY, 9f, led);

        mono.setColor(DIM);
        mono.setTextSize(28f * scale);
        mono.setLetterSpacing(0f);
        mono.setTextAlign(Paint.Align.CENTER);
        c.drawText("I", ledX, ty + 48, mono);
        c.drawText("O", ledX, ty + th - 24, mono);
        mono.setTextAlign(old);

        // paddle
        float padTop = ty + 22 + knob * (th - paddleH - 44) + (pressed ? 3 : 0);
        float padLeft = tx + 17;
        float padRight = tx + tw - 17;
        RectF paddle = new RectF(padLeft, padTop, padRight, padTop + paddleH);

        metal.setShader(new LinearGradient(0, padTop, 0, padTop + paddleH,
                new int[]{0xFF4E4E55, 0xFF2B2B31, 0xFF1A1A1E},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(paddle, 20, 20, metal);
        metal.setShader(null);

        line.setColor(pressed ? 0xFF8A8A92 : 0xFF5E5E66);
        line.setStrokeWidth(3f);
        c.drawRoundRect(paddle, 20, 20, line);

        line.setColor(0xFF777780);
        line.setStrokeWidth(2f);
        c.drawLine(padLeft + 18, padTop + 3, padRight - 18, padTop + 3, line);

        line.setColor(0xFF141417);
        line.setStrokeWidth(4f);
        for (int i = 1; i <= 6; i++) {
            float y = padTop + 22 + i * (paddleH - 50) / 7f;
            c.drawLine(padLeft + 20, y, padRight - 20, y, line);
        }

        fill.setColor(lit ? ORANGE : 0xFF2E2E34);
        c.drawRect(padLeft + 18, padTop + 14, padLeft + 26, padTop + 52, fill);

        // data rule + row
        line.setColor(HAIRLINE);
        line.setStrokeWidth(2f);
        c.drawLine(64, h * 0.650f, w - 64, h * 0.650f, line);

        drawDatum(c, 64, "MEDIA KEYS", lit ? "ISOLATED" : "PASSTHROUGH", lit, scale);
        drawDatum(c, w * 0.42f, "GESTURE LINK", "READY", false, scale);
        drawDatum(c, w * 0.75f, "PROFILE", "B187", false, scale);

        // barcode
        line.setColor(0xFF5C5C64);
        line.setStrokeWidth(3f);
        float bx = 64;
        for (int i = 0; i < 24; i++) {
            float bh = 18 + ((i * 7) % 30);
            c.drawLine(bx, h * 0.800f, bx, h * 0.800f + bh, line);
            bx += (i % 3 == 0) ? 10f : 6f;
        }
        mono.setColor(MUTED);
        mono.setTextSize(26f * scale);
        mono.setTextAlign(Paint.Align.LEFT);
        mono.setLetterSpacing(0.05f);
        c.drawText("SN 2CBE·EEB8·25B0", 64, h * 0.845f, mono);

        // task 2: one entry row between the SN line and the footer (existing drawing untouched)
        mono.setTextSize(28f * scale);
        mono.setColor(DIM);
        mono.setLetterSpacing(0.04f);
        mono.setTextAlign(Paint.Align.LEFT);
        c.drawText("APPS  \u203A   " + appCount, 64, h * 0.892f, mono);
        mono.setTextAlign(Paint.Align.RIGHT);
        c.drawText("MEDIA OUTPUT  \u203A", w - 64, h * 0.892f, mono);
        mono.setTextAlign(old);

        mono.setTextSize(28f * scale);
        mono.setColor(DIM);
        mono.setLetterSpacing(0.04f);
        c.drawText("TAP MODULE TO TOGGLE", 64, h * 0.940f, mono);
        mono.setTextAlign(Paint.Align.RIGHT);
        c.drawText("CMF.DIAL / 2026", w - 64, h * 0.940f, mono);
        mono.setTextAlign(old);
    }

    private void drawDatum(Canvas c, float x, String label, String value, boolean hot,
            float scale) {
        mono.setTextAlign(Paint.Align.LEFT);
        mono.setLetterSpacing(0.06f);
        mono.setTextSize(28f * scale);
        mono.setColor(MUTED);
        c.drawText(label, x, getHeight() * 0.685f, mono);
        mono.setTextSize(36f * scale);
        mono.setLetterSpacing(0.01f);
        mono.setColor(hot ? ORANGE : BONE);
        c.drawText(value, x, getHeight() * 0.740f, mono);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) {
            if (inside(e.getX(), e.getY())) {
                pressed = true;
                invalidate();
            }
            return true;
        }
        if (e.getAction() == MotionEvent.ACTION_UP) {
            boolean was = pressed;
            pressed = false;
            if (was) {
                // existing toggle behaviour, unchanged
                if (inside(e.getX(), e.getY()) && listener != null) {
                    listener.onToggle(!on);
                }
            } else if (inEntryRow(e.getX(), e.getY()) && listener != null) {
                // left half opens Apps, right half fires the media output intent
                if (e.getX() < getWidth() / 2f) listener.onOpenApps();
                else listener.onMediaOutput();
            }
            invalidate();
            return true;
        }
        if (e.getAction() == MotionEvent.ACTION_CANCEL) {
            pressed = false;
            invalidate();
        }
        return true;
    }

    private boolean inside(float x, float y) {
        return x >= switchLeft && x <= switchRight && y >= switchTop && y <= switchBottom;
    }

    private boolean inEntryRow(float x, float y) {
        float h = getHeight();
        return y >= h * 0.868f && y <= h * 0.918f;
    }
}
