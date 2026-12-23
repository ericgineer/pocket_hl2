package app.pockethl2.ui;

import android.graphics.Canvas;
import android.graphics.RectF;
import app.pockethl2.core.*;
import java.util.List;
import java.util.function.Consumer;

/** The whole phone screen: layout, drawing and touch. Free of Android view classes so it can be rendered in tests. */
public final class RadioUi extends Kit {
    public interface Host {
        void askText(String title, String initial, boolean numeric, Consumer<String> done);
        void scan(); void connect(Protocol.Found f); void connectIp(String ip); void demo(); void disconnect();
        void openTethering(); void haptic(); void needMic(); boolean hasMic(); void licenses(); void saveUi(String s);
        void chooseCarMic(boolean car); void testMic();
    }

    final Engine e; final Host host; final Panadapter pan;
    public volatile List<Protocol.Found> found = new java.util.ArrayList<>();
    /** Result of the last microphone test, or null. */
    public volatile String micResult;
    public volatile boolean micTesting;
    public volatile boolean scanning; public volatile String scanNote;
    float w, h, inL, inT, inR, inB;
    String sheet; private float scroll, sheetH, maxScroll; private final RectF sheetR = new RectF();
    private boolean editMem; private float meter = -127, meterPk = -127, txPk;
    private String toast; private long toastEnd, pttFlash, holdStart;
    private boolean latched;

    public RadioUi(Engine e, Host host, String saved) {
        this.e = e; this.host = host; pan = new Panadapter(this, e);
        if (saved != null) try { String[] s = saved.split(","); pan.viewHz = Double.parseDouble(s[0]); pan.range = Double.parseDouble(s[1]); pan.palette = Integer.parseInt(s[2]); pan.speed = Integer.parseInt(s[3]); pan.autoFloor = Boolean.parseBoolean(s[4]); pan.manualFloor = Double.parseDouble(s[5]); } catch (RuntimeException ignored) { }
    }
    public String saved() { return pan.viewHz + "," + pan.range + "," + pan.palette + "," + pan.speed + "," + pan.autoFloor + "," + pan.manualFloor; }

    public void message(String s) { toast = s; toastEnd = System.currentTimeMillis() + 3200; }
    public void open(String s) { sheet = s; scroll = 0; }
    /** Returns true when a sheet was open and has been closed. */
    public boolean back() { if (sheet == null) return false; sheet = null; host.saveUi(saved()); return true; }
    public void insets(float l, float t, float r, float b) { inL = l; inT = t; inR = r; inB = b; }

    // ============================ drawing ===================================

    public void draw(Canvas cv, float width, float height, float density) {
        c = cv; w = width; h = height; d = density; hits.clear(); inSheet = false;
        pan.pull();
        rect(0, 0, w, h, 0, BG);
        if (latched && !e.transmitting) latched = false;
        if (e.driving) { driving(); toast(); return; }
        float l = inL, t = inT, r = w - inR, b = h - inB;
        boolean live = e.link != Engine.Link.OFF;
        if (r - l > (b - t) * 1.05f) { // landscape
            float cw = Math.max(dp(300), Math.min(dp(400), (r - l) * 0.40f)), m = r - cw;
            header(l, t, m, t + dp(40));
            if (live) panArea(l, t + dp(40), m, b); else welcome(l, t + dp(40), m, b);
            boolean tight = b - t < dp(380);
            float y = t + dp(4);
            vfo(m + dp(10), y, r - dp(10), y + dp(tight ? 52 : 66)); y += dp(tight ? 56 : 72);
            smeter(m + dp(12), y, r - dp(12), y + dp(32)); y += dp(38);
            float ptt = dp(tight ? 58 : 72), pt = b - ptt - dp(8);
            pttRow(m + dp(10), pt, r - dp(10), pt + ptt);
            rows(m + dp(10), y, r - dp(10), pt - dp(8));
            if (sheet != null) drawSheet(m, t, r, b);
        } else {
            float y = t; header(l, y, r, y + dp(44)); y += dp(44);
            vfo(l + dp(12), y, r - dp(12), y + dp(70)); y += dp(74);
            smeter(l + dp(14), y, r - dp(14), y + dp(34)); y += dp(40);
            float ptt = dp(76), pt = b - ptt - dp(10);
            pttRow(l + dp(10), pt, r - dp(10), pt + ptt);
            float ctl = dp(162), ct = pt - ctl - dp(6);
            if (live) panArea(l, y, r, ct - dp(8)); else welcome(l, y, r, ct - dp(8));
            rows(l + dp(10), ct, r - dp(10), pt - dp(8));
            if (sheet != null) drawSheet(l, Math.max(y + (ct - y) * 0.42f, t + dp(150)), r, b);
        }
        toast();
    }

    private void toast() {
        if (toast == null || System.currentTimeMillis() > toastEnd) return;
        float tw = Math.min(w - dp(40), width(toast, dp(14.5f), medium) + dp(32)), y = inT + dp(52);
        rect(w / 2 - tw / 2, y, w / 2 + tw / 2, y + dp(42), dp(10), TEXT);
        fit(toast, w / 2, y + dp(21), dp(14.5f), tw - dp(24), INK, 1, medium);
    }

