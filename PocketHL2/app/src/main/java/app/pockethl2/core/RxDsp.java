package app.pockethl2.core;

/** Receive chain: I/Q in at 48-384 kHz, 48 kHz mono audio out. Called from one thread. */
public final class RxDsp {
    public static final int BLOCK = 1024;
    public static final double AF = 48000;

    public final int rate, inBlock;
    private final Decimator dec;
    private final NoiseBlanker nb;
    private final FastConv filter = new FastConv(BLOCK, 4096, 2049);
    private final Agc agc = new Agc(AF);
    private NoiseReducer nr = new NoiseReducer();
    private AutoNotch anf = new AutoNotch();
    private final double[] silent = new double[BLOCK];

    // Settings; compared against last applied values so the UI can write them freely.
    public volatile Mode mode = Mode.USB;
    public volatile double lo = 150, hi = 2850;
    public volatile int agcMode = Agc.MED, nrLevel = 0;
    public volatile double agcMaxDb = 80, nbThreshold = 0, squelchDbm = -140, calDb = 14, lnaGain = 20;
    public volatile boolean anfOn;

    /** Signal level in the passband, dBm. */
    public volatile double levelDbm = -140;

    private Mode aMode; private double aLo, aHi, aMax; private int aAgc = -1, aNr;
    private boolean aAnf;
    private double dc, pllPh, pllF, lastRe = 1, lastIm, deemph, hpX, hpY, sqGain = 1;
    private double lvl = 1e-14;
    private boolean sqOpen = true;

    public RxDsp(int rate) {
        this.rate = rate;
        int f = rate / 48000;
        inBlock = BLOCK * f;
        dec = new Decimator(f);
        nb = new NoiseBlanker(rate);
    }

    private void apply() {
        Mode m = mode; double l = lo, h = hi;
        if (m != aMode || l != aLo || h != aHi) {
            aMode = m; aLo = l; aHi = h;
            if (m.side() > 0) filter.setBand(l, h, AF);
            else if (m.side() < 0) filter.setBand(-h, -l, AF);
            else filter.setBand(-h, h, AF);
        }
        if (agcMode != aAgc) { aAgc = agcMode; agc.setMode(aAgc, AF); }
        if (agcMaxDb != aMax) { aMax = agcMaxDb; agc.setMaxGainDb(aMax); }
        if (nrLevel != aNr) { if (aNr == 0) nr = new NoiseReducer(); aNr = nrLevel; nr.setStrength(aNr); }
        if (anfOn != aAnf) { aAnf = anfOn; anf = new AutoNotch(); }
    }

    /** Processes inBlock samples (destroying re/im); returns BLOCK audio samples in re. */
    public void process(double[] re, double[] im) {
        apply();
        double t = nbThreshold;
        if (t > 0) nb.process(re, im, inBlock, t);
        dec.process(re, im, inBlock);
        filter.process(re, im);

        double p = 0;
        for (int i = 0; i < BLOCK; i++) p += re[i] * re[i] + im[i] * im[i];
        p /= BLOCK;
        lvl += (p - lvl) * (p > lvl ? 0.6 : 0.12);
        levelDbm = 10 * Math.log10(lvl + 1e-20) + calDb - lnaGain;

        Mode m = aMode;
        boolean clean = aNr > 0 || aAnf;
        if (m == Mode.FM) {
            fm(re, im);
            if (clean) clean(re, m);
        } else if (m == Mode.AM || m == Mode.SAM) {
            agc.process(re, im, BLOCK);
            if (m == Mode.AM) am(re, im); else sam(re, im);
            if (clean) clean(re, m);
        } else {
            for (int i = 0; i < BLOCK; i++) re[i] *= 1.41421356; // real part carries half the power
            if (clean) clean(re, m);
            agc.process(re, null, BLOCK);
        }
        squelch(re);
        for (int i = 0; i < BLOCK; i++) { // gentle limiter so nothing can clip hard
            double x = re[i], a = Math.abs(x);
            if (a > 0.7) re[i] = Math.signum(x) * (0.7 + 0.29 * Math.tanh((a - 0.7) / 0.29));
        }
    }

    private void clean(double[] x, Mode m) {
        if (aAnf && !m.cw()) anf.process(x, BLOCK);
        if (aNr > 0) nr.process(x, BLOCK);
    }

    private void am(double[] re, double[] im) {
        for (int i = 0; i < BLOCK; i++) {
            double e = Math.hypot(re[i], im[i]);
            dc += (e - dc) * 0.0006;
            re[i] = (e - dc) * 1.3;
        }
    }

    private void sam(double[] re, double[] im) {
        double w = 2 * Math.PI * 40 / AF, k1 = 1.414 * w, k2 = w * w, lim = 2 * Math.PI * 1500 / AF;
        for (int i = 0; i < BLOCK; i++) {
            double c = Math.cos(pllPh), s = Math.sin(pllPh);
            double r = re[i] * c + im[i] * s, q = im[i] * c - re[i] * s;
            double err = Math.atan2(q, r);
            pllF = Math.max(-lim, Math.min(lim, pllF + k2 * err));
            pllPh += pllF + k1 * err;
            if (pllPh > Math.PI) pllPh -= 2 * Math.PI; else if (pllPh < -Math.PI) pllPh += 2 * Math.PI;
            dc += (r - dc) * 0.0006;
            re[i] = (r - dc) * 1.3;
        }
    }

    private void fm(double[] re, double[] im) {
        double k = AF / (2 * Math.PI * 5000); // +-5 kHz deviation gives +-1
        for (int i = 0; i < BLOCK; i++) {
            double r = re[i] * lastRe + im[i] * lastIm, q = im[i] * lastRe - re[i] * lastIm;
            lastRe = re[i]; lastIm = im[i];
            double d = (r == 0 && q == 0) ? 0 : Math.atan2(q, r) * k;
            deemph += (d - deemph) * 0.039;        // 300 Hz de-emphasis corner
            hpY = 0.975 * (hpY + deemph - hpX);    // remove sub-audible tones
            hpX = deemph;
            re[i] = hpY * 2.2;
        }
    }

    private void squelch(double[] x) {
        double s = squelchDbm;
        if (s <= -139) sqOpen = true;
        else if (levelDbm > s) sqOpen = true;
        else if (levelDbm < s - 3) sqOpen = false;
        double tgt = sqOpen ? 1 : 0;
        for (int i = 0; i < BLOCK; i++) { sqGain += (tgt - sqGain) * 0.002; x[i] *= sqGain; }
    }

    public boolean squelchOpen() { return sqOpen; }
    public double agcGainDb() { return agc.gainDb(); }
}
