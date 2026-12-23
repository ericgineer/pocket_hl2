package app.pockethl2.core;

/** Windowed FFT frames for the panadapter and waterfall. */
public final class Spectrum {
    public static final class Frame {
        public double centerHz, spanHz; public float[] db; public boolean tx; public long seq;
    }
    public interface Listener { void onFrame(Frame f); }

    private final int n, hop;
    private final double rate;
    private final Fft fft;
    private final double[] win, br, bi, wr, wi;
    private int pos, since;
    private long seq;

    public Spectrum(int n, double rate, double fps) {
        this.n = n; this.rate = rate; hop = (int) (rate / fps);
        fft = new Fft(n);
        win = new double[n]; br = new double[n]; bi = new double[n]; wr = new double[n]; wi = new double[n];
        double s = 0;
        for (int i = 0; i < n; i++) { win[i] = FastConv.blackmanHarris(i, n); s += win[i]; }
        for (int i = 0; i < n; i++) win[i] /= s;
    }

    public void add(double[] re, double[] im, int len, double centerHz, double offsetDb, boolean tx, Listener out) {
        for (int i = 0; i < len; i++) {
            br[pos] = re[i]; bi[pos] = im[i];
            if (++pos == n) pos = 0;
            if (++since >= hop) { since = 0; emit(centerHz, offsetDb, tx, out); }
        }
    }

    private void emit(double center, double off, boolean tx, Listener out) {
        for (int i = 0, p = pos; i < n; i++) { wr[i] = br[p] * win[i]; wi[i] = bi[p] * win[i]; if (++p == n) p = 0; }
        fft.forward(wr, wi);
        Frame f = new Frame();
        f.db = new float[n]; f.centerHz = center; f.spanHz = rate; f.tx = tx; f.seq = ++seq;
        for (int i = 0; i < n; i++) {
            int k = (i + n / 2) & (n - 1);
            f.db[i] = (float) (10 * Math.log10(wr[k] * wr[k] + wi[k] * wi[k] + 1e-20) + off);
        }
        out.onFrame(f);
    }
}