    private void header(float l, float t, float r, float b) {
        float cy = (t + b) / 2; Engine.Link k = e.link;
        p.setColor(k == Engine.Link.ON ? GREEN : k == Engine.Link.OFF ? DIM : AMBER); c.drawCircle(l + dp(18), cy, dp(5), p);
        String s = k == Engine.Link.ON ? e.radioName : k == Engine.Link.OFF ? "Not connected" : k == Engine.Link.LOST ? "Radio lost, retrying" : "Connecting";
        fit(s, l + dp(32), cy, dp(14.5f), r - l - dp(210), TEXT, 0, regular);
        hit(l, t, r - dp(170), b, "conn", () -> open("connect"), null);
        float x = r - dp(8);
        gear(x - dp(20), cy); hit(x - dp(42), t, r, b, "setup", () -> open("setup"), null);
        if (k == Engine.Link.ON) {
            double c1 = e.status.celsius();
            if (e.status.temperature > 0) text(String.format("%.0f °C", c1), x - dp(50), cy, dp(13.5f), c1 > 50 ? RED : DIM, 2, regular);
            if (e.overload) { rect(x - dp(164), cy - dp(11), x - dp(100), cy + dp(11), dp(5), RED); text("Overload", x - dp(132), cy, dp(12), TEXT, 1, medium); }
        }
    }
    private void gear(float x, float y) { // three sliders: reads as "setup" at any size
        for (int i = -1; i <= 1; i++) { float yy = y + i * dp(6); line(x - dp(9), yy, x + dp(9), yy, dp(1.8f), TEXT); p.setColor(BG); c.drawCircle(x + (i == 0 ? dp(4) : -dp(4)), yy, dp(3.6f), p); p.setColor(TEXT); c.drawCircle(x + (i == 0 ? dp(4) : -dp(4)), yy, dp(2.6f), p); }
    }

    private void vfo(float l, float t, float r, float b) {
        long f = e.transmitting ? e.txDial() : e.vfoA; String s = Engine.fmt(f); float side = dp(74), max = r - l - side - dp(8);
        float size = Math.min((b - t) * 0.98f, dp(66)); float tw = width(s, size, light); if (tw > max) { size *= max / tw; tw = max; }
        int col = e.transmitting ? RED : AMBER; float x = l, cy = (t + b) / 2; int digits = 0; for (char ch : s.toCharArray()) if (ch != '.') digits++;
        int k = digits;
        for (char ch : s.toCharArray()) {
            String q = String.valueOf(ch); float cw = width(q, size, light);
            text(q, x, cy, size, ch == '.' ? DIM : col, 0, light);
            if (ch != '.') {
                long place = 1; for (int i = 1; i < k; i++) place *= 10; k--; final long pl = place; final float mid = cy;
                float x0 = x; float[] st = new float[3];
                hit(x0, t, x0 + cw, b, "d" + pl, null, (px, py, ph) -> {
                    if (ph == 0) { digY = py; digAcc = 0; digMoved = false; }
                    else if (ph == 1) { float dy = digY - py; int n = (int) (dy / dp(16)); if (n != digAcc) { e.tuneBy((n - digAcc) * pl); digAcc = n; digMoved = true; host.haptic(); } }
                    else if (ph == 2 && !digMoved) { e.tuneBy(py < mid ? pl : -pl); host.haptic(); }
                });
            }
            x += cw;
        }
        float x0 = r - side;
        text(e.mode.label(), r, cy - dp(12), dp(19), TEXT, 2, medium);
        String sub = e.split ? "Split" : e.ritOn ? String.format("RIT %+d", e.rit) : "MHz";
        text(sub, r, cy + dp(12), dp(13), e.split || e.ritOn ? RED_SOFT : DIM, 2, regular);
        hit(x0, t, r, b, "vfo", () -> open("vfo"), null);
    }
    private static final int RED_SOFT = 0xFFFF9A8C;
    private float digY; private int digAcc; private boolean digMoved;

    private void smeter(float l, float t, float r, float b) {
        float right = r - dp(84), bt = t + dp(4), bb = t + dp(14);
        rect(l, bt, right, bb, dp(3), RAISED);
        if (e.transmitting) {
            double pw = e.status.forwardW(), sw = e.status.swr(); txPk = Math.max((float) pw, txPk * 0.95f);
            float x = l + (float) Math.min(1, txPk / 6) * (right - l);
            rect(l, bt, x, bb, dp(3), RED);
            for (int i = 0; i <= 6; i++) text(i + "", l + i * (right - l) / 6 + (i == 0 ? dp(3) : i == 6 ? -dp(3) : 0), b - dp(6), dp(11.5f), DIM, 1, regular);
            text(String.format("%.1f W", txPk), r, t + dp(9), dp(15), TEXT, 2, medium);
            text(pw < 0.05 ? "SWR –" : String.format("SWR %.1f", sw), r, b - dp(5), dp(12.5f), sw > 2.5 ? RED_SOFT : DIM, 2, regular);
            if (!e.tuning && !e.mode.cw()) { float m = (float) Math.max(0, Math.min(1, (e.tx.micPeakDb + 50) / 50)); rect(l, bb + dp(2), l + m * (right - l), bb + dp(4.5f), dp(1), GREEN); }
            return;
        }
        txPk = 0;
        float lv = e.link == Engine.Link.ON ? (float) Math.max(-127, e.levelDbm) : -127;
        meter += (lv - meter) * (lv > meter ? 0.7f : 0.25f); meterPk = Math.max(meter, meterPk - 0.7f);
        float x9 = l + frac(-73) * (right - l), x = l + frac(meter) * (right - l);
        if (x > l + dp(2)) rect(l, bt, Math.min(x, x9), bb, dp(3), 0xFFB9C7CD);
        if (x > x9) rect(x9, bt, x, bb, dp(3), AMBER);
        float xp = l + frac(meterPk) * (right - l); rect(xp - dp(1), bt, xp + dp(1), bb, 0, TEXT);
        for (int i = 1; i <= 9; i += 2) text(i == 1 ? "S1" : "" + i, l + frac(-73 - (9 - i) * 6) * (right - l), b - dp(6), dp(11.5f), DIM, 1, regular);
        for (int i = 20; i <= 60; i += 20) text("+" + i, l + frac(-73 + i) * (right - l) - (i == 60 ? dp(9) : 0), b - dp(6), dp(11.5f), AMBER, 1, regular);
        text(e.link == Engine.Link.ON ? Engine.sUnits(meter) : "–", r, t + dp(9), dp(15), TEXT, 2, medium);
        text(e.link == Engine.Link.ON ? String.format("%.0f dBm", meter) : "", r, b - dp(5), dp(12), DIM, 2, regular);
    }
    private static float frac(double dbm) { return (float) Math.max(0, Math.min(1, (dbm + 127) / 114)); }

