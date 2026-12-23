package app.pockethl2.core;

/** Complex band-pass filter by overlap-save. Pass band may sit on either side of zero. */
public final class FastConv {
    private final int block, n, taps;
    private final Fft fft;
    private final double[] hr, hi, br, bi, wr, wi;

    public FastConv(int block, int fftSize, int taps) {
        if (taps > fftSize - block + 1) throw new IllegalArgumentException("too many taps");
        this.block = block; this.n = fftSize; this.taps = taps;
        fft = new Fft(n);
        hr = new double[n]; hi = new double[n];
        br = new double[n]; bi = new double[n];
        wr = new double[n]; wi = new double[n];
    }

    /** Sets pass band edges in Hz (lo may be negative). */
    public void setBand(double lo, double hi_, double rate) {
        java.util.Arrays.fill(hr, 0); java.util.Arrays.fill(hi, 0);
        double bw = (hi_ - lo) / rate, fc = (hi_ + lo) / 2 / rate, m = (taps - 1) / 2.0, sum = 0;
        double[] lp = new double[taps];
        for (int i = 0; i < taps; i++) {
            double x = i - m;
            double s = Math.abs(x) < 1e-9 ? bw : Math.sin(Math.PI * bw * x) / (Math.PI * x);
            lp[i] = s * blackmanHarris(i, taps);
            sum += lp[i];
        }
        // Normalise only when the band is wider than the window's own transition.
        double k = bw > 4.0 / taps ? 1.0 : 1.0 / sum;
        for (int i = 0; i < taps; i++) {
            double ph = 2 * Math.PI * fc * (i - m);
            hr[i] = lp[i] * k * Math.cos(ph);
            hi[i] = lp[i] * k * Math.sin(ph);
        }
        fft.forward(hr, hi);
    }

    public static double blackmanHarris(int i, int len) {
        double a = 2 * Math.PI * i / (len - 1);
        return 0.35875 - 0.48829 * Math.cos(a) + 0.14128 * Math.cos(2 * a) - 0.01168 * Math.cos(3 * a);
    }

    /** Filters one block in place. */
    public void process(double[] re, double[] im) {
        System.arraycopy(br, block, br, 0, n - block);
        System.arraycopy(bi, block, bi, 0, n - block);
        System.arraycopy(re, 0, br, n - block, block);
        System.arraycopy(im, 0, bi, n - block, block);
        System.arraycopy(br, 0, wr, 0, n);
        System.arraycopy(bi, 0, wi, 0, n);
        fft.forward(wr, wi);
        for (int i = 0; i < n; i++) {
            double r = wr[i] * hr[i] - wi[i] * hi[i];
            wi[i] = wr[i] * hi[i] + wi[i] * hr[i];
            wr[i] = r;
        }
        fft.inverse(wr, wi);
        System.arraycopy(wr, n - block, re, 0, block);
        System.arraycopy(wi, n - block, im, 0, block);
    }

    public void reset() { java.util.Arrays.fill(br, 0); java.util.Arrays.fill(bi, 0); }
}
