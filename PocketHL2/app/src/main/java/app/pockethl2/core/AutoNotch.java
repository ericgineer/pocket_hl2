package app.pockethl2.core;

/** Automatic notch: a delayed NLMS predictor learns steady tones and subtracts them. */
public final class AutoNotch {
    private static final int TAPS = 256, DELAY = 240;
    private final double[] w = new double[TAPS];
    private final double[] z = new double[(TAPS + DELAY) * 2];
    private int pos;
    private double power;

    public void process(double[] x, int n) {
        int len = TAPS + DELAY;
        for (int i = 0; i < n; i++) {
            pos = pos == 0 ? len - 1 : pos - 1;
            z[pos] = z[pos + len] = x[i];
            double y = 0;
            for (int k = 0, p = pos + DELAY; k < TAPS; k++, p++) y += w[k] * z[p];
            double a = z[pos + DELAY];
            double b = z[pos + len - 1];
            power += a * a - b * b;
            if (power < 0) power = 0;
            double e = x[i] - y;
            double mu = 0.0025 * e / (power + 1e-9);
            for (int k = 0, p = pos + DELAY; k < TAPS; k++, p++) w[k] = w[k] * 0.999995 + mu * z[p];
            x[i] = e;
        }
    }
}