    // ---- panadapter with gestures ------------------------------------------
    private float gx, gy; private long gVfo; private boolean gMove; private double gView;

    private void panArea(float l, float t, float r, float b) {
        pan.draw(l, t, r, b);
        hit(l, t, r, b, "pan", null, (x, y, ph) -> {
            if (ph == 0) { gx = x; gy = y; gVfo = e.vfoA; gMove = false; }
            else if (ph == 1) {
                if (!gMove && Math.abs(x - gx) < dp(8)) return;
                if (!gMove) { gMove = true; gx = x; e.stopSeek(); }
                long g = e.mode.cw() ? 10 : e.mode.side() == 0 ? 100 : 50; double f = gVfo - (x - gx) * pan.viewHz / pan.area.width();
                long nf = Math.round(f / g) * g; if (nf != e.vfoA) e.setFreq(nf);
            } else if (ph == 2 && !gMove) { e.stopSeek(); e.setFreq(pan.snap(x)); host.haptic(); }
        });
        float s = dp(40), y = t + dp(6), x = r - dp(6);
        round(x - s, y, s, "+", () -> pan.zoom(pan.viewHz / 2)); round(x - 2 * s - dp(6), y, s, "–", () -> pan.zoom(pan.viewHz * 2));
    }
    private void round(float x, float y, float s, String t, Runnable tap) { rect(x, y, x + s, y + s, dp(9), t.equals(pressed) ? LINE : 0xCC212A30); text(t, x + s / 2, y + s / 2, dp(22), TEXT, 1, regular); hit(x, y, x + s, y + s, t, tap, null); }

    public void pinch(float factor, int phase) { if (phase == 0) { gView = pan.viewHz; gMove = true; } else pan.zoom(gView / factor); }

    private void welcome(float l, float t, float r, float b) {
        rect(l, t, r, b, 0, PANEL);
        float x = l + dp(20), m = r - l - dp(40), y = t + Math.max(dp(12), Math.min(dp(28), (b - t) * 0.05f));
        text("Connect your Hermes Lite 2", x, y + dp(10), dp(20), TEXT, 0, medium); y += dp(32);
        String[] s = {"Plug the USB Ethernet adapter into the phone and run a network cable from it to the radio.",
            "Turn on Ethernet tethering in the phone's settings, so the phone can give the radio an address.",
            "Then power the radio on, and tap Find radio."};
        float by = b - dp(12) - dp(48);
        for (int i = 0; i < s.length && y < by - dp(30); i++) { text((i + 1) + ".", x, y + dp(10), dp(14.5f), AMBER, 0, medium); y = para(s[i], x + dp(22), y, dp(14.5f), m - dp(22), TEXT) + dp(5); }
        float g = dp(8), bw = (m - 2 * g) / 3;
        button(x, by, x + bw, by + dp(48), "Tethering", false, host::openTethering);
        button(x + bw + g, by, x + 2 * bw + g, by + dp(48), scanning ? "Searching" : "Find radio", true, () -> { host.scan(); open("connect"); });
        button(x + 2 * (bw + g), by, r - dp(20), by + dp(48), "Try demo", false, host::demo);
    }

    // ---- everyday controls ---------------------------------------------------
    private void rows(float l, float t, float r, float b) {
        float g = dp(7), rh = Math.min(dp(52), (b - t - 2 * g) / 3), y = t, bw = (r - l - 4 * g) / 5;
        BandPlan.Band bd = BandPlan.at(e.vfoA);
        String[][] q = {{"Band", bd == null ? "–" : bd.ham ? bd.name + " m" : bd.name, "band"}, {"Mode", e.mode.label(), "mode"}, {"Filter", kHz(e.width), "filter"}, {"Sound", e.nr > 0 ? "NR " + e.nr : e.anf || e.nb > 0 ? "On" : "Plain", "sound"}, {"Saved", e.memories.size() + "", "mem"}};
        for (int i = 0; i < 5; i++) { String id = q[i][2]; float x = l + i * (bw + g); button(x, y, x + bw, y + rh, q[i][1], q[i][0], false, () -> open(id)); }
        y += rh + g;
        float sw = (r - l - 4 * g) / 5;
        button(l, y, l + sw, y + rh, "Seek", "Down", false, () -> { if (e.seeking()) e.stopSeek(); else e.seek(-1); });
        repeat(l + sw + g, y, l + 2 * sw + g, y + rh, "–", -1);
        button(l + 2 * (sw + g), y, l + 3 * sw + 2 * g, y + rh, step(e.step), "Step", false, () -> { int[] o = {10, 100, 500, 1000, 5000, 10000}; int i = 0; while (i < o.length && o[i] <= e.step) i++; e.step = o[i % o.length]; e.apply(); });
        repeat(l + 3 * (sw + g), y, l + 4 * sw + 3 * g, y + rh, "+", 1);
        button(l + 4 * (sw + g), y, r, y + rh, "Seek", "Up", false, () -> { if (e.seeking()) e.stopSeek(); else e.seek(1); });
        y += rh + g;
        float ic = dp(54);
        rect(l, y, l + ic, y + rh, dp(9), e.muted ? RED : RAISED); speaker(l + ic / 2, y + rh / 2, e.muted);
        hit(l, y, l + ic, y + rh, "mute", () -> e.setMuted(!e.muted), null);
        track(l + ic + dp(14), y, r - dp(8), y + rh, "vol", e.volume, v -> { e.volume = v; if (e.muted) e.setMuted(false); e.apply(); });
    }
    private static String step(int s) { return s >= 1000 ? s / 1000 + " kHz" : s + " Hz"; }
    private static String kHz(int s) { return s >= 1000 ? (s % 1000 == 0 ? s / 1000 + "k" : s / 1000.0 + "k") : s + ""; }
    private void speaker(float x, float y, boolean off) {
        path.reset(); path.moveTo(x - dp(10), y - dp(4)); path.lineTo(x - dp(5), y - dp(4)); path.lineTo(x + dp(1), y - dp(9)); path.lineTo(x + dp(1), y + dp(9)); path.lineTo(x - dp(5), y + dp(4)); path.lineTo(x - dp(10), y + dp(4)); path.close();
        p.setColor(TEXT); p.setShader(null); c.drawPath(path, p);
        if (off) { line(x + dp(5), y - dp(4), x + dp(13), y + dp(4), dp(2), TEXT); line(x + dp(13), y - dp(4), x + dp(5), y + dp(4), dp(2), TEXT); }
        else { line(x + dp(6), y - dp(4), x + dp(6), y + dp(4), dp(2), TEXT); line(x + dp(11), y - dp(7), x + dp(11), y + dp(7), dp(2), TEXT); }
    }
    private long repAt; private int repDir; private boolean repOn;
    private void repeat(float l, float t, float r, float b, String s, int dir) {
        boolean dn = repOn && repDir == dir; rect(l, t, r, b, dp(9), dn ? LINE : RAISED); text(s, (l + r) / 2, (t + b) / 2, dp(24), TEXT, 1, regular);
        hit(l, t, r, b, "rep" + dir, null, (x, y, ph) -> { if (ph == 0) { repOn = true; repDir = dir; repAt = System.currentTimeMillis() + 400; e.stepBy(dir, e.step); host.haptic(); } else if (ph >= 2) repOn = false; });
        if (dn && System.currentTimeMillis() > repAt) { repAt = System.currentTimeMillis() + 70; e.stepBy(dir, e.step); }
    }

