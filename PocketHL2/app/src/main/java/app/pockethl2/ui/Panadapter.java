package app.pockethl2.ui;

import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import app.pockethl2.core.BandPlan;
import app.pockethl2.core.Engine;
import app.pockethl2.core.Mode;
import app.pockethl2.core.Spectrum;

/** Spectrum trace and scrolling waterfall. */
final class Panadapter {
    static final int ROWS = 360;
    private static final class Row { byte[] v; double center, span; }

    private final Kit k; private final Engine e;
    private final Row[] rows = new Row[ROWS];
    private int head, count;
    private Bitmap bmp; private int[] px; private int bw; private final int[] lut = new int[256];
    private float[] trace, peak; private double trCenter, trSpan; private boolean trTx;
    double viewHz = 96000; private double drawnCenter = -1, drawnView = -1, drawnLow = -999, drawnRange;
    double floor = -125, range = 55, manualFloor = -125; boolean autoFloor = true; int palette, speed = 1, drawnPal = -1; private int skip;
    final RectF area = new RectF(), scale = new RectF();
    private final Rect src = new Rect(); private final RectF dst = new RectF();

    Panadapter(Kit k, Engine e) { this.k = k; this.e = e; }

    void clear() { count = 0; trace = null; drawnView = -1; }

    /** Takes new spectrum frames from the engine. */
    void pull() {
        Spectrum.Frame f;
        while ((f = e.frames.poll()) != null) {
            double alpha = trace != null && trace.length == f.db.length && trCenter == f.centerHz && trSpan == f.spanHz && trTx == f.tx ? 0.45 : 1;
            if (alpha == 1) trace = f.db.clone();
            else for (int i = 0; i < trace.length; i++) trace[i] += (f.db[i] - trace[i]) * alpha;
            trCenter = f.centerHz; trSpan = f.spanHz; trTx = f.tx;
            if (!f.tx) estimateFloor(f);
            if (++skip < speed) continue;
            skip = 0;
            Row r = rows[head = (head + ROWS - 1) % ROWS];
            if (r == null) r = rows[head] = new Row();
            int g = Math.max(1, f.db.length / 8192), n = f.db.length / g;
            if (r.v == null || r.v.length != n) r.v = new byte[n];
            double off = f.tx ? low() + range : 0; // show our own signal on the same colour scale
            for (int i = 0; i < n; i++) { float m = -999; for (int j = 0; j < g; j++) m = Math.max(m, f.db[i * g + j]); r.v[i] = (byte) Math.max(0, Math.min(255, (m + off + 160) * 1.6)); }
            r.center = f.centerHz; r.span = f.spanHz;
            count = Math.min(ROWS, count + 1);
            if (bmp != null && drawnView > 0) renderRow(head);
        }
    }

    private void estimateFloor(Spectrum.Frame f) {
        int st = Math.max(1, f.db.length / 512), n = 0; float[] s = new float[f.db.length / st];
        for (int i = f.db.length / 10; i < f.db.length * 9 / 10 && n < s.length; i += st) s[n++] = f.db[i];
        java.util.Arrays.sort(s, 0, n);
        double q = s[n * 4 / 10];
        floor += (q - floor) * (Math.abs(q - floor) > 15 ? 0.5 : 0.05);
    }

    double low() { return (autoFloor ? floor : manualFloor) - 4; }
    double viewCenter() { return e.transmitting ? e.txDial() : e.rxDial(); }
    float xOf(double hz) { return (float) (area.centerX() + (hz - viewCenter()) * area.width() / viewHz); }
    double hzAt(float x) { return viewCenter() + (x - area.centerX()) * viewHz / area.width(); }
    void zoom(double hz) { viewHz = Math.max(3000, Math.min(e.rate, hz)); }

