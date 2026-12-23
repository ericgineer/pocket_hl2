package app.pockethl2.core;

/** US amateur HF bands, transmit limits, and N2ADR filter board settings. */
public final class BandPlan {
    public static final class Band {
        public final String name; public final long lo, hi, start; public final Mode mode; public final boolean ham;
        Band(String n, long lo, long hi, long start, Mode m, boolean ham) { name = n; this.lo = lo; this.hi = hi; this.start = start; mode = m; this.ham = ham; }
    }

    public static final Band[] BANDS = {
        new Band("160", 1800000, 2000000, 1900000, Mode.LSB, true),
        new Band("80", 3500000, 4000000, 3850000, Mode.LSB, true),
        new Band("60", 5330000, 5406500, 5354000, Mode.USB, true),
        new Band("40", 7000000, 7300000, 7200000, Mode.LSB, true),
        new Band("30", 10100000, 10150000, 10110000, Mode.CWU, true),
        new Band("20", 14000000, 14350000, 14250000, Mode.USB, true),
        new Band("17", 18068000, 18168000, 18130000, Mode.USB, true),
        new Band("15", 21000000, 21450000, 21300000, Mode.USB, true),
        new Band("12", 24890000, 24990000, 24950000, Mode.USB, true),
        new Band("10", 28000000, 29700000, 28400000, Mode.USB, true),
        new Band("WWV", 9990000, 10010000, 10000000, Mode.AM, false),
        new Band("CB", 26965000, 27405000, 27185000, Mode.AM, false),
    };

    // 60 m: 5351.5-5366.5 kHz plus four 2.8 kHz channels (FCC rules effective 13 February 2026).
    private static final long[] CH60 = {5332000, 5348000, 5373000, 5405000};

    public static Band at(long hz) {
        for (Band b : BANDS) if (hz >= b.lo && hz <= b.hi) return b;
        return null;
    }

    /** Returns null when the whole transmitted signal fits an amateur allocation, else a reason. */
    public static String txProblem(long dial, Mode mode, double txLo, double txHi) {
        long a, b;
        if (mode.cw()) { a = dial - 100; b = dial + 100; }
        else if (mode.side() > 0) { a = dial + (long) txLo; b = dial + (long) txHi; }
        else if (mode.side() < 0) { a = dial - (long) txHi; b = dial - (long) txLo; }
        else { long w = mode == Mode.FM ? 5500 : (long) txHi; a = dial - w; b = dial + w; }
        Band band = null;
        for (Band x : BANDS) if (x.ham && b > x.lo && a < x.hi) band = x;
        if (band == null) return "Outside the US ham bands";
        if (band.name.equals("60")) {
            if (b - a > 2800) return "60 m allows 2.8 kHz at most";
            if (a >= 5351500 && b <= 5366500) return null;
            for (long c : CH60) if (a >= c - 1400 && b <= c + 1400) return null;
            return "Not on a 60 m channel";
        }
        if (band.name.equals("30") && !mode.cw() && mode != Mode.DIGU && mode != Mode.DIGL) return "30 m is CW and data only";
        if (a < band.lo || b > band.hi) return "Signal would cross the band edge";
        return null;
    }

    /** Open-collector bits for the N2ADR filter board (bit 6 is the 3 MHz high-pass filter). */
    public static int n2adr(long hz) {
        if (hz < 2500000) return 0x01;
        if (hz < 4500000) return 0x42;
        if (hz < 8000000) return 0x44;
        if (hz < 16000000) return 0x48;
        if (hz < 23000000) return 0x50;
        return 0x60;
    }
}