    private void pttRow(float l, float t, float r, float b) {
        float g = dp(8), sw = dp(74); boolean cw = e.mode.cw();
        boolean tn = e.tuning; rect(l, t, l + sw, b, dp(12), tn ? RED : RAISED); text("Tune", l + sw / 2, (t + b) / 2, dp(15), TEXT, 1, medium);
        hit(l, t, l + sw, b, "tune", () -> { if (gate()) e.tune(!e.tuning); }, null);
        float x0 = l + sw + g, x1 = r - sw - g; boolean on = e.transmitting && !tn, okTx = e.txEnabled && e.txBlocked == null && e.link == Engine.Link.ON;
        rect(x0, t, x1, b, dp(14), on ? RED : PANEL); if (!on) frame(x0 + dp(1), t + dp(1), x1 - dp(1), b - dp(1), dp(13), dp(2), okTx ? RED : LINE);
        String big = on ? "On air" : cw ? "Key" : e.latchPtt ? "Talk" : "Hold to talk";
        String sm = on ? (e.latchPtt && !cw ? "tap to stop" : null) : !e.txEnabled ? "transmit is off" : e.txBlocked != null ? e.txBlocked : e.latchPtt && !cw ? "tap to start" : null;
        float cy = (t + b) / 2;
        fit(big, (x0 + x1) / 2, sm == null ? cy : cy - dp(9), dp(21), x1 - x0 - dp(16), on || okTx ? TEXT : DIM, 1, medium);
        if (sm != null) fit(sm, (x0 + x1) / 2, cy + dp(15), dp(12.5f), x1 - x0 - dp(16), on ? TEXT : DIM, 1, regular);
        hit(x0, t, x1, b, "ptt", null, (x, y, ph) -> pttTouch(ph));
        if (cw) button(r - sw, t, r, b, e.wpm + " wpm", "CW text", false, () -> open("cw")); else button(r - sw, t, r, b, e.power + " %", "Power", false, () -> open("tx"));
    }

    private boolean gate() {
        if (e.link != Engine.Link.ON) { message("Connect a radio first"); return false; }
        if (!e.txEnabled) { open("tx"); message("Turn on Transmit here first"); return false; }
        return true;
    }
    private boolean pttDown;
    private void pttTouch(int ph) {
        if (e.mode.cw()) { if (ph == 0) { if (gate()) { pttDown = true; e.cwKey(true); } } else if (ph >= 2 && pttDown) { pttDown = false; e.cwKey(false); } return; }
        if (ph == 0) {
            if (e.tuning) { e.tune(false); return; }
            if (e.latchPtt && e.transmitting) { latched = false; e.ptt(false); return; }
            if (!gate()) return;
            if (!host.hasMic()) { host.needMic(); return; }
            host.haptic(); e.ptt(true); pttDown = !e.latchPtt; latched = e.latchPtt;
        } else if (ph >= 2 && pttDown) { pttDown = false; e.ptt(false); host.haptic(); }
    }

    // ============================ sheets ====================================

    private void drawSheet(float l, float t, float r, float b) {
        hit(0, 0, w, h, "scrim", this::back, null);
        sheetR.set(l, t, r, b + inB); rect(l, t, r, h, dp(16), PANEL); line(l + dp(16), t + dp(52), r - dp(16), t + dp(52), 1, LINE);
        hit(l, t, r, h, "sheet", null, null);
        String[] names = {"band", "Band", "mode", "Mode", "filter", "Filter", "sound", "Sound", "mem", "Saved frequencies", "tx", "Transmit", "cw", "CW text", "vfo", "Fine tuning", "display", "Display", "connect", "Radio connection", "setup", "Setup", "car", "In the car", "radio", "Radio hardware", "about", "About"};
        String title = ""; for (int i = 0; i < names.length; i += 2) if (names[i].equals(sheet)) title = names[i + 1];
        text(title, l + dp(18), t + dp(27), dp(18), TEXT, 0, medium);
        float bx = r - dp(12); button(bx - dp(72), t + dp(8), bx, t + dp(44), "Done", false, this::back);
        c.save(); c.clipRect(l, t + dp(53), r, h); inSheet = true; sheetScroll = -scroll;
        float x0 = l + dp(18), x1 = r - dp(18), y0 = t + dp(66) - scroll, y = body(x0, y0, x1);
        inSheet = false; sheetScroll = 0; c.restore();
        maxScroll = Math.max(0, y - y0 + dp(20) - (b - t - dp(66))); scroll = Math.max(0, Math.min(scroll, maxScroll));
        if (maxScroll > 0) { float th = b - t - dp(60), bh = th * th / (th + maxScroll), by = t + dp(56) + (th - bh) * scroll / maxScroll; rect(r - dp(5), by, r - dp(2), by + bh, dp(2), LINE); }
        sheetR.top = t + dp(53);
    }

