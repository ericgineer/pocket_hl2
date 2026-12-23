package app.pockethl2.ui;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

/** Minimal drawing and touch toolkit. Every widget is drawn and registered for touch in one call. */
class Kit {
    static final int BG = 0xFF0B0E10, PANEL = 0xFF141A1E, RAISED = 0xFF212A30, LINE = 0xFF33404A, TEXT = 0xFFECE9E1, DIM = 0xFF9AA6AD,
            AMBER = 0xFFFFB454, RED = 0xFFE8503F, GREEN = 0xFF74C691, INK = 0xFF17120A;

    interface Drag { void at(float x, float y, int phase); } // phase 0 down, 1 move, 2 up, 3 cancel
    static final class Hit { final RectF r = new RectF(); Runnable tap; Drag drag; boolean clipToSheet; String label; }

    Canvas c;
    float d = 1;
    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path path = new Path();
    final java.util.ArrayList<Hit> hits = new java.util.ArrayList<>();
    String pressed;
    boolean inSheet;
    final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL), medium = Typeface.create("sans-serif-medium", Typeface.NORMAL), light = Typeface.create("sans-serif-light", Typeface.NORMAL);

    float dp(float v) { return v * d; }

    void rect(float l, float t, float r, float b, float rad, int col) {
        p.setStyle(Paint.Style.FILL); p.setColor(col); p.setShader(null);
        if (rad <= 0) c.drawRect(l, t, r, b, p); else c.drawRoundRect(new RectF(l, t, r, b), rad, rad, p);
    }
    void frame(float l, float t, float r, float b, float rad, float w, int col) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(col); p.setShader(null);
        c.drawRoundRect(new RectF(l, t, r, b), rad, rad, p); p.setStyle(Paint.Style.FILL);
    }
    void line(float x0, float y0, float x1, float y1, float w, int col) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(col); c.drawLine(x0, y0, x1, y1, p); p.setStyle(Paint.Style.FILL); }

    float width(String s, float size, Typeface tf) { p.setTypeface(tf); p.setTextSize(size); return p.measureText(s); }
    /** align: 0 left, 1 centre, 2 right. y is the vertical centre of the capitals. */
    void text(String s, float x, float y, float size, int col, int align, Typeface tf) {
        p.setTypeface(tf); p.setTextSize(size); p.setColor(col); p.setStyle(Paint.Style.FILL); p.setShader(null);
        float w = align == 0 ? 0 : p.measureText(s);
        c.drawText(s, x - (align == 1 ? w / 2 : align == 2 ? w : 0), y + size * 0.36f, p);
    }
    /** Shrinks text to fit. */
    void fit(String s, float x, float y, float size, float max, int col, int align, Typeface tf) {
        float w = width(s, size, tf);
        if (w > max) size *= max / w;
        text(s, x, y, size, col, align, tf);
    }
    /** Word-wrapped paragraph; returns the y below it. */
    float para(String s, float x, float y, float size, float max, int col) {
        p.setTypeface(regular); p.setTextSize(size);
        StringBuilder ln = new StringBuilder(); float lh = size * 1.42f;
        for (String w : s.split(" ")) {
            String t = ln.length() == 0 ? w : ln + " " + w;
            if (p.measureText(t) > max && ln.length() > 0) { text(ln.toString(), x, y + lh / 2, size, col, 0, regular); y += lh; ln.setLength(0); ln.append(w); p.setTypeface(regular); p.setTextSize(size); }
            else { ln.setLength(0); ln.append(t); }
        }
        if (ln.length() > 0) { text(ln.toString(), x, y + lh / 2, size, col, 0, regular); y += lh; }
        return y;
    }

    Hit hit(float l, float t, float r, float b, String label, Runnable tap, Drag drag) {
        Hit h = new Hit(); h.r.set(l, t, r, b); h.label = label; h.tap = tap; h.drag = drag; h.clipToSheet = inSheet; hits.add(h); return h;
    }

    void button(float l, float t, float r, float b, String s, boolean on, Runnable tap) { button(l, t, r, b, s, null, on, tap); }
    void button(float l, float t, float r, float b, String s, String sub, boolean on, Runnable tap) {
        String key = s + "@" + (int) l + "," + (int) (t - (inSheet ? sheetScroll : 0));
        boolean dn = key.equals(pressed);
        rect(l, t, r, b, dp(9), on ? AMBER : dn ? LINE : RAISED);
        int col = on ? INK : TEXT; float cx = (l + r) / 2, cy = (t + b) / 2, m = r - l - dp(10);
        if (sub == null) fit(s, cx, cy, dp(15), m, col, 1, medium);
        else { fit(s, cx, cy + dp(6), dp(16), m, col, 1, medium); fit(sub, cx, cy - dp(12), dp(11.5f), m, on ? 0xFF5A3C0C : DIM, 1, regular); }
        hit(l, t, r, b, key, tap, null);
    }
    float sheetScroll;

    /** Labelled slider. Returns the y below it. */
    float slider(float l, float y, float r, String name, String val, double frac, java.util.function.DoubleConsumer set) {
        text(name, l, y + dp(11), dp(14), TEXT, 0, regular);
        text(val, r, y + dp(11), dp(14), AMBER, 2, medium);
        track(l, y + dp(20), r, y + dp(56), name, frac, set);
        return y + dp(62);
    }
    void track(float l, float t, float r, float b, String key, double frac, java.util.function.DoubleConsumer set) {
        float cy = (t + b) / 2, k = dp(11), a = l + k, w = r - l - 2 * k;
        float x = a + (float) Math.max(0, Math.min(1, frac)) * w;
        rect(l, cy - dp(2.5f), r, cy + dp(2.5f), dp(2.5f), LINE);
        rect(l, cy - dp(2.5f), x, cy + dp(2.5f), dp(2.5f), AMBER);
        p.setColor(TEXT); c.drawCircle(x, cy, k, p);
        hit(l - dp(6), t, r + dp(6), b, "s:" + key, null, (px, py, ph) -> { if (ph < 3) set.accept(Math.max(0, Math.min(1, (px - a) / w))); });
    }

    /** Row of mutually exclusive choices. Returns the y below it. */
    float choice(float l, float y, float r, String name, String[] opts, int sel, java.util.function.IntConsumer set) {
        if (name != null) { text(name, l, y + dp(11), dp(14), TEXT, 0, regular); y += dp(24); }
        float g = dp(6), w = (r - l - g * (opts.length - 1)) / opts.length;
        for (int i = 0; i < opts.length; i++) { int k = i; float x = l + i * (w + g); button(x, y, x + w, y + dp(44), opts[i], i == sel, () -> set.accept(k)); }
        return y + dp(56);
    }

    float toggle(float l, float y, float r, String name, String note, boolean on, Runnable flip) {
        float w = r - l - dp(66), y0 = y;
        text(name, l, y + dp(15), dp(15), TEXT, 0, regular);
        float e = note == null ? y + dp(30) : para(note, l, y + dp(27), dp(12.5f), w, DIM);
        float h = Math.max(e + dp(8), y0 + dp(44)), cy = y0 + dp(17);
        rect(r - dp(50), cy - dp(14), r, cy + dp(14), dp(14), on ? AMBER : LINE);
        p.setColor(on ? INK : TEXT); c.drawCircle(on ? r - dp(15) : r - dp(35), cy, dp(10), p);
        hit(l, y0, r, h, "t:" + name, flip, null);
        return h + dp(6);
    }

    float heading(float l, float y, String s) { text(s, l, y + dp(12), dp(13), AMBER, 0, medium); return y + dp(30); }
}
