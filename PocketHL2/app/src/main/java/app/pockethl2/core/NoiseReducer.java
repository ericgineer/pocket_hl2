package app.pockethl2.core;

/**
 * Spectral noise reduction: log-MMSE amplitude estimator (Ephraim-Malah 1985) with
 * speech-presence-probability noise tracking (Gerkmann-Hendriks 2012).
 */
public final class NoiseReducer {
    private static final int N = 1024, HOP = 256;
    private final Fft fft = new Fft(N);
    private final double[] win = new double[N], in = new double[N], ola = new double[N];
    private final double[] wr = new double[N], wi = new double[N];
    private final double[] noise = new double[N / 2 + 1], prevAmp = new double[N / 2 + 1], pBar = new double[N / 2 + 1];
    private final double[] out = new double[HOP];
    private int fill, frames;
    private double floor = 0.2;

    public NoiseReducer() {
        for (int i = 0; i < N; i++) win[i] = Math.sin(Math.PI * (i + 0.5) / N);
    }

    /** 1 = gentle, 2 = medium, 3 = strong. */
    public void setStrength(int s) { floor = s <= 1 ? 0.30 : s == 2 ? 0.16 : 0.08; }

    public void process(double[] x, int n) {
        for (int i = 0; i < n; i++) {
            double o = out[fill];
            in[N - HOP + fill] = x[i];
            x[i] = o;
            if (++fill == HOP) { fill = 0; frame(); }
        }
    }

    private void frame() {
        for (int i = 0; i < N; i++) { wr[i] = in[i] * win[i]; wi[i] = 0; }
        fft.forward(wr, wi);
        double xi1 = 31.6; // assumed 15 dB SNR when speech is present
        for (int k = 0; k <= N / 2; k++) {
            double p = wr[k] * wr[k] + wi[k] * wi[k] + 1e-20;
            if (frames < 12) {
                noise[k] = frames == 0 ? p : noise[k] + (p - noise[k]) / (frames + 1);
            } else {
                double pp = 1 / (1 + (1 + xi1) * Math.exp(-Math.min(p / noise[k], 200) * xi1 / (1 + xi1)));
                pBar[k] = 0.97 * pBar[k] + 0.03 * pp;
                if (pBar[k] > 0.99) pp = Math.min(pp, 0.99);
                double est = pp * noise[k] + (1 - pp) * p;
                noise[k] += 0.07 * (est - noise[k]);
            }
            double gamma = Math.min(p / noise[k], 1000);
            double xi = 0.98 * prevAmp[k] / noise[k] + 0.02 * Math.max(gamma - 1, 0);
            xi = Math.max(xi, 0.003);
            double v = xi / (1 + xi) * gamma;
            double g = Math.min(1, xi / (1 + xi) * Math.exp(0.5 * e1(Math.max(v, 1e-6))));
            prevAmp[k] = g * g * p;
            g = Math.max(g, floor);
            wr[k] *= g; wi[k] *= g;
            if (k > 0 && k < N / 2) { wr[N - k] = wr[k]; wi[N - k] = -wi[k]; }
        }
        if (frames < 1000) frames++;
        fft.inverse(wr, wi);
        for (int i = 0; i < N; i++) ola[i] += wr[i] * win[i] * 0.5; // sin^2 at 75 % overlap sums to 2
        System.arraycopy(ola, 0, out, 0, HOP);
        System.arraycopy(ola, HOP, ola, 0, N - HOP);
        java.util.Arrays.fill(ola, N - HOP, N, 0);
        System.arraycopy(in, HOP, in, 0, N - HOP);
    }

    /** Exponential integral E1 (Abramowitz and Stegun 5.1.53, 5.1.56). */
    static double e1(double x) {
        if (x <= 1) return -Math.log(x) - 0.57721566 + x * (0.99999193 + x * (-0.24991055 + x * (0.05519968 + x * (-0.00976004 + x * 0.00107857))));
        double a = x * (x * (x * (x + 8.5733287401) + 18.0590169730) + 8.6347608925) + 0.2677737343;
        double b = x * (x * (x * (x + 9.5733223454) + 25.6329561486) + 21.0996530827) + 3.9584969228;
        return Math.exp(-x) / x * a / b;
    }
}