    private float grid(float l, float y, float r, int cols, String[] s, int sel, java.util.function.IntConsumer f) {
        float g = dp(8), bw = (r - l - g * (cols - 1)) / cols, bh = dp(52);
        for (int i = 0; i < s.length; i++) { int k = i; float x = l + (i % cols) * (bw + g), yy = y + i / cols * (bh + g); button(x, yy, x + bw, yy + bh, s[i], i == sel, () -> f.accept(k)); }
        return y + ((s.length + cols - 1) / cols) * (bh + g) + dp(6);
    }

    private float body(float l, float y, float r) {
        switch (sheet) {
            case "band": {
                BandPlan.Band[] a = BandPlan.BANDS; String[] s = new String[a.length]; int sel = -1; BandPlan.Band cur = BandPlan.at(e.vfoA);
                for (int i = 0; i < a.length; i++) { s[i] = a[i].ham ? a[i].name + " m" : a[i].name; if (a[i] == cur) sel = i; }
                y = grid(l, y, r, 4, s, sel, i -> { e.goBand(a[i]); back(); });
                button(l, y, r, y + dp(50), "Type a frequency", false, () -> host.askText("Frequency in MHz or kHz", "", true, t -> { long hz = parseHz(t); if (hz > 0) { e.stopSeek(); e.setFreq(hz); back(); } else message("That is not a frequency this radio covers"); }));
                return y + dp(60);
            }
            case "mode": { Mode[] m = {Mode.LSB, Mode.USB, Mode.CWU, Mode.AM, Mode.SAM, Mode.FM, Mode.DIGU, Mode.DIGL, Mode.CWL}; String[] s = new String[m.length]; int sel = -1; for (int i = 0; i < m.length; i++) { s[i] = m[i].label(); if (m[i] == e.mode) sel = i; } y = grid(l, y, r, 3, s, sel, i -> { e.setMode(m[i]); back(); }); return para("SAM is AM with carrier lock, which sounds cleaner during fading.", l, y, dp(12.5f), r - l, DIM); }
            case "filter": {
                int[] o = e.mode.widths(); String[] s = new String[o.length]; int sel = -1; for (int i = 0; i < o.length; i++) { s[i] = o[i] >= 1000 ? o[i] / 1000.0 + " kHz" : o[i] + " Hz"; if (o[i] == e.width) sel = i; }
                y = grid(l, y, r, 3, s, sel, i -> e.setWidth(o[i])); double lo = o[0] * 0.5, hi = o[o.length - 1] * 1.2;
                return slider(l, y, r, "Width", e.width + " Hz", Math.log(e.width / lo) / Math.log(hi / lo), v -> e.setWidth((int) (Math.round(lo * Math.pow(hi / lo, v) / 10) * 10)));
            }
            case "sound":
                y = choice(l, y, r, "Noise reduction", new String[]{"Off", "Light", "Medium", "Strong"}, e.nr, i -> { e.nr = i; e.apply(); });
                y = choice(l, y, r, "Noise blanker, for ignition and power-line clicks", new String[]{"Off", "Normal", "Strong"}, e.nb, i -> { e.nb = i; e.apply(); });
                y = toggle(l, y, r, "Auto notch", "Removes steady whistles. Not used in CW.", e.anf, () -> { e.anf = !e.anf; e.apply(); });
                y = slider(l, y, r, "Squelch", e.squelch <= -139 ? "Open" : Engine.sUnits(e.squelch) + "  " + (int) e.squelch + " dBm", (e.squelch + 140) / 90, v -> { e.squelch = Math.round(-140 + v * 90); e.apply(); });
                y = choice(l, y, r, "AGC speed", new String[]{"Off", "Long", "Slow", "Med", "Fast"}, e.agc, i -> { e.agc = i; e.apply(); });
                y = slider(l, y, r, "AGC gain limit", (int) e.agcMax + " dB", (e.agcMax - 30) / 90, v -> { e.agcMax = Math.round(30 + v * 90); e.apply(); });
                y = slider(l, y, r, "RF gain", e.effectiveGain == e.rfGain ? e.rfGain + " dB" : e.effectiveGain + " dB (auto)", (e.rfGain + 12) / 60.0, v -> { e.rfGain = (int) Math.round(-12 + v * 60); e.effectiveGain = e.rfGain; e.apply(); });
                return toggle(l, y, r, "Protect from overload", "Turns RF gain down by itself when strong signals overload the radio.", e.autoGain, () -> { e.autoGain = !e.autoGain; e.apply(); });
            case "mem": {
                float g = dp(8), hw = (r - l - g) / 2;
                button(l, y, l + hw, y + dp(48), "Save current", false, () -> host.askText("Name for " + Engine.fmt(e.vfoA), "", false, t -> { if (!t.trim().isEmpty()) { e.memories.add(new Memory(t.trim(), e.vfoA, e.mode)); e.apply(); } }));
                button(l + hw + g, y, r, y + dp(48), editMem ? "Stop deleting" : "Delete some", editMem, () -> editMem = !editMem); y += dp(60);
                for (Memory m : e.memories) {
                    rect(l, y, r, y + dp(54), dp(9), m.hz == e.vfoA && m.mode == e.mode ? 0xFF33302A : RAISED);
                    fit(m.name, l + dp(14), y + dp(27), dp(15.5f), r - l - dp(170), TEXT, 0, medium);
                    if (editMem) text("Delete", r - dp(14), y + dp(27), dp(14.5f), RED_SOFT, 2, medium); else { text(Engine.fmt(m.hz), r - dp(14), y + dp(18), dp(14.5f), AMBER, 2, regular); text(m.mode.label(), r - dp(14), y + dp(38), dp(12), DIM, 2, regular); }
                    hit(l, y, r, y + dp(54), "m" + m.name + m.hz, () -> { if (editMem) { e.memories.remove(m); e.apply(); } else { e.recall(m); back(); } }, null);
                    y += dp(61);
                }
                return para("These also appear on the car display.", l, y, dp(12.5f), r - l, DIM);
            }
            case "vfo": {
                float g = dp(8), hw = (r - l - g) / 2;
                text("A  " + Engine.fmt(e.vfoA), l, y + dp(12), dp(16), AMBER, 0, medium); text("B  " + Engine.fmt(e.vfoB), l + hw + g, y + dp(12), dp(16), e.split ? RED_SOFT : TEXT, 0, medium); y += dp(32);
                button(l, y, l + hw, y + dp(48), "Swap A and B", false, e::swapVfo); button(l + hw + g, y, r, y + dp(48), "Copy A to B", false, () -> { e.vfoB = e.vfoA; e.apply(); }); y += dp(62);
                y = toggle(l, y, r, "Split", "Listen on A, transmit on B.", e.split, () -> e.setSplit(!e.split));
                if (e.split) { float q = (r - l - 3 * g) / 4; int[] st = {-1000, -100, 100, 1000}; String[] n = {"B –1k", "B –100", "B +100", "B +1k"}; for (int i = 0; i < 4; i++) { int k = i; float x = l + i * (q + g); button(x, y, x + q, y + dp(46), n[i], false, () -> { if (!e.transmitting) { e.vfoB += st[k]; e.apply(); } }); } y += dp(60); }
                y = toggle(l, y, r, "Receive offset (RIT)", null, e.ritOn, () -> { e.ritOn = !e.ritOn; e.apply(); });
                return slider(l, y, r, "Offset", String.format("%+d Hz", e.rit), (e.rit + 1000) / 2000.0, v -> { e.rit = (int) (Math.round((v * 2000 - 1000) / 10) * 10); if (e.rit != 0) e.ritOn = true; e.apply(); });
            }
            case "tx":
                y = toggle(l, y, r, "Transmit", "Needs an amateur license. Stays inside the US ham bands; you are responsible for your own license class limits.", e.txEnabled, () -> { e.txEnabled = !e.txEnabled; e.apply(); if (e.txEnabled && !host.hasMic()) host.needMic(); });
                y = slider(l, y, r, "Power", e.power + " %", e.power / 100.0, v -> { e.power = (int) Math.round(v * 100); e.apply(); });
                y = slider(l, y, r, "Tune power", e.tunePower + " %", e.tunePower / 100.0, v -> { e.tunePower = (int) Math.round(v * 100); e.apply(); });
                y = slider(l, y, r, "Microphone gain", String.format("%+.0f dB", e.micGain), (e.micGain + 20) / 40, v -> { e.micGain = Math.round(v * 40 - 20); e.apply(); });
                y = slider(l, y, r, "Speech compression", (int) e.comp + " dB", e.comp / 12, v -> { e.comp = Math.round(v * 12); e.apply(); });
                y = choice(l, y, r, "Voice tone", new String[]{"Natural", "Crisp"}, e.crisp ? 1 : 0, i -> { e.crisp = i == 1; e.apply(); });
                y = choice(l, y, r, "Talk button", new String[]{"Hold", "Tap on, tap off"}, e.latchPtt ? 1 : 0, i -> { e.latchPtt = i == 1; e.apply(); });
                { int[] o = {60, 180, 300, 600}; int sel = -1; for (int i = 0; i < 4; i++) if (o[i] == e.timeoutSec) sel = i; y = choice(l, y, r, "Stop transmitting after", new String[]{"1 min", "3 min", "5 min", "10 min"}, sel, i -> { e.timeoutSec = o[i]; e.apply(); }); }
                return y;
            case "cw":
                for (int i = 0; i < e.cwMemo.length; i++) { int k = i; button(l, y, r - dp(78), y + dp(48), e.cwMemo[i], false, () -> { if (gate()) e.cwSend(e.cwMemo[k]); }); button(r - dp(70), y, r, y + dp(48), "Edit", false, () -> host.askText("Message " + (k + 1), e.cwMemo[k], false, t -> { e.cwMemo[k] = t; e.apply(); })); y += dp(56); }
                { float hw = (r - l - dp(8)) / 2; button(l, y, l + hw, y + dp(48), "Type and send", false, () -> { if (gate()) host.askText("Send in CW", "", false, t -> e.cwSend(t)); }); button(l + hw + dp(8), y, r, y + dp(48), "Stop sending", e.transmitting, () -> e.forceRx(null)); y += dp(62); }
                y = slider(l, y, r, "Speed", e.wpm + " wpm", (e.wpm - 5) / 35.0, v -> { e.wpm = (int) Math.round(5 + v * 35); e.apply(); });
                return slider(l, y, r, "Pitch", e.pitch + " Hz", (e.pitch - 300) / 700.0, v -> { e.pitch = (int) (Math.round((300 + v * 700) / 10) * 10); e.apply(); });
            case "display": {
                int[] o = {48000, 96000, 192000, 384000}; int sel = 0; for (int i = 0; i < 4; i++) if (o[i] == e.rate) sel = i;
                y = choice(l, y, r, "Spectrum width", new String[]{"48k", "96k", "192k", "384k"}, sel, i -> { e.setRate(o[i]); pan.clear(); pan.viewHz = o[i]; });
                y = choice(l, y, r, "Waterfall colors", new String[]{"Blue", "Heat", "Grey"}, pan.palette, i -> pan.palette = i);
                y = choice(l, y, r, "Waterfall speed", new String[]{"Fast", "Medium", "Slow"}, pan.speed == 1 ? 0 : pan.speed == 2 ? 1 : 2, i -> pan.speed = i == 0 ? 1 : i == 1 ? 2 : 4);
                y = slider(l, y, r, "Contrast", (int) pan.range + " dB range", 1 - (pan.range - 25) / 75, v -> pan.range = Math.round(100 - v * 75));
                y = toggle(l, y, r, "Follow the noise level", "Keeps the picture balanced as you change bands.", pan.autoFloor, () -> { pan.manualFloor = Math.round(pan.floor); pan.autoFloor = !pan.autoFloor; });
                if (!pan.autoFloor) y = slider(l, y, r, "Bottom of scale", (int) pan.manualFloor + " dBm", (pan.manualFloor + 150) / 80, v -> pan.manualFloor = Math.round(-150 + v * 80));
                return y;
            }
            case "connect": {
                if (e.link != Engine.Link.OFF) { text(e.radioName, l, y + dp(12), dp(16), TEXT, 0, medium); text(e.status.gateware > 0 ? "Gateware " + e.status.gateware + ",  " + e.lostPackets + " lost packets,  " + e.audioGaps() + " audio gaps" : "", l, y + dp(34), dp(13), DIM, 0, regular); y += dp(54); button(l, y, r, y + dp(48), "Disconnect", false, () -> { host.disconnect(); pan.clear(); }); return y + dp(60); }
                float g = dp(8), hw = (r - l - g) / 2; button(l, y, l + hw, y + dp(50), scanning ? "Searching" : "Find radio", true, host::scan); button(l + hw + g, y, r, y + dp(50), "Ethernet tethering", false, host::openTethering); y += dp(62);
                for (Protocol.Found f : found) { rect(l, y, r, y + dp(58), dp(9), RAISED); text(f.hl2() ? "Hermes Lite 2" : "openHPSDR radio", l + dp(14), y + dp(20), dp(15.5f), TEXT, 0, medium); text(f.ip + "   gateware " + f.gateware + "." + f.minor + (f.busy ? "   in use" : ""), l + dp(14), y + dp(41), dp(13), f.busy ? RED_SOFT : DIM, 0, regular); text("Connect", r - dp(14), y + dp(29), dp(14.5f), AMBER, 2, medium); hit(l, y, r, y + dp(58), "f" + f.ip, () -> { host.connect(f); back(); }, null); y += dp(66); }
                if (scanNote != null && !scanning) y = para(scanNote, l, y, dp(13.5f), r - l, TEXT) + dp(8);
                button(l, y, l + hw, y + dp(48), "Enter address", false, () -> host.askText("Radio IP address", "", false, t -> { host.connectIp(t.trim()); back(); })); button(l + hw + g, y, r, y + dp(48), "Try demo", false, () -> { host.demo(); back(); }); y += dp(60);
                y = heading(l, y, "If the radio is not found");
                String[] s = {"Ethernet tethering must be on while the adapter is plugged in. It is under Hotspot and tethering on most phones.", "Turn the radio on after tethering. It asks for an address only at power-up, and gives up after 15 seconds.", "A radio on your home network works too, over Wi-Fi."};
                for (String q : s) y = para(q, l, y, dp(13.5f), r - l, DIM) + dp(6);
                return y;
            }
            case "setup": {
                String[][] m = {{"Radio connection", e.link == Engine.Link.OFF ? "Not connected" : e.radioName, "connect"}, {"Transmit", e.txEnabled ? "On, " + e.power + " %" : "Off", "tx"}, {"Display", "Waterfall, spectrum width", "display"}, {"In the car", "Android Auto and driving lock", "car"}, {"Radio hardware", "Filters, PTT jack, calibration", "radio"}, {"About", "Version and license", "about"}};
                for (String[] q : m) { rect(l, y, r, y + dp(56), dp(9), RAISED); text(q[0], l + dp(14), y + dp(19), dp(15.5f), TEXT, 0, medium); fit(q[1], l + dp(14), y + dp(39), dp(13), r - l - dp(50), DIM, 0, regular); text("›", r - dp(18), y + dp(26), dp(24), DIM, 1, regular); hit(l, y, r, y + dp(56), "g" + q[0], () -> open(q[2]), null); y += dp(63); }
                return y;
            }
            case "car": {
                y = para("The car display can change band, step the frequency, seek, recall saved frequencies and mute. It cannot transmit.", l, y, dp(14), r - l, TEXT) + dp(12);
                int[] o = {100, 500, 1000, 5000}; int sel = -1; for (int i = 0; i < 4; i++) if (o[i] == e.carStep) sel = i;
                y = choice(l, y, r, "Tuning step on the car display", new String[]{"100 Hz", "500 Hz", "1 kHz", "5 kHz"}, sel, i -> { e.carStep = o[i]; e.apply(); });
                y = toggle(l, y, r, "Allow a hand mic while driving", "Lets a push-to-talk switch in the radio's KEY/PTT jack transmit. This is the only way to transmit while driving. Check your local law first.", e.jackPttInCar, () -> { e.jackPttInCar = !e.jackPttInCar; e.apply(); });
                y = choice(l, y, r, "Microphone in the car", new String[]{"Phone", "Car"}, e.carMic ? 1 : 0, i -> { e.carMic = i == 1; e.apply(); micResult = null; host.chooseCarMic(e.carMic); });
                y = para(e.carMic ? "Uses the car's Bluetooth hands-free microphone, so the car may show a call. After pressing the talk switch, wait for the beep before speaking." : "Uses the phone's microphone, so keep the phone where it can hear you.", l, y - dp(4), dp(12.5f), r - l, DIM) + dp(10);
                button(l, y, r, y + dp(48), micTesting ? "Speak now, then listen" : "Test microphone", micTesting, () -> { if (!micTesting) host.testMic(); }); y += dp(58);
                if (micResult != null) y = para(micResult, l, y, dp(13.5f), r - l, TEXT) + dp(8);
                y = heading(l, y, "Setting up");
                for (String q : new String[]{"The adapter fills the phone's USB port, so use wireless Android Auto.", "In the Android Auto settings, tap Version ten times, then open Developer settings and turn on Unknown sources. That is needed because this app is not from the Play Store."}) y = para(q, l, y, dp(13.5f), r - l, DIM) + dp(6);
                return y;
            }
            case "radio":
                y = toggle(l, y, r, "N2ADR filter board", "Switches the band filters. Leave on for the usual Hermes Lite 2 build.", e.filterBoard, () -> { e.filterBoard = !e.filterBoard; e.apply(); });
                y = toggle(l, y, r, "PTT jack on the radio", "A switch in the KEY/PTT jack starts transmit when you are not driving.", e.jackPtt, () -> { e.jackPtt = !e.jackPtt; e.apply(); });
                y = slider(l, y, r, "Frequency correction", String.format("%+.2f ppm", e.ppm), (e.ppm + 5) / 10, v -> { e.ppm = Math.round((v * 10 - 5) * 20) / 20.0; e.apply(); });
                y = para("Tune WWV at 10 MHz in USB and adjust until the tone disappears at exactly 10.000.000.", l, y, dp(12.5f), r - l, DIM) + dp(10);
                return slider(l, y, r, "S-meter correction", String.format("%+.0f dB", e.meterCal), (e.meterCal + 20) / 40, v -> { e.meterCal = Math.round(v * 40 - 20); e.apply(); });
            default:
                y = para("Pocket HL2 1.1", l, y, dp(16), r - l, TEXT) + dp(6);
                y = para("An independent app for the Hermes Lite 2, inspired by Thetis. It is not a Thetis release and is not affiliated with the Thetis, OpenHPSDR or Hermes Lite projects.", l, y, dp(13.5f), r - l, DIM) + dp(8);
                y = para("Free software under the GNU General Public License, version 3 or later. It comes with no warranty.", l, y, dp(13.5f), r - l, DIM) + dp(12);
                button(l, y, r, y + dp(48), "Read the license", false, host::licenses); return y + dp(60);
        }
    }

