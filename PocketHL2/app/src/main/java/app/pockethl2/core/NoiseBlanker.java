package app.pockethl2.core;

/** Impulse blanker, run on the full receive bandwidth before any narrow filtering. */
public final class NoiseBlanker {
    private final int look, hold;
    private final double[] dr, di;
    private final double avgK, ramp;
    private double avg = 1e-6, gain = 1;
    private int pos, blank;

    public NoiseBlanker(double rate) {
        look = Math.max(4, (int) (rate * 0.00010));
        hold = look * 2 + (int) (rate * 0.00005);
        dr = new double[look]; di = new double[look];
        avgK = 1 / (rate * 0.05);
        ramp = 1.0 / look;
    }

    /** threshold: multiple of the average magnitude that counts as an impulse. */
    public void process(double[] re, double[] im, int n, double threshold) {
        for (int i = 0; i < n; i++) {
            double m = Math.hypot(re[i], im[i]);
            if (m > avg * threshold) { blank = hold; avg += (avg * threshold - avg) * avgK; }
            else avg += (m - avg) * avgK;
            if (blank > 0) { blank--; gain = Math.max(0, gain - ramp); }
            else gain = Math.min(1, gain + ramp);
            double r = dr[pos], q = di[pos];
            dr[pos] = re[i]; di[pos] = im[i];
            if (++pos == look) pos = 0;
            re[i] = r * gain; im[i] = q * gain;
        }
    }
}