    void draw(float l, float t, float r, float b) {
        k.rect(l, t, r, b, 0, 0xFF050708);
        float sh = (b - t) * 0.36f, sb = t + sh, wt = sb + k.dp(24);
        area.set(l, t, r, b); scale.set(l, sb, r, wt);
        viewHz = Math.min(viewHz, e.rate);
        int want = Math.max(64, (int) ((r - l) / (k.d > 1.5f ? 2 : 1)));
        if (bmp == null || bw != want) { bw = want; bmp = Bitmap.createBitmap(bw, ROWS, Bitmap.Config.ARGB_8888); px = new int[bw]; drawnView = -1; }
        double cen = viewCenter(), lo = low();
        if (palette != drawnPal) buildLut();
        if (cen != drawnCenter || viewHz != drawnView || Math.abs(lo - drawnLow) > 1.5 || range != drawnRange || palette != drawnPal) {
            drawnCenter = cen; drawnView = viewHz; drawnLow = lo; drawnRange = range; drawnPal = palette;
            for (int i = 0; i < count; i++) renderRow((head + i) % ROWS);
        }

        // Waterfall: the bitmap is a ring, so draw it in up to two pieces.
        k.c.save(); k.c.clipRect(l, wt, r, b);
        float rh = Math.max(1, Math.round(k.d * 1.0f)); int vis = Math.min(count, (int) Math.ceil((b - wt) / rh));
        int first = Math.min(vis, ROWS - head);
        k.p.setShader(null); k.p.setColor(0xFFFFFFFF); k.p.setFilterBitmap(true);
        if (first > 0) { src.set(0, head, bw, head + first); dst.set(l, wt, r, wt + first * rh); k.c.drawBitmap(bmp, src, dst, k.p); }
        if (vis > first) { src.set(0, 0, bw, vis - first); dst.set(l, wt + first * rh, r, wt + vis * rh); k.c.drawBitmap(bmp, src, dst, k.p); }
        k.c.restore();

        k.c.save(); k.c.clipRect(l, t, r, b);
        // Grid with level labels.
        double hiDb = lo + range; int stepDb = range > 70 ? 20 : 10;
        if (!trTx) for (double g = Math.ceil(lo / stepDb) * stepDb; g < hiDb; g += stepDb) {
            float y = (float) (sb - (g - lo) / range * sh);
            k.line(l, y, r, y, 1, 0x22FFFFFF);
            if (y > t + k.dp(12) && y < sb - k.dp(8)) k.text(String.valueOf((int) g), l + k.dp(5), y - k.dp(6), k.dp(10.5f), 0xAA9AA6AD, 0, k.regular);
        }
        // Pass band.
        double[] pb = e.passband(); int tint = e.transmitting ? 0x44E8503F : 0x33FFB454;
        double dial = viewCenter();
        k.rect(xOf(dial + pb[0]), t, Math.max(xOf(dial + pb[1]), xOf(dial + pb[0]) + 2), b, 0, tint);
        // Edges of the ham band.
        BandPlan.Band band = BandPlan.at(e.vfoA);
        if (band != null && band.ham) for (long ed : new long[]{band.lo, band.hi}) { float x = xOf(ed); if (x > l && x < r) { k.line(x, t, x, sb, k.dp(1.5f), 0xCCE8503F); k.text("band edge", x + (ed == band.lo ? -k.dp(5) : k.dp(5)), t + k.dp(12), k.dp(10.5f), RED_T, ed == band.lo ? 2 : 0, k.regular); } }
        drawTrace(l, t, r, sb, lo);
        k.line(xOf(dial), t, xOf(dial), b, k.dp(1.5f), e.transmitting ? Kit.RED : Kit.AMBER);
        if (e.split && !e.transmitting) { float x = xOf(e.vfoB); k.line(x, t, x, b, k.dp(1.5f), Kit.RED); k.text("TX", x + k.dp(4), t + k.dp(12), k.dp(11), Kit.RED, 0, k.medium); }
        k.c.restore();

        // Frequency scale.
        k.rect(l, sb, r, wt, 0, Kit.PANEL);
        double st = 100; double[] nice = {100, 200, 500, 1000, 2000, 5000, 10000, 20000, 50000, 100000};
        for (double n : nice) { st = n; if (n / viewHz * (r - l) > k.dp(62)) break; }
        for (double f = Math.ceil(hzAt(l) / st) * st; f < hzAt(r); f += st) {
            float x = xOf(f); k.line(x, sb, x, sb + k.dp(4), 1, Kit.DIM);
            String s = st >= 1000 ? String.format(java.util.Locale.US, "%.3f", f / 1e6) : String.format(java.util.Locale.US, "%.4f", f / 1e6);
            if (x > l + k.dp(26) && x < r - k.dp(26)) k.text(s, x, sb + k.dp(14), k.dp(11.5f), Kit.DIM, 1, k.regular);
        }
    }
    private static final int RED_T = 0xFFFF8C7E;