    public static long parseHz(String s) { return VoiceQuery.parseHz(s); }

    // ============================ driving screen =============================

    private void driving() {
        float l = inL + dp(24), r = w - inR - dp(24), t = inT, b = h - inB; boolean land = r - l > b - t;
        text("Driving", l, t + dp(28), dp(16), DIM, 0, medium);
        BandPlan.Band bd = BandPlan.at(e.vfoA); String f = Engine.fmt(e.vfoA); float cy = t + (b - t) * (land ? 0.30f : 0.26f);
        fit(f, (l + r) / 2, cy, dp(land ? 76 : 70), r - l, e.transmitting ? RED : AMBER, 1, light);
        text((bd == null ? "" : (bd.ham ? bd.name + " m" : bd.name) + "   ") + e.mode.label() + (e.transmitting ? "   On air" : ""), (l + r) / 2, cy + dp(56), dp(20), TEXT, 1, medium);
        float bh = dp(land ? 72 : 96), y = b - dp(land ? 86 : 100) - bh; float g = dp(12), bw = (r - l - g) / 2;
        button(l, y, r, y + bh, e.muted ? "Unmute" : "Mute", e.muted, () -> e.setMuted(!e.muted));
        if (!land) para("Use the car display to change frequency. Phone controls and the talk button are locked.", l, cy + dp(96), dp(16), r - l, DIM);
        float hy = b - dp(land ? 68 : 80), hh = dp(54); rect(l, hy, r, hy + hh, dp(12), PANEL); frame(l, hy, r, hy + hh, dp(12), dp(1.5f), LINE);
        if (holdStart > 0) { float q = Math.min(1, (System.currentTimeMillis() - holdStart) / 3000f); rect(l, hy, l + (r - l) * q, hy + hh, dp(12), LINE); if (q >= 1) { holdStart = 0; if (unlock != null) unlock.run(); } }
        fit("Parked, or a passenger? Hold to unlock", (l + r) / 2, hy + hh / 2, dp(15), r - l - dp(20), TEXT, 1, medium);
        hit(l, hy, r, hy + hh, "unlock", null, (x, yy, ph) -> holdStart = ph == 0 ? System.currentTimeMillis() : ph == 1 ? holdStart : 0);
    }
    public Runnable unlock;

