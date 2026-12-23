package app.pockethl2.core;

/** Decimate-by-2^k complex stream using a cascade of half-band FIR filters. */
public final class Decimator {
    private static final int TAPS = 63;
    private final Stage[] stages;

    public Decimator(int factor) {
        stages = new Stage[Integer.numberOfTrailingZeros(factor)];
        for (int i = 0; i < stages.length; i++) stages[i] = new Stage();
    }

    /** Processes n samples in place, returns the number of output samples. n must be even at every stage. */
    public int process(double[] re, double[] im, int n) {
        for (Stage s : stages) n = s.run(re, im, n);
        return n;
    }

    private static final class Stage {
        final double[] h = new double[TAPS];
        final double[] zr = new double[TAPS * 2], zi = new double[TAPS * 2];
        int pos;

        Stage() {
            int m = TAPS / 2;
            double sum = 0;
            for (int i = 0; i < TAPS; i++) {
                int x = i - m;
                double s = x == 0 ? 0.5 : Math.sin(Math.PI * x / 2) / (Math.PI * x);
                h[i] = s * kaiser(i, TAPS, 9.5);
                sum += h[i];
            }
            for (int i = 0; i < TAPS; i++) h[i] /= sum;
        }

        int run(double[] re, double[] im, int n) {
            int out = 0, m = TAPS / 2;
            for (int i = 0; i < n; i++) {
                zr[pos] = zr[pos + TAPS] = re[i];
                zi[pos] = zi[pos + TAPS] = im[i];
                pos++;
                if (pos == TAPS) pos = 0;
                if ((i & 1) == 1) {
                    double r = h[m] * zr[pos + m], q = h[m] * zi[pos + m];
                    for (int k = 1; k <= m; k += 2) { // even offsets are zero in a half-band filter
                        double c = h[m + k];
                        r += c * (zr[pos + m + k] + zr[pos + m - k]);
                        q += c * (zi[pos + m + k] + zi[pos + m - k]);
                    }
                    re[out] = r; im[out++] = q;
                }
            }
            return out;
        }
    }

    static double kaiser(int i, int len, double beta) {
        double r = 2.0 * i / (len - 1) - 1;
        return bessel0(beta * Math.sqrt(Math.max(0, 1 - r * r))) / bessel0(beta);
    }

    private static double bessel0(double x) {
        double s = 1, t = 1;
        for (int k = 1; k < 40; k++) { t *= (x / (2 * k)) * (x / (2 * k)); s += t; }
        return s;
    }
}
