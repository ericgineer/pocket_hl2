package app.pockethl2.core;

/** Transmit chain: 48 kHz microphone audio in, 48 kHz I/Q out with peak magnitude never above 1. */
public final class TxDsp {
    public static final int BLOCK = 512;
    public static final double FS = 48000;

    public volatile Mode mode = Mode.USB;
    public volatile double lo = 150, hi = 2850, micGainDb = 0, compDb = 3;
    public volatile boolean crisp = true;
    public volatile boolean tune;
    public final CwKeyer keyer = new CwKeyer(FS);

    /** Peak microphone level (dBFS after gain), and ALC reduction in dB, for the meters. */
    public volatile double micPeakDb = -90, alcDb;

    private final FastConv f1 = new FastConv(BLOCK, 2048, 1025), f2 = new FastConv(BLOCK, 2048, 1025);
    private final Biquad hp = Biquad.highPass(80, FS), shelf = Biquad.highShelf(1400, 7, FS);
    private final Limiter lim = new Limiter((int) (FS * 0.003));
    private Mode aMode; private double aLo, aHi;
    private double lev = 0.05, ph, tunePh, pre;

    private void apply() {
        Mode m = mode; double l = lo, h = hi;
        if (m == aMode && l == aLo && h == aHi) return;
        aMode = m; aLo = l; aHi = h;
        double a = m.side() > 0 ? l : m.side() < 0 ? -h : -Math.min(h, 3000);
        double b = m.side() > 0 ? h : m.side() < 0 ? -l : Math.min(h, 3000);
        f1.setBand(a, b, FS); f2.setBand(a, b, FS);
        f1.reset(); f2.reset();
    }

    /** Clears filter history so no old audio is sent at the start of an over. */
    public void reset() { f1.reset(); f2.reset(); lim.reset(); lev = 0.05; }

    /** mic: BLOCK samples (destroyed). Output goes to re/im. side: CW/tune sidetone envelope. */
    public void process(double[] mic, double[] re, double[] im, double[] side) {
        apply();
        Mode m = aMode;
        java.util.Arrays.fill(side, 0, BLOCK, 0);
        if (tune) {
            double w = 2 * Math.PI * (m.cw() || m.side() == 0 ? 0 : 1000 * m.side()) / FS;
            for (int i = 0; i < BLOCK; i++) { re[i] = Math.cos(tunePh); im[i] = Math.sin(tunePh); tunePh = wrap(tunePh + w); }
            return;
        }
        if (m.cw()) {
            keyer.fill(re, BLOCK);
            for (int i = 0; i < BLOCK; i++) { side[i] = re[i]; im[i] = 0; }
            return;
        }
        boolean data = m == Mode.DIGU || m == Mode.DIGL;
        double g = Math.pow(10, micGainDb / 20), pk = 0;
        for (int i = 0; i < BLOCK; i++) {
            double x = mic[i] * g;
            if (!data) { x = hp.run(x); if (crisp) x = shelf.run(x) * 0.7; }
            double a = Math.abs(x);
            pk = Math.max(pk, a);
            if (!data) {
                // Leveler: brings quiet talkers up by at most 15 dB, and freezes during silence.
                if (a > lev) lev += (a - lev) * 0.01;
                else if (a > 0.003) lev += (a - lev) * 0.00003;
                x *= Math.min(5.6, 0.5 / Math.max(lev, 1e-4));
            }
            mic[i] = x;
        }
        micPeakDb = Math.max(20 * Math.log10(pk + 1e-5), micPeakDb - 1.0);

        for (int i = 0; i < BLOCK; i++) { re[i] = mic[i]; im[i] = 0; }
        f1.process(re, im);
        if (m.side() != 0) for (int i = 0; i < BLOCK; i++) { re[i] *= 2; im[i] *= 2; }
        double cg = data ? 1 : Math.pow(10, compDb / 20);
        for (int i = 0; i < BLOCK; i++) {       // clip the envelope, then filter off the splatter
            double r = re[i] * cg, q = im[i] * cg, a = Math.hypot(r, q);
            if (a > 1) { r /= a; q /= a; }
            re[i] = r; im[i] = q;
        }
        f2.process(re, im);
        if (m == Mode.AM || m == Mode.SAM) {
            lim.process(re, im, BLOCK, 0.95);
            for (int i = 0; i < BLOCK; i++) { re[i] = 0.5 * (1 + re[i]); im[i] = 0; }
        } else if (m == Mode.FM) {
            lim.process(re, im, BLOCK, 0.95);
            for (int i = 0; i < BLOCK; i++) {
                double x = re[i];
                double d = Math.max(-1, Math.min(1, x * 0.6 + (x - pre) * 1.6)); // mild pre-emphasis
                pre = x;
                ph = wrap(ph + 2 * Math.PI * 2500 * d / FS);
                re[i] = Math.cos(ph); im[i] = Math.sin(ph);
            }
        } else {
            lim.process(re, im, BLOCK, 0.98);
        }
        alcDb = lim.lastDb;
    }

    private static double wrap(double p) { return p > Math.PI ? p - 2 * Math.PI : p < -Math.PI ? p + 2 * Math.PI : p; }

    /** Look-ahead peak limiter: gain is reduced smoothly before a peak arrives. */
    private static final class Limiter {
        final int d; final double[] zr, zi, need; double g = 1; int pos; double lastDb;
        double[] minBuf;
        Limiter(int d) { this.d = d; zr = new double[d]; zi = new double[d]; need = new double[d]; minBuf = new double[d]; reset(); }
        void reset() { java.util.Arrays.fill(zr, 0); java.util.Arrays.fill(zi, 0); java.util.Arrays.fill(need, 1); java.util.Arrays.fill(minBuf, 1); sum = d; g = 1; held = 1; hold = 0; }
        double held = 1, sum; int hold;
        void process(double[] re, double[] im, int n, double top) {
            double worst = 1;
            for (int i = 0; i < n; i++) {
                double a = Math.hypot(re[i], im[i]);
                double want = a > top ? top / a : 1;
                // Hold the smallest wanted gain for the look-ahead time, release slowly, then box-smooth it.
                if (want <= held) { held = want; hold = d; }
                else if (hold > 0) hold--;
                else held += (want - held) * 0.0003;
                sum += held - minBuf[pos];
                minBuf[pos] = held;
                double gain = Math.min(1, sum / d);
                double r = zr[pos], q = zi[pos];
                zr[pos] = re[i]; zi[pos] = im[i];
                if (++pos == d) pos = 0;
                re[i] = r * gain; im[i] = q * gain;
                double b = Math.hypot(re[i], im[i]);
                if (b > 1) { re[i] /= b; im[i] /= b; }
                worst = Math.min(worst, gain);
            }
            lastDb = -20 * Math.log10(worst);
        }
    }
}