    // ============================ touch =====================================

    private Hit active; private float dx, dy, lastY; private boolean scrolling;

    /** phase: 0 down, 1 move, 2 up, 3 cancel. */
    public void touch(float x, float y, int phase) {
        if (phase == 0) {
            active = null; scrolling = false; dx = x; dy = lastY = y;
            for (int i = hits.size() - 1; i >= 0; i--) { Hit q = hits.get(i); if (q.r.contains(x, y) && (!q.clipToSheet || sheetR.contains(x, y))) { active = q; break; } }
            if (active != null) { pressed = active.label; if (active.drag != null && !(active.clipToSheet)) active.drag.at(x, y, 0); }
            sliderOn = false;
            return;
        }
        if (active == null) return;
        if (phase == 1) {
            if (sheet != null && (active.clipToSheet || "sheet".equals(active.label))) {
                if (!scrolling && !sliderOn) {
                    float ax = Math.abs(x - dx), ay = Math.abs(y - dy);
                    if (active.drag != null && ax > dp(6) && ax > ay) sliderOn = true;
                    else if (ay > dp(8)) { scrolling = true; pressed = null; }
                }
                if (scrolling) { scroll = Math.max(0, Math.min(maxScroll, scroll - (y - lastY))); lastY = y; }
                else if (sliderOn) active.drag.at(x, y, 1);
                lastY = y; return;
            }
            if (active.drag != null) active.drag.at(x, y, 1);
            return;
        }
        Hit q = active; active = null; pressed = null;
        if (q.drag != null) { if (!scrolling) q.drag.at(x, y, phase); }
        else if (phase == 2 && !scrolling && q.tap != null && Math.abs(x - dx) < dp(30) && q.r.contains(x, y)) { host.haptic(); q.tap.run(); }
        scrolling = false;
    }
    private boolean sliderOn;

    /** Releases anything held down, for example when the app loses focus. */
    public void cancel() { touch(0, 0, 3); repOn = false; holdStart = 0; if (pttDown) { pttDown = false; if (e.mode.cw()) e.cwKey(false); else e.ptt(false); } }
}
