package app.pockethl2.core;

/**
 * Mono sample FIFO whose reader slightly stretches or squeezes time to keep the fill level steady.
 * This absorbs the difference between the radio's sample clock and the phone's audio clock.
 */
public final class Ring {
    private final double[] buf;
    private final int mask;
    private long w;
    private double r, smooth;
    private int base, target;
    private final int limit;
    private boolean primed;
    public volatile int underruns;

    public Ring(int sizePow2, int target) {
        buf = new double[sizePow2]; mask = sizePow2 - 1; base = this.target = target; smooth = target; limit = sizePow2 / 3;
    }

    /** Sets the normal reserve. The ring raises it by itself if the audio still runs dry. */
    public synchronized void setTarget(int t) {
        if (t == base) return;
        base = target = Math.min(t, limit);
        if (w - r < target / 2) primed = false;
        else if (w - r > target * 2) r = w - target;
        smooth = Math.max(4, w - r);
    }

    /** Forgets what was learned about the last connection. */
    public synchronized void reset() { target = base; underruns = 0; clear(); }
    public synchronized int target() { return target; }

    public synchronized void write(double[] x, int n) {
        for (int i = 0; i < n; i++) buf[(int) (w++ & mask)] = x[i];
        if (w - r > buf.length - 8) r = w - target; // reader stalled: drop the oldest audio
    }

    public synchronized int fill() { return (int) (w - r); }

    public synchronized void clear() { w = 0; r = 0; primed = false; smooth = target; java.util.Arrays.fill(buf, 0); }

    /** Always fills n samples; outputs silence until enough audio has been buffered. */
    public synchronized void read(double[] out, int n) {
        if (!primed) {
            if (w - r < target) { java.util.Arrays.fill(out, 0, n, 0); return; }
            primed = true; smooth = w - r;
        }
        smooth += 0.02 * ((w - r) - smooth);
        double err = (smooth - target) / target;
        double step = 1 + Math.max(-0.004, Math.min(0.004, err * 0.002));
        for (int i = 0; i < n; i++) {
            if (w - r < 4) {
                java.util.Arrays.fill(out, i, n, 0);
                primed = false; underruns++;
                target = Math.min(limit, target + target / 2); // the speaker takes bigger gulps than expected
                return;
            }
            long k = (long) r;
            double f = r - k;
            double a = buf[(int) ((k - 1) & mask)], b = buf[(int) (k & mask)], c = buf[(int) ((k + 1) & mask)], d = buf[(int) ((k + 2) & mask)];
            double c1 = 0.5 * (c - a), c2 = a - 2.5 * b + 2 * c - 0.5 * d, c3 = 0.5 * (d - a) + 1.5 * (b - c);
            out[i] = ((c3 * f + c2) * f + c1) * f + b;
            r += step;
        }
    }
}
