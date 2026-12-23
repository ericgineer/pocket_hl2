package app.pockethl2.core;

/** Look-ahead AGC. Works on real or complex signals. */
public final class Agc {
    public static final int OFF = 0, LONG = 1, SLOW = 2, MED = 3, FAST = 4;
    private static final double TARGET = 0.28;
    private final int look;
    private final double[] dr, di, mag;
    private int pos, hang, hangLen;
    private double level = 1e-6, attack, decay, maxGain = 1e4, fixedGain = 1e3;
    private boolean fixed;
    // Sliding-window maximum (monotonic queue over the look-ahead window).
    private final long[] qIdx;
    private final double[] qVal;
    private int qh, qt;
    private long idx;

    public Agc(double rate) {
        look = (int) (rate * 0.005);
        dr = new double[look]; di = new double[look]; mag = new double[look];
        qIdx = new long[look + 2]; qVal = new double[look + 2];
        attack = 1 - Math.exp(-5.0 / look);
        setMode(MED, rate);
    }

    public void setMode(int mode, double rate) {
        fixed = mode == OFF;
        double tau, h;
        switch (mode) {
            case LONG: tau = 2.0; h = 0.75; break;
            case SLOW: tau = 0.5; h = 0.5; break;
            case FAST: tau = 0.05; h = 0; break;
            default: tau = 0.25; h = 0.05; break;
        }
        decay = 1 - Math.exp(-1 / (tau * rate));
        hangLen = (int) (h * rate);
    }

    public void setMaxGainDb(double db) { maxGain = Math.pow(10, db / 20); fixedGain = Math.pow(10, db / 20 * 0.75); }

    public double gainDb() { return 20 * Math.log10(fixed ? fixedGain : Math.min(maxGain, TARGET / level)); }

    public void process(double[] re, double[] im, int n) {
        for (int i = 0; i < n; i++) {
            double r = re[i], q = im == null ? 0 : im[i];
            double m = im == null ? Math.abs(r) : Math.hypot(r, q);
            while (qh != qt && qVal[prev(qt)] <= m) qt = prev(qt);
            qVal[qt] = m; qIdx[qt] = idx; qt = next(qt);
            while (qIdx[qh] <= idx - look) qh = next(qh);
            idx++;
            double peak = qVal[qh];
            if (peak > level) { level += (peak - level) * attack; hang = hangLen; }
            else if (hang > 0) hang--;
            else level += (peak - level) * decay;
            if (level < 1e-9) level = 1e-9;
            double g = fixed ? fixedGain : Math.min(maxGain, TARGET / level);
            double or = dr[pos], oi = di[pos];
            dr[pos] = r; di[pos] = q;
            if (++pos == look) pos = 0;
            re[i] = or * g;
            if (im != null) im[i] = oi * g;
        }
    }

    private int next(int i) { return i + 1 == qIdx.length ? 0 : i + 1; }
    private int prev(int i) { return i == 0 ? qIdx.length - 1 : i - 1; }
}