    private void drawTrace(float l, float t, float r, float b, double lo) {
        if (trace == null) return;
        double top = trTx ? 0 : lo + range, bot = trTx ? -80 : lo; int n = trace.length; double hz = trSpan / n;
        k.path.reset(); boolean open = false; float lastX = l; float stp = Math.max(1, k.d * 0.75f);
        for (float x = l; x <= r; x += stp) {
            double a = (hzAt(x) - trCenter) / hz + n / 2.0, z = (hzAt(x + stp) - trCenter) / hz + n / 2.0;
            int i0 = (int) Math.floor(a), i1 = Math.max(i0 + 1, (int) Math.floor(z));
            if (i0 < 0 || i1 > n - 1) continue;
            double m = -999;
            if (z - a < 1) { double fr = a - i0; m = trace[i0] * (1 - fr) + trace[Math.min(n - 1, i0 + 1)] * fr; } else for (int i = i0; i < i1; i++) m = Math.max(m, trace[i]);
            float y = (float) (b - Math.max(0, Math.min(1.05, (m - bot) / (top - bot))) * (b - t));
            if (!open) { k.path.moveTo(x, b); k.path.lineTo(x, y); open = true; } else k.path.lineTo(x, y);
            lastX = x;
        }
        if (!open) return;
        k.p.setShader(null); k.p.setStyle(Paint.Style.STROKE); k.p.setStrokeWidth(k.dp(1.2f)); k.p.setColor(trTx ? 0xFFFF7A6B : 0xFFD9E6EA); k.c.drawPath(k.path, k.p);
        k.path.lineTo(lastX, b); k.path.close();
        k.p.setStyle(Paint.Style.FILL); k.p.setColor(trTx ? 0x33E8503F : 0x2674B7CC); k.c.drawPath(k.path, k.p);
    }

    private void renderRow(int i) {
        Row r = rows[i]; if (r == null || r.v == null) return;
        double lo = drawnLow, sc = 255 / drawnRange; int n = r.v.length; double hz = r.span / n, per = drawnView / bw / hz, a = (drawnCenter - drawnView / 2 - r.center) / hz + n / 2.0;
        for (int x = 0; x < bw; x++, a += per) {
            int i0 = (int) Math.floor(a), i1 = (int) Math.floor(a + per);
            if (i0 < 0 || i0 >= n) { px[x] = 0xFF050708; continue; }
            int m = r.v[i0] & 255; for (int j = i0 + 1; j < i1 && j < n; j++) m = Math.max(m, r.v[j] & 255);
            int q = (int) ((m / 1.6 - 160 - lo) * sc);
            px[x] = lut[q < 0 ? 0 : q > 255 ? 255 : q];
        }
        bmp.setPixels(px, 0, bw, 0, i, bw, 1);
    }

    private void buildLut() {
        int[][] all = {
            {0x04070C, 0x0B1B3A, 0x154A86, 0x1C8FB8, 0x58C9A0, 0xE8D85C, 0xF58A34, 0xFFF4E2}, // blue
            {0x050308, 0x25104A, 0x641A6E, 0xA62B60, 0xDB4B3A, 0xF68B1F, 0xF9CF4A, 0xFDFDD0}, // heat
            {0x050706, 0x1C2422, 0x3A4643, 0x5F6D68, 0x8A9892, 0xB4C0BA, 0xDCE4DF, 0xFFFFFF}, // grey
        };
        int[] s = all[palette % all.length];
        for (int i = 0; i < 256; i++) {
            double f = i / 255.0 * (s.length - 1); int a = Math.min(s.length - 2, (int) f); f -= a; int c = 0xFF;
            for (int sh = 16; sh >= 0; sh -= 8) c = c << 8 | (int) Math.round((s[a] >> sh & 255) * (1 - f) + (s[a + 1] >> sh & 255) * f);
            lut[i] = c;
        }
    }

    /** Dial frequency for a tap: snaps to a sensible grid, or to the peak of a CW signal. */
    long snap(float x) {
        double f = hzAt(x);
        Mode m = e.mode;
        if (m.cw() && trace != null && !trTx) {
            int n = trace.length; double hz = trSpan / n, w = Math.max(80, viewHz / area.width() * k.dp(14)); int best = -1;
            for (int i = (int) ((f - w - trCenter) / hz + n / 2.0); i <= (f + w - trCenter) / hz + n / 2.0; i++) if (i >= 0 && i < n && (best < 0 || trace[i] > trace[best])) best = i;
            if (best >= 0) return Math.round((trCenter + (best - n / 2) * hz) / 10) * 10;
        }
        long g = m.cw() ? 10 : m.side() == 0 ? 1000 : m == Mode.DIGU || m == Mode.DIGL ? 100 : 500;
        return Math.round(f / g) * g;
    }
}
